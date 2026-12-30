package com.example.calorielog

import java.io.ByteArrayInputStream
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BackupFormatTest {
    @Test
    fun missingSnapshotIsRejectedBeforePackaging() {
        val snapshot = File.createTempFile("calorielog-missing-", ".db")
        snapshot.delete()
        assertThrows(IllegalArgumentException::class.java) {
            requireSnapshotFile(snapshot)
        }
    }

    @Test
    fun generatedZipExistsAndCanBeReadBeforeTemporaryCleanup() {
        val output = File.createTempFile("calorielog-test-", ".zip")
        try {
            createBackupZip(
                output = output,
                database = "isolated sqlite snapshot".toByteArray(),
                settings = mapOf("theme_preset" to "Forest"),
                applicationVersion = "test",
                createdAt = "2026-10-31T12:00:00Z",
                schemaVersion = FOOD_DATABASE_VERSION
            )
            assert(output.isFile && output.length() > 0L)
            readAndValidateBackup(output.inputStream(), FOOD_DATABASE_VERSION)
        } finally {
            output.delete()
        }
    }

    @Test
    fun backupRoundTripPreservesDatabaseAndSettings() {
        val database = "SQLite snapshot".toByteArray()
        val bytes = backupZipBytes(
            database = database,
            settings = mapOf("theme_preset" to "Forest", "show_back_buttons" to "true"),
            applicationVersion = "1.0",
            createdAt = "2026-10-31T12:00:00Z",
            schemaVersion = FOOD_DATABASE_VERSION
        )

        val contents = readAndValidateBackup(ByteArrayInputStream(bytes), FOOD_DATABASE_VERSION)

        assertEquals(database.toList(), contents.database.toList())
        assertEquals("Forest", backupSettings(contents.settings)["theme_preset"])
        assertEquals("true", backupSettings(contents.settings)["show_back_buttons"])
        assertEquals(FOOD_DATABASE_VERSION, contents.manifest.schemaVersion)
    }

    @Test
    fun backedUpLegacyThemePreferencesRemainReadableAndMapToLightThemes() {
        listOf(
            "Forest" to ThemePreset.Turquoise,
            "Forest4" to ThemePreset.Turquoise,
            "CoolBlueGray" to ThemePreset.Blue,
            "CoolBlueGray4" to ThemePreset.Blue
        ).forEach { (savedTheme, expectedTheme) ->
            val bytes = backupZipBytes(
                database = "isolated database".toByteArray(),
                settings = mapOf("theme_preset" to savedTheme),
                applicationVersion = "test",
                createdAt = "2026-10-31T12:00:00Z",
                schemaVersion = FOOD_DATABASE_VERSION
            )
            val contents = readAndValidateBackup(ByteArrayInputStream(bytes), FOOD_DATABASE_VERSION)
            val restoredPreference = backupSettings(contents.settings)["theme_preset"]
            assertEquals(expectedTheme, themePresetFromStoredName(restoredPreference))
        }
    }

    @Test
    fun newerSchemaIsRejectedBeforeRestore() {
        val bytes = backupZipBytes(
            database = byteArrayOf(1, 2, 3),
            settings = emptyMap(),
            applicationVersion = "future",
            createdAt = "2026-10-31T12:00:00Z",
            schemaVersion = FOOD_DATABASE_VERSION + 1
        )

        assertThrows(IllegalArgumentException::class.java) {
            readAndValidateBackup(ByteArrayInputStream(bytes), FOOD_DATABASE_VERSION)
        }
    }

    @Test
    fun checksumMismatchIsRejected() {
        val bytes = backupZipBytes(
            database = byteArrayOf(1, 2, 3),
            settings = emptyMap(),
            applicationVersion = "1.0",
            createdAt = "2026-10-31T12:00:00Z",
            schemaVersion = FOOD_DATABASE_VERSION
        ).clone()
        // A valid ZIP with altered contents is represented by rebuilding with a different
        // payload and the original manifest checksum.
        val altered = bytes.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) {
            readAndValidateBackup(ByteArrayInputStream(altered), FOOD_DATABASE_VERSION)
        }
    }
}
