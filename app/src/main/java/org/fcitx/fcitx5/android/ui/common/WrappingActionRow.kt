/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.common

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import kotlin.math.max

/** Keeps whole actions reachable at narrow widths and large font scales. */
open class WrappingActionRow @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {
    private data class Row(val children: List<View>, val width: Int, val height: Int)
    private val rows = mutableListOf<Row>()
    private val gap = (8 * resources.displayMetrics.density).toInt()
    /** Form actions keep END alignment; compact choices may opt into START. */
    var gravity: Int = Gravity.END
        set(value) {
            if (field != value) { field = value; requestLayout() }
        }
    /** Align controls to the leading edge instead of using [gravity]. */
    var startAligned = false
        set(value) { if (field != value) { field = value; requestLayout() } }
    /** Give actions equal columns, reducing the column count when labels need more width. */
    var equalWidth = false
        set(value) { if (field != value) { field = value; requestLayout() } }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val hasWidth = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
        val available = if (!hasWidth) Int.MAX_VALUE / 2
            else (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        val visible = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        val naturalHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        visible.forEach { measureChildWithMargins(it, widthMeasureSpec, 0, naturalHeight, 0) }
        if (equalWidth && hasWidth) sizeEqualColumns(visible, available, naturalHeight)
        rows.clear()
        var children = mutableListOf<View>()
        var width = 0
        var height = 0
        fun finishRow() {
            if (children.isNotEmpty()) rows += Row(children, width, height)
            children = mutableListOf(); width = 0; height = 0
        }
        for (child in visible) {
            val params = child.layoutParams as MarginLayoutParams
            val childWidth = child.measuredWidth + params.leftMargin + params.rightMargin
            if (children.isNotEmpty() && width + gap + childWidth > available) finishRow()
            width += (if (children.isEmpty()) 0 else gap) + childWidth
            height = max(height, child.measuredHeight + params.topMargin + params.bottomMargin)
            children += child
        }
        finishRow()
        val desiredWidth = (rows.maxOfOrNull { it.width } ?: 0) + paddingLeft + paddingRight
        val desiredHeight = rows.sumOf { it.height } + gap * (rows.size - 1).coerceAtLeast(0) + paddingTop + paddingBottom
        setMeasuredDimension(resolveSize(desiredWidth, widthMeasureSpec), resolveSize(desiredHeight, heightMeasureSpec))
    }

    private fun sizeEqualColumns(children: List<View>, available: Int, heightSpec: Int) {
        val widest = children.maxOfOrNull { child ->
            val params = child.layoutParams as MarginLayoutParams
            child.measuredWidth + params.leftMargin + params.rightMargin
        } ?: return
        var columns = children.size
        while (columns > 1 && widest * columns + gap * (columns - 1) > available) {
            columns = (columns + 1) / 2
        }
        val columnWidth = (available - gap * (columns - 1)) / columns
        children.forEach { child ->
            val params = child.layoutParams as MarginLayoutParams
            val width = (columnWidth - params.leftMargin - params.rightMargin).coerceAtLeast(0)
            val height = getChildMeasureSpec(
                heightSpec, paddingTop + paddingBottom + params.topMargin + params.bottomMargin, params.height
            )
            child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), height)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        var y = paddingTop
        for (row in rows) {
            val rowLeft = if (startAligned) {
                if (rtl) width - paddingRight - row.width else paddingLeft
            } else when (Gravity.getAbsoluteGravity(gravity, layoutDirection) and Gravity.HORIZONTAL_GRAVITY_MASK) {
                Gravity.LEFT -> paddingLeft
                Gravity.RIGHT -> width - paddingRight - row.width
                Gravity.CENTER_HORIZONTAL -> paddingLeft + (width - paddingLeft - paddingRight - row.width) / 2
                else -> width - paddingRight - row.width
            }
            var x = if (rtl) rowLeft + row.width else rowLeft
            for (child in row.children) {
                val params = child.layoutParams as MarginLayoutParams
                val childLeft = if (rtl) x - params.rightMargin - child.measuredWidth else x + params.leftMargin
                val childTop = y + params.topMargin +
                    (row.height - params.topMargin - params.bottomMargin - child.measuredHeight) / 2
                child.layout(childLeft, childTop, childLeft + child.measuredWidth, childTop + child.measuredHeight)
                x += (child.measuredWidth + params.leftMargin + params.rightMargin + gap) * if (rtl) -1 else 1
            }
            y += row.height + gap
        }
    }

    override fun generateDefaultLayoutParams() = MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
    override fun generateLayoutParams(attrs: AttributeSet) = MarginLayoutParams(context, attrs)
    override fun generateLayoutParams(params: LayoutParams) = MarginLayoutParams(params)
    override fun checkLayoutParams(params: LayoutParams) = params is MarginLayoutParams
}
