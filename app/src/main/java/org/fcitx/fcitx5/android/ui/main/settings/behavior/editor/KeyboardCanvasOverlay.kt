/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import android.content.Context
import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import org.fcitx.fcitx5.android.R
import splitties.dimensions.dp
import org.fcitx.fcitx5.android.utils.settingsColor
import kotlin.math.abs

internal data class EditorKeyBounds(
    val position: EditorKeyPosition,
    val rect: RectF,
    val label: String,
    val splitAfter: Boolean,
    val movable: Boolean = true,
    val grid: EditorGridBounds? = null
)

/** Pixel edges from the real keyboard. Hit testing stays fixed for the entire drag. */
internal class EditorGridBounds(
    private val columns: IntArray,
    private val rows: IntArray,
    keys: List<Map<String, Any?>>,
    private val pending: KeyboardGridOperations.Grid? = null
) {
    data class Drop(
        val column: Int,
        val row: Int,
        val zone: GridDropZone,
        val cell: KeyboardGridOperations.Cell,
        val changes: Map<Int, KeyboardGridOperations.Cell>,
        val width: Int
    )

    private val original by lazy(LazyThreadSafetyMode.NONE) {
        KeyboardGridOperations.grid(keys)?.takeIf {
            it.settings.columns == columns.lastIndex && it.settings.rows == rows.lastIndex
        }
    }
    private val geometry get() = pending ?: original
    private val views = arrayOfNulls<View>(keys.size)
    private val displayColumns = pending?.width ?: columns.lastIndex
    private var previous: Drop? = null
    var invalid = false
        private set
    val overflowing get() = invalid || (previous?.width ?: displayColumns) > columns.lastIndex

    fun bind(index: Int, view: View) {
        views[index] = view
    }

    fun contains(x: Float, y: Float) = x >= columns.first() && x < columns.last() &&
        y >= rows.first() && y < rows.last()

    private fun edge(column: Int, count: Int): Float = if (count == columns.lastIndex) columns[column].toFloat()
        else columns.first() + (columns.last() - columns.first()) * column.toFloat() / count

    fun rect(cell: KeyboardGridOperations.Cell, count: Int = displayColumns) = RectF(
        edge(cell.column, count), rows[cell.row].toFloat(),
        edge(cell.column + cell.columnSpan, count), rows[cell.row + cell.rowSpan].toFloat()
    )

    fun projectedBounds(index: Int): RectF? = pending?.cells?.getOrNull(index)?.let { rect(it) }

    fun dropAt(index: Int, x: Float, y: Float, swap: Boolean = false, visible: Boolean = true): Drop? {
        invalid = false
        if (!visible || !contains(x, y)) return null
        val grid = geometry ?: return null
        val column = if (displayColumns == columns.lastIndex) columns.indexOfLast { it <= x } else {
            ((x - columns.first()) * displayColumns / (columns.last() - columns.first())).toInt()
                .coerceIn(0, displayColumns - 1)
        }
        val row = rows.indexOfLast { it <= y }
        val target = grid.cells.getOrNull(grid.owner(column, row))
        val left = target?.column ?: column
        val top = target?.row ?: row
        val zone = if (target == null) GridDropZone.CENTER else {
            val bounds = rect(target)
            grid.zoneAt(index, left, top, (x - bounds.left) / bounds.width(), swap)
        }
        previous?.let { if (it.column == left && it.row == top && it.zone == zone) return it }
        val changes = grid.placements(index, left, top, zone)
        invalid = changes == null
        val cell = changes?.get(index) ?: return null
        return Drop(left, top, zone, cell, changes, grid.widthAfter(changes))
    }

    /** Translate the existing key views. Keep the data and the original hit boxes untouched. */
    fun preview(drop: Drop?, dragIndex: Int = -1, dx: Float = 0f, dy: Float = 0f) {
        val grid = geometry ?: return
        val source = original ?: return
        val count = drop?.width ?: displayColumns
        val resized = count != (previous?.width ?: displayColumns)
        for (i in views.indices) {
            val view = views[i] ?: continue
            if (i != dragIndex && !resized && drop === previous && (drop != null || pending == null)) continue
            val old = rect(source.cells[i], columns.lastIndex)
            val cell = drop?.changes?.get(i) ?: grid.cells[i]
            val next = if (i == dragIndex) rect(grid.cells[i]).apply { offset(dx, dy) } else rect(cell, count)
            view.translationX = next.centerX() - old.centerX()
            view.translationY = next.centerY() - old.centerY()
            view.scaleX = next.width() / old.width().coerceAtLeast(1f)
            view.scaleY = next.height() / old.height().coerceAtLeast(1f)
            view.alpha = if (i == dragIndex) 0.72f else 1f
            view.translationZ = if (i == dragIndex) view.context.dp(8).toFloat() else 0f
        }
        previous = drop
    }

    fun clear() {
        for (view in views) {
            if (view == null) continue
            view.translationX = 0f
            view.translationY = 0f
            view.translationZ = 0f
            view.scaleX = 1f
            view.scaleY = 1f
            view.alpha = 1f
        }
        previous = null
        invalid = false
    }

    fun excessArea(): RectF? {
        val count = previous?.width ?: displayColumns
        if (count <= columns.lastIndex) return null
        return RectF(edge(columns.lastIndex, count), rows.first().toFloat(), columns.last().toFloat(), rows.last().toFloat())
    }
}

