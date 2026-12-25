/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.preedit

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.text.SpannableString
import android.text.Spanned
import android.text.style.UnderlineSpan
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.floor

/** Marks the active range without asking Android to draw over its descenders. */
internal class PreeditUnderlineSpan

/** The IME owns this view. Editors receive the original composing text from FormattedText. */
@SuppressLint("AppCompatCustomView")
internal class PreeditTextView(context: Context) : TextView(context) {
    private val underlineGap = resources.displayMetrics.density * 0.5f
    private val underlineThickness = resources.displayMetrics.density
    private val underlineSpace = ceil(underlineGap + underlineThickness).toInt() + 1
    private val underlinePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val selectionPath = Path()
    private val lineClip = Region()
    private val selectionRegion = Region()
    private val selectionRect = Rect()

    /**
     * Reserve the same space whether or not a segment is underlined, so changing the
     * active segment never changes the preedit height. Android adds line spacing only
     * between lines; the last line needs corresponding bottom padding.
     */
    fun reserveUnderlineSpace() {
        setLineSpacing(lineSpacingExtra + underlineSpace, lineSpacingMultiplier)
        setPadding(paddingLeft, paddingTop, paddingRight, paddingBottom + underlineSpace)
    }

    fun setPreeditText(value: CharSequence) {
        val source = value as? Spanned
        val spans = source?.getSpans(0, value.length, UnderlineSpan::class.java)
        if (source == null || spans.isNullOrEmpty()) {
            text = value
            return
        }
        val display = SpannableString(source)
        for (span in spans) {
            val start = source.getSpanStart(span)
            val end = source.getSpanEnd(span)
            display.removeSpan(span)
            if (start < end) {
                display.setSpan(PreeditUnderlineSpan(), start, end, source.getSpanFlags(span))
            }
        }
        text = display
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val styled = text as? Spanned ?: return
        val spans = styled.getSpans(0, styled.length, PreeditUnderlineSpan::class.java)
        if (spans.isEmpty()) return
        val textLayout = layout ?: return
        underlinePaint.color = currentTextColor
        val save = canvas.save()
        canvas.translate(totalPaddingLeft.toFloat(), totalPaddingTop.toFloat())
        for (span in spans) {
            val start = styled.getSpanStart(span)
            val end = styled.getSpanEnd(span)
            if (start < 0 || end <= start || end > textLayout.text.length) continue
            selectionPath.reset()
            textLayout.getSelectionPath(start, end, selectionPath)
            val firstLine = textLayout.getLineForOffset(start)
            val lastLine = textLayout.getLineForOffset(end - 1)
            for (line in firstLine..lastLine) {
                // The selection path knows the shaped visual runs (including bidi and
                // replacement spans). Clip its horizontal extents to the actual line:
                // a multiline selection can otherwise extend into the empty margin.
                val left = floor(textLayout.getLineLeft(line)).toInt()
                val right = ceil(textLayout.getLineRight(line)).toInt()
                if (left >= right) continue
                val sampleY = textLayout.getLineBaseline(line) - 1
                lineClip.set(left, sampleY, right, sampleY + 1)
                if (!selectionRegion.setPath(selectionPath, lineClip)) continue

                // Line bottom includes the actual layout's glyph descent (including
                // fallback fonts) and, except on the last line, our reserved spacing.
                val glyphBottom = textLayout.getLineBottom(line) -
                    if (line < textLayout.lineCount - 1) underlineSpace else 0
                drawSelection(canvas, glyphBottom + underlineGap)
            }
        }
        canvas.restoreToCount(save)
    }

    private fun drawSelection(canvas: Canvas, top: Float) {
        // A selection usually occupies one run. Only mixed-direction text may need
        // an iterator to avoid drawing across gaps between visual runs.
        if (selectionRegion.isRect) {
            selectionRegion.getBounds(selectionRect)
            drawRun(canvas, top)
        } else {
            val iterator = RegionIterator(selectionRegion)
            while (iterator.next(selectionRect)) drawRun(canvas, top)
        }
    }

    private fun drawRun(canvas: Canvas, top: Float) {
        val radius = underlineThickness / 2f
        canvas.drawRoundRect(
            selectionRect.left.toFloat(), top,
            selectionRect.right.toFloat(), top + underlineThickness,
            radius, radius, underlinePaint
        )
    }
}
