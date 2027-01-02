/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils

internal data class EditorKeyPosition(val row: Int, val key: Int)

/** Reserved canvas positions for layout-owned auxiliary-bar selections. */
internal const val AUX_BAR_KEY_ROW = -1
internal const val AUX_BAR_SYMBOLS_ROW = -2
// The bar can still be edited when a mode change leaves no key to select.
internal val AUX_BAR_PROPERTIES = EditorKeyPosition(-3, 0)

internal fun EditorKeyPosition.isAuxBarSelection(): Boolean = row < 0

internal object LayoutKeyOperations {
    private const val SPLIT_ROW_DISABLED = "splitRowDisabled"
    private val directionalSwipeTypes = setOf(
        "MacroKey", "CapsKey", "LayoutSwitchKey", "SymbolKey", "ReturnKey", "BackspaceKey", "StickyModifierKey"
    )

    fun isSplitRowDisabled(row: List<Map<String, Any?>>): Boolean =
        row.firstOrNull()?.get(SPLIT_ROW_DISABLED) == true

    /** Keep row metadata on the first key so the setting travels with its row in layout JSON. */
    fun setSplitRowDisabled(row: List<MutableMap<String, Any?>>, disabled: Boolean) {
        row.forEach { it.remove(SPLIT_ROW_DISABLED) }
        if (disabled) row.firstOrNull()?.set(SPLIT_ROW_DISABLED, true)
    }

    fun replaceKey(
        row: MutableList<MutableMap<String, Any?>>,
        index: Int,
        key: MutableMap<String, Any?>
    ): Boolean {
        if (index !in row.indices) return false
        val splitDisabled = isSplitRowDisabled(row)
        val rowMetadata = LayoutJsonUtils.rowMetadata(row)
        row[index] = key
        setSplitRowDisabled(row, splitDisabled)
        LayoutJsonUtils.setRowMetadata(row, rowMetadata)
        return true
    }

    fun removeKey(row: MutableList<MutableMap<String, Any?>>, index: Int): MutableMap<String, Any?>? {
        if (index !in row.indices) return null
        val splitDisabled = isSplitRowDisabled(row)
        val rowMetadata = LayoutJsonUtils.rowMetadata(row)
        val gridHeight = KeyboardGridSettings.fromRow(row)?.heightPercent
        val removed = row.removeAt(index)
        setSplitRowDisabled(row, splitDisabled)
        LayoutJsonUtils.setRowMetadata(row, rowMetadata)
        // A hand-written grid can specify the section's height on only the removed key.
        if (gridHeight != null && row.isNotEmpty() && KeyboardGridSettings.fromRow(row)?.heightPercent != gridHeight) {
            row.first()["rowHeightPercent"] = gridHeight
        }
        return removed
    }

    /** Destination is an insertion slot before removal, including the slot after the last key. */
    fun move(
        rows: List<MutableList<MutableMap<String, Any?>>>,
        source: EditorKeyPosition,
        target: EditorKeyPosition,
        onWeightConflict: () -> Unit = {}
    ): EditorKeyPosition? {
        val from = rows.getOrNull(source.row) ?: return null
        val to = rows.getOrNull(target.row) ?: return null
        // Explicit grid sections have geometry rather than an insertion order. Their
        // movement is handled by KeyboardGridOperations and the grid adapter so a
        // canvas/ordinary-row drag cannot silently flatten or overlap a grid.
        if (LayoutJsonUtils.isGridRow(from) || LayoutJsonUtils.isGridRow(to)) return null
        if (source.key !in from.indices || target.key !in 0..to.size) return null
        val insertion = target.key - if (source.row == target.row && source.key < target.key) 1 else 0
        if (source.row == target.row && source.key == insertion) return source
        val sourceSplitDisabled = isSplitRowDisabled(from)
        val targetSplitDisabled = if (from === to) sourceSplitDisabled else isSplitRowDisabled(to)
        val sourceMetadata = LayoutJsonUtils.rowMetadata(from)
        val targetMetadata = if (from === to) sourceMetadata else LayoutJsonUtils.rowMetadata(to)
        if (from !== to && !acceptsWeight(to, from[source.key])) {
            onWeightConflict()
            return null
        }
        val key = from.removeAt(source.key)
        to.add(insertion, key)
        setSplitRowDisabled(from, sourceSplitDisabled)
        if (from !== to) setSplitRowDisabled(to, targetSplitDisabled)
        LayoutJsonUtils.setRowMetadata(from, sourceMetadata)
        if (from !== to) LayoutJsonUtils.setRowMetadata(to, targetMetadata)
        return EditorKeyPosition(target.row, insertion)
    }

