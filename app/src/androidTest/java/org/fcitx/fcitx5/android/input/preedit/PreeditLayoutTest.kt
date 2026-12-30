/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.preedit

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.platform.app.InstrumentationRegistry
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.TextFormatFlag
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

/** Exercises Android measurement, text wrapping and the actual drawable, without starting the IME. */
class PreeditLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun longPreeditAndAuxTextStayInsideSymmetricCorners() = onMain {
        val ui = createUi()
        update(ui, LONG_TEXT, auxUp = "prefix ", auxDown = LONG_TEXT, cursor = 12)
        layout(ui, 600)

        assertBodyBounds(ui, 52, 548)
        textViews(ui).forEach { text ->
            assertTrue("long text must wrap", text.lineCount > 1)
            assertEquals(text.text.length, text.layout.getLineEnd(text.lineCount - 1))
            val available = text.width - text.paddingLeft - text.paddingRight
            for (line in 0 until text.lineCount) {
                assertTrue("line $line exceeds its text area", text.layout.getLineMax(line) <= available + 1f)
            }
        }
        assertEquals(568, ui.actualContentWidth)

        val bitmap = backgroundBitmap(ui)
        try {
            for (y in 0 until bitmap.height) {
                for (x in 0 until bitmap.width / 2) {
                    val left = Color.alpha(bitmap.getPixel(x, y))
                    val right = Color.alpha(bitmap.getPixel(bitmap.width - 1 - x, y))
                    assertTrue("background is asymmetric at ($x, $y)", abs(left - right) <= 2)
                }
                for (x in 568 until bitmap.width) {
                    assertEquals("flare must end before the card corner", 0, Color.alpha(bitmap.getPixel(x, y)))
                }
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun sidePaddingAndOneHandBlankSpaceAreHandledIndependently() = onMain {
        val ui = createUi()
        update(ui, LONG_TEXT)
        for ((left, right) in listOf(8 to 8, 64 to 64, 0 to 180, 180 to 0)) {
            ui.root.setPadding(left, 0, right, 0)
            layout(ui, 600)
            assertBodyBounds(ui, max(32, left) + 20, 600 - max(32, right) - 20)
            assertEquals(600 - max(32, right), ui.actualContentWidth)
        }
    }

    @Test
    fun shortTextKeepsNaturalWidthAndShrinksAgainAfterLongText() = onMain {
        val ui = createUi()
        update(ui, "ni")
        layout(ui, 600)
        val shortWidth = ui.actualContentWidth
        val shortHeight = ui.root.height
        assertTrue(shortWidth < 300)

        update(ui, LONG_TEXT)
        layout(ui, 600)
        assertEquals(568, ui.actualContentWidth)
        assertTrue(ui.root.height > shortHeight)

        update(ui, "ni")
        layout(ui, 600)
        assertEquals(shortWidth, ui.actualContentWidth)
        assertEquals(shortHeight, ui.root.height)
    }

    @Test
    fun resizingRewrapsTextAndZeroRadiiKeepFullWidth() = onMain {
        val ui = createUi()
        update(ui, LONG_TEXT)
        layout(ui, 820)
        assertBodyBounds(ui, 52, 768)
        val wideHeight = ui.root.height

        layout(ui, 420)
        assertBodyBounds(ui, 52, 368)
        assertTrue(ui.root.height > wideHeight)

        // The floating candidate window shares PreeditUi but supplies no decoration radii.
        val plain = createUi(toolbarRadius = 0f, preeditRadius = 0f)
        update(plain, LONG_TEXT)
        layout(plain, 420)
        assertBodyBounds(plain, 0, 420)
        assertEquals(420, plain.actualContentWidth)
        plain.update(FcitxEvent.InputPanelEvent.Data())
        assertEquals(0, plain.actualContentWidth)
    }

    @Test
    fun confirmedPreeditUsesSubtleThemeTintWithoutChangingLayout() = onMain {
        for (theme in listOf(ThemePreset.MaterialLight, ThemePreset.MaterialDark)) {
            val ui = createUi(theme = theme)
            val text = "你好shijiew"
            update(ui, text)
            layout(ui, 600)
            val height = ui.root.height
            val width = ui.actualContentWidth
            val preedit = FormattedText(
                arrayOf("你好", "shijie", "w"),
                intArrayOf(TextFormatFlag.PreeditConfirmed.flag, TextFormatFlag.Underline.flag, TextFormatFlag.PreeditRemainder.flag),
                text.length,
            )
            ui.update(FcitxEvent.InputPanelEvent.Data().copy(preedit = preedit))
            layout(ui, 600)
            val view = textViews(ui).first()
            val styled = view.text as Spanned
            assertEquals(text, styled.toString())
            assertEquals(height, ui.root.height)
            assertEquals(width, ui.actualContentWidth)
            val background = styled.getSpans(0, styled.length, BackgroundColorSpan::class.java).single()
            assertEquals(0, styled.getSpanStart(background))
            assertEquals(2, styled.getSpanEnd(background))
            assertEquals(ColorUtils.setAlphaComponent(theme.accentKeyBackgroundColor, 30), background.backgroundColor)
            assertTrue(styled.getSpans(0, styled.length, UnderlineSpan::class.java).isEmpty())
            val underline = styled.getSpans(0, styled.length, PreeditUnderlineSpan::class.java).single()
            assertEquals(2, styled.getSpanStart(underline))
            assertEquals(8, styled.getSpanEnd(underline))
            val colors = styled.getSpans(0, styled.length, ForegroundColorSpan::class.java)
            assertEquals(2, colors.size)
            val confirmed = colors.single { styled.getSpanStart(it) == 0 }
            assertEquals(2, styled.getSpanEnd(confirmed))
            assertTrue(ColorUtils.calculateContrast(confirmed.foregroundColor,
                ColorUtils.compositeColors(background.backgroundColor, theme.backgroundColor)) >= 4.5)
            val remainder = colors.single { styled.getSpanStart(it) == 8 }
            assertEquals(9, styled.getSpanEnd(remainder))
            assertEquals(ColorUtils.setAlphaComponent(theme.keyTextColor, 178), remainder.foregroundColor)
            // Removing the confirmed region must also remove its decoration.
            update(ui, "nihao")
            val reset = textViews(ui).first().text
            assertTrue(reset !is Spanned || reset.getSpans(0, reset.length, BackgroundColorSpan::class.java).isEmpty())
        }
    }

    @Test
    fun underlineClearsDescendersAndOnlyDecoratesTheActiveRange() = onMain {
        for (theme in listOf(ThemePreset.MaterialLight, ThemePreset.MaterialDark)) {
            val ui = createUi(theme = theme)
            val value = "agypqjz"
            update(ui, value)
            layout(ui, 600)
            val view = textViews(ui).first()
            val plain = textBitmap(view)
            try {
                val formatted = FormattedText(
                    arrayOf("a", "gypqj", "z"),
                    intArrayOf(0, TextFormatFlag.Underline.flag, 0),
                    value.length
                )
                // The client composing text still uses the native Android underline.
                val native = formatted.toSpannedString(theme.genericActiveBackgroundColor)
                assertEquals(1, native.getSpans(0, native.length, UnderlineSpan::class.java).size)
                ui.update(FcitxEvent.InputPanelEvent.Data().copy(preedit = formatted))
                layout(ui, 600)
                val decorated = textBitmap(view)
                try {
                    assertEquals(plain.width, decorated.width)
                    assertEquals(plain.height, decorated.height)
                    val textLayout = view.layout
                    val glyphBottom = view.totalPaddingTop + textLayout.getLineBottom(0)
                    val density = view.resources.displayMetrics.density
                    val underlineTop = glyphBottom + (0.5f * density).toInt()
                    val left = view.totalPaddingLeft + textLayout.getPrimaryHorizontal(1)
                    val right = view.totalPaddingLeft + textLayout.getPrimaryHorizontal(value.length - 1)
                    var changed = 0
                    for (y in 0 until plain.height) {
                        for (x in 0 until plain.width) {
                            if (plain.getPixel(x, y) == decorated.getPixel(x, y)) continue
                            assertTrue("underline too close to glyphs at y=$y", y >= underlineTop)
                            assertTrue("underline extends too low at y=$y", y < glyphBottom + 1.5f * density)
                            assertTrue("underline escapes the active range at x=$x", x >= left - 1 && x < right + 1)
                            changed++
                        }
                    }
                    assertTrue("underline must be visible", changed > 0)
                } finally {
                    decorated.recycle()
                }
            } finally {
                plain.recycle()
            }
        }
    }

    @Test
    fun wrappedUnderlineReservesSpaceOnEveryLine() = onMain {
        val ui = createUi()
        val value = "gyjp qgyp ".repeat(8).trimEnd()
        update(ui, value)
        layout(ui, 420)
        val view = textViews(ui).first()
        assertTrue(view.lineCount > 1)
        val plain = textBitmap(view)
        try {
            val formatted = FormattedText(arrayOf(value), intArrayOf(TextFormatFlag.Underline.flag), value.length)
            ui.update(FcitxEvent.InputPanelEvent.Data().copy(preedit = formatted))
            layout(ui, 420)
            val decorated = textBitmap(view)
            try {
                assertEquals(plain.width, decorated.width)
                assertEquals(plain.height, decorated.height)
                val textLayout = view.layout
                val space = view.lineSpacingExtra.toInt()
                val bands = (0 until textLayout.lineCount).map { line ->
                    val bottom = view.totalPaddingTop + textLayout.getLineBottom(line)
                    if (line < textLayout.lineCount - 1) (bottom - space) until bottom
                    else bottom until view.height
                }
                val seen = BooleanArray(bands.size)
                for (y in 0 until plain.height) {
                    for (x in 0 until plain.width) {
                        if (plain.getPixel(x, y) == decorated.getPixel(x, y)) continue
                        val line = bands.indexOfFirst { y in it }
                        assertTrue("underline intersects wrapped text at y=$y", line >= 0)
                        val localX = x - view.totalPaddingLeft
                        assertTrue("underline escapes line $line at x=$x",
                            localX >= textLayout.getLineLeft(line) - 1 && localX < textLayout.getLineRight(line) + 1)
                        seen[line] = true
                    }
                }
                assertTrue("every wrapped line must have an underline", seen.all { it })
            } finally {
                decorated.recycle()
            }
        } finally {
            plain.recycle()
        }
    }

    private fun textBitmap(view: TextView): Bitmap =
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
            view.draw(Canvas(it))
        }

    private fun createUi(toolbarRadius: Float = 32f, preeditRadius: Float = 20f, theme: Theme = ThemePreset.MaterialLight) = PreeditUi(
        instrumentation.targetContext,
        theme,
        setupTextView = { setPadding(12, 0, 12, 0) },
        cardTopRadiusProvider = { toolbarRadius },
        cursorStyleProvider = { PreeditCursorStyle.Underline },
        preeditRadiusProvider = { preeditRadius }
    ).apply { configureDecoration(theme.backgroundColor) }

    private fun update(ui: PreeditUi, text: String, auxUp: String = "", auxDown: String = "", cursor: Int = -1) {
        fun formatted(value: String, position: Int = -1) = FormattedText(arrayOf(value), intArrayOf(0), position)
        ui.update(FcitxEvent.InputPanelEvent.Data(
            preedit = formatted(text, cursor),
            auxUp = formatted(auxUp),
            auxDown = formatted(auxDown),
            tabs = emptyArray()
        ))
        // Use deterministic pixel metrics without changing the user's font preferences.
        textViews(ui).forEach {
            it.setTextSize(TypedValue.COMPLEX_UNIT_PX, 40f)
            it.typeface = Typeface.MONOSPACE
        }
    }

    private fun layout(ui: PreeditUi, width: Int) {
        ui.root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        ui.root.layout(0, 0, ui.root.measuredWidth, ui.root.measuredHeight)
    }

    private fun wrapper(ui: PreeditUi) = (ui.root as ViewGroup).getChildAt(0) as ViewGroup

    private fun content(ui: PreeditUi) = wrapper(ui).getChildAt(0) as ViewGroup

    private fun textViews(ui: PreeditUi) = content(ui).let { group ->
        (0 until group.childCount).map { group.getChildAt(it) as TextView }
    }

    private fun assertBodyBounds(ui: PreeditUi, left: Int, right: Int) {
        val wrapper = wrapper(ui)
        val content = content(ui)
        assertEquals(left, wrapper.left + content.left)
        assertEquals(right, wrapper.left + content.right)
        textViews(ui).filter { it.visibility == View.VISIBLE }.forEach {
            assertTrue("text view exceeds the body", it.right <= content.width)
        }
    }

    private fun backgroundBitmap(ui: PreeditUi): Bitmap {
        val bitmap = Bitmap.createBitmap(ui.root.width, ui.root.height, Bitmap.Config.ARGB_8888)
        val wrapper = wrapper(ui)
        Canvas(bitmap).apply {
            translate(wrapper.left.toFloat(), wrapper.top.toFloat())
            wrapper.background.draw(this)
        }
        return bitmap
    }

    private fun onMain(block: () -> Unit) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync {
            try {
                block()
            } catch (throwable: Throwable) {
                failure = throwable
            }
        }
        failure?.let { throw it }
    }

    private companion object {
        val LONG_TEXT = "cang mang de tian ya shi wo de ai mian yan de qing shan jiao xia hua zheng kai ".repeat(3)
    }
}
