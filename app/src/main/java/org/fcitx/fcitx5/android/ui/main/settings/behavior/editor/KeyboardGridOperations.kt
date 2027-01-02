/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils.gridInt

/** CENTER is an explicit exchange or an empty slot. Ordinary drags insert. */
enum class GridDropZone {
    CENTER, LEFT, RIGHT
}

/** Geometry operations for an explicit grid section in the layout editor. */
internal object KeyboardGridOperations {
    data class Cell(val column: Int, val row: Int, val columnSpan: Int, val rowSpan: Int) {
        fun at(anchor: Cell) = copy(column = anchor.column, row = anchor.row)

        val right get() = column + columnSpan
        val bottom get() = row + rowSpan
        val rows get() = row until bottom
        val columns get() = column until right
    }

    /** Width can grow to the right during a reorder. The configured dimensions never grow. */
    class Grid(val settings: KeyboardGridSettings, val cells: List<Cell>, val owners: IntArray) {
        val width = owners.size / settings.rows
        val overflow get() = width > settings.columns
        private val leftToRight by lazy(LazyThreadSafetyMode.NONE) { cells.indices.sortedBy { cells[it].column } }

        fun owner(column: Int, row: Int) = owners[row * width + column]

        fun zoneAt(index: Int, column: Int, row: Int, xFraction: Float, swap: Boolean): GridDropZone {
            val target = cells.getOrNull(owner(column, row)) ?: return GridDropZone.CENTER
            if (swap) return GridDropZone.CENTER
            val source = cells[index]
            if (xFraction < 0.3f) return GridDropZone.LEFT
            if (xFraction > 0.7f) return GridDropZone.RIGHT
            return if (source.row == target.row && source.column < target.column) GridDropZone.RIGHT else GridDropZone.LEFT
        }

        fun widthAfter(changes: Map<Int, Cell>): Int {
            var columns = settings.columns
            if (overflow) {
                for (i in cells.indices) if (i !in changes) columns = maxOf(columns, cells[i].right)
            }
            for (cell in changes.values) columns = maxOf(columns, cell.right)
            return columns
        }

        fun coordinates(): IntArray {
            val result = IntArray(cells.size * 4)
            cells.forEachIndexed { i, cell ->
                result[4 * i] = cell.column
                result[4 * i + 1] = cell.row
                result[4 * i + 2] = cell.columnSpan
                result[4 * i + 3] = cell.rowSpan
            }
            return result
        }

        fun applyTo(keys: List<Map<String, Any?>>): List<MutableMap<String, Any?>>? {
            if (overflow || keys.size != cells.size) return null
            return keys.mapIndexed { i, original ->
                val cell = cells[i]
                original.toMutableMap().apply {
                    put("column", cell.column)
                    put("row", cell.row)
                    if (cell.columnSpan != (gridInt(original, "columnSpan") ?: 1)) put("columnSpan", cell.columnSpan)
                    if (cell.rowSpan != (gridInt(original, "rowSpan") ?: 1)) put("rowSpan", cell.rowSpan)
                }
            }
        }

        fun moved(index: Int, column: Int, row: Int, zone: GridDropZone): Grid? {
            val changes = placements(index, column, row, zone) ?: return null
            if (changes.isEmpty()) return null
            return build(settings, cells.mapIndexed { i, cell -> changes[i] ?: cell })
        }

        /** null means impossible, empty means unchanged. Extra columns are editor-only. */
        fun placements(index: Int, column: Int, row: Int, zone: GridDropZone): Map<Int, Cell>? {
            val source = cells.getOrNull(index) ?: return null
            if (column !in 0 until width || row !in 0 until settings.rows) return null
            val targetIndex = owner(column, row)
            if (targetIndex == index) return emptyMap()
            val target = cells.getOrNull(targetIndex)
            if (target != null && zone == GridDropZone.CENTER) {
                val swap = mapOf(index to source.at(target), targetIndex to target.at(source))
                return if (fitsSwap(swap)) swap else mapOf(index to target, targetIndex to source)
            }
            val changes = if (target == null) {
                // Extra columns expose displaced keys for editing, not empty drop slots.
                if (column >= settings.columns) return null
                val placed = source.copy(column = column, row = row)
                push(index, placed, forward = true) ?: return null
            } else {
                insert(index, target, zone) ?: return null
            }
            if (overflow) closeOverflowGap(index, changes)
            return changes.takeIf { widthAfter(it) <= dragWidthLimit(settings) }
        }

        private fun fitsSwap(swap: Map<Int, Cell>): Boolean {
            val placed = BooleanArray(owners.size)
            for (cell in swap.values) {
                if (cell.right > width || cell.bottom > settings.rows) return false
                for (y in cell.rows) for (x in cell.columns) {
                    val slot = y * width + x
                    if (placed[slot] || (owners[slot] >= 0 && owners[slot] !in swap)) return false
                    placed[slot] = true
                }
            }
            return true
        }

        private fun insert(index: Int, target: Cell, zone: GridDropZone): MutableMap<Int, Cell>? {
            val source = cells[index]
            val after = zone == GridDropZone.RIGHT
            val boundary = if (after) target.right else target.column
            val aligned = source.row == target.row
            if (aligned && boundary in source.column..source.right) return mutableMapOf()
            // Every key, including a single-cell gesture key, is an independent anchor.
            // Prefer sliding into the lifted key's gap, or to the right on a different row.
            val positive = !aligned || source.column >= boundary
            fun trySide(forward: Boolean): MutableMap<Int, Cell>? {
                val left = if (forward) boundary else boundary - source.columnSpan
                return push(index, source.copy(column = left, row = target.row), forward)
            }
            val first = trySide(positive)
            if (first != null && widthAfter(first) <= settings.columns) return first
            val second = trySide(!positive) ?: return first
            return if (first == null || widthAfter(second) < widthAfter(first)) second else first
        }