    private fun acceptsWeight(target: List<Map<String, Any?>>, key: Map<String, Any?>): Boolean {
        if (LayoutJsonUtils.rowMetadata(target)?.get("objectForm") == true) {
            // Append for validation so the target's metadata stays on its first key even
            // when the actual insertion is at the front. Existing auto keys need room too.
            return runCatching { LayoutJsonUtils.foxyRowWidths(target + key) }.isSuccess
        }
        return isValidLegacyWeight(key["weight"])
    }

    fun isValidLegacyWeight(weight: Any?): Boolean {
        if (weight == null) return true
        val width = weight.toString().trim().toFloatOrNull() ?: return false
        return width in 0f..1f
    }

    fun setSplitBoundary(row: List<MutableMap<String, Any?>>, after: Int?) {
        row.forEachIndexed { index, key ->
            key.remove("splitAfter")
            if (after == index && index < row.lastIndex) key["splitAfter"] = true
        }
    }

    fun canSwapSwipeDirections(key: Map<String, Any?>, legacyTargetIsUp: Boolean): Boolean =
        swappedSwipeKey(key, legacyTargetIsUp) != null

    fun swapSwipeDirections(key: MutableMap<String, Any?>, legacyTargetIsUp: Boolean): Boolean {
        val swapped = swappedSwipeKey(key, legacyTargetIsUp) ?: return false
        key.keys.retainAll(swapped.keys)
        key.putAll(swapped)
        return true
    }

    fun swapRowSwipeDirections(row: List<MutableMap<String, Any?>>, legacyTargetIsUp: Boolean): Boolean {
        var changed = false
        for (key in row) if (swapSwipeDirections(key, legacyTargetIsUp)) changed = true
        return changed
    }

    private fun swappedSwipeKey(key: Map<String, Any?>, legacyTargetIsUp: Boolean): Map<String, Any?>? {
        val type = key["type"] as? String ?: return null
        val swapped = swappedSwipeFields(key, type, legacyTargetIsUp)
        val rawOverride = key["composeOverride"] as? Map<*, *> ?: return swapped
        if (!rawOverride.keys.all { it is String }) return swapped
        @Suppress("UNCHECKED_CAST")
        val override = rawOverride as Map<String, Any?>
        val overrideType = if ("type" in override) override["type"] as? String else type
        val swappedOverride = swappedSwipeFields(override, overrideType, legacyTargetIsUp) ?: return swapped
        return (swapped ?: key.toMutableMap()).apply { this["composeOverride"] = swappedOverride }
    }

    private fun swappedSwipeFields(key: Map<String, Any?>, type: String?, legacyTargetIsUp: Boolean): MutableMap<String, Any?>? {
        if (type !in directionalSwipeTypes) return null
        val legacyLabel = if (type == "MacroKey") "altLabel" else "swipeLabel"
        val upAction = "swipeUp" in key
        val downAction = "swipeDown" in key
        val upLabel = "swipeUpLabel" in key
        val downLabel = "swipeDownLabel" in key
        val legacyUp = if (upAction || downAction || upLabel || downLabel) {
            LayoutJsonUtils.legacySwipeTargetsUp(upAction, downAction, upLabel, downLabel)
        } else legacyTargetIsUp

        fun hasMacro(field: String) = ((key[field] as? Map<*, *>)?.get("macro") as? List<*>)?.isNotEmpty() == true
        fun hasLabel(field: String) = !(key[field] as? String).isNullOrBlank()
        fun changes(up: String, down: String, legacy: String, configured: (String) -> Boolean): Boolean {
            if (up !in key && down !in key) return configured(legacy)
            return key[up].takeIf { configured(up) } != key[down].takeIf { configured(down) }
        }
        if (!changes("swipeUp", "swipeDown", "swipe", ::hasMacro) &&
            !changes("swipeUpLabel", "swipeDownLabel", legacyLabel, ::hasLabel)
        ) return null

        val swapped = key.toMutableMap()
        fun swap(up: String, down: String, legacy: String, hasLegacy: Boolean) {
            if (up in key || down in key) {
                if (down in key) swapped[up] = key[down] else swapped.remove(up)
                if (up in key) swapped[down] = key[up] else swapped.remove(down)
            } else if (hasLegacy) {
                swapped[if (legacyUp) down else up] = swapped.remove(legacy)
            }
        }
        swap("swipeUp", "swipeDown", "swipe", hasMacro("swipe"))
        swap("swipeUpLabel", "swipeDownLabel", legacyLabel, hasLabel(legacyLabel))
        return swapped
    }
}
