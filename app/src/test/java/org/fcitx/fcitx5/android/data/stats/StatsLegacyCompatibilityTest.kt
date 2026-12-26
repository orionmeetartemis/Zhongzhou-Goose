/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.stats

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StatsLegacyCompatibilityTest {
    @Test fun versionOneArchiveDecodesWithoutInventingCorrectionAttribution() {
        val archive = StatsArchive.decode(legacyArchive())
        val bucket = archive.buckets.single()
        assertEquals(1, archive.version)
        assertEquals(0L, bucket.totals.classifiedKeys)
        assertEquals(0L, bucket.totals.composingKeys)
        assertEquals(0L, bucket.totals.composingDeletions)
        assertEquals(0L, bucket.totals.postCommitDeletions)
        assertEquals(4L, bucket.totals.keys)
        assertEquals(2L, bucket.totals.deletions)
        assertEquals(mapOf(3 to 1L), bucket.codeLengths)
        assertEquals(mapOf(2 to 1L), bucket.wordLengths)
        assertEquals(mapOf("a" to 2L), bucket.heat)
        assertEquals(mapOf("中文" to 1L), bucket.words)
    }

    @Test fun versionOneArchiveRejectsCorrectionAttribution() {
        val quote = 34.toChar()
        val invalid = legacyArchive().replace("${quote}keys${quote}:4", "${quote}keys${quote}:4,${quote}classifiedKeys${quote}:1")
        assertTrue(invalid != legacyArchive())
        assertThrows(IllegalArgumentException::class.java) { StatsArchive.decode(invalid) }
    }

    @Test fun versionTwoArchiveRoundTripsCorrectionAttribution() {
        val bucket = StatsBucket("2026-12-24", "wanxiang", totals = StatsTotals(
            keys = 8, deletions = 3, classifiedKeys = 7, composingKeys = 5,
            composingDeletions = 2, postCommitDeletions = 1))
        val archive = StatsArchive(schemas = listOf(StatsSchema("wanxiang", "万象")), buckets = listOf(bucket))
        val decoded = StatsArchive.decode(StatsArchive.json.encodeToString(archive))
        assertEquals(2, decoded.version)
        assertEquals(bucket.totals, decoded.buckets.single().totals)
    }

    @Test fun openingVersionOneDatabasePreservesBucketJsonAndDefaultsNewFields() {
        val context = RuntimeEnvironment.getApplication()
        val name = "legacy-stats.db"
        val directory = File(context.noBackupFilesDir, "input-stats")
        assertTrue(directory.isDirectory || directory.mkdirs())
        val file = File(directory, name)
        assertFalse("Test database must not pre-exist", file.exists())
        val oldBucketJson = legacyBucket()
        var database: StatsDatabase? = null
        try {
            SQLiteDatabase.openOrCreateDatabase(file, null).use { legacy ->
                legacy.execSQL("CREATE TABLE settings (id INTEGER PRIMARY KEY CHECK(id=1), enabled INTEGER NOT NULL, words INTEGER NOT NULL)")
                legacy.execSQL("INSERT INTO settings VALUES (1,1,0)")
                legacy.execSQL("CREATE TABLE schemas (id TEXT PRIMARY KEY, name TEXT NOT NULL, career INTEGER NOT NULL)")
                legacy.execSQL("INSERT INTO schemas VALUES ('wanxiang','万象',9)")
                legacy.execSQL("CREATE TABLE buckets (day TEXT NOT NULL, schema_id TEXT NOT NULL, data TEXT NOT NULL, PRIMARY KEY(day,schema_id))")
                legacy.execSQL("INSERT INTO buckets VALUES ('2026-12-24','wanxiang',?)", arrayOf(oldBucketJson))
                legacy.execSQL("CREATE TABLE layouts (schema_id TEXT PRIMARY KEY, data TEXT NOT NULL)")
                legacy.version = 1
            }
            database = StatsDatabase(context, name)
            val bucket = database!!.bucket("2026-12-24", "wanxiang")!!
            assertEquals(4L, bucket.totals.keys)
            assertEquals(2L, bucket.totals.deletions)
            assertEquals(0L, bucket.totals.classifiedKeys)
            assertEquals(0L, bucket.totals.composingKeys)
            assertEquals(0L, bucket.totals.composingDeletions)
            assertEquals(0L, bucket.totals.postCommitDeletions)
            assertEquals(listOf(StatsSchema("wanxiang", "万象", 9)), database!!.schemas())
            database!!.close()
            database = null
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { upgraded ->
                assertEquals(2, upgraded.version)
                upgraded.rawQuery("SELECT data FROM buckets WHERE day=? AND schema_id=?", arrayOf("2026-12-24", "wanxiang")).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(oldBucketJson, cursor.getString(0))
                }
            }
        } finally {
            database?.close()
            listOf(file, File("${file.path}-journal"), File("${file.path}-wal"), File("${file.path}-shm")).forEach { it.delete() }
        }
    }

    private fun legacyArchive() = """{"format":"zhongzhou-input-statistics","version":1,"schemas":[{"id":"wanxiang","name":"万象","careerCharacters":9}],"buckets":[${legacyBucket()}],"layouts":{}}"""

    private fun legacyBucket() = """{"day":"2026-12-24","schemaId":"wanxiang","totals":{"characters":2,"commits":1,"keys":4,"deletions":2,"totalCodeLength":5,"activeMillis":0,"speedCharacters":0,"peakCpm":0.0,"peakKps":0.0,"peakCodeLength":0.0},"codeLengths":{"3":1},"wordLengths":{"2":1},"heat":{"a":2},"words":{"中文":1},"speedTail":[]}"""

    private fun assertThrows(type: Class<out Throwable>, block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected ${type.simpleName}")
        } catch (error: Throwable) {
            if (!type.isInstance(error)) throw error
        }
    }
}