        /** Moving neighbours keep their own spans. A tall key must clear the furthest
         * occupied edge across all its rows. A gap in the chain absorbs displacement. */
        private fun push(index: Int, placed: Cell, forward: Boolean): MutableMap<Int, Cell>? {
            if (placed.column < 0 || placed.bottom > settings.rows) return null
            val changes = mutableMapOf<Int, Cell>()
            if (placed == cells[index]) return changes
            changes[index] = placed
            val frontier = IntArray(settings.rows) { if (forward) 0 else width }
            for (row in placed.rows) frontier[row] = if (forward) placed.right else placed.column
            for (i in if (forward) leftToRight else leftToRight.asReversed()) {
                if (i == index) continue
                val cell = cells[i]
                val left = if (forward) {
                    if (cell.right <= placed.column) continue
                    maxOf(cell.column, cell.rows.maxOf { frontier[it] })
                } else {
                    if (cell.column >= placed.right) continue
                    minOf(cell.column, cell.rows.minOf { frontier[it] } - cell.columnSpan)
                }
                if (left < 0) return null
                if (left == cell.column) continue
                val moved = cell.copy(column = left)
                changes[i] = moved
                for (row in moved.rows) frontier[row] = if (forward) moved.right else moved.column
            }
            return changes
        }

        /** An insertion across a wide key's middle can push it by more than the lifted
         * key's width. Recover the full excess, limited by free space in every row. */
        private fun closeOverflowGap(index: Int, changes: MutableMap<Int, Cell>) {
            val source = cells[index]
            if (index !in changes) return
            val freed = IntArray(settings.rows)
            for (row in source.rows) {
                val last = (width - 1 downTo settings.columns).firstOrNull { owner(it, row) >= 0 } ?: continue
                freed[row] = last + 1 - settings.columns
            }
            if (freed.all { it == 0 }) return
            val next = IntArray(settings.rows)
            for (i in cells.indices.sortedBy { (changes[it] ?: cells[it]).column }) {
                var cell = changes[i] ?: cells[i]
                if (i != index && cell.column >= source.right) {
                    val space = cell.column - cell.rows.maxOf { next[it] }
                    val shift = minOf(space, cell.rows.maxOf { freed[it] })
                    if (shift > 0) {
                        cell = cell.copy(column = cell.column - shift)
                        changes[i] = cell
                        for (row in cell.rows) freed[row] = maxOf(freed[row], shift)
                    }
                }
                for (row in cell.rows) next[row] = cell.right
            }
        }
    }

    /** Each slot owns a source key index, or -1 for an empty slot. */
    fun owners(keys: List<Map<String, Any?>>): IntArray? = grid(keys)?.owners

    fun grid(keys: List<Map<String, Any?>>): Grid? {
        if (keys.size !in 1..512 || !LayoutJsonUtils.isGridRow(keys)) return null
        val settings = KeyboardGridSettings.from(keys.first()) ?: return null
        val cells = keys.map { key ->
            if (KeyboardGridSettings.from(key)?.rowHeights != settings.rowHeights) return null
            val column = gridInt(key, "column") ?: return null
            val row = gridInt(key, "row") ?: return null
            Cell(column, row, gridInt(key, "columnSpan") ?: 1, gridInt(key, "rowSpan") ?: 1)
        }
        return build(settings, cells)?.takeUnless { it.overflow }
    }

    private fun dragWidthLimit(settings: KeyboardGridSettings) = settings.columns * (settings.rows + 1)

    private fun build(settings: KeyboardGridSettings, cells: List<Cell>): Grid? {
        val columns = maxOf(settings.columns, cells.maxOf { it.right })
        if (columns > dragWidthLimit(settings)) return null
        val slots = IntArray(columns * settings.rows) { -1 }
        cells.forEachIndexed { index, cell ->
            if (cell.columnSpan !in 1..settings.columns || cell.rowSpan !in 1..settings.rows ||
                cell.column !in 0..columns - cell.columnSpan || cell.row !in 0..settings.rows - cell.rowSpan
            ) return null
            for (y in cell.rows) for (x in cell.columns) {
                val offset = y * columns + x
                if (slots[offset] != -1) return null
                slots[offset] = index
            }
        }
        return Grid(settings, cells, slots)
    }

    fun restoreOverflow(original: Grid, coordinates: IntArray): Grid? {
        if (coordinates.size != original.cells.size * 4) return null
        val cells = List(original.cells.size) { i ->
            val offset = 4 * i
            Cell(coordinates[offset], coordinates[offset + 1], coordinates[offset + 2], coordinates[offset + 3])
        }
        return build(original.settings, cells)?.takeIf { it.overflow }
    }

    /** Only a resolved grid may enter the document, its JSON draft or the IME. */
    fun planDrop(
        keys: List<Map<String, Any?>>,
        index: Int,
        column: Int,
        row: Int,
        zone: GridDropZone = GridDropZone.CENTER
    ): List<MutableMap<String, Any?>>? = grid(keys)?.moved(index, column, row, zone)?.applyTo(keys)
}
