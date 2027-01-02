/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridOperations.Grid

/** Copies nested macros, display-text maps and compose overrides, not just the outer key. */
internal fun copyKeyData(key: Map<String, Any?>): MutableMap<String, Any?> =
    key.mapValues { (_, value) -> copyLayoutValue(value) }.toMutableMap()

private fun copyLayoutValue(value: Any?): Any? = when (value) {
    is Map<*, *> -> value.entries.associate { (k, v) -> k.toString() to copyLayoutValue(v) }.toMutableMap()
    is List<*> -> value.map(::copyLayoutValue).toMutableList()
    else -> value
}

internal data class LayoutDocument(
    val entries: Map<String, List<List<Map<String, Any?>>>>,
    val heights: Map<String, Int>,
    val landscapeHeights: Map<String, Int>,
    val auxConfigs: Map<String, AuxBarConfig?>,
    val auxKeys: Map<String, List<Map<String, Any?>>>,
    val filterModes: Map<String, CandidateFilterMode> = emptyMap(),
) {
    // A conservative estimate of retained object memory; large custom layouts keep fewer steps.
    val estimatedBytes: Long by lazy {
        estimate(entries) + estimate(heights) + estimate(landscapeHeights) + estimate(auxConfigs) + estimate(auxKeys) + estimate(filterModes)
    }

    fun restore(manager: LayoutDataManager) {
        manager.entries.clear()
        manager.entries.putAll(entries.mapValues { (_, rows) ->
            rows.map { row -> row.map(::copyKeyData).toMutableList() }.toMutableList()
        })
        manager.layoutHeightPercentOverrides.apply { clear(); putAll(heights) }
        manager.layoutHeightPercentOverridesLandscape.apply { clear(); putAll(landscapeHeights) }
        restoreAuxBarState(manager)
    }

    /** Restore only auxiliary-bar state for an inline auxiliary edit. */
    fun restoreAuxBarState(manager: LayoutDataManager) {
        manager.layoutAuxBarConfigs.apply { clear(); putAll(auxConfigs) }
        manager.layoutCandidateFilterModes.apply { clear(); putAll(filterModes) }
        manager.layoutAuxBarKeys.apply {
            clear()
            putAll(auxKeys.mapValues { (_, keys) -> keys.map(::copyKeyData).toMutableList() })
        }
    }

    companion object {
        private fun estimate(value: Any?): Long = when (value) {
            null -> 0L
            is String -> 40L + value.length * 2L
            is Map<*, *> -> 64L + value.entries.sumOf { 48L + estimate(it.key) + estimate(it.value) }
            is List<*> -> 32L + value.sumOf { 8L + estimate(it) }
            else -> 32L
        }

        fun capture(manager: LayoutDataManager) = LayoutDocument(
            manager.entries.mapValues { (_, rows) -> rows.map { row -> row.map(::copyKeyData) } },
            manager.layoutHeightPercentOverrides.toMap(),
            manager.layoutHeightPercentOverridesLandscape.toMap(),
            manager.layoutAuxBarConfigs.toMap(),
            manager.layoutAuxBarKeys.mapValues { (_, keys) -> keys.map(::copyKeyData) },
            manager.layoutCandidateFilterModes.toMap()
        )
    }
}

internal data class LayoutEditTarget(val layout: String?, val subMode: String?, val split: Boolean)

/** One record per completed operation. Selection changes never consume an undo step. */
internal class LayoutEditHistory(
    private val limit: Int = 30,
    private val byteLimit: Long = 16L * 1024 * 1024
) {
    data class Entry(val document: LayoutDocument, val target: LayoutEditTarget, val pendingGrid: Pair<Int, Grid>? = null)
    private val entries = mutableListOf<Entry>()
    private var position = -1
    val canUndo get() = position > 0
    val canRedo get() = position >= 0 && position < entries.lastIndex
    val current get() = entries.getOrNull(position)

    fun reset(document: LayoutDocument, target: LayoutEditTarget) {
        entries.clear()
        entries.add(Entry(document, target))
        position = 0
    }

    fun record(document: LayoutDocument, target: LayoutEditTarget, pendingGrid: Pair<Int, Grid>? = null) {
        val previous = current
        val snapshot = previous?.document?.takeIf { it == document } ?: document
        if (previous != null && previous.document === snapshot && previous.pendingGrid == pendingGrid) {
            entries[position] = previous.copy(target = target)
            return
        }
        while (entries.lastIndex > position) entries.removeAt(entries.lastIndex)
        entries.add(Entry(snapshot, target, pendingGrid))
        while (entries.size > 2 && (entries.size > limit || retainedBytes() > byteLimit)) {
            // Undo must always reach a saveable state. If the next entry is still
            // overflowing, trim that intermediate drag instead of its valid baseline.
            entries.removeAt(if (entries[1].pendingGrid == null) 0 else 1)
            // Dropping the last intermediate drag may join two identical layouts.
            if (entries[1].pendingGrid == null && entries[0].document === entries[1].document) {
                entries.removeAt(0)
            }
        }
        position = entries.lastIndex
    }

    private fun retainedBytes(): Long {
        var bytes = 0L
        var previous: LayoutDocument? = null
        for (entry in entries) {
            // Consecutive grid drafts share their immutable document. Each draft
            // retains its own owner array, cell geometry and ordering indexes.
            if (entry.document !== previous) bytes += entry.document.estimatedBytes
            previous = entry.document
            val grid = entry.pendingGrid?.second ?: continue
            bytes += grid.owners.size.toLong() * Int.SIZE_BYTES + grid.cells.size * 64L
        }
        return bytes
    }

    fun undo(): Entry? = if (canUndo) entries[--position] else null
    fun redo(): Entry? = if (canRedo) entries[++position] else null
}

/** Keep history across Activity recreation without putting large layouts in a Bundle. */
internal class LayoutEditorHistoryModel : ViewModel() {
    var clipboard: LayoutClipboard? = null
    var pendingStructuralEdit: LayoutDocument? = null
    var profile: String? = null
    val history = LayoutEditHistory()
    val draftJson = LayoutDraftJsonCache(viewModelScope)
}
