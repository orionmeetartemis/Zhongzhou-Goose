/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard.db

import android.content.ClipDescription
import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import org.fcitx.fcitx5.android.data.clipboard.ClipboardKeywords

// Keep the new arrival even if its peer's clock lags. Otherwise use the same order as
// history. Select the overflow in SQLite so a large limit change cannot exhaust bind slots.
private const val HISTORY_OVERFLOW =
    "ORDER BY (id=:insertedId) DESC, timestamp DESC, id DESC LIMIT -1 OFFSET :keep"

@Dao
interface ClipboardDao {
    @Insert
    suspend fun insert(clipboardEntry: ClipboardEntry): Long

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET pinned=:pinned WHERE id=:id")
    suspend fun updatePinStatus(id: Int, pinned: Boolean)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET text=:text WHERE id=:id AND deleted=0")
    suspend fun updateText(id: Int, text: String): Int

    @Query(
        "UPDATE ${ClipboardEntry.TABLE_NAME} SET text=:text, type='${ClipDescription.MIMETYPE_TEXT_PLAIN}', " +
            "uriEntry=0, originalText='', originalRootUri='' WHERE id=:id AND uriEntry=1 AND deleted=0"
    )
    suspend fun replaceUriWithText(id: Int, text: String): Int

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET timestamp=:timestamp WHERE id=:id AND pinned=0 AND deleted=0")
    suspend fun updateTimeIfUnpinned(id: Int, timestamp: Long)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET timestamp=:timestamp WHERE id=:id AND pinned=1 AND deleted=0")
    suspend fun updatePinnedTime(id: Int, timestamp: Long)

    data class PinnedPosition(val id: Int, val timestamp: Long)

    @Query("SELECT id, timestamp FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0 ORDER BY timestamp DESC, id DESC")
    suspend fun pinnedPositions(): List<PinnedPosition>

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET originalText=:originalText WHERE id=:id AND originalText=''")
    suspend fun updateOriginalTextIfEmpty(id: Int, originalText: String)

    @Query("SELECT COUNT(*) FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0")
    suspend fun itemCount(): Int

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE id=:id AND deleted=0 LIMIT 1")
    suspend fun get(id: Int): ClipboardEntry?

    // Import needs the staged URI even when retention immediately soft-deletes the new row.
    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE rowId=:rowId LIMIT 1")
    suspend fun getInsertedRow(rowId: Long): ClipboardEntry

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0 AND (:hideFavorites=0 OR pinned=0) ORDER BY pinned DESC, timestamp DESC, id DESC")
    fun allEntries(hideFavorites: Boolean): PagingSource<Int, ClipboardEntry>

