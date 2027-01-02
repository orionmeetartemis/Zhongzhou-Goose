/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDao
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.testing.hostDatabaseContext
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.Executor

/** Copying or pasting an entry again only refreshes its timestamp; trimming must honour that. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ClipboardHistoryLimitTest {
    private lateinit var database: ClipboardDatabase
    private val dao get() = database.clipboardDao()
    private val previousDb = ReflectionHelpers.getStaticField<ClipboardDatabase?>(ClipboardManager::class.java, "clbDb")
    private val previousDao = ReflectionHelpers.getStaticField<ClipboardDao?>(ClipboardManager::class.java, "clbDao")
    private val previousCount = ClipboardManager.itemCount

    // Each test creates new AppPrefs, while the ClipboardManager object keeps the ones it was loaded with.
    private val limits = listOf("localLimitPref", "remoteLimitPref", "mediaLimitPref").map {
        ReflectionHelpers.getStaticField<ManagedPreference.PInt>(ClipboardManager::class.java, it)
    }
    private lateinit var previousLimits: List<Int>

    @Before fun setup() {
        val executor = Executor { it.run() }
        database = Room.inMemoryDatabaseBuilder(hostDatabaseContext(appContext), ClipboardDatabase::class.java)
            .setQueryExecutor(executor).setTransactionExecutor(executor)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
        ReflectionHelpers.setStaticField(ClipboardManager::class.java, "clbDb", database)
        ReflectionHelpers.setStaticField(ClipboardManager::class.java, "clbDao", dao)
        previousLimits = limits.map { it.getValue() }
        limits.forEach { it.setValue(3) }
        finishTrimming()
    }

    @After fun close() {
        limits.zip(previousLimits).forEach { (limit, value) -> limit.setValue(value) }
        finishTrimming()
        ReflectionHelpers.setStaticField(ClipboardManager::class.java, "clbDb", previousDb)
        ReflectionHelpers.setStaticField(ClipboardManager::class.java, "clbDao", previousDao)
        ReflectionHelpers.setStaticField(ClipboardManager::class.java, "itemCount", previousCount)
        database.close()
    }

    /** Another test may have registered the limit listener, which trims in the background. */
    private fun finishTrimming() = runBlocking {
        withTimeout(10_000) {
            ClipboardManager.coroutineContext[Job]!!.children.toList().forEach { it.join() }
        }
    }

    private suspend fun texts(category: ClipboardCategory): List<String> {
        val result = ClipboardManager.entries(category).load(PagingSource.LoadParams.Refresh(null, 48, false))
        return (result as PagingSource.LoadResult.Page<Int, ClipboardEntry>).data.map { it.text }
    }

    private suspend fun copy(text: String, time: Long) =
        requireNotNull(ClipboardManager.importLocalEntry(text, timestamp = time, notifyListeners = false))

    private suspend fun receive(text: String, time: Long) =
        requireNotNull(ClipboardManager.importRemoteEntry(text, timestamp = time))

    @Test fun copyingAnOldEntryAgainKeepsIt() = runBlocking {
        listOf("A", "B", "C").forEachIndexed { index, text -> copy(text, index + 1L) }
        copy("A", 4)
        copy("D", 5)
        assertEquals(listOf("D", "A", "C"), texts(ClipboardCategory.Local))
    }

    @Test fun pastingAnOldEntryKeepsIt() = runBlocking {
        val first = copy("A", 1)
        copy("B", 2)
        copy("C", 3)
        ClipboardManager.markUsed(first.id, 4)
        copy("D", 5)
        assertEquals(listOf("D", "A", "C"), texts(ClipboardCategory.Local))
    }

    @Test fun recentlyUsedMediaIsKept() = runBlocking {
        for (id in 1..3) {
            dao.insert(ClipboardEntry(id = id, text = "content://media/$id.png", type = "image/png", uriEntry = true, timestamp = id.toLong()))
        }
        ClipboardManager.markUsed(1, 4)
        dao.insert(ClipboardEntry(id = 4, text = "content://media/4.png", type = "image/png", uriEntry = true, timestamp = 5))
        copy("text", 6) // Any new entry trims every kind.
        assertEquals(listOf(4, 1, 3).map { "content://media/$it.png" }, texts(ClipboardCategory.Media))
    }

    @Test fun equalTimesFallBackToInsertionOrder() = runBlocking {
        listOf("A", "B", "C", "D").forEach { copy(it, 1) }
        assertEquals(listOf("D", "C", "B"), texts(ClipboardCategory.Local))
    }

    @Test fun remoteEntryWithAnEarlierClockIsNotDroppedOnArrival() = runBlocking {
        listOf("A", "B", "C").forEachIndexed { index, text -> receive(text, index + 10L) }
        receive("late", 1)
        assertEquals(listOf("C", "B", "late"), texts(ClipboardCategory.Remote))
    }

    @Test fun keywordsAndTextHaveIndependentLimitsAndOverflowIsSoftDeleted() = runBlocking {
        for (index in 1..4) {
            dao.insert(ClipboardEntry(text = "part$index", timestamp = index.toLong(), source = ClipboardKeywords.SOURCE))
        }
        ClipboardManager.markUsed(1, 5)
        listOf("A", "B", "C").forEachIndexed { index, text -> copy(text, index + 1L) }
        assertEquals(listOf("C", "B", "A"), texts(ClipboardCategory.Local))
        assertEquals(listOf("part1", "part4", "part3"), texts(ClipboardCategory.Keywords))
        ClipboardManager.undoDelete(2)
        assertEquals("part2", texts(ClipboardCategory.Keywords).last())
    }

    @Test fun pinnedEntriesDoNotCountAndZeroKeepsNothing() = runBlocking {
        val pinned = copy("pinned", 1)
        ClipboardManager.pin(pinned.id)
        listOf("A", "B", "C", "D").forEachIndexed { index, text -> copy(text, index + 2L) }
        assertEquals(listOf("pinned", "D", "C", "B"), texts(ClipboardCategory.All))
        limits.first().setValue(0)
        finishTrimming()
        copy("E", 9)
        assertEquals(listOf("pinned"), texts(ClipboardCategory.All))
    }
}
