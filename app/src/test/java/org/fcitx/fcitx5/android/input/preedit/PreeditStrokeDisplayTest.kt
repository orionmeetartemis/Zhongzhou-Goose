/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import android.graphics.Color
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.TextClock
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.view.descendants
import kotlinx.coroutines.flow.MutableSharedFlow
import org.fcitx.directrime.Snapshot
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.AuxiliaryCandidate
import org.fcitx.fcitx5.android.core.AuxiliaryPanel
import org.fcitx.fcitx5.android.core.AuxiliaryTarget
import org.fcitx.fcitx5.android.core.DirectRimePresentation
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FcitxImmediateState
import org.fcitx.fcitx5.android.core.PanelTip
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.StrokeFilterState
import org.fcitx.fcitx5.android.core.TextFormatFlag
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.input.candidates.CandidateAccent
import org.fcitx.fcitx5.android.input.font.FontProviderApi
import org.fcitx.fcitx5.android.input.font.FontProviders
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercise the shared ordinary/floating renderer, not a copy of its string-building logic. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class PreeditStrokeDisplayTest {
    @Test fun allFiveStrokesKeepTheirOrderAndRepetitions() = fixture { f ->
        f.ui.update(panel(stroke = StrokeFilterState(sequence = "hspnzzshh", available = true)))

        // Only the boundary between the original encoding and the glyph sequence gets a space.
        f.assertDisplay("ni ㇐㇑㇓㇔㇖㇖㇑㇐㇐")
        assertNoCursor(f.up)
    }

    @Test fun unknownSequenceCharactersRemainUnchanged() = fixture { f ->
        f.ui.update(panel(stroke = StrokeFilterState(sequence = "h?Xz", available = true)))

        f.assertDisplay("ni ㇐?X㇖")
    }

    @Test fun consecutiveAppendUndoAndClearReplaceTheSuffix() = fixture { f ->
        val input = panel(stroke = StrokeFilterState(available = true))
        val frames = listOf(
            "" to "ni",
            "h" to "ni ㇐",
            "hs" to "ni ㇐㇑",
            "hsp" to "ni ㇐㇑㇓",
            "hs" to "ni ㇐㇑",
            "h" to "ni ㇐",
            "" to "ni",
            "nz" to "ni ㇔㇖",
            "" to "ni",
        )
        for ((sequence, expected) in frames) {
            f.ui.update(input.copy(stroke = input.stroke.copy(sequence = sequence)))
            f.assertDisplay(expected)
        }
    }

    @Test fun changingOnlyStrokeWithTheSameLengthRefreshesUnchangedEncoding() = fixture { f ->
        val input = panel(stroke = StrokeFilterState(sequence = "h", available = true))
        f.ui.update(input)
        f.assertDisplay("ni ㇐")

        val changed = input.copy(stroke = input.stroke.copy(sequence = "n"))
        assertSame(input.preedit, changed.preedit)
        assertSame(input.auxUp, changed.auxUp)
        assertSame(input.auxDown, changed.auxDown)
        f.ui.update(changed)
        f.assertDisplay("ni ㇔")
        f.ui.update(changed)
        f.assertDisplay("ni ㇔")
    }

    @Test fun unavailableAndDefaultStatesDoNotLeaveStaleStrokeText() = fixture { f ->
        val input = panel(
            auxDown = plain("说明"),
            stroke = StrokeFilterState(sequence = "hs", available = true),
        )
        for (inactive in listOf(
            StrokeFilterState(sequence = "hs", available = false),
            StrokeFilterState(),
        )) {
            f.ui.update(input)
            f.assertDisplay("ni ㇐㇑", "说明")
            f.ui.update(input.copy(stroke = inactive))
            f.assertDisplay("ni", "说明")
        }
        f.ui.update(FcitxEvent.InputPanelEvent.Data())
        f.assertDisplay("")
    }

    @Test fun strokesAloneAreVisibleWithoutLocalPreeditAndDisappearWhenInactive() = fixture { f ->
        // Client-side preedit leaves the local panel empty. Both empty cursor conventions
        // must render strokes without a leading separator or a synthetic cursor.
        for (emptyPreedit in listOf(FormattedText.Empty, plain("", cursor = 0))) {
            val input = panel(
                preedit = emptyPreedit,
                stroke = StrokeFilterState(sequence = "pn", available = true),
            )
            for (inactive in listOf(
                StrokeFilterState(available = true),
                StrokeFilterState(sequence = "pn", available = false),
                StrokeFilterState(),
            )) {
                f.ui.update(input)
                f.assertDisplay("㇓㇔")
                assertNoCursor(f.up)
                f.ui.update(input.copy(stroke = inactive))
                f.assertDisplay("")
            }
        }
    }

    @Test fun auxiliaryLinesAndSharedInputDataRemainUnmodified() = fixture { f ->
        val input = panel(
            preedit = FormattedText(arrayOf("ni"), intArrayOf(TextFormatFlag.Underline.flag), 2),
            auxUp = plain("提示:"),
            auxDown = plain("候选说明"),
            stroke = StrokeFilterState(sequence = "hs", available = true),
        )
        // Copy the mutable arrays as well: a shallow data-class copy would miss mutations.
        val original = input.copy(
            preedit = snapshot(input.preedit),
            auxUp = snapshot(input.auxUp),
            auxDown = snapshot(input.auxDown),
            tabs = input.tabs.copyOf(),
            auxBarActions = input.auxBarActions.copyOf(),
        )
        val clientPreedit = FcitxEvent.ClientPreeditEvent(input.preedit)

        f.ui.update(input)
        f.assertDisplay("提示:ni ㇐㇑", "候选说明")
        assertEquals(original, input)
        assertSame(input.preedit, clientPreedit.data)
        assertEquals(original.preedit, clientPreedit.data)

        f.ui.update(input.copy(stroke = StrokeFilterState()))
        f.assertDisplay("提示:ni", "候选说明")
        assertEquals(original, input)
        assertEquals(original.preedit, clientPreedit.data)
    }

    @Test fun middleCursorStaysInTheOriginalEncodingAfterAuxiliaryPrefix() = fixture { f ->
        val input = panel(
            preedit = plain("nihao", cursor = 2),
            auxUp = plain("拼音:"),
            stroke = StrokeFilterState(sequence = "hs", available = true),
        )
        f.ui.update(input)

        f.assertDisplay("拼音:ni|hao ㇐㇑")
        assertCursor(f.up, 5)
        f.ui.update(input.copy(stroke = input.stroke.copy(sequence = "hsp")))
        f.assertDisplay("拼音:ni|hao ㇐㇑㇓")
        assertCursor(f.up, 5)
    }

    @Test fun endCursorDoesNotMoveIntoTheAppendedStrokeSuffix() = fixture { f ->
        val input = panel(
            preedit = plain("ni", cursor = 2),
            stroke = StrokeFilterState(sequence = "hs", available = true),
        )
        f.ui.update(input)
        f.assertDisplay("ni ㇐㇑")
        // Existing rendering omits the cursor at the end of the original preedit.
        assertNoCursor(f.up)

        f.ui.update(input.copy(auxUp = plain("拼音:")))
        f.assertDisplay("拼音:ni ㇐㇑")
        assertNoCursor(f.up)
    }

    @Test fun supplementaryCharactersKeepUtf16CursorOffsetsAndSurrogatePairs() = fixture { f ->
        val input = panel(
            preedit = plain("𠀀a", cursor = 2),
            auxUp = plain("🙂:"),
            stroke = StrokeFilterState(sequence = "z", available = true),
        )
        f.ui.update(input)

        f.assertDisplay("🙂:𠀀|a ㇖")
        assertCursor(f.up, 5)
        f.ui.update(input.copy(preedit = input.preedit.copy(cursor = 3)))
        f.assertDisplay("🙂:𠀀a ㇖")
        assertNoCursor(f.up)
    }

    @Test fun changingStyleRefreshesTheSamePanelAndKeepsColorsAndAuxiliaryFormatting() = fixture { f ->
        val style = AppPrefs.getInstance().keyboard.preeditCursorStyle
        val input = panel(
            preedit = FormattedText(
                arrayOf("𠀀", "ni", "hao"),
                intArrayOf(TextFormatFlag.PreeditConfirmed.flag, TextFormatFlag.Underline.flag,
                    TextFormatFlag.PreeditRemainder.flag),
                cursor = 4,
            ),
            auxUp = plain("拼音:"),
            auxDown = FormattedText(arrayOf("提示"), intArrayOf(TextFormatFlag.Underline.flag), -1),
            stroke = StrokeFilterState(sequence = "h", available = true),
        )
        for ((choice, marker) in listOf(
            PreeditCursorStyle.Underline to "|",
            PreeditCursorStyle.Caret to "‸",
            PreeditCursorStyle.Hidden to "",
            PreeditCursorStyle.Underline to "|",
        )) {
            style.setValue(choice)
            f.ui.update(input)
            f.assertDisplay("拼音:𠀀ni" + marker + "hao ㇐", "提示")
            val up = f.up.text as Spanned
            val down = f.down.text as Spanned
            val underline = choice == PreeditCursorStyle.Underline
            if (underline) assertCursor(f.up, 7) else assertNoCursor(f.up)
            assertEquals(underline, up.getSpans(0, up.length, PreeditUnderlineSpan::class.java).isNotEmpty())
            assertEquals(1, down.getSpans(0, down.length, PreeditUnderlineSpan::class.java).size)
            // “ni” uses the normal text color. Only the following “hao” is dimmed.
            assertEquals(0, up.getSpans(5, 7, ForegroundColorSpan::class.java).size)
            val suffix = 7 + marker.length
            val remainder = up.getSpans(suffix, suffix + 3, ForegroundColorSpan::class.java).single()
            val color = f.up.currentTextColor
            assertEquals(ColorUtils.setAlphaComponent(color, Color.alpha(color) * 7 / 10), remainder.foregroundColor)
            assertEquals(suffix + 3, up.getSpanEnd(remainder))
            assertSpanRange(up, up.getSpans(3, 5, ForegroundColorSpan::class.java).single(), 3, 5)
            assertSpanRange(up, up.getSpans(0, up.length, BackgroundColorSpan::class.java).single(), 3, 5)
        }
        val client = input.preedit.toSpannedString(0)
        assertEquals("𠀀nihao", client.toString())
        assertSpanRange(client, client.getSpans(0, client.length, UnderlineSpan::class.java).single(), 2, 4)
    }

    @Test fun caretUsesOnlyValidEncodingPositionsAndRecognizesTheEngineSoftCursor() = fixture { f ->
        val style = AppPrefs.getInstance().keyboard.preeditCursorStyle
        val input = panel(auxUp = plain("提示:"), stroke = StrokeFilterState(sequence = "h", available = true))
        style.setValue(PreeditCursorStyle.Caret)
        for ((text, cursor, expected) in listOf(
            Triple("ni", 0, "‸ni"), Triple("ni", 2, "ni‸"), Triple("ni‸", 2, "ni‸"),
            Triple("ni", -1, "ni"), Triple("ni", 3, "ni"), Triple("", 0, ""),
            Triple("𠀀ni", 1, "𠀀ni"), Triple("𠀀ni", 2, "𠀀‸ni"),
        )) {
            f.ui.update(input.copy(preedit = plain(text, cursor)))
            f.assertDisplay("提示:" + expected + " ㇐")
        }
        val soft = panel(preedit = plain("^a‸b‸", cursor = 2))
        f.ui.update(soft)
        f.assertDisplay("^a‸b‸")
        style.setValue(PreeditCursorStyle.Hidden)
        f.ui.update(soft)
        f.assertDisplay("^ab‸")
        style.setValue(PreeditCursorStyle.Underline)
        f.ui.update(soft)
        f.assertDisplay("^a|b‸")
        assertCursor(f.up, 2)
        assertEquals("^a‸b‸", soft.preedit.toString())
        f.ui.update(panel(preedit = plain("ni‸", cursor = 2)))
        f.assertDisplay("ni")
        assertNoCursor(f.up)
    }

    @Test fun originalFormattingSpansSurviveWithoutBleedingIntoStrokeSuffix() = fixture { f ->
        val input = panel(
            preedit = FormattedText(
                arrayOf("ni", "hao"),
                intArrayOf(
                    TextFormatFlag.Underline.flag or TextFormatFlag.Bold.flag,
                    TextFormatFlag.HighLight.flag or TextFormatFlag.Italic.flag,
                ),
                5,
            ),
            auxUp = FormattedText(arrayOf("提示:"), intArrayOf(TextFormatFlag.Strike.flag), -1),
            auxDown = FormattedText(arrayOf("说明"), intArrayOf(TextFormatFlag.Underline.flag), -1),
            stroke = StrokeFilterState(sequence = "hs", available = true),
        )
        f.ui.update(input)
        f.assertDisplay("提示:nihao ㇐㇑", "说明")

        val up = f.up.text as Spanned
        assertSpanRange(up, up.getSpans(0, up.length, StrikethroughSpan::class.java).single(), 0, 3)
        assertEquals(0, up.getSpans(0, up.length, UnderlineSpan::class.java).size)
        assertSpanRange(up, up.getSpans(0, up.length, PreeditUnderlineSpan::class.java).single(), 3, 5)
        val styles = up.getSpans(0, up.length, StyleSpan::class.java)
        assertEquals(2, styles.size)
        assertSpanRange(up, styles.single { it.style == Typeface.BOLD }, 3, 5)
        assertSpanRange(up, styles.single { it.style == Typeface.ITALIC }, 5, 8)
        val highlight = up.getSpans(0, up.length, BackgroundColorSpan::class.java).single()
        assertSpanRange(up, highlight, 5, 8)
        assertEquals(ThemePreset.PixelLight.genericActiveBackgroundColor, highlight.backgroundColor)
        assertEquals(0, up.getSpans(8, up.length, CharacterStyle::class.java).size)
        assertNoCursor(f.up)

        val down = f.down.text as Spanned
        assertEquals(0, down.getSpans(0, down.length, UnderlineSpan::class.java).size)
        assertSpanRange(down, down.getSpans(0, down.length, PreeditUnderlineSpan::class.java).single(), 0, 2)
    }

    @Test fun truncatedScanWarningUsesAuxiliaryTextWithoutAddingFilterControls() = fixture { f ->
        val input = panel(
            auxDown = plain("说明"),
            stroke = StrokeFilterState(sequence = "h", available = true, truncated = true),
        )
        f.ui.update(input)
        f.assertDisplay("ni ㇐", "说明 结果不全")
        assertEquals("说明 候选扫描已到上限或未完整读取，结果可能不全", f.down.contentDescription)
        assertEquals("说明", input.auxDown.toString())
        f.ui.update(input.copy(stroke = input.stroke.copy(truncated = false)))
        f.assertDisplay("ni ㇐", "说明")
        assertEquals(null, f.down.contentDescription)
        f.ui.update(input.copy(auxDown = FormattedText.Empty))
        f.assertDisplay("ni ㇐", "结果不全")
        f.ui.update(FcitxEvent.InputPanelEvent.Data())
        f.assertDisplay("")
        assertEquals(null, f.down.contentDescription)
    }

    @Test fun tipsAndAuxiliaryChoicesHaveSeparateTargetsEvenWithoutEditorText() = fixture { f ->
        val picks = mutableListOf<AuxiliaryTarget>()
        val ui = PreeditUi(f.ui.ctx, ThemePreset.PixelLight, onAuxiliarySelected = { picks += it })
        val views = (ui.root as ViewGroup).descendants
        val tip = PanelTip("error", "无效日期")
        val prompt = panel(preedit = FormattedText.Empty).copy(auxiliary = AuxiliaryPanel(listOf(tip), emptyList()))
        ui.update(prompt)
        assertTrue(ui.visible)
        val message = views.filterIsInstance<TextView>().single { it.text.toString() == tip.text }
        assertFalse(message.isClickable)
        assertFalse(message.performClick())
        val target = AuxiliaryTarget(7, 42, 1)
        fun withTarget(item: AuxiliaryTarget) = prompt.copy(
            auxiliary = AuxiliaryPanel(listOf(tip), listOf(AuxiliaryCandidate("emoji", "😀", "笑脸", item)))
        )
        ui.update(withTarget(target))
        val oldView = views.filterIsInstance<TextView>().single { it.isClickable }
        assertEquals("😀 笑脸", oldView.contentDescription)
        val next = target.copy(revision = 43)
        ui.update(withTarget(next))
        oldView.performClick()
        val currentView = views.filterIsInstance<TextView>().single { it.isClickable }
        currentView.performClick()
        ui.update(panel(preedit = FormattedText.Empty))
        assertFalse(ui.visible)
        currentView.performClick()
        assertEquals(listOf(next), picks)
    }

    @Test fun idleDateIsSeparateFromCompositionAndOldClicksExpire() = fixture { f ->
        val ui = f.ui
        val commits = mutableListOf<String>()
        fun clocks() = (ui.root as ViewGroup).descendants.filterIsInstance<TextClock>().toList()
        ui.update(FcitxEvent.InputPanelEvent.Data())
        assertTrue(clocks().isEmpty())
        assertFalse(ui.visible)
        ui.setIdleDate(true) { commits.add(it) }
        val clock = clocks().single()
        assertTrue(ui.visible)
        assertEquals("yyyy年M月d日", clock.format24Hour)
        assertTrue(clock.text.isNotEmpty())
        clock.performClick()
        ui.update(panel())
        ui.setIdleDate(true) { commits.add(it) }
        assertTrue(clocks().isEmpty())
        f.assertDisplay("ni")
        ui.update(FcitxEvent.InputPanelEvent.Data())
        ui.setIdleDate(true) { commits.add(it) }
        clock.performClick()
        ui.setIdleDate(false) {}
        assertFalse(ui.visible)
        assertEquals(listOf(clock.text.toString()), commits)
    }

    @Test fun idleDateRequiresAnEmptyReadyEngineIncludingClientPreeditAndCandidates() {
        val state = object : FcitxImmediateState {
            override val eventFlow = MutableSharedFlow<FcitxEvent<*>>()
            override var isReady = true
            override var acceptsInput = true
            override val inputMethodEntryCached get() = error("unused")
            override val statusAreaActionsCached get() = error("unused")
            override var clientPreeditCached = FormattedText.Empty
            override var inputPanelCached = FcitxEvent.InputPanelEvent.Data()
            override var candidateEventCached: FcitxEvent<*>? = null
        }
        assertTrue(state.isIdleForDate())
        state.clientPreeditCached = plain("ni")
        assertFalse(state.isIdleForDate())
        state.clientPreeditCached = FormattedText.Empty
        val empty = FcitxEvent.InputPanelEvent.Data()
        for (busy in listOf(panel(), empty.copy(auxUp = plain("提示")),
            empty.copy(auxiliary = AuxiliaryPanel(listOf(PanelTip("info", "提示")), emptyList())),
            empty.copy(stroke = StrokeFilterState(sequence = "h")))) {
            state.inputPanelCached = busy
            assertFalse(state.isIdleForDate())
        }
        state.inputPanelCached = empty
        state.candidateEventCached = FcitxEvent.CandidateListEvent(FcitxEvent.CandidateListEvent.Data(total = 1))
        assertFalse(state.isIdleForDate())
        state.candidateEventCached = FcitxEvent.PagedCandidateEvent(FcitxEvent.PagedCandidateEvent.Data.Empty)
        assertTrue(state.isIdleForDate())
        // A successful native get_context without a menu leaves the entire menu zeroed.
        fun firstPage(words: Array<String>): FcitxEvent<*> {
            val snapshot = Snapshot(
                generation = 1, revision = 1, optionsRevision = 1, handled = true, gate = 0,
                commit = "", preedit = "", schema = "test", ascii = false, page = 0, lastPage = false,
                cursorBytes = 0, candidates = words, comments = emptyArray(), tabs = emptyArray(),
                schemaName = "test", highlighted = 0, preview = "", labels = emptyArray()
            )
            return DirectRimePresentation.candidateEvent(snapshot, 1, DirectRimePresentation.candidates(snapshot))
        }
        state.candidateEventCached = firstPage(arrayOf("选项"))
        assertFalse(state.isIdleForDate())
        state.candidateEventCached = firstPage(emptyArray())
        assertTrue(state.isIdleForDate())
        state.acceptsInput = false
        assertFalse(state.isIdleForDate())
        state.acceptsInput = true
        state.isReady = false
        assertFalse(state.isIdleForDate())
    }

    @Test fun optionalGradientKeepsLegibleTextAndDoesNotChangeDefaultTargets() = fixture { f ->
        for (theme in listOf(ThemePreset.PixelLight, ThemePreset.PixelDark)) {
            for (accent in CandidateAccent.entries) {
                val base = ColorUtils.setAlphaComponent(theme.backgroundColor, 255)
                val palette = accent.capsule(theme, base)
                for (surface in listOf(base, ColorUtils.compositeColors(palette.start, base))) {
                    assertTrue(ColorUtils.calculateContrast(palette.ink, surface) >= 4.5)
                    assertTrue(ColorUtils.calculateContrast(palette.error, surface) >= 4.5)
                    assertTrue(ColorUtils.calculateContrast(palette.arrow, surface) >= 3.0)
                }
                assertEquals(theme.genericActiveForegroundColor, accent.foreground(theme, highlightImage = true))
            }
        }
        val target = AuxiliaryTarget(3, 9, 0)
        for (gradient in listOf(false, true)) {
            val picks = mutableListOf<AuxiliaryTarget>()
            val ui = PreeditUi(f.ui.ctx, ThemePreset.PixelLight, gradient = gradient,
                onAuxiliarySelected = { picks += it })
            ui.update(panel().copy(auxiliary = AuxiliaryPanel(emptyList(),
                listOf(AuxiliaryCandidate("emoji", "😀", "", target)))))
            val strip = (ui.root as ViewGroup).descendants.filterIsInstance<AuxiliaryStrip>().single()
            val choice = strip.descendants.filterIsInstance<TextView>().single()
            assertEquals(gradient, strip.background != null)
            assertEquals(!gradient, choice.background != null)
            choice.performClick()
            assertEquals(listOf(target), picks)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun singleLineRevealsAppendedLettersWithoutScrollingAuxiliaryOptionsOrWrappingHints() = fixture { f ->
        val ui = PreeditUi(f.ui.ctx, ThemePreset.PixelLight, singleLine = true, gradient = true,
            cursorStyleProvider = { PreeditCursorStyle.Hidden })
        val root = ui.root as ViewGroup
        val choices = List(30) { AuxiliaryCandidate("lookup", "查词", "", AuxiliaryTarget(7, 2, it)) }
        fun render(value: FcitxEvent.InputPanelEvent.Data) {
            ui.update(value)
            root.measure(View.MeasureSpec.makeMeasureSpec(480, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            root.layout(0, 0, 480, root.measuredHeight)
        }
        fun compose(code: String, cursor: Int = code.length) = render(
            panel(preedit = plain(code, cursor)).copy(auxiliary = AuxiliaryPanel(emptyList(), choices))
        )
        val code = "nihao".repeat(50)
        compose(code)
        val strip = root.descendants.filterIsInstance<AuxiliaryStrip>().single()
        val options = strip.descendants.filterIsInstance<HorizontalScrollView>().single()
        val viewport = root.descendants.filterIsInstance<HorizontalScrollView>().single { it !== options }
        val text = viewport.getChildAt(0) as TextView
        assertEquals(1, text.lineCount)
        assertTrue(viewport.scrollX > 0)
        options.scrollTo(60, 0)
        compose(code + "z")
        assertEquals(text.width, viewport.scrollX + viewport.width)
        assertEquals(viewport.height, strip.height)
        compose(code + "z", 0)
        assertEquals(0, viewport.scrollX)
        assertEquals(60, options.scrollX)
        compose(code)
        compose("ni")
        assertEquals(0, viewport.scrollX)
        render(panel(preedit = FormattedText.Empty, auxUp = plain(code)))
        assertTrue(text.lineCount > 1)
    }

    @Test fun compactAlignmentMovesTheWholeStripAndLongListsCanScroll() = fixture { f ->
        var alignment = AuxiliaryAlignment.Follow
        val ui = PreeditUi(f.ui.ctx, ThemePreset.PixelLight, alignmentProvider = { alignment })
        val strip = (ui.root as ViewGroup).descendants.filterIsInstance<AuxiliaryStrip>().single()
        val word = AuxiliaryCandidate("lookup", "扫描", "", AuxiliaryTarget(7, 10, 0))
        val short = panel().copy(auxiliary = AuxiliaryPanel(emptyList(), listOf(word)))
        fun render(value: FcitxEvent.InputPanelEvent.Data) {
            ui.update(value)
            ui.root.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            ui.root.layout(0, 0, 800, ui.root.measuredHeight)
        }
        render(short)
        val original = strip.left
        val width = strip.width
        assertTrue(strip.right < 800)
        alignment = AuxiliaryAlignment.End
        render(short)
        assertTrue(strip.left > original)
        assertEquals(800, strip.right)
        assertEquals(width, strip.width)
        alignment = AuxiliaryAlignment.Follow
        val choices = List(48) { word.copy(target = word.target.copy(index = it)) }
        render(panel(preedit = plain("a".repeat(180))).copy(auxiliary = AuxiliaryPanel(emptyList(), choices)))
        assertTrue(strip.left <= 480)
        val scroller = strip.descendants.filterIsInstance<HorizontalScrollView>().single()
        assertTrue(scroller.width > 0 && scroller.getChildAt(0).width > scroller.width)
        scroller.scrollTo(100, 0)
        assertTrue(scroller.scrollX > 0)
        render(short)
        assertEquals(0, scroller.scrollX)
    }

    private class Fixture(val ui: PreeditUi) {
        // Discover the real upper/lower TextViews through the public root, without reflection
        // or assumptions about the intermediate decoration wrappers.
        private val textViews = (ui.root as ViewGroup).descendants.filterIsInstance<TextView>().toList()

        init {
            assertEquals("PreeditUi must expose its two text rows", 2, textViews.size)
        }

        val up: TextView = textViews[0]
        val down: TextView = textViews[1]

        fun assertDisplay(upText: String, downText: String = "") {
            assertEquals("Upper encoding row", upText, up.text.toString())
            assertEquals("Lower auxiliary row", downText, down.text.toString())
            assertEquals(if (upText.isNotEmpty()) View.VISIBLE else View.GONE, up.visibility)
            assertEquals(if (downText.isNotEmpty()) View.VISIBLE else View.GONE, down.visibility)
            assertEquals("Shared renderer visibility", upText.isNotEmpty() || downText.isNotEmpty(), ui.visible)
        }
    }

    private fun fixture(block: (Fixture) -> Unit) {
        val context = RuntimeEnvironment.getApplication()
        val originalFonts = FontProviders.provider
        try {
            // Like CandidateRenderingStateTest, avoid asynchronous custom-font loading and
            // restore the global provider so this fixture cannot leak into other tests.
            FontProviders.provider = object : FontProviderApi {
                override fun clearCache() {}
                override val fontTypefaceMap = mutableMapOf<String, Typeface?>("preedit_font" to Typeface.DEFAULT)
                override val fontSizeMap = mutableMapOf("preedit_font" to 16f)
            }
            block(Fixture(PreeditUi(context, ThemePreset.PixelLight)))
        } finally {
            FontProviders.provider = originalFonts
        }
    }

    private fun panel(
        preedit: FormattedText = plain("ni"),
        auxUp: FormattedText = FormattedText.Empty,
        auxDown: FormattedText = FormattedText.Empty,
        stroke: StrokeFilterState = StrokeFilterState(),
    ) = FcitxEvent.InputPanelEvent.Data(
        preedit = preedit,
        auxUp = auxUp,
        auxDown = auxDown,
        tabs = emptyArray(),
        stroke = stroke,
    )

    private fun plain(text: String, cursor: Int = -1) =
        FormattedText(arrayOf(text), intArrayOf(TextFormatFlag.NoFlag.flag), cursor)

    private fun snapshot(text: FormattedText) =
        text.copy(strings = text.strings.copyOf(), flags = text.flags.copyOf())

    private fun assertNoCursor(view: TextView) {
        val text = view.text as? Spanned
        val count = text?.let { it.getSpans(0, it.length, PreeditUi.CursorSpan::class.java).size } ?: 0
        assertEquals("No synthetic cursor may enter the stroke suffix", 0, count)
    }

    private fun assertCursor(view: TextView, start: Int) {
        val text = view.text as Spanned
        val cursors = text.getSpans(0, text.length, PreeditUi.CursorSpan::class.java)
        assertEquals(1, cursors.size)
        assertSpanRange(text, cursors.single(), start, start + 1)
        assertEquals("|", text.subSequence(start, start + 1).toString())
    }

    private fun assertSpanRange(text: Spanned, span: Any, start: Int, end: Int) {
        assertEquals(start, text.getSpanStart(span))
        assertEquals(end, text.getSpanEnd(span))
        assertEquals(Spanned.SPAN_INCLUSIVE_EXCLUSIVE, text.getSpanFlags(span))
    }
}
