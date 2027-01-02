/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import android.app.Activity
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.behavior.DraggableFlowLayout
import org.fcitx.fcitx5.android.ui.main.settings.behavior.adapter.KeyboardLayoutAdapter
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import splitties.dimensions.dp

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class KeyboardGridStructureTest {
    private fun page(block: (Activity) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java)
        controller.get().setTheme(R.style.Theme_FcitxSettings_Base_Light)
        controller.setup()
        try {
            block(controller.get())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun attachedGridShowsCrossRowAndColumnKeyAndRoutesKeyAndEmptySlotClicks() = page { activity ->
        val callbacks = mutableListOf<String>()
        val listener = object : NoOpListener() {
            override fun onKeyClick(rowIndex: Int, keyIndex: Int) {
                callbacks += "key:$rowIndex:$keyIndex"
            }

            override fun onGridSlotClick(rowIndex: Int, column: Int, row: Int) {
                callbacks += "slot:$rowIndex:$column:$row"
            }
        }
        val row = mutableListOf(
            gridKey("Tall wide key", columns = 3, rows = 2, column = 0, row = 0, columnSpan = 2, rowSpan = 2,
                rowHeights = listOf(1f, 2f)),
            gridKey("Upper right", columns = 3, rows = 2, column = 2, row = 0,
                rowHeights = listOf(1f, 2f))
        )
        val recycler = recycler(activity, mutableListOf(row), listener)
        activity.setContentView(recycler)
        layout(recycler, activity.dp(720), activity.dp(1100))

        val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        assertTrue(holder.itemView.isAttachedToWindow)
        assertEquals(View.GONE, holder.keysFlow.visibility)
        assertEquals(View.VISIBLE, holder.gridScroll.visibility)
        assertEquals(View.VISIBLE, holder.gridHost.visibility)
        assertTrue(holder.gridHost.isShown)
        assertEquals(3, holder.gridHost.childCount)

        val spanningKey = holder.gridHost.getChildAt(0) as TextView
        assertEquals(activity.getString(R.string.structure_grid_span, 2, 2), spanningKey.text.lines().last())
        assertTrue(spanningKey.contentDescription.contains("Tall wide key"))
        val upperRightKey = holder.gridHost.getChildAt(1) as TextView
        val emptySlot = (0 until holder.gridHost.childCount)
            .map(holder.gridHost::getChildAt)
            .filterIsInstance<TextView>()
            .single { it.text == "+" }
        assertTrue(spanningKey.width > upperRightKey.width)
        assertTrue(spanningKey.height > upperRightKey.height)
        assertTrue(emptySlot.isShown)
        assertTrue(upperRightKey.width > 0 && upperRightKey.height > 0)
        assertEquals(upperRightKey.top, spanningKey.top)
        assertEquals(upperRightKey.left, emptySlot.left)
        assertEquals(upperRightKey.width, emptySlot.width)
        assertEquals(2f, emptySlot.height.toFloat() / upperRightKey.height, 0.1f)
        assertTrue(spanningKey.right <= emptySlot.left)
        assertTrue(upperRightKey.bottom <= emptySlot.top)
        assertEquals(emptySlot.bottom, spanningKey.bottom)

        assertTrue(spanningKey.performClick())
        assertTrue(emptySlot.performClick())
        assertEquals(listOf("key:0:0", "slot:0:2:1"), callbacks)
    }

    @Test fun rowAndGridShareCompactCellSizeAndKeepDetailsOnSeparateLines() = page { activity ->
        val row = MutableList(10) { mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to "q") }
        val grid = MutableList(48) { gridKey("Q", columns = 48, rows = 1, column = it, row = 0) }
        val recycler = recycler(activity, mutableListOf(row, grid), NoOpListener())
        activity.setContentView(recycler)
        layout(recycler, activity.dp(360), activity.dp(800))
        val first = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        val second = recycler.findViewHolderForAdapterPosition(1) as KeyboardLayoutAdapter.RowViewHolder
        val letter = first.keysFlow.getChildAt(0) as TextView
        val macro = second.gridHost.getChildAt(0) as TextView
        assertEquals(activity.dp(48), macro.width)
        assertEquals(macro.width, letter.width)
        assertEquals(macro.height, letter.height)
        assertEquals(first.keysFlow.getChildAt(1).left, second.gridHost.getChildAt(1).left)
        assertTrue(second.gridHost.getChildAt(5).right <= second.gridScroll.width)
        assertEquals(listOf("q", activity.getString(R.string.text_keyboard_layout_key_type_alphabet), "0.1"),
            letter.text.lines())
        assertEquals(listOf("Q", activity.getString(R.string.text_keyboard_layout_key_type_macro)), macro.text.lines())
    }

    @Test fun unlabeledGridMacroIsDistinctFromAnEmptySlotAndAnActualLetterM() = page { activity ->
        val blank = gridKey("", columns = 3, rows = 1, column = 0, row = 0).apply {
            put("tap", mapOf("macro" to listOf(mapOf("type" to "text", "text" to "q"))))
        }
        val row = mutableListOf(blank, gridKey("M", columns = 3, rows = 1, column = 1, row = 0))
        val recycler = recycler(activity, mutableListOf(row), NoOpListener())
        activity.setContentView(recycler)
        layout(recycler, activity.dp(360), activity.dp(800))
        val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        val grid = holder.gridHost
        val marker = activity.getString(R.string.structure_grid_unlabeled_key)
        assertEquals(listOf(marker, "M", "+"), (0..2).map { (grid.getChildAt(it) as TextView).text.lines().first() })
        assertTrue(grid.getChildAt(0).contentDescription.contains(marker))
        assertEquals("", blank["label"])
    }

    @Test fun attachedHolderRebindsLargeGridToSmallGridAndThenOrdinaryRow() = page { activity ->
        val initial = mutableListOf(gridKey("Large grid", columns = 5, rows = 3, column = 0, row = 0))
        val rows = mutableListOf(initial)
        val clicks = mutableListOf<Pair<Int, Int>>()
        val recycler = recycler(activity, rows, object : NoOpListener() {
            override fun onKeyClick(rowIndex: Int, keyIndex: Int) {
                clicks += rowIndex to keyIndex
            }
        })
        activity.setContentView(recycler)
        layout(recycler, activity.dp(720), activity.dp(1100))
        val originalHolder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        assertTrue(originalHolder.itemView.isAttachedToWindow)
        assertEquals(15, originalHolder.gridHost.childCount)

        rows[0] = mutableListOf(gridKey("Small grid", columns = 2, rows = 1, column = 0, row = 0))
        recycler.adapter!!.notifyItemChanged(0)
        layout(recycler, activity.dp(720), activity.dp(1100))
        val smallHolder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        assertSame(originalHolder, smallHolder)
        assertEquals(View.VISIBLE, smallHolder.gridScroll.visibility)
        assertEquals(2, smallHolder.gridHost.columnCount)
        assertEquals(1, smallHolder.gridHost.rowCount)
        assertEquals(2, smallHolder.gridHost.childCount)
        assertTrue(smallHolder.gridHost.getChildAt(0).contentDescription.contains("Small grid"))

        rows[0] = mutableListOf(
            mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to "q"),
            mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to "w")
        )
        recycler.adapter!!.notifyItemChanged(0)
        layout(recycler, activity.dp(720), activity.dp(1100))
        val ordinaryHolder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        assertSame(originalHolder, ordinaryHolder)
        assertEquals(View.VISIBLE, ordinaryHolder.keysFlow.visibility)
        assertEquals(View.GONE, ordinaryHolder.gridScroll.visibility)
        assertEquals(2, ordinaryHolder.keysFlow.childCount)
        assertEquals("0.1", (ordinaryHolder.keysFlow.getChildAt(0) as TextView).text.lines().last())
        assertFalse(ordinaryHolder.keysFlow.getChildAt(0) is MaterialButton)
        assertEquals("q", (ordinaryHolder.keysFlow.getChildAt(0) as TextView).text.lines().first())
        assertEquals("w", (ordinaryHolder.keysFlow.getChildAt(1) as TextView).text.lines().first())
        assertTrue(ordinaryHolder.keysFlow.getChildAt(1).performClick())
        assertEquals(listOf(0 to 1), clicks)
    }

    @Test fun appendingAndRemovingATrailingGridUpdatesThePreviousRowsMoveButton() = page { activity ->
        val ordinary = mutableListOf(mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to "a"))
        val rows = mutableListOf(ordinary)
        val recycler = recycler(activity, rows, NoOpListener())
        val adapter = recycler.adapter as KeyboardLayoutAdapter
        activity.setContentView(recycler)
        fun downVisibility(): Int {
            layout(recycler, activity.dp(360), activity.dp(800))
            val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
            return holder.moveDownButton.visibility
        }
        assertEquals(View.GONE, downVisibility())
        rows.add(mutableListOf(gridKey("A", columns = 1, rows = 1, column = 0, row = 0)))
        adapter.notifyRowInserted(1)
        assertEquals(View.VISIBLE, downVisibility())
        rows.removeAt(1)
        adapter.notifyRowRemoved(1)
        assertEquals(View.GONE, downVisibility())
    }

    @Test fun objectRowLabelsUseSourceWeightsAndWidthsShareTheRemainder() = page { activity ->
        val row = mutableListOf(
            mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to "a"),
            mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to "b", "weight" to 2f),
            mutableMapOf<String, Any?>("type" to "SpaceKey", "weight" to "auto")
        )
        LayoutJsonUtils.setRowMetadata(row, mapOf("objectForm" to true, "totalWeight" to 10))
        val recycler = recycler(activity, mutableListOf(row), NoOpListener())
        activity.setContentView(recycler)
        layout(recycler, activity.dp(360), activity.dp(800))
        val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        val chips = row.indices.map { holder.keysFlow.getChildAt(it) as TextView }
        assertEquals(listOf("1", "2.0", "auto"), chips.map { it.text.lines().last() })
        assertEquals(chips[0].width * 2, chips[1].width)
        assertEquals(chips[0].width * 7, chips[2].width)
        assertTrue(holder.rowScroll.canScrollHorizontally(1))
    }

    @Test fun ordinaryStripReleasesLongPressWithoutAnyMoveAndCancelsCrossRowDrop() = page { activity ->
        val rows = mutableListOf("a", "b").map { main ->
            mutableListOf(mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to main))
        }.toMutableList()
        val recycler = recycler(activity, rows, NoOpListener())
        activity.setContentView(recycler)
        layout(recycler, activity.dp(360), activity.dp(800))
        fun flowAt(index: Int) = (recycler.findViewHolderForAdapterPosition(index)
            as KeyboardLayoutAdapter.RowViewHolder).keysFlow as DraggableFlowLayout
        val flow = flowAt(0)
        val chip = flow.getChildAt(0)
        val origin = IntArray(2).also(flow::getLocationOnScreen)
        val other = IntArray(2).also(flowAt(1)::getLocationOnScreen)
        val down = SystemClock.uptimeMillis()
        fun dispatch(action: Int, offset: Int = 0) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                origin[0] + chip.width / 2f, origin[1] + offset + chip.height / 2f, 0)
            event.offsetLocation(-origin[0].toFloat(), -origin[1].toFloat())
            try {
                flow.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        dispatch(MotionEvent.ACTION_DOWN)
        assertTrue(chip.performLongClick())
        assertTrue(flow.isDragging)
        dispatch(MotionEvent.ACTION_UP)
        assertFalse(flow.isDragging)
        dispatch(MotionEvent.ACTION_DOWN)
        assertTrue(chip.performLongClick())
        dispatch(MotionEvent.ACTION_MOVE, other[1] - origin[1])
        dispatch(MotionEvent.ACTION_CANCEL, other[1] - origin[1])
        assertFalse(flow.isDragging)
        assertEquals(listOf("a", "b"), rows.map { it.single()["main"] })
    }

    @Test fun cancellingOrRejectingACrossRowDragRestoresTheOriginalOrder() = page { activity ->
        val source = mutableListOf(
            mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to "q"),
            mutableMapOf<String, Any?>("type" to "SpaceKey", "weight" to "auto")
        )
        LayoutJsonUtils.setRowMetadata(source, mapOf("objectForm" to true, "totalWeight" to 3))
        val target = mutableListOf(mutableMapOf<String, Any?>("type" to "ReturnKey"))
        val rows = mutableListOf(source, target)
        val before = rows.map { keys -> keys.map { it.toMap() } }
        var conflicts = 0
        val recycler = recycler(activity, rows, object : NoOpListener() {
            override fun onKeyPositionChanged(rowIndex: Int, from: Int, to: Int) {
                val slot = if (from < to) to + 1 else to
                LayoutKeyOperations.move(rows, EditorKeyPosition(rowIndex, from), EditorKeyPosition(rowIndex, slot))
            }

            override fun onWeightConflict() { conflicts++ }
        })
        activity.setContentView(recycler)
        for (release in listOf(MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP)) {
            layout(recycler, activity.dp(360), activity.dp(800))
            val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
            val other = recycler.findViewHolderForAdapterPosition(1) as KeyboardLayoutAdapter.RowViewHolder
            val flow = holder.keysFlow as DraggableFlowLayout
            val origin = IntArray(2).also(flow::getLocationOnScreen)
            val destination = IntArray(2).also(other.keysFlow::getLocationOnScreen)
            val time = SystemClock.uptimeMillis()
            fun touch(action: Int, x: Float, y: Float) {
                val event = MotionEvent.obtain(time, time, action, x, y, 0)
                event.offsetLocation(-origin[0].toFloat(), -origin[1].toFloat())
                try { flow.onTouchEvent(event) } finally { event.recycle() }
            }
            flow.startDragForView(flow.getChildAt(1))
            touch(MotionEvent.ACTION_MOVE, origin[0] - 1f, origin[1] + flow.height / 2f)
            assertEquals("SpaceKey", source.first()["type"])
            touch(release, destination[0] + 10f, destination[1] + other.keysFlow.height / 2f)
            assertEquals(before, rows)
        }
        assertEquals(1, conflicts)
    }

    @Test fun gridDragCommitsTheReleaseSlotEvenWhenTheLastMoveWasElsewhere() = page { activity ->
        val callbacks = mutableListOf<String>()
        val listener = object : NoOpListener() {
            override fun onGridDrop(rowIndex: Int, keyIndex: Int, column: Int, row: Int, zone: GridDropZone) {
                callbacks += "drop:$rowIndex:$keyIndex:$column:$row:$zone"
            }

            override fun onKeyClick(rowIndex: Int, keyIndex: Int) {
                callbacks += "key:$rowIndex:$keyIndex"
            }
        }
        val row = mutableListOf(gridKey("Move", columns = 20, rows = 1, column = 0, row = 0))
        val recycler = recycler(activity, mutableListOf(row), listener)
        activity.setContentView(recycler)
        layout(recycler, activity.dp(720), activity.dp(1100))
        val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        val source = holder.gridHost.getChildAt(0)
        val firstSlot = holder.gridHost.getChildAt(1)
        val secondSlot = holder.gridHost.getChildAt(2)
        GridDrag(source).apply {
            touch(MotionEvent.ACTION_MOVE, firstSlot)
            assertTrue(callbacks.isEmpty())
            touch(MotionEvent.ACTION_UP, secondSlot, x = 0.95f)
        }
        assertEquals(listOf("drop:0:0:2:0:CENTER"), callbacks)
        GridDrag(source).apply {
            touch(MotionEvent.ACTION_MOVE, firstSlot)
            touch(MotionEvent.ACTION_UP, holder.gridHost.getChildAt(19))
        }
        assertEquals(listOf("drop:0:0:2:0:CENTER"), callbacks)
        assertEquals(0f, source.translationX, 0f)
        assertEquals(1f, source.alpha, 0f)
        assertFalse(firstSlot.isPressed || secondSlot.isPressed)
    }

    @Test fun dragShowsTheWholeReorderBeforeReleaseAndOnlySwapsInSwapMode() = page { activity ->
        val drops = mutableListOf<Pair<Int, GridDropZone>>()
        val listener = object : NoOpListener() {
            var swap = false
            override fun swapGridKeys() = swap

            override fun onGridDrop(rowIndex: Int, keyIndex: Int, column: Int, row: Int, zone: GridDropZone) {
                drops += column to zone
            }
        }
        val row = mutableListOf(
            gridKey("A", columns = 4, rows = 1, column = 0, row = 0),
            gridKey("B", columns = 4, rows = 1, column = 1, row = 0),
            gridKey("C", columns = 4, rows = 1, column = 2, row = 0, columnSpan = 2)
        )
        val recycler = recycler(activity, mutableListOf(row), listener)
        activity.setContentView(recycler)
        layout(recycler, activity.dp(360), activity.dp(800))
        val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        val source = holder.gridHost.getChildAt(0)
        val middle = holder.gridHost.getChildAt(1)
        val wide = holder.gridHost.getChildAt(2)
        GridDrag(source).apply {
            touch(MotionEvent.ACTION_MOVE, wide)
            assertEquals(source.left.toFloat(), middle.x, 0f)
            assertEquals(middle.left.toFloat(), wide.x, 0f)
            assertEquals(listOf(0, 1, 2), row.map { it["column"] })
            assertTrue(drops.isEmpty())
            touch(MotionEvent.ACTION_UP, wide, x = 0.95f)
        }
        assertEquals(0f, middle.translationX, 0f)
        assertEquals(0f, wide.translationX, 0f)
        GridDrag(source).apply {
            touch(MotionEvent.ACTION_MOVE, wide, x = 0.95f)
            assertTrue(middle.translationX < 0f)
            assertTrue(wide.translationX < 0f)
            touch(MotionEvent.ACTION_CANCEL, wide)
        }
        assertEquals(listOf(2 to GridDropZone.RIGHT), drops)
        assertEquals(0f, middle.translationX, 0f)
        assertEquals(0f, wide.translationX, 0f)
        listener.swap = true
        GridDrag(source).apply {
            touch(MotionEvent.ACTION_MOVE, wide)
            assertEquals(0f, middle.translationX, 0f)
            assertEquals(source.width.toFloat(), wide.width * wide.scaleX, 0.01f)
            touch(MotionEvent.ACTION_UP, wide)
        }
        assertEquals(listOf(2 to GridDropZone.RIGHT, 2 to GridDropZone.CENTER), drops)
        assertEquals(1f, wide.scaleX, 0f)
        assertEquals(0f, source.translationX, 0f)
        assertEquals(1f, source.alpha, 0f)
    }

    @Test fun draggingAcrossAnOverflowingSlotRestoresTheLastPreviewAndRecovers() = page { activity ->
        val drops = mutableListOf<Pair<Int, Int>>()
        val previews = mutableListOf<Boolean?>()
        val listener = object : NoOpListener() {
            override fun onGridDrop(rowIndex: Int, keyIndex: Int, column: Int, row: Int, zone: GridDropZone) {
                drops += column to row
            }
        }
        val row = mutableListOf(gridKey("Tall", columns = 2, rows = 2, column = 0, row = 0,
            rowSpan = 2, rowHeights = listOf(1f, 2f)))
        val recycler = recycler(activity, mutableListOf(row), listener)
        (recycler.adapter as KeyboardLayoutAdapter).onGridOverflowPreview = { previews += it }
        activity.setContentView(recycler)
        layout(recycler, activity.dp(360), activity.dp(800))
        val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        val source = holder.gridHost.getChildAt(0)
        val top = holder.gridHost.getChildAt(1)
        val bottom = holder.gridHost.getChildAt(2)
        GridDrag(source).apply {
            touch(MotionEvent.ACTION_MOVE, top)
            assertEquals(0f, top.alpha, 0f)
            assertEquals(0f, bottom.alpha, 0f)
            touch(MotionEvent.ACTION_MOVE, bottom)
            assertEquals(1f, top.alpha, 0f)
            assertEquals(1f, bottom.alpha, 0f)
            touch(MotionEvent.ACTION_UP, bottom)
        }
        assertTrue(drops.isEmpty())
        assertEquals(listOf(false, true, null), previews)
        previews.clear()
        GridDrag(source).apply {
            touch(MotionEvent.ACTION_MOVE, bottom)
            touch(MotionEvent.ACTION_MOVE, top)
            assertEquals(0f, bottom.alpha, 0f)
            touch(MotionEvent.ACTION_UP, top)
        }
        assertEquals(listOf(1 to 0), drops)
        assertEquals(listOf(true, false, null), previews)
        assertEquals(1f, top.alpha, 0f)
        assertEquals(1f, bottom.alpha, 0f)
    }

    @Test fun sameRowDragMovesInterveningNarrowKeysAndCanTargetTheirIndividualRows() = page { activity ->
        val row = mutableListOf(
            gridKey("Q", columns = 7, rows = 4, column = 0, row = 0, columnSpan = 3, rowSpan = 3),
            gridKey("W", columns = 7, rows = 4, column = 4, row = 0, columnSpan = 3, rowSpan = 3)
        )
        for (y in 0..2) row += gridKey("", columns = 7, rows = 4, column = 3, row = y)
        val drops = mutableListOf<Pair<Int, Int>>()
        val recycler = recycler(activity, mutableListOf(row), object : NoOpListener() {
            override fun onGridDrop(rowIndex: Int, keyIndex: Int, column: Int, row: Int, zone: GridDropZone) {
                drops += column to row
            }
        })
        activity.setContentView(recycler)
        layout(recycler, activity.dp(720), activity.dp(1100))
        val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        val host = holder.gridHost
        val source = host.getChildAt(0)
        GridDrag(source).apply {
            touch(MotionEvent.ACTION_MOVE, host.getChildAt(1))
            for (i in 2..4) {
                assertEquals(source.left.toFloat(), host.getChildAt(i).x, 0f)
                assertEquals(0f, host.getChildAt(i).translationY, 0f)
            }
            touch(MotionEvent.ACTION_UP, host.getChildAt(3))
        }
        assertEquals(listOf(3 to 1), drops)
    }

    @Test fun overflowStaysOnTheSameLineAndOnlyThePendingGridAcceptsKeyTapsAndDrags() = page { activity ->
        val row = mutableListOf(
            gridKey("A", columns = 3, rows = 2, column = 0, row = 0),
            gridKey("B", columns = 3, rows = 2, column = 0, row = 1),
            gridKey("C", columns = 3, rows = 2, column = 1, row = 1),
            gridKey("D", columns = 3, rows = 2, column = 2, row = 1)
        )
        var geometry = checkNotNull(KeyboardGridOperations.grid(row))
        val ordinary = mutableListOf(mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to "q"))
        val other = mutableListOf(gridKey("E", columns = 1, rows = 1, column = 0, row = 0))
        val previews = mutableListOf<Boolean?>()
        val clicks = mutableListOf<String>()
        val recycler = recycler(activity, mutableListOf(row, ordinary, other), object : NoOpListener() {
            override fun onGridDrop(rowIndex: Int, keyIndex: Int, column: Int, row: Int, zone: GridDropZone) {
                geometry = checkNotNull(geometry.moved(keyIndex, column, row, zone))
            }

            override fun onKeyClick(rowIndex: Int, keyIndex: Int) { clicks += "key:$rowIndex:$keyIndex" }
            override fun onEditRowClick(rowIndex: Int) { clicks += "edit" }
            override fun onGridSlotClick(rowIndex: Int, column: Int, row: Int) { clicks += "slot" }
        })
        val adapter = recycler.adapter as KeyboardLayoutAdapter
        adapter.onGridOverflowPreview = { previews += it }
        activity.setContentView(recycler)
        layout(recycler, activity.dp(720), activity.dp(1100))
        fun holder(index: Int) = recycler.findViewHolderForAdapterPosition(index) as KeyboardLayoutAdapter.RowViewHolder
        val host = holder(0).gridHost
        val first = host.getChildAt(1)
        val last = host.getChildAt(3)
        GridDrag(host.getChildAt(0)).apply {
            touch(MotionEvent.ACTION_MOVE, first)
            assertEquals(host.getChildAt(2).left.toFloat(), first.x, 0f)
            assertTrue(last.x > last.left)
            assertEquals(0f, last.translationY, 0f)
            touch(MotionEvent.ACTION_MOVE, last, x = 2f)
            assertEquals(0f, last.translationX, 0f)
            touch(MotionEvent.ACTION_UP, first)
        }
        assertEquals(listOf(true, null, true, null), previews)
        assertTrue(geometry.overflow)
        adapter.pendingGrid = 0 to geometry
        adapter.notifyRowChanged(0)
        layout(recycler, activity.dp(720), activity.dp(1100))
        assertEquals(4, host.columnCount)
        assertEquals(7, host.childCount) // Four keys and three slots inside the configured width.
        assertEquals(activity.getString(R.string.layout_editor_grid_overflow), holder(0).rowSummary.text)
        val pushed = host.getChildAt(3)
        val hole = host.getChildAt(4)
        assertTrue(pushed.left > host.getChildAt(2).right)
        assertEquals(host.getChildAt(2).top, pushed.top)
        assertEquals(3, geometry.owner(3, 1))
        pushed.performClick()
        host.getChildAt(0).performClick()
        assertEquals(listOf("key:0:3", "key:0:0"), clicks)
        clicks.clear()
        assertFalse(hole.isEnabled)
        hole.performClick()
        holder(0).rowLabel.performClick()
        holder(1).rowLabel.performClick()
        val ordinaryKey = holder(1).keysFlow.getChildAt(0)
        ordinaryKey.performClick()
        assertFalse(ordinaryKey.performLongClick())
        val otherGridKey = holder(2).gridHost.getChildAt(0)
        otherGridKey.performClick()
        assertFalse(otherGridKey.performLongClick())
        assertTrue(clicks.isEmpty())

        previews.clear()
        GridDrag(pushed).apply {
            touch(MotionEvent.ACTION_MOVE, hole)
            assertEquals(0f, hole.alpha, 0f)
            host.getChildAt(0).performClick()
            assertTrue(clicks.isEmpty())
            touch(MotionEvent.ACTION_CANCEL, hole)
        }
        assertEquals(listOf(false, null), previews)
        assertTrue(geometry.overflow)
        assertEquals(1f, hole.alpha, 0f)
        GridDrag(pushed).touch(MotionEvent.ACTION_UP, hole)
        assertFalse(geometry.overflow)
        assertEquals(3, geometry.owner(0, 0))
        assertEquals(0, row.first()["row"])
        adapter.pendingGrid = null
        ordinaryKey.performClick()
        assertEquals(listOf("key:1:0"), clicks)
    }

    @Test fun gridChipKeepsParentUntilSwipeLeavesTouchSlop() = page { activity ->
        val row = mutableListOf(gridKey("Hold", columns = 2, rows = 1, column = 0, row = 0))
        val recycler = recycler(activity, mutableListOf(row), NoOpListener())
        activity.setContentView(recycler)
        layout(recycler, activity.dp(720), activity.dp(1100))
        val holder = recycler.findViewHolderForAdapterPosition(0) as KeyboardLayoutAdapter.RowViewHolder
        val source = holder.gridHost.getChildAt(0)
        val parent = object : FrameLayout(activity) {
            var lastDisallow: Boolean? = null

            override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
                lastDisallow = disallowIntercept
            }
        }
        (source.parent as ViewGroup).removeView(source)
        parent.addView(source, FrameLayout.LayoutParams(source.width, source.height))
        source.layout(0, 0, source.width, source.height)

        val downTime = SystemClock.uptimeMillis()
        fun dispatch(action: Int, x: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, 10f, 0)
            try {
                source.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }

        dispatch(MotionEvent.ACTION_DOWN, source.width / 2f)
        assertEquals(true, parent.lastDisallow)
        dispatch(MotionEvent.ACTION_MOVE, source.width / 2f + 1f)
        assertEquals(true, parent.lastDisallow)
        dispatch(MotionEvent.ACTION_MOVE, source.width / 2f + 100f)
        assertEquals(false, parent.lastDisallow)
        dispatch(MotionEvent.ACTION_UP, source.width / 2f + 100f)
    }

    private class GridDrag(private val source: View) {
        private val downTime = SystemClock.uptimeMillis()

        init {
            touch(MotionEvent.ACTION_DOWN, source)
            assertTrue(source.performLongClick())
        }

        fun touch(action: Int, at: View, x: Float = 0.5f) {
            // Aim at the original track even after a neighbour has moved or resized.
            val target = IntArray(2).also((at.parent as View)::getLocationOnScreen)
            val origin = IntArray(2).also(source::getLocationOnScreen)
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
                target[0] + at.left + at.width * x, target[1] + at.top + at.height / 2f, 0)
            try {
                event.offsetLocation(-origin[0].toFloat(), -origin[1].toFloat())
                assertTrue(source.dispatchTouchEvent(event))
            } finally {
                event.recycle()
            }
        }
    }

    private fun recycler(
        activity: Activity,
        rows: MutableList<MutableList<MutableMap<String, Any?>>>,
        listener: KeyboardLayoutAdapter.Listener
    ) = RecyclerView(activity).apply {
        layoutManager = LinearLayoutManager(activity)
        itemAnimator = null
        adapter = KeyboardLayoutAdapter(activity, rows, listener).also { it.setupRowDragTrigger(this, null) }
    }

    private fun layout(recycler: RecyclerView, width: Int, height: Int) {
        recycler.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        recycler.layout(0, 0, width, height)
    }

    private fun gridKey(
        label: String,
        columns: Int,
        rows: Int,
        column: Int,
        row: Int,
        columnSpan: Int = 1,
        rowSpan: Int = 1,
        rowHeights: List<Float> = emptyList()
    ) = mutableMapOf<String, Any?>(
        "type" to "MacroKey",
        "label" to label,
        "gridColumns" to columns,
        "gridRows" to rows,
        "column" to column,
        "row" to row,
        "columnSpan" to columnSpan,
        "rowSpan" to rowSpan,
        "gridRowHeights" to rowHeights
    )

    private open class NoOpListener : KeyboardLayoutAdapter.Listener {
        override fun onKeyClick(rowIndex: Int, keyIndex: Int) {}
        override fun onAddKeyClick(rowIndex: Int) {}
        override fun onDeleteRowClick(rowIndex: Int) {}
        override fun onEditRowClick(rowIndex: Int) {}
        override fun onMoveRowUpClick(rowIndex: Int) {}
        override fun onMoveRowDownClick(rowIndex: Int) {}
        override fun onAddRowClick() {}
        override fun onRowPositionChanged(from: Int, to: Int) {}
        override fun onRowDragEnded() {}
        override fun onKeyPositionChanged(rowIndex: Int, from: Int, to: Int) {}
        override fun onKeyDragEnded(rowIndex: Int) {}
        override fun onKeyMovedAcrossRows(fromRow: Int, fromIndex: Int, toRow: Int, toIndex: Int) {}
    }
}
