package com.example.calorielog

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupSnapshotInstrumentedTest {
    @Test
    fun isolatedVacuumIntoCreatesReadableSnapshot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File.createTempFile("calorielog-source-", ".db", context.cacheDir)
        val snapshot = File.createTempFile("calorielog-snapshot-", ".db", context.cacheDir)
        try {
            val sourceDb = SQLiteDatabase.openOrCreateDatabase(source, null)
            sourceDb.execSQL("CREATE TABLE sample (value TEXT NOT NULL)")
            sourceDb.execSQL("INSERT INTO sample(value) VALUES ('isolated')")
            sourceDb.close()

            snapshot.delete()
            val reopened = SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE)
            reopened.execSQL("VACUUM INTO '${snapshot.path.replace("'", "''")}'")
            reopened.close()

            assertTrue(snapshot.isFile && snapshot.length() > 0L)
            val copied = SQLiteDatabase.openDatabase(snapshot.path, null, SQLiteDatabase.OPEN_READONLY)
            copied.rawQuery("PRAGMA integrity_check", emptyArray()).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("ok", cursor.getString(0))
            }
            copied.close()
        } finally {
            source.delete()
            snapshot.delete()
        }
    }
}
