/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.adapter

import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorUi
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorKeyPosition
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.GridDropZone
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridOperations
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridOperations.Cell
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridOperations.Grid
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.KeyboardEditorUiBuilder
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.LayoutKeyOperations
import com.google.android.material.button.MaterialButton
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.keyboard.StickyModifier
import org.fcitx.fcitx5.android.ui.main.settings.behavior.DraggableFlowLayout
import splitties.dimensions.dp
import org.fcitx.fcitx5.android.utils.settingsColor
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * RecyclerView adapter for displaying and editing keyboard layout rows and keys.
 *
 * Features:
 * - Display rows and keys list
 * - Support row drag-to-reorder
 * - Support key drag-to-reorder
 * - Add/remove rows and keys
 */
class KeyboardLayoutAdapter(
    private val context: Context,
    private var rows: List<MutableList<MutableMap<String, Any?>>>,
    internal val listener: Listener
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    /** Static track boundaries keep hit testing stable while neighbouring views move. */
    private inner class GridTracks(columns: Int, heights: List<Int>) {
        val slots = arrayOfNulls<View>(columns * heights.size)
        val rowEdges = heights.runningFold(cellGap) { top, height -> top + height + cellGap }

        fun height(row: Int, span: Int) = rowEdges[row + span] - rowEdges[row] - cellGap

        fun bounds(cell: Cell, out: Rect) {
            val left = cellGap + cell.column * (cellSize + cellGap)
            val top = rowEdges[cell.row]
            out.set(left, top, left + cell.columnSpan * (cellSize + cellGap) - cellGap,
                top + height(cell.row, cell.rowSpan))
        }
    }

    private data class GridTarget(val column: Int, val row: Int, val zone: GridDropZone)

    /** A grid drag is local to one grid row and never participates in ordinary row dragging. */
    private data class GridDragState(
        var rowIndex: Int = -1,
        var keyIndex: Int = -1,
        var grid: Grid? = null,
        var tracks: GridTracks? = null,
        var sourceView: View? = null,
        var gridHost: GridLayout? = null,
        var pressRawX: Float = 0f,
        var pressRawY: Float = 0f,
        var target: GridTarget? = null,
        var placements: Map<Int, Cell>? = null,
        var active: Boolean = false
    )

    private data class KeyChildInfo(
        val dataIndex: Int,
        val centerX: Float,
        val centerY: Float,
        val height: Int
    )

    private data class CrossRowPreviewState(
        var initialRow: Int = -1,
        var initialIndex: Int = -1,
        var currentRow: Int = -1,
        var currentIndex: Int = -1,
        var targetRow: Int = -1,
        var targetIndex: Int = -1,
        var draggedKey: MutableMap<String, Any?>? = null,
        var lastStepAt: Long = 0L
    )

    // These are set via setupRowDragTrigger
    private var rowsRecyclerView: RecyclerView? = null
    private var rowTouchHelper: ItemTouchHelper? = null
    private val previewState = CrossRowPreviewState()
    private val gridDragState = GridDragState()
    private val gridLocation = IntArray(2)
    private val gridVisibleRect = Rect()
    private val gridCellRect = Rect()
    private val gridDropIndicator by lazy { GradientDrawable() }
    private val gridTouchSlop by lazy { ViewConfiguration.get(context).scaledTouchSlop }
    private val cellSize = (context.dp(48) * context.resources.configuration.fontScale.coerceAtLeast(1f)).roundToInt()
    private val cellGap = context.dp(4)

    internal var pendingGrid: Pair<Int, Grid>? = null
    internal var onGridOverflowPreview: (Boolean?) -> Unit = {}

    // Only the overflowing section is rebound when a draft starts or ends. Check
    // editability at event time, including for rows that were already on screen.
    private val RowViewHolder.editablePosition: Int?
        get() = bindingAdapterPosition.takeIf { pendingGrid == null && it in rows.indices }

    private fun RowViewHolder.canInteractWithGrid(rowIndex: Int, grid: Grid): Boolean {
        if (gridDragState.active || bindingAdapterPosition != rowIndex || rowIndex !in rows.indices) return false
        val pending = pendingGrid ?: return !grid.overflow
        return pending.first == rowIndex && pending.second === grid
    }

    /**
     * Setup row drag trigger - must be called after adapter is created
     */
    fun setupRowDragTrigger(recyclerView: RecyclerView, touchHelper: ItemTouchHelper?) {
        rowsRecyclerView = recyclerView
        rowTouchHelper = touchHelper
    }

    interface Listener {
        /** Called when a key is clicked */
        fun onKeyClick(rowIndex: Int, keyIndex: Int)

        /** Called when the add key button is clicked */
        fun onAddKeyClick(rowIndex: Int)

        /** Called when the delete row button is clicked */
        fun onDeleteRowClick(rowIndex: Int)

        /** Called when the add row button is clicked */
        fun onEditRowClick(rowIndex: Int)

        fun onRowMenuClick(rowIndex: Int, anchor: View) = onEditRowClick(rowIndex)

        fun onMoveRowUpClick(rowIndex: Int)

        fun onMoveRowDownClick(rowIndex: Int)

        fun onAddRowClick()

        /** Called when a row drag position changes */
        fun onRowPositionChanged(from: Int, to: Int)

        /** Called when a row drag ends */
        fun onRowDragEnded()

        /** Called when a key drag position changes */
        fun onKeyPositionChanged(rowIndex: Int, from: Int, to: Int)

        /** Called when a key drag ends */
        fun onKeyDragEnded(rowIndex: Int)

        /** Called when a key is moved across rows */
        fun onKeyMovedAcrossRows(fromRow: Int, fromIndex: Int, toRow: Int, toIndex: Int)

        fun onWeightConflict() {}

        /** Called when the footer's grid button is clicked. */
        fun onAddGridClick() {}

        /** Called when an empty grid slot is clicked. Coordinates are zero based. */
        fun onGridSlotClick(rowIndex: Int, column: Int, row: Int) {}

        fun swapGridKeys(): Boolean = false

        /** The target's zero-based anchor and the edge or center where the drag ended. */
        fun onGridDrop(rowIndex: Int, keyIndex: Int, column: Int, row: Int, zone: GridDropZone) {}

        /** Whether the footer should offer creating a new grid section. */
        fun allowGrid(): Boolean = true
    }

    private companion object {
        private const val VIEW_TYPE_ROW = 0
        private const val VIEW_TYPE_ADD_ROW = 1
        private const val CROSS_ROW_STEP_DELAY_MS = 100L
    }

    /**
     * Update rows data.
     * Posts the update to avoid calling notifyDataSetChanged() during RecyclerView layout/scroll.
     */
    fun updateRows(newRows: List<MutableList<MutableMap<String, Any?>>>) {
        rows = newRows
        rowsRecyclerView?.post { notifyDataSetChanged() }
    }

    /**
     * Notify that a single key has changed (call after modifying key data).
     * Uses notifyItemChanged to trigger RecyclerView to re-measure the row (handles key size changes).
     */
    fun notifyKeyChanged(rowIndex: Int, keyIndex: Int) {
        notifyItemChanged(rowIndex)
    }

    /**
     * Notify that an entire row has changed (call after adding/removing keys).
     */
    fun notifyRowChanged(rowIndex: Int) {
        notifyItemChanged(rowIndex)
    }

    /**
     * Notify that a new row has been inserted.
     */
    fun notifyRowInserted(position: Int) {
        notifyItemInserted(position)
        if (position + 1 < rows.size) {
            notifyItemRangeChanged(position + 1, rows.size - position - 1)
        } else if (position > 0) {
            // The former last section now has a downward move target.
            notifyItemChanged(position - 1)
        }
        // Notify that the "add row" button position has changed
        notifyItemChanged(itemCount - 1)
    }

    /**
     * Notify that a row has been removed.
     */
    fun notifyRowRemoved(position: Int) {
        notifyItemRemoved(position)
        if (position < rows.size) {
            notifyItemRangeChanged(position, rows.size - position)
        } else if (position > 0) {
            notifyItemChanged(position - 1)
        }
        // Notify that the "add row" button position has changed
        notifyItemChanged(itemCount - 1)
    }

    /**
     * Notify that a row has been moved (drag-to-reorder).
     */
    fun notifyRowMoved(fromPosition: Int, toPosition: Int) {
        notifyItemMoved(fromPosition, toPosition)
        val start = minOf(fromPosition, toPosition)
        notifyItemRangeChanged(start, abs(toPosition - fromPosition) + 1)
    }

    override fun getItemViewType(position: Int): Int {
        return if (position == rows.size) VIEW_TYPE_ADD_ROW else VIEW_TYPE_ROW
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return when (viewType) {
            VIEW_TYPE_ROW -> createRowViewHolder(parent)
            VIEW_TYPE_ADD_ROW -> createAddRowViewHolder(parent)
            else -> throw IllegalArgumentException("Unknown view type: $viewType")
        }
    }

    private fun createRowViewHolder(parent: ViewGroup): RowViewHolder {
        val rowContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(12), context.dp(4), context.dp(12), context.dp(12))
        }
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        // Labelled for what it actually does: a tap opens the row settings (see setupRowViewHolder),
        // dragging the row needs a long press.
        val dragHandle = EditorUi.icon(context, R.drawable.ic_baseline_drag_handle_24, R.string.layout_editor_drag_row_long_press) { }
        val rowLabel = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            setTextColor(context.settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        val rowSummary = TextView(context).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(context.settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val titleColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleColumn.addView(rowLabel)
        titleColumn.addView(rowSummary)
        val addKeyButton = EditorUi.icon(context, R.drawable.ic_baseline_plus_24, R.string.text_keyboard_layout_add_key) { }
        val moveUpButton = EditorUi.icon(context, R.drawable.ic_baseline_arrow_upward_24, R.string.text_keyboard_layout_move_row_up) { }
        val moveDownButton = EditorUi.icon(context, R.drawable.ic_baseline_arrow_downward_24, R.string.text_keyboard_layout_move_row_down) { }
        val editRowButton = EditorUi.icon(context, R.drawable.ic_baseline_more_horiz_24, R.string.layout_editor_row_menu) { }
        header.addView(dragHandle)
        header.addView(titleColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(moveUpButton)
        header.addView(moveDownButton)
        header.addView(addKeyButton)
        header.addView(editRowButton)
        rowContainer.addView(header)
        val keysFlow = DraggableFlowLayout(context).apply {
            setPadding(cellGap, cellGap, 0, cellGap)
        }
        val rowScroll = HorizontalScrollView(context).apply {
            isFillViewport = true
            addView(keysFlow, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        rowContainer.addView(rowScroll)
        val gridHost = GridLayout(context).apply {
            // Match the preview's physical column coordinates, including in RTL settings.
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            isMotionEventSplittingEnabled = false
            alignmentMode = GridLayout.ALIGN_BOUNDS
            useDefaultMargins = false
            setPadding(cellGap, cellGap, cellGap, cellGap)
            visibility = View.GONE
        }
        val gridScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = true
            isFillViewport = false
            visibility = View.GONE
            addView(gridHost, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
        rowContainer.addView(gridScroll)
        val card = EditorUi.card(context, rowContainer).apply {
            layoutParams = RecyclerView.LayoutParams(-1, -2).apply { bottomMargin = context.dp(12) }
        }
        val viewHolder = RowViewHolder(
            card, dragHandle, keysFlow, rowScroll, gridScroll, gridHost, addKeyButton, moveUpButton,
            moveDownButton, editRowButton, rowLabel, rowSummary
        )
        // Setup listeners for fixed parts (called only once)
        setupRowViewHolder(viewHolder)
        return viewHolder
    }

    private fun createAddRowViewHolder(parent: ViewGroup): AddRowViewHolder {
        val addRowButton = EditorUi.button(context, R.string.text_keyboard_layout_add_row, tonal = true) {
            if (pendingGrid == null) listener.onAddRowClick()
        }.apply {
            setIconResource(R.drawable.ic_baseline_plus_24)
            minWidth = 0
            minimumWidth = 0
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        }
        val addGridButton = EditorUi.button(context, R.string.structure_grid_add, tonal = true) {
            if (pendingGrid == null) listener.onAddGridClick()
        }.apply {
            setIconResource(R.drawable.ic_baseline_plus_24)
            minWidth = 0
            minimumWidth = 0
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            visibility = if (listener.allowGrid()) View.VISIBLE else View.GONE
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, context.dp(16), 0, context.dp(8))
            layoutParams = RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT,
                RecyclerView.LayoutParams.WRAP_CONTENT
            )
            addView(addRowButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(addGridButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = context.dp(8)
            })
        }
        return AddRowViewHolder(container, addRowButton, addGridButton)
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is RowViewHolder -> {
                if (gridDragState.gridHost === holder.gridHost) finishGridDrag(commit = false)
                val grid = pendingGrid?.takeIf { it.first == position }?.second ?: KeyboardGridOperations.grid(rows[position])
                bindRowActions(holder, position, grid)
                bindRowKeys(holder, position, grid)
            }
            is AddRowViewHolder -> {
                // Keep this dynamic in case the host changes which layout sections are available.
                holder.addGridButton.visibility = if (listener.allowGrid()) View.VISIBLE else View.GONE
            }
        }
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        if (holder is RowViewHolder && gridDragState.gridHost === holder.gridHost) finishGridDrag(commit = false)
        super.onViewDetachedFromWindow(holder)
    }

    /**
     * Setup fixed parts of RowViewHolder (drag handle, delete button, etc.).
     * Called only once during creation, uses bindingAdapterPosition to get current position dynamically.
     */
    private fun setupRowViewHolder(holder: RowViewHolder) {
        holder.editButton.setOnClickListener { anchor ->
            holder.editablePosition?.let { listener.onRowMenuClick(it, anchor) }
        }
        holder.dragHandle.setOnClickListener {
            holder.editablePosition?.let(listener::onEditRowClick)
        }
        holder.rowLabel.setOnClickListener {
            holder.editablePosition?.let(listener::onEditRowClick)
        }
        holder.rowSummary.setOnClickListener { holder.rowLabel.performClick() }
        holder.addKeyButton.setOnClickListener {
            holder.editablePosition?.let(listener::onAddKeyClick)
        }
        holder.moveUpButton.setOnClickListener {
            holder.editablePosition?.let(listener::onMoveRowUpClick)
        }
        holder.moveDownButton.setOnClickListener {
            holder.editablePosition?.let(listener::onMoveRowDownClick)
        }

        var downOnKeyChip = false
        val startRowDragIfAllowed: () -> Boolean = {
            if (holder.keysFlow is DraggableFlowLayout && holder.keysFlow.isDragging) {
                false
            } else {
                holder.editablePosition?.let { rowsRecyclerView?.findViewHolderForAdapterPosition(it) }?.let {
                    rowTouchHelper?.startDrag(it)
                    true
                } ?: false
            }
        }

        // Setup drag handle for row reordering (only if not dragging a key)
        holder.dragHandle.setOnLongClickListener {
            startRowDragIfAllowed()
        }

        // Allow row drag when long-press starts in keysFlow blank area
        holder.keysFlow.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downOnKeyChip = holder.keysFlow.isTouchOnAnyChild(event.x, event.y)
                }
            }
            false
        }
        holder.keysFlow.setOnLongClickListener {
            if (downOnKeyChip) false else startRowDragIfAllowed()
        }

    }

    private fun bindRowActions(holder: RowViewHolder, position: Int, grid: Grid?) {
        val row = rows.getOrNull(position).orEmpty()
        val title = if (grid == null) R.string.layout_editor_row_title else R.string.structure_grid_title
        holder.rowLabel.text = context.getString(title, position + 1)
        holder.editButton.contentDescription = "${holder.rowLabel.text} · ${context.getString(R.string.layout_editor_row_menu)}"
        holder.moveUpButton.visibility = if (position > 0) View.VISIBLE else View.GONE
        holder.moveDownButton.visibility = if (position < rows.lastIndex) View.VISIBLE else View.GONE
        holder.addKeyButton.visibility = if (grid == null) View.VISIBLE else View.GONE
        val overflow = grid?.overflow == true
        holder.rowSummary.text = if (overflow) context.getString(R.string.layout_editor_grid_overflow) else buildRowSummary(row, grid)
        holder.rowSummary.setTextColor(context.settingsColor(
            if (overflow) androidx.appcompat.R.attr.colorError else com.google.android.material.R.attr.colorOnSurfaceVariant
        ))
        holder.rowSummary.visibility = if (holder.rowSummary.text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    /**
     * Bind keys in a row (can be called multiple times for partial refresh).
     */
    private fun bindRowKeys(holder: RowViewHolder, position: Int, grid: Grid?) {
        val row = rows[position]
        if (holder.boundRow !== row) {
            holder.rowScroll.scrollTo(0, 0)
            holder.gridScroll.scrollTo(0, 0)
            holder.boundRow = row
        }
        if (grid != null) {
            holder.rowScroll.visibility = View.GONE
            holder.keysFlow.visibility = View.GONE
            holder.gridScroll.visibility = View.VISIBLE
            holder.gridHost.visibility = View.VISIBLE
            bindGrid(holder, position, grid)
            return
        }
        holder.rowScroll.visibility = View.VISIBLE
        holder.keysFlow.visibility = View.VISIBLE
        holder.gridHost.removeAllViews()
        holder.gridScroll.visibility = View.GONE
        holder.gridHost.visibility = View.GONE

        // Setup drag listener for key reordering (once per row, not per key)
        if (holder.keysFlow is DraggableFlowLayout && holder.keysFlow.onDragListener == null) {
            holder.keysFlow.onDragListener = object : DraggableFlowLayout.OnDragListener {
                override fun onDragStarted(view: View, position: Int) {
                    val adapterPosition = holder.bindingAdapterPosition
                    if (adapterPosition in rows.indices && position in rows[adapterPosition].indices) {
                        clearCrossRowPreview()
                        previewState.initialRow = adapterPosition
                        previewState.initialIndex = position
                        previewState.currentRow = adapterPosition
                        previewState.currentIndex = position
                        previewState.draggedKey = rows[adapterPosition][position]
                    }
                }

                override fun onDragPositionChanged(from: Int, to: Int) {
                    val adapterPosition = holder.bindingAdapterPosition
                    if (adapterPosition != RecyclerView.NO_POSITION) {
                        if (previewState.targetRow != -1 && previewState.targetRow != adapterPosition) return
                        listener.onKeyPositionChanged(adapterPosition, from, to)
                        if (previewState.currentRow == adapterPosition) {
                            previewState.currentIndex = to
                        }
                    }
                }

                override fun onDragMoved(view: View, rawX: Float, rawY: Float) {
                    val adapterPosition = holder.bindingAdapterPosition
                    if (adapterPosition != RecyclerView.NO_POSITION) {
                        updateCrossRowPreview(holder, view, adapterPosition, rawX, rawY)
                        holder.keysFlow
                            .setInternalReorderSuppressed(previewState.targetRow != -1 && previewState.targetRow != adapterPosition)
                    }
                }

                override fun onDragEnded(view: View, position: Int, cancelled: Boolean) {
                    val adapterPosition = holder.bindingAdapterPosition
                    if (cancelled) {
                        restoreSourceOrder()
                    } else if (adapterPosition != RecyclerView.NO_POSITION) {
                        val flow = holder.keysFlow
                        val releasedRow = detectTargetRowIndex(
                            holder, view, adapterPosition, flow.lastTouchRawX, flow.lastTouchRawY
                        )
                        val handled = releasedRow == previewState.targetRow && commitCrossRowPreviewIfNeeded()
                        if (!handled) {
                            maybeMoveDraggedKeyAcrossRows(
                                holder = holder,
                                dragView = view,
                                currentRowIndex = adapterPosition,
                                currentIndex = position,
                                touchRawX = flow.lastTouchRawX,
                                touchRawY = flow.lastTouchRawY
                            )
                        }
                    }
                    if (adapterPosition != RecyclerView.NO_POSITION) listener.onKeyDragEnded(adapterPosition)
                    holder.keysFlow.setInternalReorderSuppressed(false)
                    clearCrossRowPreviewAndRefresh()
                }
            }
        }

        val displayRow = buildDisplayRowForPreview(position, row)
        val widths = LayoutKeyUi.rowWidths(displayRow)
        val objectRow = LayoutJsonUtils.rowMetadata(row)?.get("objectForm") == true
        // Match a narrow row key to one grid cell. Keep wider keys proportional.
        val narrowest = widths.filter { it > 0f }.minOrNull() ?: 1f
        val stripWidth = cellSize / narrowest.coerceAtLeast(0.1f)

        // Reuse the chips already in this row. bindRowKeys runs on every partial refresh —
        // roughly every 100ms while a key is being dragged — and it used to removeAllViews()
        // and allocate a TextView plus a GradientDrawable per key each time (see E7).
        val flow = holder.keysFlow
        val neededChildren = displayRow.size
        while (flow.childCount > neededChildren) {
            flow.removeViewAt(flow.childCount - 1)
        }

        // Add keys - short click to edit, with drag support (directly on the key)
        displayRow.forEachIndexed { keyIndex, key ->
            val actualKeyIndex = resolveActualKeyIndex(position, keyIndex)
            val keyChip = flow.getChildAt(keyIndex) as? TextView ?: TextView(context).also { created ->
                // Flow can start a drag from a held MOVE independently of the child's long click.
                created.setOnTouchListener { _, event ->
                    if (pendingGrid != null && event.actionMasked == MotionEvent.ACTION_DOWN) {
                        (flow as? DraggableFlowLayout)?.cancelPendingDrag()
                    }
                    false
                }
                flow.addView(
                    created,
                    keyIndex,
                    ViewGroup.MarginLayoutParams(
                        cellSize,
                        cellSize
                    ).apply {
                        rightMargin = cellGap
                    }
                )
            }
            keyChip.apply {
                tag = null
                setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0)
                // 复用的 chip 可能带着上一次拖拽残留的平移（finishDrag 的归位动画只覆盖
                // 被拖的那个 chip，跨行提交/ViewHolder 回收等路径仍可能留下脏平移），
                // 每次 bind 都强制对齐到 FlowLayout 分配的槽位。
                translationX = 0f
                translationY = 0f
                isEnabled = true
                alpha = 1f
                val desiredWidth = (stripWidth * widths[keyIndex].coerceIn(0f, 1f)).roundToInt()
                    .coerceAtLeast(cellSize)
                if (layoutParams.width != desiredWidth) {
                    layoutParams = layoutParams.apply { width = desiredWidth }
                }
                val label = buildKeyLabel(key)
                val typeLabel = localizedType(key)
                val weightText = key["weight"]?.toString()
                    ?: if (objectRow) "1" else LayoutKeyUi.defaultWeight(key["type"] as? String).toString()
                val detail = context.getString(R.string.structure_key_type_weight, typeLabel, weightText)
                bindKeyText(desiredWidth, label, typeLabel, weightText)
                val customized = LayoutKeyUi.hasCustomizedProperties(key)
                val description = "$label · $detail"
                contentDescription = if (customized) context.getString(R.string.text_keyboard_layout_customized_key, description) else description
                EditorUi.tile(this, emphasized = customized, customized = customized)
                setOnLongClickListener {
                    if (pendingGrid != null) return@setOnLongClickListener false
                    (holder.keysFlow as? DraggableFlowLayout)?.startDragForView(this)
                    true
                }
                setOnClickListener {
                    if (actualKeyIndex >= 0) holder.editablePosition?.let { listener.onKeyClick(it, actualKeyIndex) }
                }
            }
        }

    }

    private fun localizedType(key: Map<String, Any?>): String {
        val type = key["type"] as? String ?: return "?"
        val index = KeyboardEditorUiBuilder.KEY_TYPES.indexOf(type)
        return KeyboardEditorUiBuilder.KEY_TYPE_LABELS.getOrNull(index)?.let { context.getString(it) } ?: type
    }

    private fun buildRowSummary(row: List<MutableMap<String, Any?>>, grid: Grid?): String {
        if (grid != null) {
            return context.getString(R.string.structure_grid_summary, grid.settings.columns, grid.settings.rows, row.size)
        }
        if (row.isEmpty()) return context.getString(R.string.structure_row_summary_empty)
        val typeSummary = row
            .groupingBy(::localizedType)
            .eachCount()
            .entries
            .joinToString(", ") { (type, count) -> if (count == 1) type else "$type × $count" }
        val customized = row.count(LayoutKeyUi::hasCustomizedProperties)
        val details = if (customized == 0) typeSummary else
            context.getString(R.string.structure_row_summary_customized, typeSummary, customized)
        return context.getString(R.string.structure_row_summary, row.size, details)
    }

    private fun TextView.bindKeyText(chipWidth: Int, label: String, detail: String, weight: String? = null) {
        textSize = 13f
        includeFontPadding = false
        maxLines = if (weight == null) 2 else 3
        gravity = Gravity.CENTER
        setPadding(context.dp(2), context.dp(1), context.dp(2), context.dp(1))
        val available = (chipWidth - paddingLeft - paddingRight).toFloat()
        val detailScale = 0.8f
        val shown = TextUtils.ellipsize(label.replace('\n', ' '), paint, available, TextUtils.TruncateAt.END)
        text = SpannableStringBuilder(shown).apply {
            append('\n')
            val start = length
            append(TextUtils.ellipsize(detail, paint, available / detailScale, TextUtils.TruncateAt.END))
            if (weight != null) {
                val value = context.getString(R.string.structure_key_weight, weight)
                append('\n').append(TextUtils.ellipsize(value, paint, available / detailScale, TextUtils.TruncateAt.END))
            }
            setSpan(RelativeSizeSpan(detailScale), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** Render one grid row. A cell not covered by a key remains an explicit add button. */
    private fun bindGrid(holder: RowViewHolder, rowIndex: Int, geometry: Grid) {
        val grid = geometry.settings
        val columns = geometry.width
        val normalizedHeights = if (grid.rowHeights.isEmpty()) {
            List(grid.rows) { cellSize }
        } else {
            val totalWeight = grid.rowHeights.sumOf { it.toDouble() }
            // Scale tracks together so short rows remain tappable. Bound extreme ratios
            // in the editor only. The keyboard uses the exact source proportions.
            val totalHeight = (cellSize * totalWeight / grid.rowHeights.min())
                .coerceAtMost(2.0 * cellSize * grid.rows)
            var previousBoundary = 0
            var cumulativeWeight = 0.0
            grid.rowHeights.mapIndexed { index, weight ->
                cumulativeWeight += weight
                val boundary = if (index == grid.rowHeights.lastIndex) {
                    totalHeight.roundToInt()
                } else {
                    (totalHeight * cumulativeWeight / totalWeight).roundToInt()
                }
                val trackHeight = boundary - previousBoundary
                previousBoundary = boundary
                trackHeight.coerceAtLeast(cellSize)
            }
        }
        val contentWidth = holder.gridHost.paddingLeft + holder.gridHost.paddingRight +
            columns * cellSize + (columns - 1) * cellGap
        holder.gridHost.layoutParams = holder.gridHost.layoutParams.apply { width = contentWidth }
        // GridLayout validates existing children against the new dimensions.
        // Clear first so a recycled large grid can safely become a smaller grid.
        holder.gridHost.removeAllViews()
        holder.gridHost.columnCount = columns
        holder.gridHost.rowCount = grid.rows

        val tracks = GridTracks(columns, normalizedHeights)
        geometry.cells.forEachIndexed { keyIndex, cell ->
            val chipWidth = cellSize * cell.columnSpan + cellGap * (cell.columnSpan - 1)
            val keyChip = createGridKeyChip(holder, rowIndex, keyIndex, geometry, tracks, chipWidth)
            holder.gridHost.addView(keyChip, GridLayout.LayoutParams(
                // Baseline alignment can push a track down when its labels use different scripts.
                GridLayout.spec(cell.row, cell.rowSpan, GridLayout.TOP),
                GridLayout.spec(cell.column, cell.columnSpan)
            ).apply {
                width = chipWidth
                height = tracks.height(cell.row, cell.rowSpan)
                rightMargin = if (cell.column + cell.columnSpan < columns) cellGap else 0
                bottomMargin = if (cell.row + cell.rowSpan < grid.rows) cellGap else 0
            })
        }
        for (row in 0 until grid.rows) {
            // Blank space beyond the configured width is never an add slot.
            for (column in 0 until grid.columns) {
                if (geometry.owner(column, row) != -1) continue
                val slot = TextView(context).apply {
                    text = if (geometry.overflow) "" else "+"
                    textSize = 18f
                    gravity = Gravity.CENTER
                    setPadding(context.dp(8), context.dp(8), context.dp(8), context.dp(8))
                    contentDescription = context.getString(
                        R.string.structure_grid_empty_slot, rowIndex + 1, row + 1, column + 1
                    )
                    setOnClickListener {
                        holder.editablePosition?.let { listener.onGridSlotClick(it, column, row) }
                    }
                    isEnabled = !geometry.overflow
                    EditorUi.tile(this, emphasized = false)
                }
                tracks.slots[row * columns + column] = slot
                holder.gridHost.addView(slot, GridLayout.LayoutParams(
                    GridLayout.spec(row, GridLayout.TOP), GridLayout.spec(column)
                ).apply {
                    width = cellSize
                    height = normalizedHeights[row]
                    rightMargin = if (column + 1 < columns) cellGap else 0
                    bottomMargin = if (row + 1 < grid.rows) cellGap else 0
                })
            }
        }
    }

    private fun createGridKeyChip(
        holder: RowViewHolder, rowIndex: Int, keyIndex: Int, grid: Grid, tracks: GridTracks, chipWidth: Int
    ): TextView =
        TextView(context).apply {
            val cell = grid.cells[keyIndex]
            val key = rows[rowIndex][keyIndex]
            val customized = LayoutKeyUi.hasCustomizedProperties(key)
            val type = localizedType(key)
            val label = buildKeyLabel(key)
            val detail = if (cell.columnSpan > 1 || cell.rowSpan > 1) {
                context.getString(R.string.structure_grid_span, cell.columnSpan, cell.rowSpan)
            } else type
            bindKeyText(chipWidth, label, detail)
            val description = context.getString(R.string.structure_grid_key, label, type,
                cell.row + 1, cell.column + 1, cell.columnSpan, cell.rowSpan)
            contentDescription = if (customized) context.getString(R.string.text_keyboard_layout_customized_key, description) else description
            EditorUi.tile(this, emphasized = customized, customized = customized)
            if (cell.column + cell.columnSpan > grid.settings.columns) {
                setTextColor(context.settingsColor(androidx.appcompat.R.attr.colorError))
            }
            setOnClickListener {
                if (holder.canInteractWithGrid(rowIndex, grid)) listener.onKeyClick(rowIndex, keyIndex)
            }
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (!gridDragState.active) {
                            gridDragState.pressRawX = event.rawX
                            gridDragState.pressRawY = event.rawY
                            // Keep the press with the chip until the user either holds for a
                            // drag or moves far enough to start an ordinary horizontal scroll.
                            // Without this initial hand-off, a small pre-long-press movement can
                            // be intercepted by HorizontalScrollView and cancel the long press.
                            view.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (gridDragState.active && gridDragState.sourceView === view) {
                            updateGridDrag(event.rawX, event.rawY)
                            true
                        } else if (!gridDragState.active &&
                            maxOf(
                                abs(event.rawX - gridDragState.pressRawX),
                                abs(event.rawY - gridDragState.pressRawY)
                            ) > gridTouchSlop
                        ) {
                            // Let the scroll container take over an intentional swipe. The next
                            // move is then eligible for HorizontalScrollView interception.
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                            false
                        } else {
                            false
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        if (gridDragState.active && gridDragState.sourceView === view) {
                            // Recompute from the UP event. A final MOVE is not guaranteed
                            // before release, especially when the finger crosses a cell
                            // boundary during the last frame.
                            updateGridDrag(event.rawX, event.rawY)
                            finishGridDrag(commit = true)
                            true
                        } else {
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                            false
                        }
                    }
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                        if (gridDragState.active && gridDragState.sourceView === view) {
                            finishGridDrag(commit = false)
                            true
                        } else {
                            view.parent?.requestDisallowInterceptTouchEvent(false)
                            false
                        }
                    }
                    else -> gridDragState.active && gridDragState.sourceView === view
                }
            }
            setOnLongClickListener {
                if (!holder.canInteractWithGrid(rowIndex, grid)) {
                    false
                } else {
                    startGridDrag(
                        rowIndex = rowIndex,
                        keyIndex = keyIndex,
                        grid = grid,
                        tracks = tracks,
                        view = this,
                        host = holder.gridHost
                    )
                    true
                }
            }
        }

    private fun startGridDrag(rowIndex: Int, keyIndex: Int, grid: Grid, tracks: GridTracks, view: View, host: GridLayout) {
        if (gridDragState.active || rowIndex !in rows.indices) return
        gridDragState.apply {
            this.rowIndex = rowIndex
            this.keyIndex = keyIndex
            this.grid = grid
            this.tracks = tracks
            sourceView = view
            gridHost = host
            active = true
        }
        view.apply {
            isPressed = false
            alpha = 0.72f
            translationZ = context.dp(8).toFloat()
        }
        host.parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun updateGridDrag(rawX: Float, rawY: Float) {
        val state = gridDragState
        val source = state.sourceView ?: return
        val host = state.gridHost ?: return
        val grid = state.grid ?: return
        val tracks = state.tracks ?: return
        source.translationX = rawX - state.pressRawX
        source.translationY = rawY - state.pressRawY
        host.getLocationOnScreen(gridLocation)
        val x = rawX - gridLocation[0]
        val y = rawY - gridLocation[1]
        if (!host.getLocalVisibleRect(gridVisibleRect) || x < gridVisibleRect.left || x >= gridVisibleRect.right ||
            y < gridVisibleRect.top || y >= gridVisibleRect.bottom) return setGridDragTarget(null)

        // Split the gutters between adjacent tracks so releasing on a seam still inserts.
        val column = ((x - cellGap / 2f) / (cellSize + cellGap)).toInt().coerceIn(0, grid.width - 1)
        val row = tracks.rowEdges.indexOfLast { it <= y + cellGap / 2f }.coerceIn(0, grid.settings.rows - 1)
        val target = grid.cells.getOrNull(grid.owner(column, row))
        if (target == null) return setGridDragTarget(GridTarget(column, row, GridDropZone.CENTER))
        tracks.bounds(target, gridCellRect)
        val zone = grid.zoneAt(state.keyIndex, target.column, target.row,
            ((x - gridCellRect.left) / gridCellRect.width()).coerceIn(0f, 1f), listener.swapGridKeys())
        setGridDragTarget(GridTarget(target.column, target.row, zone))
    }

    private fun previewGridKeys(host: GridLayout, tracks: GridTracks, placements: Map<Int, Cell>, reset: Boolean) {
        // Key children precede the empty-slot buttons and retain their source array indices.
        for ((index, cell) in placements) {
            for (y in cell.row until cell.row + cell.rowSpan) {
                for (x in cell.column until minOf(cell.column + cell.columnSpan, host.columnCount)) {
                    tracks.slots[y * host.columnCount + x]?.alpha = if (reset) 1f else 0f
                }
            }
            if (index == gridDragState.keyIndex) continue
            val child = host.getChildAt(index)
            if (reset) {
                child.translationX = 0f
                child.translationY = 0f
                child.scaleX = 1f
                child.scaleY = 1f
            } else {
                tracks.bounds(cell, gridCellRect)
                child.translationX = gridCellRect.exactCenterX() - (child.left + child.right) / 2f
                child.translationY = gridCellRect.exactCenterY() - (child.top + child.bottom) / 2f
                child.scaleX = gridCellRect.width().toFloat() / child.width
                child.scaleY = gridCellRect.height().toFloat() / child.height
            }
        }
    }

    private fun setGridDragTarget(target: GridTarget?) {
        val state = gridDragState
        if (state.target == target) return
        val host = state.gridHost ?: return
        val grid = state.grid ?: return
        val tracks = state.tracks ?: return
        host.overlay.remove(gridDropIndicator)
        state.placements?.let { previewGridKeys(host, tracks, it, reset = true) }
        state.target = target
        state.placements = null
        if (target == null) return onGridOverflowPreview(null)
        val changes = grid.placements(state.keyIndex, target.column, target.row, target.zone)
        val overflow = changes == null || grid.widthAfter(changes) > grid.settings.columns
        onGridOverflowPreview(overflow)
        if (changes != null) {
            val landing = changes[state.keyIndex] ?: return
            state.placements = changes
            previewGridKeys(host, tracks, changes, reset = false)
            tracks.bounds(landing, gridCellRect)
        }
        val color = context.settingsColor(if (overflow) androidx.appcompat.R.attr.colorError else android.R.attr.colorAccent)
        gridDropIndicator.apply {
            cornerRadius = context.dp(12).toFloat()
            setColor(ColorUtils.setAlphaComponent(color, if (overflow) 0 else 48))
            setStroke(context.dp(if (overflow) 3 else 2), color)
            setBounds(if (overflow) gridVisibleRect else gridCellRect)
        }
        host.overlay.add(gridDropIndicator)
    }

    private fun finishGridDrag(commit: Boolean) {
        val state = gridDragState
        if (!state.active) return
        val source = state.sourceView
        val rowIndex = state.rowIndex
        val keyIndex = state.keyIndex
        val target = state.target.takeIf { state.placements != null }
        val host = state.gridHost
        setGridDragTarget(null)
        source?.apply {
            alpha = 1f
            translationX = 0f
            translationY = 0f
            translationZ = 0f
            isPressed = false
        }
        host?.parent?.requestDisallowInterceptTouchEvent(false)
        state.active = false
        state.sourceView = null
        state.gridHost = null
        state.rowIndex = -1
        state.keyIndex = -1
        state.grid = null
        state.tracks = null
        if (commit && target != null && rowIndex in rows.indices && keyIndex >= 0) {
            listener.onGridDrop(rowIndex, keyIndex, target.column, target.row, target.zone)
        }
    }

    private fun buildDisplayRowForPreview(
        rowIndex: Int,
        baseRow: MutableList<MutableMap<String, Any?>>
    ): List<MutableMap<String, Any?>> {
        if (previewState.draggedKey == null || previewState.targetRow == -1 || previewState.targetIndex == -1) return baseRow
        if (previewState.targetRow == previewState.currentRow) return baseRow

        val draggedKey = previewState.draggedKey ?: return baseRow
        val display = baseRow.toMutableList()
        if (rowIndex == previewState.currentRow && previewState.currentIndex in display.indices) {
            display.removeAt(previewState.currentIndex)
        }
        if (rowIndex == previewState.targetRow) {
            val insertAt = previewState.targetIndex.coerceIn(0, display.size)
            display.add(insertAt, draggedKey)
        }
        return display
    }

    private fun resolveActualKeyIndex(rowIndex: Int, displayedIndex: Int): Int {
        if (previewState.draggedKey == null || previewState.targetRow == -1 || previewState.targetIndex == -1) return displayedIndex
        if (previewState.targetRow == previewState.currentRow) return displayedIndex
        if (rowIndex == previewState.targetRow && displayedIndex == previewState.targetIndex) {
            return -1
        }
        return displayedIndex
    }

    private fun clearCrossRowPreviewAndRefresh() {
        val rowsToRefresh = setOf(
            previewState.currentRow,
            previewState.targetRow
        ).filter { it in rows.indices }
        clearCrossRowPreview()
        rowsToRefresh.forEach { notifyItemChanged(it) }
    }

    private fun maybeMoveDraggedKeyAcrossRows(
        holder: RowViewHolder,
        dragView: View,
        currentRowIndex: Int,
        currentIndex: Int,
        touchRawX: Float?,
        touchRawY: Float?
    ) {
        if (rows.isEmpty() || currentRowIndex !in rows.indices) return
        val targetRowIndex = detectTargetRowIndex(holder, dragView, currentRowIndex, touchRawX, touchRawY)
        if (targetRowIndex == currentRowIndex) return

        val sourceRow = rows[currentRowIndex]
        if (currentIndex !in sourceRow.indices) return
        val rawX = touchRawX ?: run {
            val dragLoc = IntArray(2)
            dragView.getLocationOnScreen(dragLoc)
            dragLoc[0] + dragView.width / 2f
        }
        val rawY = touchRawY ?: run {
            val dragLoc = IntArray(2)
            dragView.getLocationOnScreen(dragLoc)
            dragLoc[1] + dragView.height / 2f
        }
        val safeInsertIndex = computeInsertIndexForRow(targetRowIndex, rawX, rawY, holder.keysFlow.width)
        moveAcrossRows(EditorKeyPosition(currentRowIndex, currentIndex), EditorKeyPosition(targetRowIndex, safeInsertIndex))
    }

    private fun moveAcrossRows(source: EditorKeyPosition, target: EditorKeyPosition) {
        val moved = LayoutKeyOperations.move(rows, source, target) {
            restoreSourceOrder()
            listener.onWeightConflict()
        } ?: return
        notifyItemChanged(source.row)
        notifyItemChanged(target.row)
        listener.onKeyMovedAcrossRows(source.row, source.key, target.row, moved.key)
    }

    /** The ordinary strip reorders live, even before the drag crosses into another row. */
    private fun restoreSourceOrder() {
        val row = rows.getOrNull(previewState.initialRow) ?: return
        val from = previewState.currentIndex
        val to = previewState.initialIndex
        if (from == to || to !in row.indices || row.getOrNull(from) !== previewState.draggedKey) return
        listener.onKeyPositionChanged(previewState.initialRow, from, to)
    }

    private fun updateCrossRowPreview(
        holder: RowViewHolder,
        dragView: View,
        currentRowIndex: Int,
        rawX: Float,
        rawY: Float
    ) {
        if (previewState.currentRow !in rows.indices || previewState.currentIndex !in rows[previewState.currentRow].indices) return
        val targetRowIndex = detectTargetRowIndex(
            holder = holder,
            dragView = dragView,
            currentRowIndex = currentRowIndex,
            touchRawX = rawX,
            touchRawY = rawY
        )
        if (targetRowIndex == currentRowIndex) {
            if (previewState.targetRow != -1) {
                val rowsToRefresh = setOf(previewState.targetRow).filter { it in rows.indices }
                previewState.targetRow = -1
                previewState.targetIndex = -1
                rowsToRefresh.forEach { notifyItemChanged(it) }
            }
            return
        }
        if (targetRowIndex !in rows.indices) return

        val safeTargetIndex = computeInsertIndexForRow(targetRowIndex, rawX, rawY, holder.keysFlow.width)
        val steppedTargetIndex = stepPreviewTargetIndex(targetRowIndex, safeTargetIndex)

        val previewChanged = previewState.targetRow != targetRowIndex || previewState.targetIndex != steppedTargetIndex
        if (!previewChanged) return

        val rowsToRefresh = setOf(
            previewState.targetRow,
            targetRowIndex
        ).filter { it in rows.indices }
        previewState.targetRow = targetRowIndex
        previewState.targetIndex = steppedTargetIndex
        rowsToRefresh.forEach { notifyItemChanged(it) }
    }

    private fun commitCrossRowPreviewIfNeeded(): Boolean {
        val sourceRowIndex = previewState.currentRow
        val sourceIndex = previewState.currentIndex
        val targetRowIndex = previewState.targetRow
        val targetIndex = previewState.targetIndex
        if (sourceRowIndex !in rows.indices || sourceIndex !in rows[sourceRowIndex].indices) return false
        if (targetRowIndex !in rows.indices || targetIndex < 0) return false
        if (sourceRowIndex == targetRowIndex) return false

        val safeTargetIndex = targetIndex.coerceIn(0, rows[targetRowIndex].size)
        moveAcrossRows(
            EditorKeyPosition(sourceRowIndex, sourceIndex),
            EditorKeyPosition(targetRowIndex, safeTargetIndex)
        )
        // The release was handled even if the row rejected the key's weight.
        return true
    }

    private fun clearCrossRowPreview() {
        previewState.initialRow = -1
        previewState.initialIndex = -1
        previewState.currentRow = -1
        previewState.currentIndex = -1
        previewState.targetRow = -1
        previewState.targetIndex = -1
        previewState.draggedKey = null
        previewState.lastStepAt = 0L
    }

    private fun detectTargetRowIndex(
        holder: RowViewHolder,
        dragView: View,
        currentRowIndex: Int,
        touchRawX: Float?,
        touchRawY: Float?
    ): Int {
        val rv = rowsRecyclerView ?: return currentRowIndex
        val rvLoc = IntArray(2)
        rv.getLocationOnScreen(rvLoc)
        val rawX = touchRawX ?: run {
            val dragLoc = IntArray(2)
            dragView.getLocationOnScreen(dragLoc)
            dragLoc[0] + dragView.width / 2f
        }
        val rawY = touchRawY ?: run {
            val dragLoc = IntArray(2)
            dragView.getLocationOnScreen(dragLoc)
            dragLoc[1] + dragView.height / 2f
        }
        val localX = rawX - rvLoc[0]
        val localY = rawY - rvLoc[1]

        val rowFromCenter = rv.findChildViewUnder(localX, localY)
            ?.let { rv.getChildViewHolder(it) as? RowViewHolder }
            ?.bindingAdapterPosition
            ?.takeIf { it in rows.indices }
        if (rowFromCenter != null) {
            return if (LayoutJsonUtils.isGridRow(rows[rowFromCenter])) currentRowIndex else rowFromCenter
        }

        val threshold = context.dp(12).toFloat()
        return when {
            dragView.y < -threshold -> nearestOrdinaryRow(currentRowIndex, -1)
            dragView.y + dragView.height > holder.keysFlow.height + threshold -> nearestOrdinaryRow(currentRowIndex, 1)
            else -> currentRowIndex
        }
    }

    private fun nearestOrdinaryRow(start: Int, step: Int): Int {
        var candidate = start + step
        while (candidate in rows.indices) {
            if (!LayoutJsonUtils.isGridRow(rows[candidate])) return candidate
            candidate += step
        }
        return start
    }

    private fun computeInsertIndexForRow(targetRowIndex: Int, rawX: Float, rawY: Float, fallbackFlowWidth: Int): Int {
        val targetRow = rows.getOrNull(targetRowIndex) ?: return 0
        if (LayoutJsonUtils.isGridRow(targetRow)) return 0
        val targetSize = targetRow.size
        if (targetSize == 0) return 0

        val targetHolder = rowsRecyclerView
            ?.findViewHolderForAdapterPosition(targetRowIndex) as? RowViewHolder
        val targetFlow = targetHolder?.keysFlow
        if (targetFlow != null && targetFlow.width > 0) {
            val flowLoc = IntArray(2)
            targetFlow.getLocationOnScreen(flowLoc)
            val localX = rawX - flowLoc[0]
            val localY = rawY - flowLoc[1]
            // Row actions live in the header; this flow contains only keys and the optional preview.
            val keyChildCount = targetFlow.childCount
            if (keyChildCount > 0) {
                val hasPreviewPlaceholder =
                    keyChildCount > targetSize && previewState.targetRow == targetRowIndex &&
                        previewState.targetRow != previewState.currentRow &&
                        previewState.targetIndex in 0..targetSize
                var dataIndexCursor = 0
                val keyChildren = mutableListOf<KeyChildInfo>()
                for (i in 0 until keyChildCount) {
                    if (hasPreviewPlaceholder && i == previewState.targetIndex) continue
                    val child = targetFlow.getChildAt(i) ?: continue
                    keyChildren.add(
                        KeyChildInfo(
                            dataIndex = dataIndexCursor,
                            centerX = child.x + child.width / 2f,
                            centerY = child.y + child.height / 2f,
                            height = child.height
                        )
                    )
                    dataIndexCursor++
                }
                if (keyChildren.isEmpty()) return 0

                // Match the visual line first (y), then compute insertion in that line by x.
                val anchor = keyChildren.minByOrNull { abs(it.centerY - localY) } ?: keyChildren.first()
                val lineThreshold = maxOf(anchor.height * 0.6f, context.dp(8).toFloat())
                val lineChildren = keyChildren.filter { abs(it.centerY - anchor.centerY) <= lineThreshold }
                    .sortedBy { it.centerX }

                val line = if (lineChildren.isNotEmpty()) lineChildren else keyChildren.sortedBy { it.centerX }
                for (childInfo in line) {
                    if (localX < childInfo.centerX) return childInfo.dataIndex
                }
                return (line.last().dataIndex + 1).coerceIn(0, targetSize)
            }
            val ratio = (localX / targetFlow.width).coerceIn(0f, 1f)
            return (ratio * (targetSize + 1)).toInt().coerceIn(0, targetSize)
        }

        return if (rawX < fallbackFlowWidth / 2f) 0 else targetSize
    }

    private fun stepPreviewTargetIndex(targetRowIndex: Int, rawTargetIndex: Int): Int {
        val targetSize = rows.getOrNull(targetRowIndex)?.size ?: return rawTargetIndex
        val boundedRaw = rawTargetIndex.coerceIn(0, targetSize)
        if (previewState.targetRow != targetRowIndex || previewState.targetIndex !in 0..targetSize) {
            previewState.lastStepAt = 0L
            return boundedRaw
        }
        val current = previewState.targetIndex
        val now = System.currentTimeMillis()
        if (now - previewState.lastStepAt < CROSS_ROW_STEP_DELAY_MS) return current
        previewState.lastStepAt = now
        return when {
            boundedRaw > current -> (current + 1).coerceAtMost(boundedRaw)
            boundedRaw < current -> (current - 1).coerceAtLeast(boundedRaw)
            else -> current
        }.coerceIn(0, targetSize)
    }

    override fun getItemCount(): Int = rows.size + 1  // +1 for add row button

    /**
     * Build key display label
     */
    internal fun buildKeyLabel(key: Map<String, Any?>): String {
        val type = key["type"] as? String ?: "?"
        return when (type) {
            "AlphabetKey" -> {
                val main = key["main"] as? String ?: ""
                // 与运行时渲染一致：显式设置的显示文本优先，**哪怕与主字符相同**（那就表示
                // 键面恒定显示该大小写）。只有「为空 / 缺失」才算未设置，回落到主字符。
                // 显示文本若按子模式分组，这里没有子模式上下文，取 "default" 项。
                val displayText = when (val raw = key["displayText"]) {
                    is String -> raw.takeIf { it.isNotEmpty() }
                    is Map<*, *> -> (raw["default"] as? String)?.takeIf { it.isNotEmpty() }
                    else -> null
                }
                (displayText ?: main).ifEmpty { "?" }
            }
            "CapsKey" -> context.getString(R.string.text_keyboard_layout_key_label_caps)
            "LayoutSwitchKey" -> {
                val label = key["label"] as? String ?: "?123"
                label
            }
            "CommaKey" -> ","
            "LanguageKey" -> context.getString(R.string.text_keyboard_layout_key_label_lang)
            "SpaceKey" -> context.getString(R.string.text_keyboard_layout_key_label_space)
            "SymbolKey" -> key["label"] as? String ?: "."
            "ReturnKey" -> context.getString(R.string.text_keyboard_layout_key_label_enter)
            "BackspaceKey" -> "⌫"
            "NumPadKey" -> key["label"] as? String ?: "0"
            "MiniSpaceKey" -> context.getString(R.string.text_keyboard_layout_key_label_minispace)
            "PlaceholderKey" -> {
                // 与运行时渲染一致：空字符就是"完全空白"，列表里要给一个可见的占位符号，
                // 否则这一格在编辑器里看起来像"少了一个键"，用户会以为自己删错了。
                val main = key["main"] as? String
                val alt = key["alt"] as? String
                val text = listOfNotNull(main, alt).firstOrNull { !it.isNullOrEmpty() }
                text ?: context.getString(R.string.text_keyboard_layout_key_label_placeholder)
            }
            "StickyModifierKey" -> {
                (key["label"] as? String)?.takeIf { it.isNotEmpty() }
                    ?: StickyModifier.fromJson(key["modifier"] as? String)?.defaultLabel
                    ?: type
            }
            "MacroKey" -> {
                // 与运行时渲染一致：显式设置的 displayText 优先，未设置时回落到 label。
                // displayText 若是按子模式分组的 Map，这里没有子模式上下文，取 "default" 项。
                val label = (key["label"] as? String).orEmpty()
                val displayText = when (val raw = key["displayText"]) {
                    is String -> raw
                    is Map<*, *> -> raw["default"] as? String
                    else -> null
                }
                displayText?.takeIf { it.isNotEmpty() } ?: label.ifEmpty {
                    if (LayoutJsonUtils.hasGridDimensions(key)) context.getString(R.string.structure_grid_unlabeled_key)
                    else "M"
                }
            }
            else -> type
        }
    }

    /**
     * Check if touch point is on any child view
     */
    private fun ViewGroup.isTouchOnAnyChild(x: Float, y: Float): Boolean {
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            if (x >= child.left && x < child.right && y >= child.top && y < child.bottom) {
                return true
            }
        }
        return false
    }

    /**
     * Row ViewHolder
     */
    data class RowViewHolder(
        val container: ViewGroup,
        val dragHandle: View,
        val keysFlow: ViewGroup,
        val rowScroll: HorizontalScrollView,
        val gridScroll: HorizontalScrollView,
        val gridHost: GridLayout,
        val addKeyButton: View,
        val moveUpButton: View,
        val moveDownButton: View,
        val editButton: View,
        val rowLabel: TextView,
        val rowSummary: TextView
    ) : RecyclerView.ViewHolder(container) {
        internal var boundRow: List<Map<String, Any?>>? = null
        private val cardBackground = (container as? MaterialCardView)?.cardBackgroundColor

        /** Highlight a dragged row without replacing MaterialCardView's shaped background. */
        fun setDragging(dragging: Boolean) {
            val card = container as? MaterialCardView ?: return
            if (dragging) {
                // Ripple colors are translucent and expose CardView's inset background.
                card.setCardBackgroundColor(card.context.settingsColor(com.google.android.material.R.attr.colorSurfaceContainerHighest))
            } else {
                cardBackground?.let(card::setCardBackgroundColor)
            }
        }
    }

    /**
     * Add row ViewHolder
     */
    data class AddRowViewHolder(
        val container: LinearLayout,
        val addRowButton: TextView,
        val addGridButton: TextView
    ) : RecyclerView.ViewHolder(container)
}
