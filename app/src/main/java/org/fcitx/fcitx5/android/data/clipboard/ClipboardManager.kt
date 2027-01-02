/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.annotation.Keep
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDao
import org.fcitx.fcitx5.android.data.clipboard.db.CLIPBOARD_DATABASE_NAME
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardDatabase
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.utils.ClipboardSourceDeletionTarget
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.fcitx.fcitx5.android.utils.ClipboardUriFingerprint
import org.fcitx.fcitx5.android.utils.ClipboardUriMetadata
import org.fcitx.fcitx5.android.utils.ClipboardUriStore.deleteClipboardSourceFile
import org.fcitx.fcitx5.android.utils.ClipboardUriStore.normalizeClipboardText
import org.fcitx.fcitx5.android.utils.ClipboardUriStore.toClipboardUriOrNull
import org.fcitx.fcitx5.android.utils.WeakHashSet
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.clipboardManager
import timber.log.Timber
import java.util.concurrent.atomic.AtomicReference

object ClipboardManager : ClipboardManager.OnPrimaryClipChangedListener,
    CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default) {
    private lateinit var clbDb: ClipboardDatabase
    private lateinit var clbDao: ClipboardDao

    private const val MEDIA_DEDUP_CANDIDATE_LIMIT = 32
    private const val URI_ALIAS_CANDIDATE_LIMIT = 8

    fun interface OnClipboardUpdateListener {
        fun onUpdate(entry: ClipboardEntry)
    }

    private val clipboardManager = appContext.clipboardManager

    private val mutex = Mutex()

    var itemCount: Int = 0
        private set

    private suspend fun updateItemCount() {
        itemCount = clbDao.itemCount()
    }

    private val onUpdateListeners = WeakHashSet<OnClipboardUpdateListener>()

    var transformer: ((String, Boolean) -> String)? = null

    fun addOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.add(listener)
    }

    fun removeOnUpdateListener(listener: OnClipboardUpdateListener) {
        onUpdateListeners.remove(listener)
    }

    private val enabledPref = AppPrefs.getInstance().clipboard.clipboardListening

    @Keep
    private val enabledListener = ManagedPreference.OnChangeListener<Boolean> { _, value ->
        if (value) {
            clipboardManager.addPrimaryClipChangedListener(this)
        } else {
            clipboardManager.removePrimaryClipChangedListener(this)
        }
    }

    private val localLimitPref = AppPrefs.getInstance().clipboard.clipboardHistoryLimitLocal
    private val remoteLimitPref = AppPrefs.getInstance().clipboard.clipboardHistoryLimitRemote
    private val mediaLimitPref = AppPrefs.getInstance().clipboard.clipboardHistoryLimitMedia
    private val extractUrlPref = AppPrefs.getInstance().clipboard.clipboardExtractUrl
    private val extractEmailPref = AppPrefs.getInstance().clipboard.clipboardExtractEmail
    private val extractIpPref = AppPrefs.getInstance().clipboard.clipboardExtractIp
    private val extractNumberPref = AppPrefs.getInstance().clipboard.clipboardExtractNumber

    @Keep
    private val limitListener = ManagedPreference.OnChangeListener<Int> { _, _ ->
        launch { removeOutdated() }
    }

    private class LastEntryState(val entry: ClipboardEntry?)

    // One atomic state ties the visible entry to its publication identity across dispatchers.
    // A fresh state also distinguishes repeated publications of the same entry instance.
    private val lastEntryState = AtomicReference(LastEntryState(null))

    var lastEntry: ClipboardEntry?
        get() = lastEntryState.get().entry
        set(value) {
            lastEntryState.set(LastEntryState(value))
        }

    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private fun updateLastEntry(entry: ClipboardEntry) = publishLastEntry(entry)

    private fun clearLastEntry() = publishLastEntry(null)

    private fun publishLastEntry(entry: ClipboardEntry?) {
        val state = LastEntryState(entry)
        lastEntryState.set(state)
        mainScope.launch {
            // A Main.immediate clear/update can overtake an older worker's queued callback.
            if (lastEntryState.get() !== state) return@launch
            val update = entry ?: ClipboardEntry(text = "", timestamp = System.currentTimeMillis())
            onUpdateListeners.forEach { listener ->
                // A listener may synchronously publish a newer state while being notified.
                if (lastEntryState.get() !== state) return@launch
                listener.onUpdate(update)
            }
        }
    }

    private suspend fun normalizeEntry(entry: ClipboardEntry): ClipboardEntry {
        if (!entry.isUriEntry()) return entry
        // Staging copies the whole file, so run it on IO rather than the caller's dispatcher.
        val staged = withContext(Dispatchers.IO) { normalizeClipboardText(appContext, entry.text) }
        if (staged != entry.text) {
            return entry.copy(text = staged, originalText = entry.originalText.ifEmpty { entry.text })
        }
        // Staging failed - check if this is an ExternalStorageProvider tree URI
        // that we can handle by extracting the file path directly.
        val treeUri = entry.text.toClipboardUriOrNull()
        if (treeUri != null && isExternalStorageProviderTreeUri(treeUri)) {
            val filePath = extractFilePathFromTreeUri(treeUri)
            if (filePath != null) {
                val stagedFromPath = withContext(Dispatchers.IO) {
                    ClipboardUriStore.stageForCommit(appContext, Uri.fromFile(java.io.File(filePath)))
                }
                if (stagedFromPath != null) {
                    return entry.copy(
                        text = stagedFromPath.uri.toString(),
                        originalText = entry.originalText.ifEmpty { entry.text }
                    )
                }
            }
        }
        return entry
    }

    private fun isExternalStorageProviderTreeUri(uri: Uri): Boolean {
        return uri.authority == "com.android.externalstorage.documents" &&
                uri.path?.startsWith("/tree/") == true
    }

    internal fun extractFilePathFromTreeUri(treeUri: Uri): String? {
        // Tree URI format: content://com.android.externalstorage.documents/tree/primary%3ADownload%2FFcitx5-clipboard/document/primary%3ADownload%2FFcitx5-clipboard%2FImage.png
        // Document ID format: primary:Download/Fcitx5-clipboard/Image.png
        val documentId = try {
            runCatching { DocumentsContract.getDocumentId(treeUri) }
                .getOrElse { DocumentsContract.getTreeDocumentId(treeUri) }
        } catch (e: Exception) {
            Timber.w("Failed to get document ID from tree URI: $treeUri")
            return null
        }
        // 文档 ID 来自剪贴板内容，`..` 段会把路径带出卷根；解析规则集中在 ClipboardUriStore。
        return ClipboardUriStore.externalStoragePathOrNull(documentId)
    }

    private suspend fun insertOrUpdateEntry(
        entry: ClipboardEntry,
        notifyListeners: Boolean
    ): ClipboardEntry? {
        val equivalentEntry = try {
            findEquivalentRecentMediaEntry(entry)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            Timber.w("Failed to compare clipboard image with recent entries")
            null
        }
        equivalentEntry?.let { existing ->
            val sourceUri = entry.originalText.toClipboardUriOrNull()?.toString()
                ?: entry.text.toClipboardUriOrNull()?.toString().orEmpty()
            val updated = existing.copy(
                timestamp = entry.timestamp,
                originalText = existing.originalText.ifEmpty { sourceUri }
            )
            try {
                clbDao.updateTimeIfUnpinned(existing.id, entry.timestamp)
                if (updated.originalText != existing.originalText) {
                    clbDao.updateOriginalTextIfEmpty(existing.id, sourceUri)
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Timber.w("Failed to update matching clipboard image")
            }
            if (notifyListeners) updateLastEntry(updated)
            return updated
        }
        val normalizedEntry = normalizeEntry(entry)
        if (normalizedEntry.text.isBlank()) return normalizedEntry
        // Set as soon as the row is known to be in the database. A later failure (publishing, the
        // item count, the timestamp update) must not report "nothing was stored", or a caller
        // such as the screenshot watcher would retry an entry that history already has.
        var stored: ClipboardEntry? = null
        try {
            val existing = clbDao.find(
                normalizedEntry.text,
                normalizedEntry.sensitive,
                normalizedEntry.source,
                normalizedEntry.uriEntry
            )
            if (existing != null) {
                val updated = existing.copy(
                    timestamp = normalizedEntry.timestamp,
                    originalText = normalizedEntry.originalText,
                    originalRootUri = normalizedEntry.originalRootUri,
                    type = normalizedEntry.type
                )
                stored = updated
                if (notifyListeners) {
                    updateLastEntry(updated)
                }
                clbDao.updateTimeIfUnpinned(existing.id, normalizedEntry.timestamp)
            } else {
                val insertedEntry = clbDb.withTransaction {
                    val rowId = clbDao.insert(normalizedEntry)
                    removeOutdated(rowId)
                    clbDao.getInsertedRow(rowId)
                }
                stored = insertedEntry
                if (notifyListeners) {
                    // A zero limit trims the row inside this transaction. The screenshot watcher
                    // still needs the staged URI, but a suggestion must refer to live history.
                    if (insertedEntry.deleted) clearLastEntry() else updateLastEntry(insertedEntry)
                }
                updateItemCount()
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            // Only a failed find or insert leaves [stored] null: publishing an entry that never
            // reached the database would put a row with id 0 in the suggestion bar, which a later
            // delete or clear could never match.
            Timber.w(exception, "Failed to update clipboard database")
        }
        return stored
    }

    /**
     * Find a recent image whose original URI or content identifies the same file. URI and path
     * checks cover aliases exposed by one provider; a bounded hash covers copied/staged URIs.
     */
    private suspend fun findEquivalentRecentMediaEntry(entry: ClipboardEntry): ClipboardEntry? {
        if (!entry.type.startsWith("image/") || !entry.isUriEntry()) return null
        val incomingIdentityText = entry.originalText.toClipboardUriOrNull()?.toString() ?: entry.text
        val incomingIdentityUri = incomingIdentityText.toClipboardUriOrNull() ?: return null
        val recentEntries = try {
            clbDao.recentMediaEntries(entry.source, entry.sensitive, MEDIA_DEDUP_CANDIDATE_LIMIT)
        } catch (exception: CancellationException) {
            throw exception
        } catch (_: Exception) {
            return null
        }
        if (recentEntries.isEmpty()) return null

        return withContext(Dispatchers.IO) {
            val incomingMetadata = ClipboardUriStore.queryMetadata(appContext, incomingIdentityUri)
            var incomingFingerprint: ClipboardUriFingerprint? = null
            var incomingFingerprintChecked = false
            for ((index, existing) in recentEntries.withIndex()) {
                val existingIdentityUri = existing.originalText.toClipboardUriOrNull()
                    ?: existing.text.toClipboardUriOrNull() ?: continue
                val existingContentUri = existing.text.toClipboardUriOrNull() ?: existingIdentityUri
                if (incomingIdentityUri.normalizeScheme() == existingContentUri.normalizeScheme() &&
                    ClipboardUriStore.isImmutableStagedUri(appContext, incomingIdentityUri)) return@withContext existing

                // URI equality and aliases select candidates, never prove mutable source bytes.
                val sameAddress = incomingIdentityUri.normalizeScheme() == existingIdentityUri.normalizeScheme() ||
                    (index < URI_ALIAS_CANDIDATE_LIMIT &&
                        (ClipboardUriStore.refersToSameFile(appContext, incomingIdentityUri, existingIdentityUri) ||
                            ClipboardUriStore.refersToSameFile(appContext, incomingIdentityUri, existingContentUri)))
                if (!sameAddress) {
                    val existingMetadata = ClipboardUriStore.queryMetadata(appContext, existingContentUri) ?: continue
                    if (incomingMetadata == null ||
                        ClipboardUriStore.normalizedDisplayName(incomingMetadata.displayName) !=
                        ClipboardUriStore.normalizedDisplayName(existingMetadata.displayName)) continue
                    if (incomingMetadata.sizeBytes != null && existingMetadata.sizeBytes != null &&
                        incomingMetadata.sizeBytes != existingMetadata.sizeBytes) continue
                }
                if (!incomingFingerprintChecked) {
                    incomingFingerprint = ClipboardUriStore.fingerprint(appContext, incomingIdentityUri)
                    incomingFingerprintChecked = true
                }
                val candidateFingerprint = incomingFingerprint ?: continue
                val existingFingerprint = ClipboardUriStore.fingerprint(appContext, existingContentUri) ?: continue
                if (candidateFingerprint == existingFingerprint) return@withContext existing
            }
            null
        }
    }

    fun init(context: Context) {
        clbDb = Room
            .databaseBuilder(context, ClipboardDatabase::class.java, CLIPBOARD_DATABASE_NAME)
            .addMigrations(ClipboardDatabase.MIGRATION_7_8)
            // No fallbackToDestructiveMigrationOnDowngrade: wiping the tables silently
            // discarded the user's pinned and favorite entries when a database written by a
            // newer variant was opened here. Opening it now fails loudly instead, and the
            // backup importer refuses a database with a higher user_version up front.
            .build()
        clbDao = clbDb.clipboardDao()
        // Staged clipboard files are pruned by ClipboardUriStore; drop the history entries
        // that pointed at the files it evicted, otherwise they linger with a dead
        // FileProvider URI (blank thumbnail, paste does nothing).
        ClipboardUriStore.onStagedFilesEvicted = { evicted ->
            launch { removeEntriesForEvictedFiles(evicted) }
        }
        enabledListener.onChange(enabledPref.key, enabledPref.getValue())
        enabledPref.registerOnChangeListener(enabledListener)
        limitListener.onChange(localLimitPref.key, localLimitPref.getValue())
        localLimitPref.registerOnChangeListener(limitListener)
        remoteLimitPref.registerOnChangeListener(limitListener)
        mediaLimitPref.registerOnChangeListener(limitListener)
        launch { updateItemCount() }
    }

    /**
     * Close the Room database before its files are overwritten (backup import).
     *
     * Without this, Room keeps the old database's file descriptors and page cache while the
     * importer replaces clbdb (and its -wal/-shm) underneath it, which can leave the
     * imported database inconsistent with the leftover WAL.
     */
    fun closeDatabase() {
        if (!::clbDb.isInitialized) return
        runCatching { clbDb.close() }
            .onFailure { Timber.w(it, "Failed to close clipboard database") }
    }

    /** Read one transactional state into a separate file; never copy the live main/WAL files. */
    fun writeDatabaseSnapshot(destination: java.io.File): Boolean {
        if (!::clbDb.isInitialized) return false
        org.fcitx.fcitx5.android.data.SqliteSnapshots.write(clbDb.openHelper.writableDatabase, destination)
        return true
    }

    suspend fun get(id: Int) = clbDao.get(id)

    suspend fun shouldSkipPinnedOnDelete(category: ClipboardCategory, hideFavoritesInAll: Boolean) = when (category) {
        ClipboardCategory.All -> hideFavoritesInAll || clbDao.findUnpinnedIds().isNotEmpty()
        ClipboardCategory.Keywords -> clbDao.haveUnpinnedTextEntriesBySource(ClipboardKeywords.SOURCE)
        ClipboardCategory.Favorites -> false
        ClipboardCategory.Local -> clbDao.haveUnpinnedTextEntriesBySource(ClipboardEntry.SOURCE_LOCAL)
        ClipboardCategory.Remote -> clbDao.haveUnpinnedEntriesBySource(ClipboardEntry.SOURCE_REMOTE)
        ClipboardCategory.Media -> clbDao.haveUnpinnedMediaEntries()
    }

    /**
     * Empty queries browse the whole selected group; nonempty queries page every match.
     * SQLite LIKE folds ASCII case and matches both current and original text.
     */
    fun entries(category: ClipboardCategory, query: String = "", hideFavoritesInAll: Boolean = false) = if (query.isNotEmpty()) {
        clbDao.searchEntriesPaged(escapeLikePattern(query), category.name, hideFavoritesInAll)
    } else when (category) {
        ClipboardCategory.All -> clbDao.allEntries(hideFavoritesInAll)
        ClipboardCategory.Keywords -> keywordEntries()
        ClipboardCategory.Favorites -> favoriteEntries()
        ClipboardCategory.Local -> localTextEntries()
        ClipboardCategory.Media -> mediaEntries()
        ClipboardCategory.Remote -> remoteEntries()
    }

    /**
     * Escape LIKE metacharacters in a user-typed query.
     *
     * `%`, `_` and the escape character itself are pattern syntax; without escaping, typing `%`
     * would match every entry and `_` would match any single character. The DAO passes
     * `ESCAPE '\'`, so a literal backslash must be doubled.
     */
    private fun escapeLikePattern(query: String): String = query
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    fun favoriteEntries() = clbDao.favoriteEntries()

    fun keywordEntries() = clbDao.textEntriesBySource(ClipboardKeywords.SOURCE)

    fun localTextEntries() = clbDao.textEntriesBySource(ClipboardEntry.SOURCE_LOCAL)

    fun remoteTextEntries() = clbDao.textEntriesBySource(ClipboardEntry.SOURCE_REMOTE)

    fun remoteEntries() = clbDao.entriesBySource(ClipboardEntry.SOURCE_REMOTE)

    fun mediaEntries() = clbDao.mediaEntries()

    suspend fun pin(id: Int) = clbDao.updatePinStatus(id, true)

    suspend fun unpin(id: Int) = clbDao.updatePinStatus(id, false)

    /** Resolve the drop against the current order, including pins hidden by a filter or paging. */
    suspend fun movePinnedEntry(id: Int, adjacentId: Int, after: Boolean): Boolean = clbDb.withTransaction {
        if (id == adjacentId) return@withTransaction false
        val positions = clbDao.pinnedPositions()
        val from = positions.indexOfFirst { it.id == id }
        val adjacent = positions.indexOfFirst { it.id == adjacentId }
        if (from == -1 || adjacent == -1) return@withTransaction false
        val to = adjacent - (if (from < adjacent) 1 else 0) + (if (after) 1 else 0)
        if (from == to) return@withTransaction false

        val reordered = positions.toMutableList()
        reordered.add(to, reordered.removeAt(from))
        var upper = Long.MAX_VALUE
        for ((index, position) in reordered.withIndex()) {
            // Reuse the timestamps in display order. When old timestamps tie,
            // leave enough room for a strictly descending rest of the list.
            val lower = Long.MIN_VALUE + (positions.lastIndex - index)
            val timestamp = positions[index].timestamp.coerceIn(lower, upper)
            if (position.timestamp != timestamp) clbDao.updatePinnedTime(position.id, timestamp)
            if (index < positions.lastIndex) upper = timestamp - 1
        }
        true
    }

    suspend fun markUsed(id: Int, timestamp: Long = System.currentTimeMillis()) {
        clbDao.updateTimeIfUnpinned(id, timestamp)
    }

    private suspend fun updateText(entry: ClipboardEntry, text: String) {
        val id = entry.id
        if (entry.isUriEntry() && entry.text != text) {
            val saved = clbDb.withTransaction {
                check(clbDao.replaceUriWithText(id, text) == 1) { "Clipboard entry is no longer available" }
                removeOutdated()
                clbDao.get(id)
            }
            if (lastEntry?.id == id) publishLastEntry(saved)
        } else {
            check(clbDao.updateText(id, text) == 1) { "Clipboard entry is no longer available" }
            // Notify only after the write succeeds, using the entry current at completion.
            lastEntry?.takeIf { it.id == id }?.let { updateLastEntry(it.copy(text = text)) }
        }
    }

    /** A confirmed edit belongs to the application, even if its floating editor closes. */
    fun saveEditedText(id: Int, text: String, copy: Boolean): Deferred<Unit> =
        async(Dispatchers.Main.immediate) {
            try {
                // 复制前先取条目状态：敏感条目复制到系统剪贴板时不能丢掉 IS_SENSITIVE 标记。
                val sensitive = mutex.withLock {
                    val entry = checkNotNull(clbDao.get(id)) { "Clipboard entry is no longer available" }
                    updateText(entry, text)
                    entry.sensitive
                }
                if (copy) clipboardManager.setPrimaryClip(plainTextClip(text, sensitive))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // This task can outlive the Activity; retain a diagnostic without logging text.
                Timber.w("Unable to save clipboard entry id=%d (%s)", id, e.javaClass.simpleName)
                throw e
            }
        }

    suspend fun delete(id: Int) {
        val shouldClearSuggestion = lastEntry?.id == id
        clbDao.markAsDeleted(id)
        if (shouldClearSuggestion) {
            clearLastEntry()
        }
        updateItemCount()
    }

    /**
     * Drop media entries whose staged cache file was just evicted. Their FileProvider URI is
     * dead, so keeping them only produces broken thumbnails and failed pastes.
     */
    private suspend fun removeEntriesForEvictedFiles(evicted: List<java.io.File>) {
        if (evicted.isEmpty()) return
        val names = evicted.map { it.name }.toSet()
        val stale = runCatching { clbDao.getAllMediaEntries() }.getOrNull() ?: return
        val ids = stale.filter { entry ->
            val last = entry.text.substringAfterLast('/').substringBefore('?')
            last in names
        }.map { it.id }
        if (ids.isEmpty()) return
        clbDao.markAsDeleted(*ids.toIntArray())
        clbDao.realDelete()
        if (lastEntry?.id in ids) clearLastEntry()
        updateItemCount()
        Timber.d("Dropped ${ids.size} clipboard entries whose staged file was evicted")
    }

    suspend fun deleteAll(category: ClipboardCategory, skipPinned: Boolean = true): IntArray {
        val ids = when (category) {
            ClipboardCategory.All -> {
                if (skipPinned) {
                    clbDao.findUnpinnedIds()
                } else {
                    clbDao.findAllIds()
                }
            }

            ClipboardCategory.Keywords -> {
                if (skipPinned) {
                    clbDao.findUnpinnedTextEntryIdsBySource(ClipboardKeywords.SOURCE)
                } else {
                    clbDao.findAllTextEntryIdsBySource(ClipboardKeywords.SOURCE)
                }
            }

            ClipboardCategory.Favorites -> {
                if (skipPinned) {
                    intArrayOf()
                } else {
                    clbDao.findPinnedIds()
                }
            }

            ClipboardCategory.Local -> {
                if (skipPinned) {
                    clbDao.findUnpinnedTextEntryIdsBySource(ClipboardEntry.SOURCE_LOCAL)
                } else {
                    clbDao.findAllTextEntryIdsBySource(ClipboardEntry.SOURCE_LOCAL)
                }
            }

            ClipboardCategory.Remote -> {
                if (skipPinned) {
                    clbDao.findUnpinnedEntryIdsBySource(ClipboardEntry.SOURCE_REMOTE)
                } else {
                    clbDao.findAllEntryIdsBySource(ClipboardEntry.SOURCE_REMOTE)
                }
            }

            ClipboardCategory.Media -> {
                if (skipPinned) {
                    clbDao.findUnpinnedMediaEntryIds()
                } else {
                    clbDao.findAllMediaEntryIds()
                }
            }
        }
        if (ids.isNotEmpty()) {
            val shouldClearSuggestion = lastEntry?.id?.let { lastId -> ids.contains(lastId) } == true
            clbDao.markAsDeleted(*ids)
            if (shouldClearSuggestion) {
                clearLastEntry()
            }
            updateItemCount()
        }
        return ids
    }

    suspend fun mediaDeletionTargets(skipPinned: Boolean): Map<Int, ClipboardSourceDeletionTarget> {
        val entries = if (skipPinned) {
            clbDao.getAllUnpinnedMediaEntries()
        } else {
            clbDao.getAllMediaEntries()
        }
        return entries.mapNotNull { entry ->
            entry.remoteMediaDeletionSource()?.let { entry.id to it }
        }.toMap()
    }

    suspend fun mediaDeletionTarget(id: Int): ClipboardSourceDeletionTarget? {
        return clbDao.get(id)?.remoteMediaDeletionSource()
    }

    suspend fun mediaDeletionTargetsBySource(
        source: String,
        skipPinned: Boolean
    ): Map<Int, ClipboardSourceDeletionTarget> {
        val entries = if (skipPinned) {
            clbDao.getAllUnpinnedMediaEntries()
        } else {
            clbDao.getAllMediaEntries()
        }
        return entries
            .asSequence()
            .filter { it.source == source }
            .mapNotNull { entry -> entry.remoteMediaDeletionSource()?.let { entry.id to it } }
            .toMap()
    }

    suspend fun remoteSuppressionContent(id: Int): ClipboardContentKey? {
        return clbDao.get(id)?.remoteSuppressionContent()
    }

    suspend fun remoteSuppressionContents(
        category: ClipboardCategory,
        skipPinned: Boolean
    ): List<ClipboardContentKey> {
        val entries = when (category) {
            ClipboardCategory.All -> if (skipPinned) {
                clbDao.getAllUnpinnedEntriesBySource(ClipboardEntry.SOURCE_REMOTE)
            } else {
                clbDao.getAllEntriesBySource(ClipboardEntry.SOURCE_REMOTE)
            }

            ClipboardCategory.Favorites -> if (skipPinned) {
                emptyList()
            } else {
                clbDao.getAllEntriesBySource(ClipboardEntry.SOURCE_REMOTE)
                    .filter { it.pinned }
            }

            // 提取出的关键词条目来自本机文字，不是远端载荷，无需回传给对端。
            ClipboardCategory.Keywords -> emptyList()

            ClipboardCategory.Local -> emptyList()

            ClipboardCategory.Remote -> if (skipPinned) {
                clbDao.getAllUnpinnedEntriesBySource(ClipboardEntry.SOURCE_REMOTE)
            } else {
                clbDao.getAllEntriesBySource(ClipboardEntry.SOURCE_REMOTE)
            }

            ClipboardCategory.Media -> {
                val mediaEntries = if (skipPinned) {
                    clbDao.getAllUnpinnedMediaEntries()
                } else {
                    clbDao.getAllMediaEntries()
                }
                mediaEntries.filter { it.source == ClipboardEntry.SOURCE_REMOTE }
            }
        }
        return entries.mapNotNull { it.remoteSuppressionContent() }.distinct()
    }

    suspend fun undoDelete(vararg ids: Int) {
        clbDao.undoDelete(*ids)
        updateItemCount()
    }

    suspend fun realDelete() {
        clbDao.realDelete()
    }

    suspend fun nukeTable() {
        withContext(coroutineContext) {
            clbDb.clearAllTables()
            clearLastEntry()
            updateItemCount()
        }
    }

    suspend fun importRemoteEntry(
        text: String,
        originalText: String = "",
        originalRootUri: String = "",
        type: String = android.content.ClipDescription.MIMETYPE_TEXT_PLAIN,
        timestamp: Long = System.currentTimeMillis(),
        sensitive: Boolean = false,
        notifyListeners: Boolean = false,
        uriEntry: Boolean = false
    ): ClipboardEntry? {
        if (text.isBlank()) return null
        return mutex.withLock {
            insertOrUpdateEntry(
                ClipboardEntry(
                    text = text,
                    originalText = originalText,
                    originalRootUri = originalRootUri,
                    timestamp = timestamp,
                    type = type,
                    source = ClipboardEntry.SOURCE_REMOTE,
                    sensitive = sensitive,
                    uriEntry = uriEntry
                ),
                notifyListeners = notifyListeners
            )
        }
    }

    suspend fun importLocalEntry(
        text: String,
        type: String = android.content.ClipDescription.MIMETYPE_TEXT_PLAIN,
        timestamp: Long = System.currentTimeMillis(),
        sensitive: Boolean = false,
        notifyListeners: Boolean = true,
        uriEntry: Boolean = false
    ): ClipboardEntry? {
        if (text.isBlank()) return null
        return mutex.withLock {
            insertOrUpdateEntry(
                ClipboardEntry(
                    text = text,
                    timestamp = timestamp,
                    type = type,
                    source = ClipboardEntry.SOURCE_LOCAL,
                    sensitive = sensitive,
                    uriEntry = uriEntry
                ),
                notifyListeners = notifyListeners
            )
        }
    }

    private var lastClipTimestamp = -1L
    private var lastClipHash = 0

    override fun onPrimaryClipChanged() {
        val clip = clipboardManager.primaryClip ?: return
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
            (
                clip.description.extras?.getBoolean(ClipboardMetadata.EXTRA_ENTRY_ALREADY_IMPORTED) == true ||
                    clip.description.extras?.getBoolean(ClipboardMetadata.EXTRA_SCREENSHOT_WATCHER) == true
                )
        ) {
            // The producer already inserted this media URI into history. Ignore its system-
            // clipboard notification so it is not staged into a second cache file.
            return
        }
        /**
         * skip duplicate ClipData
         * https://developer.android.com/reference/android/content/ClipboardManager.OnPrimaryClipChangedListener#onPrimaryClipChanged()
         */
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val timestamp = clip.description.timestamp
            if (timestamp == lastClipTimestamp) return
            lastClipTimestamp = timestamp
        } else {
            val timestamp = System.currentTimeMillis()
            val hash = clip.hashCode()
            if (timestamp - lastClipTimestamp < 100L && hash == lastClipHash) return
            lastClipTimestamp = timestamp
            lastClipHash = hash
        }
        launch {
            mutex.withLock {
                // Built-in filtering belongs to this worker, including the very first clip
                // before a remote/plugin service has connected. Plugin filters run afterwards.
                val entry = ClipboardEntry.fromClipData(clip) { raw, isUriEntry ->
                    val filtered = HostClipboardFilter.transform(raw)
                    transformer?.invoke(filtered, isUriEntry) ?: filtered
                } ?: return@withLock
                insertExtractedEntries(entry)
                insertOrUpdateEntry(entry, notifyListeners = true)
            }
        }
    }

    /** 按设置从文字条目中提取网址／电邮／IP／数字，各存为一条。 */
    private fun shouldExtractKeywords(): Boolean =
        extractUrlPref.getValue() || extractEmailPref.getValue() ||
            extractIpPref.getValue() || extractNumberPref.getValue()

    private fun extractedKeywords(entry: ClipboardEntry): List<String> {
        if (entry.sensitive || entry.isUriEntry() || !entry.type.startsWith("text/")) return emptyList()
        if (!shouldExtractKeywords()) return emptyList()
        return ClipboardKeywords.extractInOrder(entry.text)
            .asSequence()
            .filter { keyword ->
                when (keyword.type) {
                    ClipboardKeywordType.Url -> extractUrlPref.getValue()
                    ClipboardKeywordType.Email -> extractEmailPref.getValue()
                    ClipboardKeywordType.Ip -> extractIpPref.getValue()
                    ClipboardKeywordType.Phone,
                    ClipboardKeywordType.Number -> extractNumberPref.getValue()
                }
            }
            // A complete URL already has its own ordinary clipboard row. Do not duplicate it
            // in the keyword category when the source text consists of that URL alone.
            .filter { it.value != entry.text.trim() }
            .map { it.value }
            .toList()
    }

    /**
     * 按设置从文字条目中提取网址／电邮／IP／数字，各存为一条。时间戳略早于原条目，
     * 使整段文字仍排在最前且仍是 [lastEntry]；敏感内容与媒体不提取。
     */
    private suspend fun insertExtractedEntries(entry: ClipboardEntry) {
        if (entry.sensitive || entry.isUriEntry() || !entry.type.startsWith("text/")) return
        val limit = if (entry.source == ClipboardEntry.SOURCE_REMOTE) remoteLimitPref else localLimitPref
        val available = limit.getValue().coerceAtLeast(0)
        if (available == 0) return
        val parts = extractedKeywords(entry).take(available)
        // Insert the highest-priority match last so it also receives the fresh-entry protection.
        for (index in parts.indices.reversed()) {
            insertOrUpdateEntry(
                ClipboardEntry(
                    text = parts[index],
                    timestamp = entry.timestamp - 1 - index,
                    source = ClipboardKeywords.SOURCE,
                    sensitive = entry.sensitive
                ),
                notifyListeners = false
            )
        }
    }

    private suspend fun removeOutdated(insertedId: Long? = null) {
        val local = localLimitPref.getValue().coerceAtLeast(0)
        val remote = remoteLimitPref.getValue().coerceAtLeast(0)
        val media = mediaLimitPref.getValue().coerceAtLeast(0)
        var removed = clbDao.trimTextHistory(ClipboardKeywords.SOURCE, local, insertedId)
        removed += clbDao.trimTextHistory(ClipboardEntry.SOURCE_LOCAL, local, insertedId)
        removed += clbDao.trimTextHistory(ClipboardEntry.SOURCE_REMOTE, remote, insertedId)
        removed += clbDao.trimMediaHistory(media, insertedId)
        if (removed > 0) updateItemCount()
    }

    suspend fun deleteClipboardSourceFiles(targets: Collection<ClipboardSourceDeletionTarget>) {
        withContext(Dispatchers.IO) {
            targets.forEach { target ->
                runCatching { deleteClipboardSourceFile(appContext, target) }
                    .onFailure { Timber.w(it, "Failed to delete clipboard source file: %s", target.rawUri) }
            }
        }
    }

    private fun ClipboardEntry.remoteMediaDeletionSource(): ClipboardSourceDeletionTarget? {
        if (!isUriEntry()) return null
        // rawUri/rootUri 都可能由写入方（其他 App 的 extras、同步载荷、插件）提供，只用它们
        // 定位目标；是否真的允许删除由 ClipboardUriStore.deleteClipboardSourceFile 判定。
        val rawUri = if (source == ClipboardEntry.SOURCE_REMOTE && originalText.isNotEmpty()) {
            originalText.takeIf { it.startsWith("content://") || it.startsWith("file://") }
        } else {
            text.takeIf { it.startsWith("content://") || it.startsWith("file://") }
        } ?: return null
        val rootUri = if (source == ClipboardEntry.SOURCE_REMOTE && originalRootUri.isNotEmpty()) {
            originalRootUri.takeIf { it.startsWith("content://") || it.startsWith("file://") }
        } else {
            rawUri
        } ?: return null
        return ClipboardSourceDeletionTarget(rawUri = rawUri, rootUri = rootUri)
    }

    private fun ClipboardEntry.remoteSuppressionContent(): ClipboardContentKey? {
        if (source != ClipboardEntry.SOURCE_REMOTE) return null
        val content = if (isUriEntry()) {
            originalText
                .takeIf { it.startsWith("content://") || it.startsWith("file://") }
                ?: text.takeIf { it.startsWith("content://") || it.startsWith("file://") }
        } else {
            text.takeIf { it.isNotBlank() }
        }
        return content?.let { ClipboardContentKey(it, uriEntry) }
    }

}
