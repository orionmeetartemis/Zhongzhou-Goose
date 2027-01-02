/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ClipboardSearchPagingTest {
    private lateinit var database: ClipboardDatabase
    private val dao get() = database.clipboardDao()

    @Before fun setup() {
        val executor = Executor { it.run() }
        database = Room.inMemoryDatabaseBuilder(hostDatabaseContext(appContext), ClipboardDatabase::class.java)
            .setQueryExecutor(executor).setTransactionExecutor(executor)
            .setJournalMode(RoomDatabase.JournalMode.TRUNCATE).allowMainThreadQueries().build()
        ReflectionHelpers.setStaticField(ClipboardManager::class.java, "clbDb", database)
        ReflectionHelpers.setStaticField(ClipboardManager::class.java, "clbDao", dao)
    }
    @After fun close() { database.close() }

    private suspend fun page(category: ClipboardCategory, query: String = "", hideFavoritesInAll: Boolean = false): List<ClipboardEntry> {
        val result = ClipboardManager.entries(category, query, hideFavoritesInAll).load(PagingSource.LoadParams.Refresh(null, 48, false))
        return (result as PagingSource.LoadResult.Page<Int, ClipboardEntry>).data
    }

    @Test fun emptyQueriesAndSearchUseTheSameCategoryBoundariesAndOrdering() = runBlocking {
        val entries = listOf(
            ClipboardEntry(id = 1, text = "needle local", timestamp = 1),
            ClipboardEntry(id = 2, text = "needle pinned", pinned = true, timestamp = 2),
            ClipboardEntry(id = 3, text = "needle remote", source = ClipboardEntry.SOURCE_REMOTE, timestamp = 3),
            ClipboardEntry(id = 4, text = "file:///needle-pinned.pdf", source = ClipboardEntry.SOURCE_REMOTE, pinned = true, timestamp = 4, uriEntry = true),
            ClipboardEntry(id = 5, text = "content://media/needle.png", type = "image/png", timestamp = 5, uriEntry = true),
            ClipboardEntry(id = 6, text = "file:///needle.pdf", source = ClipboardEntry.SOURCE_REMOTE, timestamp = 6, uriEntry = true),
            ClipboardEntry(id = 7, text = "needle deleted", deleted = true, timestamp = 7),
            ClipboardEntry(id = 8, text = "other local", timestamp = 8),
        )
        entries.forEach { dao.insert(it) }
        val expected = mapOf(
            ClipboardCategory.All to listOf(4, 2, 8, 6, 5, 3, 1),
            ClipboardCategory.Favorites to listOf(4, 2),
            ClipboardCategory.Local to listOf(8, 1),
            ClipboardCategory.Media to listOf(4, 6, 5),
            ClipboardCategory.Remote to listOf(4, 6, 3),
        )
        for ((category, ids) in expected) {
            assertEquals(category.name, ids, page(category).map { it.id })
            assertEquals(category.name, ids.filter { it != 8 }, page(category, "NEEDLE").map { it.id })
            val filtered = if (category == ClipboardCategory.All) listOf(8, 6, 5, 3, 1) else ids
            assertEquals(category.name, filtered, page(category, hideFavoritesInAll = true).map { it.id })
            assertEquals(category.name, filtered.filter { it != 8 }, page(category, "NEEDLE", true).map { it.id })
        }
    }

    @Test fun clearingAllNeverDeletesOrSuppressesHiddenFavoritesEvenWhenNothingElseRemains() = runBlocking {
        val category = ClipboardCategory.All
        dao.insert(ClipboardEntry(id = 1, text = "local favorite", pinned = true))
        dao.insert(ClipboardEntry(id = 2, text = "remote favorite", source = ClipboardEntry.SOURCE_REMOTE, pinned = true))
        dao.insert(ClipboardEntry(id = 3, text = "visible", source = ClipboardEntry.SOURCE_REMOTE))
        val skipPinned = ClipboardManager.shouldSkipPinnedOnDelete(category, hideFavoritesInAll = true)
        assertEquals(listOf(ClipboardContentKey("visible")), ClipboardManager.remoteSuppressionContents(category, skipPinned))
        assertArrayEquals(intArrayOf(3), ClipboardManager.deleteAll(category, skipPinned))
        assertTrue(page(category, hideFavoritesInAll = true).isEmpty())
        assertFalse(ClipboardManager.shouldSkipPinnedOnDelete(category, hideFavoritesInAll = false))
        val skipRemaining = ClipboardManager.shouldSkipPinnedOnDelete(category, hideFavoritesInAll = true)
        assertTrue(ClipboardManager.remoteSuppressionContents(category, skipRemaining).isEmpty())
        assertTrue(ClipboardManager.deleteAll(category, skipRemaining).isEmpty())
        assertEquals(setOf(1, 2), page(ClipboardCategory.Favorites).map { it.id }.toSet())
    }

    @Test fun uriLookingPlainTextStaysInTextCategories() = runBlocking {
        dao.insert(ClipboardEntry(
            id = 1,
            text = "content://media/external/images/media/42",
            type = "text/plain",
            timestamp = 1
        ))
        dao.insert(ClipboardEntry(
            id = 2,
            text = "file://test",
            source = ClipboardEntry.SOURCE_REMOTE,
            type = "text/plain",
            timestamp = 2
        ))
        dao.insert(ClipboardEntry(
            id = 3,
            text = "content://media/external/images/media/42",
            type = "image/png",
            timestamp = 3,
            uriEntry = true
        ))

        assertEquals(listOf(1), page(ClipboardCategory.Local).map { it.id })
        assertEquals(listOf(2), page(ClipboardCategory.Remote).map { it.id })
        assertEquals(listOf(3), page(ClipboardCategory.Media).map { it.id })
        assertEquals(listOf(3), page(ClipboardCategory.Media, "content").map { it.id })
        assertEquals(listOf(1), page(ClipboardCategory.Local, "content").map { it.id })
    }

    @Test fun identicalTextAndMediaKeepSeparateHistoryAndDeletionTargets() = runBlocking {
        val uri = "content://${appContext.packageName}.fileprovider/clipboard_shared/receipt.pdf"
        val media = ClipboardManager.importRemoteEntry(uri, type = "application/pdf", uriEntry = true)!!
        ClipboardManager.pin(media.id)
        val text = ClipboardManager.importRemoteEntry(uri)!!
        assertNotEquals(media.id, text.id)
        assertFalse(text.pinned)
        assertEquals(media.id, ClipboardManager.importRemoteEntry(uri, type = "application/pdf", uriEntry = true)!!.id)
        assertEquals(text.id, ClipboardManager.importRemoteEntry(uri)!!.id)
        assertEquals(listOf(media.id), page(ClipboardCategory.Media, "receipt").map { it.id })
        assertEquals(listOf(media.id), page(ClipboardCategory.Favorites).map { it.id })
        assertEquals(uri, ClipboardManager.mediaDeletionTarget(media.id)?.rawUri)
        assertNull(ClipboardManager.mediaDeletionTarget(text.id))
        assertEquals(ClipboardContentKey(uri), ClipboardManager.remoteSuppressionContent(text.id))
        assertEquals(ClipboardContentKey(uri, true), ClipboardManager.remoteSuppressionContent(media.id))
        assertEquals(
            setOf(ClipboardContentKey(uri), ClipboardContentKey(uri, true)),
            ClipboardManager.remoteSuppressionContents(ClipboardCategory.Remote, skipPinned = false).toSet()
        )
        assertArrayEquals(intArrayOf(media.id), ClipboardManager.deleteAll(ClipboardCategory.Media, skipPinned = false))
        assertEquals(listOf(text.id), page(ClipboardCategory.Remote).map { it.id })
        ClipboardManager.undoDelete(media.id)
        assertTrue(ClipboardManager.get(media.id)!!.isUriEntry())
        assertFalse(ClipboardManager.get(text.id)!!.isUriEntry())
    }

    @Test fun editingMediaAsTextClearsItsUriMetadataAndSuggestion() = runBlocking {
        val media = ClipboardEntry(
            id = 1,
            text = "content://snapshot/photo.png",
            originalText = "content://source/photo.png",
            originalRootUri = "content://source/",
            source = ClipboardEntry.SOURCE_REMOTE,
            type = "image/png",
            uriEntry = true
        )
        dao.insert(media)
        val previous = ClipboardManager.lastEntry
        ClipboardManager.lastEntry = media
        try {
            ClipboardManager.saveEditedText(media.id, media.text, copy = false).await()
            assertEquals(media, ClipboardManager.get(media.id))
            val edited = "content://media/external/images/media/42"
            ClipboardManager.saveEditedText(media.id, edited, copy = false).await()
            val saved = ClipboardManager.get(media.id)!!
            assertEquals(edited, saved.text)
            assertEquals("text/plain", saved.type)
            assertFalse(saved.isUriEntry())
            assertEquals("", saved.originalText)
            assertEquals("", saved.originalRootUri)
            assertEquals(saved, ClipboardManager.lastEntry)
            assertNull(ClipboardManager.mediaDeletionTarget(media.id))
            assertEquals(ClipboardContentKey(edited), ClipboardManager.remoteSuppressionContent(media.id))
            assertTrue(page(ClipboardCategory.Media).isEmpty())
        } finally {
            ClipboardManager.lastEntry = previous
        }
    }

    @Test fun literalWildcardsBackslashesAndOriginalTextRemainSearchable() = runBlocking {
        dao.insert(ClipboardEntry(id = 1, text = "50%_\\账单"))
        dao.insert(ClipboardEntry(id = 2, text = "50xY账单"))
        dao.insert(ClipboardEntry(id = 3, text = "cleaned", originalText = "HTTPS://example.test/Needle"))
        for (query in listOf("%", "_", "\\", "%_\\")) {
            assertEquals(query, listOf(1), page(ClipboardCategory.All, query).map { it.id })
        }
        assertEquals(listOf(3), page(ClipboardCategory.All, "needle").map { it.id })
        assertTrue(page(ClipboardCategory.Remote, "needle").isEmpty())
    }

    @Test fun movingPinsUsesTheirIdsAcrossFiltersAndPastingKeepsTheirOrder() = runBlocking {
        dao.insert(ClipboardEntry(id = 1, text = "shown first", timestamp = 100, pinned = true))
        dao.insert(ClipboardEntry(id = 2, text = "hidden", timestamp = 99, pinned = true))
        dao.insert(ClipboardEntry(id = 3, text = "shown last", timestamp = 99, pinned = true))
        dao.insert(ClipboardEntry(id = 4, text = "plain", timestamp = 98))
        val favorites = ClipboardCategory.Favorites
        assertEquals(listOf(1, 3, 2), page(favorites).map { it.id })
        assertTrue(ClipboardManager.movePinnedEntry(1, 3, after = true))
        assertEquals(listOf(3, 1, 2), page(favorites).map { it.id })
        ClipboardManager.markUsed(1, 200)
        assertEquals(listOf(3, 1, 2), page(favorites).map { it.id })
        assertFalse(ClipboardManager.movePinnedEntry(1, 4, after = true))
        assertEquals(98L, dao.get(4)?.timestamp)
        ClipboardManager.markUsed(4, 200)
        assertEquals(200L, dao.get(4)?.timestamp)
        assertEquals(listOf(3, 1), page(favorites, "shown").map { it.id })
    }

    @Test fun everyMatchCanBePagedAndPinDeleteChangesInvalidateTheSource() = runBlocking {
        for (id in 1..260) dao.insert(ClipboardEntry(id = id, text = "match-$id", timestamp = id.toLong()))
        val source = ClipboardManager.entries(ClipboardCategory.All, "match")
        var result = source.load(PagingSource.LoadParams.Refresh(null, 48, false)) as PagingSource.LoadResult.Page<Int, ClipboardEntry>
        val ids = result.data.map { it.id }.toMutableList()
        while (result.nextKey != null) {
            result = source.load(PagingSource.LoadParams.Append(result.nextKey!!, 16, false)) as PagingSource.LoadResult.Page<Int, ClipboardEntry>
            ids += result.data.map { it.id }
        }
        assertEquals((260 downTo 1).toList(), ids)
        dao.updatePinStatus(1, true)
        database.invalidationTracker.refreshVersionsSync()
        assertTrue(source.invalid)
        assertEquals(1, page(ClipboardCategory.All, "match").first().id)
        dao.markAsDeleted(1)
        assertTrue(page(ClipboardCategory.Favorites, "match").isEmpty())
    }
}
