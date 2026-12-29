package com.example.calorielog

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

const val CALORIELOG_BACKUP_FORMAT_VERSION = 1
const val CALORIELOG_BACKUP_DATABASE_ENTRY = "calorie_log.db"
const val CALORIELOG_BACKUP_SETTINGS_ENTRY = "settings.properties"
const val CALORIELOG_BACKUP_MANIFEST_ENTRY = "manifest.properties"

data class BackupManifest(
    val formatVersion: Int,
    val schemaVersion: Int,
    val applicationVersion: String,
    val createdAt: String,
    val databaseSha256: String,
    val settingsSha256: String
)

data class BackupContents(
    val manifest: BackupManifest,
    val database: ByteArray,
    val settings: ByteArray
)

fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes)
    .joinToString("") { "%02x".format(it) }

private fun propertiesBytes(values: Map<String, String>): ByteArray =
    buildString {
        values.toSortedMap().forEach { (key, value) ->
            append(key.replace("\\", "\\\\").replace("\n", "\\n"))
            append('=')
            append(value.replace("\\", "\\\\").replace("\n", "\\n"))
            append('\n')
        }
    }.toByteArray(Charsets.UTF_8)

private fun parseProperties(bytes: ByteArray): Map<String, String> =
    bytes.toString(Charsets.UTF_8).lineSequence()
        .filter { it.isNotBlank() && !it.trimStart().startsWith("#") }
        .mapNotNull { line ->
            val separator = line.indexOf('=')
            if (separator <= 0) null else line.substring(0, separator) to line.substring(separator + 1)
        }
        .toMap()

fun backupSettings(bytes: ByteArray): Map<String, String> = parseProperties(bytes)

fun createBackupZip(
    output: File,
    database: ByteArray,
    settings: Map<String, String>,
    applicationVersion: String,
    createdAt: String,
    schemaVersion: Int
) {
    val settingsBytes = propertiesBytes(settings)
    val manifest = propertiesBytes(
        mapOf(
            "formatVersion" to CALORIELOG_BACKUP_FORMAT_VERSION.toString(),
            "schemaVersion" to schemaVersion.toString(),
            "applicationVersion" to applicationVersion,
            "createdAt" to createdAt,
            "databaseSha256" to sha256Hex(database),
            "settingsSha256" to sha256Hex(settingsBytes)
        )
    )
    output.parentFile?.mkdirs()
    ZipOutputStream(output.outputStream().buffered()).use { zip ->
        fun put(name: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
        put(CALORIELOG_BACKUP_MANIFEST_ENTRY, manifest)
        put(CALORIELOG_BACKUP_DATABASE_ENTRY, database)
        put(CALORIELOG_BACKUP_SETTINGS_ENTRY, settingsBytes)
    }
}

fun readAndValidateBackup(input: InputStream, expectedSchemaVersion: Int): BackupContents {
    val bytes = input.readBytes()
    val temporary = File.createTempFile("calorielog-backup-", ".zip")
    return try {
        temporary.writeBytes(bytes)
        ZipFile(temporary).use { zip ->
            fun required(name: String): ByteArray = zip.getEntry(name)?.let { entry ->
                zip.getInputStream(entry).use { it.readBytes() }
            } ?: throw IllegalArgumentException("Backup is missing $name.")

            val manifestValues = parseProperties(required(CALORIELOG_BACKUP_MANIFEST_ENTRY))
            val manifest = BackupManifest(
                formatVersion = manifestValues["formatVersion"]?.toIntOrNull()
                    ?: throw IllegalArgumentException("Backup manifest is invalid."),
                schemaVersion = manifestValues["schemaVersion"]?.toIntOrNull()
                    ?: throw IllegalArgumentException("Backup schema version is invalid."),
                applicationVersion = manifestValues["applicationVersion"].orEmpty(),
                createdAt = manifestValues["createdAt"].orEmpty(),
                databaseSha256 = manifestValues["databaseSha256"].orEmpty(),
                settingsSha256 = manifestValues["settingsSha256"].orEmpty()
            )
            require(manifest.formatVersion == CALORIELOG_BACKUP_FORMAT_VERSION) {
                "Unsupported backup format version ${manifest.formatVersion}."
            }
            require(manifest.schemaVersion <= expectedSchemaVersion) {
                "Backup schema version ${manifest.schemaVersion} is newer than this app supports."
            }
            val database = required(CALORIELOG_BACKUP_DATABASE_ENTRY)
            val settings = required(CALORIELOG_BACKUP_SETTINGS_ENTRY)
            require(sha256Hex(database) == manifest.databaseSha256) { "Backup database checksum failed." }
            require(sha256Hex(settings) == manifest.settingsSha256) { "Backup settings checksum failed." }
            BackupContents(manifest, database, settings)
        }
    } finally {
        temporary.delete()
    }
}

fun backupZipBytes(
    database: ByteArray,
    settings: Map<String, String>,
    applicationVersion: String,
    createdAt: String,
    schemaVersion: Int
): ByteArray = ByteArrayOutputStream().also { output ->
    val temporary = File.createTempFile("calorielog-backup-create-", ".zip")
    try {
        createBackupZip(temporary, database, settings, applicationVersion, createdAt, schemaVersion)
        output.write(temporary.readBytes())
    } finally {
        temporary.delete()
    }
}.toByteArray()
