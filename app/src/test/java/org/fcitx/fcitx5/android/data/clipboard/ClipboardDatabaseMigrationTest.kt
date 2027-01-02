package org.fcitx.fcitx5.android.data.clipboard

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.testing.hostDatabaseContext
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ClipboardDatabaseMigrationTest {
    @Test fun migratesLegacyUriHints() = runBlocking {
        val appContext = RuntimeEnvironment.getApplication()
        val context = hostDatabaseContext(appContext)
        val databaseFile = File(context.cacheDir, "cm-${UUID.randomUUID().toString().take(8)}.db")
        try {
            SQLiteDatabase.openOrCreateDatabase(databaseFile, null).use { legacy ->
                legacy.execSQL(
                    "CREATE TABLE clipboard (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "text TEXT NOT NULL, " +
                        "originalText TEXT NOT NULL DEFAULT '', " +
                        "originalRootUri TEXT NOT NULL DEFAULT '', " +
                        "pinned INTEGER NOT NULL, " +
                        "timestamp INTEGER NOT NULL DEFAULT -1, " +
                        "type TEXT NOT NULL DEFAULT 'text/plain', " +
                        "source TEXT NOT NULL DEFAULT 'local', " +
                        "deleted INTEGER NOT NULL DEFAULT 0, " +
                        "sensitive INTEGER NOT NULL DEFAULT 0)"
                )
                legacy.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
                legacy.execSQL(
                    "INSERT OR REPLACE INTO room_master_table (id, identity_hash) " +
                        "VALUES (42, '95e4cf312ea59eda16aecc93ed6426ca')"
                )
                insert(legacy, 1, "content://media/external/images/media/42", "text/plain")
                insert(legacy, 2, "file:///tmp/report.pdf", "application/pdf")
                insert(legacy, 3, "content://media/external/images/media/43", "text/uri-list")
                insert(legacy, 4, "content://example.test/page", "text/html")
                insert(legacy, 5, "android.resource://test", "application/octet-stream")
                insert(legacy, 6, "file:///tmp/photo.png", "image/png", source = "remote")
                insert(legacy, 7, "content://example.test/keyword", "text/plain", source = ClipboardKeywords.SOURCE)
                legacy.version = 7
            }

            val database = Room.databaseBuilder(context, ClipboardDatabase::class.java, databaseFile.path)
                .addMigrations(ClipboardDatabase.MIGRATION_7_8)
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .allowMainThreadQueries()
                .build()
            try {
                val dao = database.clipboardDao()
                assertFalse(dao.get(1)!!.isUriEntry())
                assertTrue(dao.get(2)!!.isUriEntry())
                assertTrue(dao.get(3)!!.isUriEntry())
                assertFalse(dao.get(4)!!.isUriEntry())
                assertFalse(dao.get(5)!!.isUriEntry())
                assertTrue(dao.get(6)!!.isUriEntry())
                assertFalse(dao.get(7)!!.isUriEntry())
            } finally {
                database.close()
            }
        } finally {
            listOf(databaseFile, File("${databaseFile.path}-wal"), File("${databaseFile.path}-shm")).forEach {
                it.delete()
            }
        }
    }

    private fun insert(
        database: SQLiteDatabase,
        id: Int,
        text: String,
        type: String,
        source: String = "local"
    ) {
        database.execSQL(
            "INSERT INTO clipboard " +
                "(id, text, pinned, timestamp, type, source, deleted, sensitive) " +
                "VALUES (?, ?, 0, ?, ?, ?, 0, 0)",
            arrayOf<Any>(id, text, id.toLong(), type, source)
        )
    }
}
