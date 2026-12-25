/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import android.app.Activity
import android.content.ClipboardManager
import android.graphics.Color
import android.graphics.Typeface
import android.text.Selection
import android.text.Spannable
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.URLSpan
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantSyntaxHighlighter.Kind
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantSyntaxHighlighter.Tone
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.settingsColor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class AssistantSyntaxHighlighterTest {
    private fun sourceTokens(source: String, language: String, diff: Boolean = false) =
        AssistantSyntaxHighlighter.scan(source, language, diff).also { assertFalse(it.budgetExceeded) }.tokens

    private fun tokenText(source: String, tokens: List<AssistantSyntaxHighlighter.Token>, kind: Kind) =
        tokens.filter { it.kind == kind }.map { source.substring(it.start, it.end) }

    private fun page(theme: Int = R.style.Theme_FcitxSettings_Base_Light,
        block: (Activity, AssistantMarkdownView) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(theme)
        controller.setup()
        val view = AssistantMarkdownView(activity)
        activity.setContentView(view)
        try { block(activity, view) }
        finally { controller.pause().stop().destroy() }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
    }
    private fun code(view: View) = descendants(view).filterIsInstance<TextView>().single { it.typeface == Typeface.MONOSPACE }
    private inline fun <reified T : Any> spans(text: TextView): List<T> =
        (text.text as? Spanned)?.getSpans(0, text.length(), T::class.java)?.toList().orEmpty()

    @Test fun unifiedDiffKeepsHeadersOutOfSyntaxAndRecognizesTriplePrefixesInsideHunks() {
        val source = "diff --git a/file.yaml b/file.yaml\nindex abc..def 100644\n--- a/file.yaml\n+++ b/file.yaml\n" +
            "@@ -1,3 +1,3 @@ function: +12\n-old: -12 # removed\n+new: +12 # added\n" +
            "--- still source\n+++ still source\n unchanged: true\n\\ No newline at end of file\n" +
            "--- a/second.yaml\n+++ b/second.yaml\n@@ -0,0 +1 @@\n+next: false\n"
        val tokens = sourceTokens(source, "yaml", true)
        assertEquals(7, tokens.count { it.kind == Kind.FILE_HEADER })
        assertEquals(2, tokens.count { it.kind == Kind.HUNK_HEADER })
        assertEquals(listOf("-old: -12 # removed", "--- still source"), tokenText(source, tokens, Kind.REMOVED_LINE))
        assertEquals(listOf("+new: +12 # added", "+++ still source", "+next: false"), tokenText(source, tokens, Kind.ADDED_LINE))
        assertEquals(listOf("-12", "+12"), tokenText(source, tokens, Kind.NUMBER))
        assertEquals(listOf("# removed", "# added"), tokenText(source, tokens, Kind.COMMENT))
        val headers = tokens.filter { it.kind == Kind.FILE_HEADER || it.kind == Kind.HUNK_HEADER }
        val syntax = tokens.filter { it.kind in setOf(Kind.KEY, Kind.STRING, Kind.NUMBER, Kind.LITERAL, Kind.COMMENT) }
        assertTrue(headers.none { header -> syntax.any { it.start < header.end && it.end > header.start } })
        assertTrue(tokens.filter { it.kind == Kind.ADDED_MARKER }.all { source[it.start] == '+' && it.end == it.start + 1 })
        assertTrue(tokens.filter { it.kind == Kind.REMOVED_MARKER }.all { source[it.start] == '-' && it.end == it.start + 1 })
    }

    @Test fun jsonDiffColorsBothPayloadsWithoutConsumingNegativeSignsOrEscapes() {
        val source = "--- layout.json\r\n+++ layout.json\r\n@@ -1 +1 @@\r\n" +
            "-\t{\"x\": -0.5e+2, \"path\": \"C:\\\\a\\t\\\"b\", \"on\": false}\r\n" +
            "+\t{\"x\": 2, \"path\": \"C:\\\\a\\t\\\"b\", \"on\": true}\r\n"
        val tokens = sourceTokens(source, "json", true)
        assertEquals(listOf("-0.5e+2", "2"), tokenText(source, tokens, Kind.NUMBER))
        assertEquals(listOf("false", "true"), tokenText(source, tokens, Kind.LITERAL))
        assertEquals(listOf("\"x\"", "\"path\"", "\"on\"", "\"x\"", "\"path\"", "\"on\""), tokenText(source, tokens, Kind.KEY))
        assertEquals(2, tokenText(source, tokens, Kind.STRING).size)
        assertTrue(tokens.all { it.start >= 0 && it.end <= source.length && it.start < it.end })
        assertTrue(tokens.filter { it.kind == Kind.NUMBER }.map { it.tone }.toSet().containsAll(setOf(Tone.ADDED, Tone.REMOVED)))
    }

    @Test fun yamlUnderstandsCommentsQuotedKeysBlockScalarsAndSignedNumbersWithoutParsingValues() {
        val source = "schema:\n  # 配置说明\n  name: 'it''s # literal'\n  \"escaped/key\": \"a\\t\\\"b\"\n" +
            "  number: -1.5e+2\n  positive: +12\n  hex: 0x2A\n  enabled: true\n  nullish: ~\n" +
            "  url: https://example.com/#hash\n  content: |-\n    # not a comment\n    + literal\n" +
            "  aliases: [ &key value, *key ]\n"
        val tokens = sourceTokens(source, "yaml")
        assertEquals(tokens, sourceTokens(source, "yml"))
        assertEquals(listOf("# 配置说明"), tokenText(source, tokens, Kind.COMMENT))
        assertEquals(listOf("-1.5e+2", "+12", "0x2A"), tokenText(source, tokens, Kind.NUMBER))
        assertEquals(listOf("true", "~"), tokenText(source, tokens, Kind.LITERAL))
        assertTrue(tokenText(source, tokens, Kind.KEY).containsAll(listOf("schema", "\"escaped/key\"", "url", "content")))
        assertTrue(tokenText(source, tokens, Kind.STRING).containsAll(listOf("'it''s # literal'", "https://example.com/#hash",
            "    # not a comment", "    + literal")))
        assertTrue(tokenText(source, tokens, Kind.META).containsAll(listOf("|-", "&key", "*key")))
    }

    @Test fun sequenceMappingBlockScalarsEndAtTheirKeyColumnInOrdinaryYaml() {
        for (prefix in listOf("- ", "  - ", "- - ", "  -   -    "))
            for (key in listOf("text", "\"text\""))
                for (header in listOf("|", ">-", "|2")) {
                    val siblingIndent = " ".repeat(prefix.length)
                    val body = "$siblingIndent  body: true # 😀 literal"
                    val source = "$prefix$key: $header\n$body\n\n" +
                        "${siblingIndent}enabled: true\n${siblingIndent}count: 12\n"
                    val tokens = sourceTokens(source, "yaml")
                    assertEquals(listOf(key, "enabled", "count"), tokenText(source, tokens, Kind.KEY))
                    assertEquals(listOf(body), tokenText(source, tokens, Kind.STRING))
                    assertEquals(listOf("true"), tokenText(source, tokens, Kind.LITERAL))
                    assertEquals(listOf("12"), tokenText(source, tokens, Kind.NUMBER))
                    assertTrue(tokenText(source, tokens, Kind.COMMENT).isEmpty())
                    assertEquals(listOf(header), tokenText(source, tokens, Kind.META))
                }
    }

    @Test fun directSequenceBlockScalarsKeepIndentedSyntaxLookingTextAsStrings() {
        val body = "  enabled: true # literal"
        val source = "- |\n$body\n- false\n"
        val tokens = sourceTokens(source, "yaml")
        assertEquals(listOf(body), tokenText(source, tokens, Kind.STRING))
        assertEquals(listOf("false"), tokenText(source, tokens, Kind.LITERAL))
        assertTrue(tokenText(source, tokens, Kind.KEY).isEmpty())
        assertTrue(tokenText(source, tokens, Kind.COMMENT).isEmpty())
    }

    @Test fun sequenceMappingBlockScalarDiffsRestoreSiblingSyntaxOnBothIndependentSides() {
        for (prefix in listOf("- ", "  - ", "- - ", "  -   -    "))
            for (blockTone in listOf(Tone.REMOVED, Tone.ADDED)) {
                val siblingIndent = " ".repeat(prefix.length)
                val body = "$siblingIndent  body: true # 😀 literal"
                val lines = if (blockTone == Tone.REMOVED) listOf(
                    "@@ -1,4 +1,2 @@", "-${prefix}text: |", "+${prefix}text: false", "-$body", "-",
                    "-${siblingIndent}enabled: false", "+${siblingIndent}enabled: true")
                else listOf(
                    "@@ -1,2 +1,4 @@", "-${prefix}text: false", "+${prefix}text: >-", "+$body", "+",
                    "-${siblingIndent}enabled: false", "+${siblingIndent}enabled: true")
                val source = lines.joinToString("\r\n", postfix = "\r\n")
                val tokens = sourceTokens(source, "yaml", true)
                assertEquals(listOf("text", "text", "enabled", "enabled"), tokenText(source, tokens, Kind.KEY))
                assertEquals(listOf(body), tokenText(source, tokens, Kind.STRING))
                assertEquals(listOf(Tone.REMOVED, Tone.ADDED), tokens.filter {
                    it.kind == Kind.KEY && source.substring(it.start, it.end) == "enabled"
                }.map { it.tone })
                val removedLiterals = tokens.filter { it.kind == Kind.LITERAL && it.tone == Tone.REMOVED }
                val addedLiterals = tokens.filter { it.kind == Kind.LITERAL && it.tone == Tone.ADDED }
                assertEquals(if (blockTone == Tone.REMOVED) listOf("false") else listOf("false", "false"),
                    removedLiterals.map { source.substring(it.start, it.end) })
                assertEquals(if (blockTone == Tone.ADDED) listOf("true") else listOf("false", "true"),
                    addedLiterals.map { source.substring(it.start, it.end) })
                assertTrue(tokenText(source, tokens, Kind.COMMENT).isEmpty())
                val scalar = tokens.single { it.kind == Kind.STRING }
                assertEquals(blockTone, scalar.tone)
                assertEquals(source.indexOf(body), scalar.start)
                assertEquals(scalar.start + body.length, scalar.end)
                assertTrue(tokens.all { it.start >= 0 && it.end <= source.length && it.start < it.end })
            }
    }

    @Test fun removedYamlStateCannotTurnAddedCommentsOrLiteralsIntoOldScalarText() {
        for (old in listOf("|", "\"unfinished")) {
            val source = "@@ -1,2 +1,2 @@\n-text: $old\n+text: false\n-  # old scalar\n+next: true # new comment\n"
            val tokens = sourceTokens(source, "yaml", true)
            assertEquals(listOf("false", "true"), tokenText(source, tokens, Kind.LITERAL))
            assertEquals(listOf("# new comment"), tokenText(source, tokens, Kind.COMMENT))
            assertTrue(tokens.any { it.kind == Kind.STRING && it.tone == Tone.REMOVED &&
                source.substring(it.start, it.end).contains("# old scalar") })
        }
    }

    @Test fun unsupportedLanguagesStayPlainAndGenericDiffStillHasRedGreenRows() {
        assertTrue(sourceTokens("val number = 42", "kotlin").isEmpty())
        val source = "--- a\n+++ b\n@@ -1 +1 @@\n-before: 1\n+after: 2\n"
        val generic = sourceTokens(source, "diff", true)
        assertTrue(generic.any { it.kind == Kind.ADDED_LINE })
        assertTrue(generic.any { it.kind == Kind.REMOVED_LINE })
        assertTrue(generic.none { it.kind == Kind.KEY || it.kind == Kind.NUMBER })
    }

    @Test fun themedRowsAndAllSyntaxTokensStayReadableAndCopyExactlyTheOriginalSource() {
        val snippets = mapOf("json" to "{\"key\": -12, \"enabled\": true, \"path\": \"C:\\\\a\\t\"}",
            "yaml" to "key: -12 # 注释\\t + 数字")
        for (theme in listOf(R.style.Theme_FcitxSettings_Base_Light, R.style.Theme_FcitxSettings_Base_Dark))
            page(theme) { activity, view ->
                val palette = AssistantMarkdownView.SyntaxPalette(
                    view.context.settingsColor(MaterialR.attr.colorSurfaceContainerHigh),
                    view.context.settingsColor(MaterialR.attr.colorOnSurface))
                for (tone in Tone.entries) for (kind in Kind.entries)
                    assertTrue(ColorUtils.calculateContrast(palette.foreground(kind, tone), palette.background(tone)) >= 4.5)
                for ((language, payload) in snippets) {
                    val source = "--- before.$language\r\n+++ after.$language\r\n@@ -1 +1 @@\r\n-\t$payload\r\n+\t$payload\r\n"
                    view.setDiff(source, language)
                    val text = code(view)
                    val rendered = text.text as Spanned
                    assertEquals(source, rendered.toString())
                    assertTrue(text.isTextSelectable)
                    assertTrue(text.parent is HorizontalScrollView)
                    assertTrue(spans<URLSpan>(text).isEmpty())
                    val backgrounds = spans<AssistantMarkdownView.DiffLineBackgroundSpan>(text)
                    assertEquals(2, backgrounds.size)
                    assertNotEquals(backgrounds[0].color, backgrounds[1].color)
                    val foregrounds = spans<ForegroundColorSpan>(text)
                    assertTrue(foregrounds.size > 8)
                    for (span in foregrounds) {
                        val position = rendered.getSpanStart(span)
                        val background = backgrounds.singleOrNull { position >= rendered.getSpanStart(it) && position < rendered.getSpanEnd(it) }
                            ?.color ?: view.context.settingsColor(MaterialR.attr.colorSurfaceContainerHigh)
                        assertTrue("$language foreground is readable in theme $theme",
                            ColorUtils.calculateContrast(span.foregroundColor, background) >= 4.5)
                    }
                    val removed = foregrounds.single { rendered.getSpanStart(it) == source.indexOf("-\t") &&
                        rendered.getSpanEnd(it) == source.indexOf("-\t") + 1 }.foregroundColor
                    val added = foregrounds.single { rendered.getSpanStart(it) == source.indexOf("+\t") &&
                        rendered.getSpanEnd(it) == source.indexOf("+\t") + 1 }.foregroundColor
                    assertTrue(Color.red(removed) > Color.green(removed))
                    assertTrue(Color.green(added) > Color.red(added))
                    Selection.setSelection(text.text as Spannable, 0, text.length())
                    assertTrue(text.onTextContextMenuItem(android.R.id.copy))
                    assertEquals(source, activity.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString())
                }
            }
    }

    @Test fun ordinaryCodeAndFencesUseOnlyTheRequestedLanguageAndPreserveTheirContent() = page { _, view ->
        for ((language, source) in listOf("json" to "{\"key\": -12}", "yaml" to "key: +12 # comment", "yml" to "key: false")) {
            view.setCode(source, language)
            assertEquals(source, code(view).text.toString())
            assertTrue(spans<ForegroundColorSpan>(code(view)).isNotEmpty())
            view.setMarkdown("~~~$language\n$source\n~~~")
            assertEquals(source, code(view).text.toString())
            assertTrue(spans<ForegroundColorSpan>(code(view)).isNotEmpty())
        }
        val diff = "-old\n+new"
        view.setMarkdown("~~~diff\n$diff\n~~~")
        assertEquals(diff, code(view).text.toString())
        assertEquals(2, spans<AssistantMarkdownView.DiffLineBackgroundSpan>(code(view)).size)
        view.setCode("val n = 42", "kotlin")
        assertTrue(spans<ForegroundColorSpan>(code(view)).isEmpty())
    }

    @Test fun eachHighlightBudgetFallsBackCompletelyAndLargeMaliciousTextKeepsItsTail() {
        val overCharacters = "[".repeat(AssistantSyntaxHighlighter.MAX_CHARS + 1)
        val overLines = "\n".repeat(AssistantSyntaxHighlighter.MAX_LINES + 1)
        val overSpans = "[0,0,0,0,0,0,0,0]\n".repeat(300)
        for (source in listOf(overCharacters, overLines, overSpans)) {
            val plan = AssistantSyntaxHighlighter.scan(source, "json")
            assertTrue(plan.budgetExceeded)
            assertTrue(plan.tokens.isEmpty())
        }
        val unterminated = "key: \"" + "\\\\\\".repeat(10000)
        assertFalse(AssistantSyntaxHighlighter.scan(unterminated, "yaml").budgetExceeded)
        page { _, view ->
            val tail = "\n+ final-change\\t -1 +2 😀"
            val source = "+\"" + "\\".repeat(2 * 1024 * 1024 - tail.length - 2) + tail
            view.setDiff(source, "json")
            val text = code(view)
            assertEquals(source, text.text.toString())
            assertTrue(text.text.endsWith(tail))
            assertTrue(spans<ForegroundColorSpan>(text).isEmpty())
            assertTrue(spans<AssistantMarkdownView.DiffLineBackgroundSpan>(text).isEmpty())
            assertTrue(text.isTextSelectable)
        }
    }
}
