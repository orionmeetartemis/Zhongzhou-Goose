/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.copyKeyData
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils.gridInt

/** Geometry shared by every key in an explicit grid section. */
internal data class KeyboardGridSettings(
    val columns: Int,
    val rows: Int,
    val rowHeights: List<Float> = emptyList(),
    val heightPercent: Float? = null
) {
    fun applyTo(key: MutableMap<String, Any?>) {
        key["gridColumns"] = columns
        key["gridRows"] = rows
        key["gridRowHeights"] = rowHeights
        if (heightPercent == null) key.remove("rowHeightPercent") else key["rowHeightPercent"] = heightPercent
    }

    fun keyAt(column: Int, row: Int): MutableMap<String, Any?> = mutableMapOf<String, Any?>().also {
        applyTo(it)
        it["column"] = column
        it["row"] = row
        it["columnSpan"] = 1
        it["rowSpan"] = 1
    }

    /** Find the first empty rectangle with the copied key's original span. */
    fun copyIntoEmpty(keys: List<Map<String, Any?>>, index: Int): MutableMap<String, Any?>? {
        if (keys.size >= 512) return null
        val source = keys.getOrNull(index) ?: return null
        if (from(source) != this) return null
        val owners = KeyboardGridOperations.owners(keys) ?: return null
        val columnSpan = gridInt(source, "columnSpan") ?: 1
        val rowSpan = gridInt(source, "rowSpan") ?: 1
        for (row in 0..rows - rowSpan) {
            for (column in 0..columns - columnSpan) {
                val clear = (row until row + rowSpan).all { y ->
                    (column until column + columnSpan).all { x -> owners[y * columns + x] == -1 }
                }
                if (clear) return copyKeyData(source).also {
                    applyTo(it)
                    it.remove(LayoutJsonUtils.ROW_METADATA_FIELD)
                    it["column"] = column
                    it["row"] = row
                }
            }
        }
        return null
    }

    companion object {
        // As for ordinary rows, old files can assign the section height to only one key.
        fun fromRow(keys: List<Map<String, Any?>>): KeyboardGridSettings? {
            val first = keys.firstOrNull()?.let(::from) ?: return null
            val percent = keys.mapNotNull { (it["rowHeightPercent"] as? Number)?.toFloat() }
                .filter { it in 1f..100f }.maxOrNull()
            return first.copy(heightPercent = percent)
        }

        fun from(key: Map<String, Any?>): KeyboardGridSettings? {
            val columns = gridInt(key, "gridColumns") ?: return null
            val rows = gridInt(key, "gridRows") ?: return null
            if (columns !in 1..128 || rows !in 1..32) return null
            val heights = (key["gridRowHeights"] as? List<*>)?.map { value ->
                (value as? Number)?.toFloat() ?: return null
            } ?: emptyList()
            if (heights.isNotEmpty() && (heights.size != rows || heights.any { !it.isFinite() || it <= 0f })) return null
            val percent = (key["rowHeightPercent"] as? Number)?.toFloat()
                ?.takeIf { it.isFinite() && it in 1f..100f }
            return KeyboardGridSettings(columns, rows, heights, percent)
        }
    }
}
