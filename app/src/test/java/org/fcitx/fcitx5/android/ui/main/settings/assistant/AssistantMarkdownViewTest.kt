/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.os.SystemClock
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.settingsColor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w600dp-h1200dp-mdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class])
class AssistantMarkdownViewTest {
    private fun page(fontScale: Float = 1f, theme: Int = R.style.Theme_FcitxSettings_Base_Light,
        block: (Activity, AssistantMarkdownView, ScrollView) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(theme)
        controller.setup()
        val config = Configuration(activity.resources.configuration).apply { this.fontScale = fontScale }
        val context = ContextThemeWrapper(activity.createConfigurationContext(config), theme)
        val view = AssistantMarkdownView(context)
        val host = ScrollView(context).apply {
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        activity.setContentView(host)
        try { block(activity, view, host) }
        finally { controller.pause().stop().destroy() }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount)
            yieldAll(descendants(view.getChildAt(index)))
    }
    private fun texts(view: View) = descendants(view).filterIsInstance<TextView>().toList()
    private inline fun <reified T : Any> spans(view: TextView): List<T> =
        (view.text as? Spanned)?.getSpans(0, view.text.length, T::class.java)?.toList().orEmpty()
    private fun layout(host: ScrollView, width: Int = 600, height: Int = 900) {
        shadowOf(Looper.getMainLooper()).idle()
        host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, width, height)
    }

    @Test fun longFencedDiffsStartCollapsedIndependentlyAndResetOnNewReply() = page { _, view, host ->
        val source = (1..100).joinToString("\n") { "+changed $it" }
        val block = "~~~diff\n$source\n~~~"
        view.setMarkdown("$block\n\n$block")
        layout(host)
        val blocks = descendants(view).filterIsInstance<AssistantDiffBlock>().toList()
        assertEquals(2, blocks.size)
        val preview = blocks.first().height
        assertEquals((view.resources.configuration.screenHeightDp * view.resources.displayMetrics.density / 2).toInt(), preview)
        texts(blocks.first()).single { it.text == view.context.getString(R.string.assistant_expand_diff) }.performClick()
        layout(host)
        assertTrue(blocks.first().height > preview)
        assertEquals(preview, blocks.last().height)
        view.setDiff(source, "json")
        layout(host)
        assertEquals(preview, descendants(view).filterIsInstance<AssistantDiffBlock>().single().height)
        view.setDiff("+short", "yaml")
        layout(host)
        assertTrue(descendants(view).filterIsInstance<AssistantDiffBlock>().single().height < preview)
        assertFalse(texts(view).any { it.visibility == View.VISIBLE && it.text == view.context.getString(R.string.assistant_expand_diff) })
    }

    @Test fun headingsNestedListsQuotesAndInlineStylesUseSelectableNativeText() = page { _, view, _ ->
        view.setMarkdown("# Title\n\nParagraph **bold** and *italic* with `inline`.\n\n" +
            "- outer\n  - nested\n1. first\n   2. child\n\n> quoted **words**")
        val rendered = texts(view)
        val paragraph = rendered.single { it.text.startsWith("Paragraph") }
        assertEquals("Paragraph bold and italic with inline.", paragraph.text.toString())
        assertEquals(setOf(Typeface.BOLD, Typeface.ITALIC), spans<StyleSpan>(paragraph).map { it.style }.toSet())
        assertEquals("monospace", spans<TypefaceSpan>(paragraph).single().family)
        assertTrue(rendered.single { it.text.toString() == "Title" }.textSize > paragraph.textSize)
        val outer = rendered.single { it.text.toString() == "• outer" }
        val nested = rendered.single { it.text.toString() == "• nested" }
        assertTrue(spans<LeadingMarginSpan>(nested).single().getLeadingMargin(true) >
            spans<LeadingMarginSpan>(outer).single().getLeadingMargin(true))
        assertTrue(rendered.any { it.text.toString() == "1. first" })
        assertTrue(rendered.any { it.text.toString() == "2. child" })
        val quote = rendered.single { it.text.toString() == "quoted words" }
        assertEquals(view.context.settingsColor(MaterialR.attr.colorOnSecondaryContainer), quote.currentTextColor)
        assertTrue(quote.background is GradientDrawable)
        assertTrue(rendered.all { it.isTextSelectable })
    }

    @Test fun aStreamingUnclosedFencePreservesBlankLinesAndDoesNotInterpretCode() = page { _, view, _ ->
        val code = "\n**literal**\n[not a link](https://example.com)"
        view.setMarkdown("```yaml\n" + code)
        val open = texts(view).single { it.text.toString() == code }
        assertEquals(Typeface.MONOSPACE, open.typeface)
        assertTrue(spans<StyleSpan>(open).isEmpty())
        assertTrue(spans<URLSpan>(open).isEmpty())
        assertTrue(open.isTextSelectable)
        view.setMarkdown("```yaml\n" + code + "\n```\n\nAfter")
        assertEquals(code, texts(view).single { it.typeface == Typeface.MONOSPACE }.text.toString())
        assertTrue(texts(view).any { it.text.toString() == "After" })
    }

    @Test fun pipeTablesKeepEscapedAndCodePipesInTheirOwnSelectableCells() = page { _, view, _ ->
        view.setMarkdown("| Name | Notes |\n| :--- | ---: |\n| **entry** | `x|y` |\n| Next | a \\| b |")
        val table = descendants(view).filterIsInstance<TableLayout>().single()
        assertTrue(table.parent is HorizontalScrollView)
        assertEquals(3, table.childCount)
        val header = table.getChildAt(0) as TableRow
        val first = table.getChildAt(1) as TableRow
        assertEquals(2, first.childCount)
        assertEquals("entry", (first.getChildAt(0) as TextView).text.toString())
        assertEquals(Typeface.BOLD, spans<StyleSpan>(first.getChildAt(0) as TextView).single().style)
        assertEquals("x|y", (first.getChildAt(1) as TextView).text.toString())
        assertEquals("monospace", spans<TypefaceSpan>(first.getChildAt(1) as TextView).single().family)
        assertEquals("a | b", ((table.getChildAt(2) as TableRow).getChildAt(1) as TextView).text.toString())
        assertEquals(Gravity.END, (header.getChildAt(1) as TextView).gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
        assertTrue(texts(view).all { it.isTextSelectable })
    }

    @Test fun htmlImagesAndUnsafeDestinationsNeverCreateActiveContentOrLaunchIntents() = page { activity, view, _ ->
        val source = "<b>literal HTML</b> <img src=\"https://example.com/tracker\">\n\n" +
            "![image](https://example.com/image.png)\n\n" +
            "[script](javascript:alert(1)) [file](file:///sdcard/test) [data](data:text/plain,test) " +
            "[intent](intent://example.com) [relative](//example.com) " +
            "[credentials](https://user:pass@example.com) [bad port](https://example.com:99999)"
        view.setMarkdown(source)
        assertTrue(texts(view).flatMap { spans<URLSpan>(it) }.isEmpty())
        assertTrue(texts(view).any { it.text.contains("<b>literal HTML</b>") })
        assertTrue(texts(view).any { it.text.contains("![image]") })
        assertFalse(descendants(view).any { it is ImageView || it.javaClass.name.contains("WebView") })
        assertNull(shadowOf(activity).peekNextStartedActivity())
        assertTrue(texts(view).all { it.isTextSelectable })
    }

    @Test fun aSafeHttpLinkRequiresAnActualTapAndLeavesTextSelectable() = page { activity, view, host ->
        view.setMarkdown("[Open](https://example.com/path_(part)) and [HTTP](http://example.com)")
        val text = texts(view).single()
        val links = spans<URLSpan>(text)
        assertEquals(listOf("https://example.com/path_(part)", "http://example.com"), links.map { it.url })
        assertTrue(text.isTextSelectable)
        assertNull(shadowOf(activity).peekNextStartedActivity())
        layout(host)
        val content = text.text as Spanned
        val offset = content.getSpanStart(links.first())
        val line = text.layout.getLineForOffset(offset)
        val x = text.totalPaddingLeft + text.layout.getPrimaryHorizontal(offset) + 2f
        val y = text.totalPaddingTop + (text.layout.getLineTop(line) + text.layout.getLineBottom(line)) / 2f
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(now, now + 32, MotionEvent.ACTION_UP, x, y, 0)
        try { text.dispatchTouchEvent(down); text.dispatchTouchEvent(up) }
        finally { down.recycle(); up.recycle() }
        val launched = requireNotNull(shadowOf(activity).nextStartedActivity)
        assertEquals(Intent.ACTION_VIEW, launched.action)
        assertEquals("https://example.com/path_(part)", launched.dataString)
        assertTrue(launched.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertTrue(text.isTextSelectable)
    }

    @Test fun setCodePreservesTheEntireInLimitDiffAndRemovesOldMarkdownLinks() = page { _, view, host ->
        view.setMarkdown("[previous](https://example.com)")
        val tail = "\n+ final-change-must-be-reviewable"
        val source = "# **literal** [x](file:///tmp)\n" +
            "x".repeat(2 * 1024 * 1024 - tail.length - 31) + tail
        assertTrue(source.length <= 2 * 1024 * 1024)
        view.setCode(source, "diff")
        val code = texts(view).single { it.typeface == Typeface.MONOSPACE }
        assertEquals(source, code.text.toString())
        assertTrue(code.isTextSelectable)
        assertTrue(texts(view).flatMap { spans<URLSpan>(it) }.isEmpty())
        layout(host, width = 180, height = 400)
        assertTrue(code.width <= 1600)
        assertTrue(code.height > 0)
        assertEquals(source.length, code.layout.getLineEnd(code.layout.lineCount - 1))
        view.setMarkdown("")
        assertEquals(0, view.childCount)
    }

    // LEGACY ShadowStaticLayout.nComputeLineBreaks returns the paragraph length as one line,
    // ignoring its measured width. Native text layout is required for a wrapping regression.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun narrowLargeFontPagesWrapBodyAndKeepCodeAndTablesInsideHorizontalViewports() = page(fontScale = 2f) { _, view, host ->
        val longLine = "x".repeat(1800)
        view.setMarkdown("Body words ".repeat(30) + "\n\n~~~text\n$longLine\n~~~\n\n" +
            "| left | right |\n| --- | --- |\n| $longLine | $longLine |")
        layout(host, width = 180, height = 400)
        assertEquals(180, view.width)
        val body = texts(view).single { it.text.startsWith("Body words") }
        assertEquals(180, body.width)
        assertEquals(2f, body.resources.configuration.fontScale, 0f)
        assertTrue("The paragraph must be wider than the constrained body",
            body.paint.measureText(body.text.toString()) > body.width)
        assertTrue("bodyWidth=${body.width}, layoutWidth=${body.layout.width}, " +
            "textSize=${body.textSize}, lineCount=${body.lineCount}", body.lineCount > 1)
        val horizontal = descendants(view).filterIsInstance<HorizontalScrollView>().toList()
        assertEquals(2, horizontal.size)
        assertTrue(horizontal.all { it.width <= 180 && it.canScrollHorizontally(1) })
        assertTrue(texts(view).all { it.isTextSelectable })
        assertTrue(host.canScrollVertically(1))
    }

    @Test fun twoMiBRepliesRespectViewBudgetsWithoutDroppingTheTail() = page { _, view, _ ->
        val tail = "TAIL_MUST_REMAIN_VISIBLE"
        val source = "# item **bold**\n\n".repeat(140000).take(2 * 1024 * 1024 - tail.length) + tail
        assertEquals(2 * 1024 * 1024, source.length)
        view.setMarkdown(source)
        assertTrue(view.childCount <= 96)
        assertTrue(texts(view).size <= 256)
        assertTrue(texts(view).last().text.endsWith(tail))
        assertTrue(texts(view).all { it.isTextSelectable })
        val table = "| a | b | c | d | e | f | g | h |\n" + "| --- | --- | --- | --- | --- | --- | --- | --- |\n" +
            "| 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 |\n".repeat(40) + "\n"
        view.setMarkdown(table.repeat(60) + tail)
        assertTrue(texts(view).size <= 256)
        assertTrue(texts(view).last().text.endsWith(tail))
    }

    @Test fun partialStreamingSyntaxAndEscapesRemainReadableAcrossReplacements() = page { _, view, _ ->
        for (source in listOf("*", "**partial", "[label](", "```", "```json\n{", "> ", "| a | b |\n| --- |")) {
            view.setMarkdown(source)
            assertTrue(texts(view).all { it.isTextSelectable })
        }
        view.setMarkdown("\\*literal\\* and a_b_c and **done**")
        assertEquals("*literal* and a_b_c and done", texts(view).single().text.toString())
    }

    @Test fun baseLightDarkAndDynamicThemesKeepBodyTransparentAndClipRoundedDiffs() {
        for (theme in listOf(R.style.Theme_FcitxSettings_Base_Light, R.style.Theme_FcitxSettings_Base_Dark,
            R.style.Theme_FcitxSettings_Base))
            page(theme = theme) { _, view, host ->
                val pageSurface = view.context.settingsColor(MaterialR.attr.colorSurfaceContainer)
                host.setBackgroundColor(pageSurface)
                view.setMarkdown("Body with `inline`\n\n> Quote\n\n~~~diff\n+added\n-removed\n~~~")
                assertNull(view.background)
                assertEquals(pageSurface, (host.background as ColorDrawable).color)
                val body = texts(view).single { it.text.toString().startsWith("Body") }
                val quote = texts(view).single { it.text.toString() == "Quote" }
                val code = texts(view).single { it.typeface == Typeface.MONOSPACE }
                assertNull(body.background)
                assertEquals(view.context.settingsColor(MaterialR.attr.colorOnSurface), body.currentTextColor)
                assertTrue(ColorUtils.calculateContrast(body.currentTextColor, pageSurface) >= 4.5)
                val inlineBackground = spans<BackgroundColorSpan>(body).single().backgroundColor
                assertEquals(view.context.settingsColor(MaterialR.attr.colorSurfaceContainerHigh), inlineBackground)
                assertTrue(ColorUtils.calculateContrast(body.currentTextColor, inlineBackground) >= 4.5)
                assertEquals(view.context.settingsColor(MaterialR.attr.colorOnSecondaryContainer), quote.currentTextColor)
                val quoteBackground = (quote.background as GradientDrawable).color!!.defaultColor
                assertEquals(view.context.settingsColor(MaterialR.attr.colorSecondaryContainer), quoteBackground)
                assertTrue(ColorUtils.calculateContrast(quote.currentTextColor, quoteBackground) >= 4.5)
                val codeBlock = view.getChildAt(view.childCount - 1)
                assertTrue(codeBlock.clipToOutline)
                val codeBackground = (codeBlock.background as GradientDrawable).color!!.defaultColor
                assertEquals(view.context.settingsColor(MaterialR.attr.colorSurfaceContainerHigh), codeBackground)
                assertEquals(view.context.settingsColor(MaterialR.attr.colorOnSurface), code.currentTextColor)
                assertTrue(ColorUtils.calculateContrast(code.currentTextColor, codeBackground) >= 4.5)
            }
    }
}