/** Captures editor gestures above the real preview; never sends input actions to the IME. */
internal class KeyboardCanvasOverlay(context: Context) : View(context) {
    var boundsProvider: () -> List<EditorKeyBounds> = { emptyList() }
    var onSelect: (EditorKeyPosition) -> Boolean = { false }
    var onShowInspector: () -> Unit = {}
    var onMove: (EditorKeyPosition, EditorKeyPosition) -> Unit = { _, _ -> }
    var onGridDrop: (EditorKeyPosition, Int, Int, GridDropZone) -> Unit = { _, _, _, _ -> }
    var swapGridKeys = false
    var pendingRow: Int? = null
    var structureOverflow: Boolean? = null
        set(value) {
            field = value
            invalidate()
        }
    var selected: EditorKeyPosition? = null
        set(value) {
            if (dragging != null && dragging != value) cancelDrag()
            field = value
            // A selection changes the outline only. Resetting the grid here would briefly
            // put every projected key back at its saved position between consecutive taps.
            invalidate()
            accessibility.invalidateRoot()
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectionRect = RectF()
    private val accent = context.settingsColor(android.R.attr.colorAccent)
    private val errorColor = context.settingsColor(androidx.appcompat.R.attr.colorError)
    private var activeGrid: EditorGridBounds? = null
    private var pressX = 0f
    private var pressY = 0f
    private var dragging: EditorKeyPosition? = null
    private var dragBounds: List<EditorKeyBounds>? = null
    private val visibleRect = Rect()
    private var destination: EditorKeyPosition? = null
    private var gridDestination: EditorGridBounds.Drop? = null
    private var insertion: RectF? = null
    private var touchX = 0f
    private var touchY = 0f

    private fun hit(x: Float, y: Float) = currentBounds().firstOrNull { it.rect.contains(x, y) }
    private val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            hit(e.x, e.y)?.let {
                if (onSelect(it.position)) {
                    selected = it.position
                    onShowInspector()
                }
            }
            performClick()
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            val key = hit(e.x, e.y) ?: return
            if (!onSelect(key.position)) return
            pressX = e.x
            pressY = e.y
            selected = key.position
            if (!key.movable) {
                onShowInspector()
                return
            }
            dragging = key.position
            parent.requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            updateDrop(e.x, e.y)
        }
    }).apply {
        // Adjacent keys can fall inside the double-tap radius. Each tap selects its own key.
        setOnDoubleTapListener(null)
    }

    private val accessibility = object : ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float): Int =
            boundsProvider().indexOfFirst { it.rect.contains(x, y) }.takeIf { it >= 0 } ?: INVALID_ID
        override fun getVisibleVirtualViews(ids: MutableList<Int>) {
            ids.addAll(boundsProvider().indices)
        }
        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            val key = boundsProvider().getOrNull(id)
            node.contentDescription = key?.let {
                val location = when (it.position.row) {
                    AUX_BAR_SYMBOLS_ROW -> context.getString(R.string.text_keyboard_layout_aux_bar_t9_symbols_title)
                    AUX_BAR_KEY_ROW -> context.getString(R.string.layout_editor_aux_bar_key_title, it.position.key + 1)
                    else -> context.getString(R.string.layout_editor_key_title, it.position.row + 1, it.position.key + 1)
                }
                if (it.label.isBlank()) location else it.label + ", " + location
            } ?: context.getString(R.string.layout_editor_select_key)
            val rect = Rect()
            key?.rect?.roundOut(rect)
            if (rect.isEmpty) rect.set(0, 0, 1, 1)
            node.setBoundsInParent(rect)
            node.isClickable = true
            node.isSelected = key?.position == selected
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
        }
        override fun onPerformActionForVirtualView(id: Int, action: Int, args: Bundle?): Boolean {
            val key = boundsProvider().getOrNull(id) ?: return false
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK || !onSelect(key.position)) return false
            selected = key.position
            onShowInspector()
            sendEventForVirtualView(id, AccessibilityEvent.TYPE_VIEW_CLICKED)
            return true
        }
    }

    init {
        isFocusable = true
        ViewCompat.setAccessibilityDelegate(this, accessibility)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun refresh() {
        activeGrid?.clear()
        activeGrid = null
        dragBounds = null
        invalidate()
        accessibility.invalidateRoot()
    }

    // A dense grid may have hundreds of key views. Reuse their bounds until the preview changes.
    private fun currentBounds() = dragBounds ?: boundsProvider().also { bounds ->
        if (dragging != null || pendingRow != null) dragBounds = bounds
        pendingRow?.let { row ->
            activeGrid = bounds.firstOrNull { it.position.row == row }?.grid
            activeGrid?.preview(null)
        }
    }

    override fun onDetachedFromWindow() {
        if (dragging != null) cancelDrag()
        activeGrid?.clear()
        activeGrid = null
        dragBounds = null
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // A MATCH_PARENT overlay must not enlarge its WRAP_CONTENT FrameLayout on
        // the first pass. FrameLayout remeasures it EXACTLY to the preview's height.
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(suggestedMinimumHeight, heightMeasureSpec)
        )
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        accessibility.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    override fun performClick(): Boolean { super.performClick(); return true }

    // GestureDetector calls performClick in onSingleTapUp; dragging must not trigger a click.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        detector.onTouchEvent(event)
        val from = dragging ?: return true
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> updateDrop(event.x, event.y)
            MotionEvent.ACTION_UP -> {
                // The final pointer coordinates can differ from the last MOVE.
                updateDrop(event.x, event.y)
                val to = destination
                val cell = gridDestination
                cancelDrag()
                if (cell != null) onGridDrop(from, cell.column, cell.row, cell.zone)
                else if (to != null) onMove(from, to)
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelDrag()
        }
        return true
    }

    private fun cancelDrag() {
        activeGrid?.clear()
        activeGrid = null
        dragging = null
        dragBounds = null
        destination = null
        gridDestination = null
        insertion = null
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
    }

    private fun updateDrop(x: Float, y: Float) {
        touchX = x
        touchY = y
        destination = null
        gridDestination = null
        insertion = null
        invalidate()
        val allBounds = currentBounds()
        val source = allBounds.firstOrNull { it.position == dragging && it.movable } ?: return
        val grid = source.grid
        if (grid != null) {
            activeGrid = grid
            val visible = getLocalVisibleRect(visibleRect) && x >= visibleRect.left && x < visibleRect.right &&
                y >= visibleRect.top && y < visibleRect.bottom && allBounds.none { !it.movable && it.rect.contains(x, y) }
            val drop = grid.dropAt(source.position.key, x, y, swapGridKeys, visible)
            grid.preview(drop, source.position.key, x - pressX, y - pressY)
            gridDestination = drop
            insertion = drop?.let { grid.rect(it.cell, it.width) }
            return
        }
        if (!getLocalVisibleRect(visibleRect) || x < visibleRect.left || x >= visibleRect.right ||
            y < visibleRect.top || y >= visibleRect.bottom) return
        if (allBounds.any { !it.movable && it.rect.contains(x, y) }) return
        // Even an empty slot belongs to its grid, never to the nearest ordinary row.
        if (allBounds.any { it.grid?.contains(x, y) == true }) return
        val bounds = allBounds.filter { it.movable && it.grid == null }
        val nearest = bounds.minByOrNull { abs(it.rect.centerY() - y) } ?: return
        val row = bounds.filter { it.position.row == nearest.position.row }.sortedBy { it.rect.left }
        val after = row.firstOrNull { x < it.rect.centerX() }
        val key = after ?: row.last()
        val index = key.position.key + if (after == null) 1 else 0
        destination = EditorKeyPosition(key.position.row, index)
        val edge = if (after == null) key.rect.right else key.rect.left
        insertion = RectF(edge - context.dp(2), key.rect.top, edge + context.dp(2), key.rect.bottom)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bounds = currentBounds()
        paint.color = accent
        paint.strokeWidth = context.dp(2).toFloat()
        paint.style = Paint.Style.STROKE
        bounds.filter { it.position == selected && (dragging == null || it.grid == null) }.forEach {
            selectionRect.set(it.rect)
            selectionRect.inset(context.dp(2).toFloat(), context.dp(2).toFloat())
            canvas.drawRoundRect(selectionRect, context.dp(6).toFloat(), context.dp(6).toFloat(), paint)
        }
        // Manual boundaries remain visible even when the current arrangement is regular.
        bounds.filter { it.splitAfter }.forEach {
            canvas.drawLine(it.rect.right, it.rect.top + context.dp(4), it.rect.right, it.rect.bottom - context.dp(4), paint)
        }
        if (gridDestination != null) {
            insertion?.let { canvas.drawRoundRect(it, context.dp(2).toFloat(), context.dp(2).toFloat(), paint) }
            paint.alpha = 56
        }
        paint.style = Paint.Style.FILL
        insertion?.let { canvas.drawRoundRect(it, context.dp(2).toFloat(), context.dp(2).toFloat(), paint) }
        if (dragging != null && activeGrid == null) {
            paint.alpha = 28
            destination?.let { target ->
                bounds.filter { it.position.row == target.row }.forEach { canvas.drawRect(it.rect, paint) }
            }
            paint.alpha = 210
            canvas.drawCircle(touchX, touchY - context.dp(24), context.dp(14).toFloat(), paint)
            paint.alpha = 255
        }
        if (structureOverflow ?: activeGrid?.overflowing ?: (pendingRow != null)) {
            paint.color = errorColor
            activeGrid?.excessArea()?.let { area ->
                paint.alpha = 44
                canvas.drawRect(area, paint)
                paint.alpha = 255
                canvas.drawLine(area.left, area.top, area.left, area.bottom, paint)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(3).toFloat()
            val inset = paint.strokeWidth / 2f
            canvas.drawRect(inset, inset, width - inset, height - inset, paint)
        }
    }
}
