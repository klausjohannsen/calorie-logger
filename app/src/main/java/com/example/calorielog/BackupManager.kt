package com.example.calorielog

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val BACKUP_PREFS_NAME = "calorie_log_backup_settings"
private const val AUTO_DIRECTORY_URI = "auto_directory_uri"
private const val LAST_AUTO_SUCCESS = "last_auto_success"
private const val LAST_AUTO_FAILURE = "last_auto_failure"
private const val AUTO_ENABLED = "auto_enabled"
private const val AUTO_FILE_NAME = "CalorieLog-auto-backup.zip"
private const val AUTO_WORK_NAME = "calorielog-automatic-backup"
private const val AUTO_INITIALIZATION_WORK_NAME = "calorielog-automatic-backup-initialization"
private val BACKUP_OPERATION_LOCK = Any()

data class BackupState(
    val directoryUri: String?,
    val lastSuccess: String?,
    val lastFailure: String?
)

class BackupManager(
    private val context: Context,
    private val repository: CalorieRepository
) {
    private val resolver = context.contentResolver
    private val preferences = context.getSharedPreferences(BACKUP_PREFS_NAME, Context.MODE_PRIVATE)

    fun state(): BackupState = BackupState(
        preferences.getString(AUTO_DIRECTORY_URI, null),
        preferences.getString(LAST_AUTO_SUCCESS, null),
        preferences.getString(LAST_AUTO_FAILURE, null)
    )

    fun automaticEnabled(): Boolean = preferences.getBoolean(AUTO_ENABLED, false)

    fun setAutomaticEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(AUTO_ENABLED, enabled).apply()
        if (enabled) {
            scheduleAutomaticWork(context)
            scheduleImmediateAutomaticWork(context, replace = true)
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(AUTO_WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(AUTO_INITIALIZATION_WORK_NAME)
        }
    }

    fun setAutomaticDirectory(uri: Uri) {
        resolver.takePersistableUriPermission(
            uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        preferences.edit().putString(AUTO_DIRECTORY_URI, uri.toString()).apply()
        if (automaticEnabled()) {
            scheduleAutomaticWork(context)
            scheduleImmediateAutomaticWork(context, replace = true)
        }
    }

    fun clearAutomaticDirectory() {
        preferences.edit().remove(AUTO_DIRECTORY_URI).apply()
    }

    fun writeManualBackup(uri: Uri) {
        val bytes = createBackupBytes()
        writeAndValidate(uri, bytes)
    }

    fun validateBackup(uri: Uri): BackupContents =
        resolver.openInputStream(uri)?.use { readAndValidateBackup(it, FOOD_DATABASE_VERSION) }
            ?: throw IllegalStateException("The selected backup could not be opened.")

    fun createAutomaticBackupIfDue(force: Boolean = false): Boolean {
        synchronized(BACKUP_OPERATION_LOCK) {
            val directory = preferences.getString(AUTO_DIRECTORY_URI, null)?.let(Uri::parse)
                ?: return false
            val lastSuccess = preferences.getString(LAST_AUTO_SUCCESS, null)
            val today = LocalDate.now().toString()
            if (!force && lastSuccess?.startsWith(today) == true) return false
            return try {
                writeAutomaticBackup(directory)
                preferences.edit()
                    .putString(LAST_AUTO_SUCCESS, Instant.now().toString())
                    .remove(LAST_AUTO_FAILURE)
                    .apply()
                true
            } catch (error: Exception) {
                preferences.edit().putString(LAST_AUTO_FAILURE, error.message ?: "Backup failed.").apply()
                false
            }
        }
    }

    private fun writeAutomaticBackup(directory: Uri) {
        val bytes = createBackupBytes()
        validateBytes(bytes)
        val old = findChild(directory, AUTO_FILE_NAME)
        val temporaryName = "$AUTO_FILE_NAME.tmp-${System.currentTimeMillis()}"
        val parentDocument = treeDocumentUri(directory)
        val temporary = DocumentsContract.createDocument(
            resolver,
            parentDocument,
            "application/zip",
            temporaryName
        ) ?: throw IllegalStateException("The automatic backup directory is unavailable.")
        try {
            writeAndValidate(temporary, bytes)
            val replacement = DocumentsContract.createDocument(
                resolver,
                parentDocument,
                "application/zip",
                AUTO_FILE_NAME
            ) ?: throw IllegalStateException("The backup provider could not create the replacement file.")
            if (replacement == old) {
                throw IllegalStateException("The backup provider cannot create a safe replacement file.")
            }
            try {
                writeAndValidate(replacement, bytes)
                if (old != null && old != replacement) {
                    DocumentsContract.deleteDocument(resolver, old)
                }
            } catch (error: Exception) {
                runCatching { DocumentsContract.deleteDocument(resolver, replacement) }
                throw error
            }
        } finally {
            runCatching { DocumentsContract.deleteDocument(resolver, temporary) }
        }
    }

    private fun writeAndValidate(uri: Uri, bytes: ByteArray) {
        resolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
            ?: throw IllegalStateException("The backup file could not be written.")
        resolver.openInputStream(uri)?.use { readAndValidateBackup(it, FOOD_DATABASE_VERSION) }
            ?: throw IllegalStateException("The written backup could not be verified.")
    }

    private fun findChild(directory: Uri, name: String): Uri? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            directory,
            DocumentsContract.getTreeDocumentId(directory)
        )
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) == name) {
                        return DocumentsContract.buildDocumentUriUsingTree(directory, cursor.getString(0))
                    }
                }
            }
        return null
    }

    private fun treeDocumentUri(treeUri: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri)
        )

    fun restore(uri: Uri) {
        val contents = validateBackup(uri)
        val incoming = File.createTempFile("calorielog-restore-", ".db", context.cacheDir)
        val rollback = File.createTempFile("calorielog-rollback-", ".db", context.filesDir)
        val safety = File(context.filesDir, "CalorieLog-safety-${timestamp()}.zip")
        try {
            incoming.writeBytes(contents.database)
            validateDatabase(incoming)
            repository.createConsistentDatabaseSnapshot(rollback)
            createBackupZip(
                safety,
                rollback.readBytes(),
                settingsSnapshot(),
                appVersion(),
                Instant.now().toString(),
                FOOD_DATABASE_VERSION
            )
            readAndValidateBackup(safety.inputStream(), FOOD_DATABASE_VERSION)
            repository.closeDatabase()
            val target = context.getDatabasePath("calorie_log.db")
            val oldJournal = File(target.path + "-journal")
            val oldWal = File(target.path + "-wal")
            val oldShm = File(target.path + "-shm")
            if (!target.renameTo(File(target.path + ".before-restore"))) {
                throw IllegalStateException("The current database could not be moved safely.")
            }
            val displaced = File(target.path + ".before-restore")
            if (!incoming.renameTo(target)) {
                displaced.renameTo(target)
                throw IllegalStateException("The backup database could not be installed safely.")
            }
            oldJournal.delete(); oldWal.delete(); oldShm.delete()
            validateDatabase(target)
            restoreSettings(backupSettings(contents.settings))
            displaced.delete()
        } catch (error: Exception) {
            val target = context.getDatabasePath("calorie_log.db")
            val displaced = File(target.path + ".before-restore")
            if (displaced.exists()) {
                target.delete()
                displaced.renameTo(target)
            }
            throw error
        } finally {
            incoming.delete()
            rollback.delete()
        }
    }

    private fun createBackupBytes(): ByteArray {
        val snapshot = File.createTempFile("calorielog-snapshot-", ".db", context.cacheDir)
        return try {
            repository.createConsistentDatabaseSnapshot(snapshot)
            requireSnapshotFile(snapshot)
            validateDatabase(snapshot)
            val bytes = backupZipBytes(
                snapshot.readBytes(),
                settingsSnapshot(),
                appVersion(),
                Instant.now().toString(),
                FOOD_DATABASE_VERSION
            )
            readAndValidateBackup(bytes.inputStream(), FOOD_DATABASE_VERSION)
            bytes
        } finally {
            snapshot.delete()
        }
    }

    private fun validateBytes(bytes: ByteArray) {
        readAndValidateBackup(bytes.inputStream(), FOOD_DATABASE_VERSION)
    }

    private fun validateDatabase(file: File) {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        db.rawQuery("PRAGMA integrity_check", emptyArray()).use { cursor ->
            if (!cursor.moveToFirst() || cursor.getString(0) != "ok") {
                db.close()
                throw IllegalArgumentException("The backup database failed integrity verification.")
            }
        }
        db.close()
    }

    private fun settingsSnapshot(): Map<String, String> =
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE).all.mapValues { (_, value) -> value.toString() }

    private fun restoreSettings(values: Map<String, String>) {
        val editor = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE).edit()
        values[THEME_PRESET_PREFS_KEY]?.let { editor.putString(THEME_PRESET_PREFS_KEY, it) }
        values[SHOW_BACK_BUTTONS_PREFS_KEY]?.let { editor.putBoolean(SHOW_BACK_BUTTONS_PREFS_KEY, it.toBoolean()) }
        editor.apply()
    }

    private fun appVersion(): String = context.packageManager
        .getPackageInfo(context.packageName, 0).versionName ?: "unknown"

    private fun timestamp(): String = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        .withZone(ZoneId.systemDefault()).format(Instant.now())

    companion object {
        fun scheduleAutomaticWork(context: Context) {
            val request = PeriodicWorkRequestBuilder<AutomaticBackupWorker>(24, java.util.concurrent.TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                AUTO_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun scheduleImmediateAutomaticWork(context: Context, replace: Boolean = false) {
            val request = OneTimeWorkRequestBuilder<AutomaticBackupWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                AUTO_INITIALIZATION_WORK_NAME,
                if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