    /** Same category boundaries as the keyboard page, with literal substring filtering. */
    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0 " +
            "AND ((:category='All' AND (:hideFavoritesInAll=0 OR pinned=0)) OR (:category='Favorites' AND pinned=1) " +
            "OR (:category='Keywords' AND source='${ClipboardKeywords.SOURCE}' AND pinned=0 " +
            "AND uriEntry=0) " +
            "OR (:category='Local' AND source='${ClipboardEntry.SOURCE_LOCAL}' AND pinned=0 " +
            "AND uriEntry=0) " +
            "OR (:category='Media' AND uriEntry=1) " +
            "OR (:category='Remote' AND source='${ClipboardEntry.SOURCE_REMOTE}')) " +
            "AND (text LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR originalText LIKE '%' || :query || '%' ESCAPE '\\') " +
            "ORDER BY pinned DESC, timestamp DESC, id DESC"
    )
    fun searchEntriesPaged(query: String, category: String, hideFavoritesInAll: Boolean): PagingSource<Int, ClipboardEntry>

    @Query("SELECT * FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0 ORDER BY timestamp DESC, id DESC")
    fun favoriteEntries(): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
                "WHERE source=:source AND uriEntry=0 AND pinned=0 AND deleted=0 " +
                "ORDER BY timestamp DESC, id DESC"
    )
    fun textEntriesBySource(source: String): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
                "WHERE source=:source AND deleted=0 " +
                "ORDER BY pinned DESC, timestamp DESC, id DESC"
    )
    fun entriesBySource(source: String): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
                "WHERE uriEntry=1 AND deleted=0 " +
                "ORDER BY pinned DESC, timestamp DESC, id DESC"
    )
    fun mediaEntries(): PagingSource<Int, ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
                "WHERE text=:text AND sensitive=:sensitive AND source=:source AND uriEntry=:uriEntry AND deleted=0 LIMIT 1"
    )
    suspend fun find(
        text: String,
        sensitive: Boolean = false,
        source: String = ClipboardEntry.SOURCE_LOCAL,
        uriEntry: Boolean = false
    ): ClipboardEntry?

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND sensitive=:sensitive AND deleted=0 AND type LIKE 'image/%' " +
            "AND uriEntry=1 " +
            "ORDER BY timestamp DESC LIMIT :limit"
    )
    suspend fun recentMediaEntries(source: String, sensitive: Boolean, limit: Int): List<ClipboardEntry>

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=0")
    suspend fun findAllIds(): IntArray

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0 AND deleted=0")
    suspend fun findUnpinnedIds(): IntArray

    @Query("SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=1 AND deleted=0")
    suspend fun findPinnedIds(): IntArray

    @Query(
        "SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND uriEntry=0 " +
            "AND pinned=0 AND deleted=0)"
    )
    suspend fun haveUnpinnedTextEntriesBySource(source: String): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND pinned=0 AND deleted=0)"
    )
    suspend fun haveUnpinnedEntriesBySource(source: String): Boolean

    @Query(
        "SELECT EXISTS(SELECT 1 FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE uriEntry=1 AND pinned=0 AND deleted=0)"
    )
    suspend fun haveUnpinnedMediaEntries(): Boolean

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND uriEntry=0 AND deleted=0"
    )
    suspend fun findAllTextEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND deleted=0"
    )
    suspend fun findAllEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND uriEntry=0 " +
            "AND pinned=0 AND deleted=0"
    )
    suspend fun findUnpinnedTextEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND pinned=0 AND deleted=0"
    )
    suspend fun findUnpinnedEntryIdsBySource(source: String): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE uriEntry=1 AND deleted=0"
    )
    suspend fun findAllMediaEntryIds(): IntArray

    @Query(
        "SELECT id FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE uriEntry=1 AND pinned=0 AND deleted=0"
    )
    suspend fun findUnpinnedMediaEntryIds(): IntArray

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND uriEntry=0 " +
            "AND pinned=0 AND deleted=0"
    )
    suspend fun getAllUnpinnedTextEntriesBySource(source: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND pinned=0 AND deleted=0"
    )
    suspend fun getAllUnpinnedEntriesBySource(source: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE source=:source AND deleted=0"
    )
    suspend fun getAllEntriesBySource(source: String): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE uriEntry=1 AND pinned=0 AND deleted=0"
    )
    suspend fun getAllUnpinnedMediaEntries(): List<ClipboardEntry>

    @Query(
        "SELECT * FROM ${ClipboardEntry.TABLE_NAME} " +
            "WHERE uriEntry=1 AND deleted=0"
    )
    suspend fun getAllMediaEntries(): List<ClipboardEntry>

    @Query(
        "UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=1 WHERE id IN (" +
            "SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0 AND deleted=0 " +
            "AND uriEntry=0 AND source=:source $HISTORY_OVERFLOW)"
    )
    suspend fun trimTextHistory(source: String, keep: Int, insertedId: Long?): Int

    @Query(
        "UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=1 WHERE id IN (" +
            "SELECT id FROM ${ClipboardEntry.TABLE_NAME} WHERE pinned=0 AND deleted=0 " +
            "AND uriEntry=1 $HISTORY_OVERFLOW)"
    )
    suspend fun trimMediaHistory(keep: Int, insertedId: Long?): Int

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=1 WHERE id in (:ids)")
    suspend fun markAsDeleted(vararg ids: Int)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET DELETED=1 WHERE timestamp<:timestamp AND pinned=0 AND deleted=0")
    suspend fun markUnpinnedAsDeletedEarlierThan(timestamp: Long)

    @Query("UPDATE ${ClipboardEntry.TABLE_NAME} SET deleted=0 WHERE id in (:ids) AND deleted=1")
    suspend fun undoDelete(vararg ids: Int)

    @Query("DELETE FROM ${ClipboardEntry.TABLE_NAME} WHERE deleted=1")
    suspend fun realDelete()
}
