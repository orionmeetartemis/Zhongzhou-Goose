/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core

import org.fcitx.directrime.Snapshot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectRimePresentationTest {
    private fun snapshot(
        generation: Long = 7,
        gate: Int = 0,
        preedit: String = "a😀b",
        cursorBytes: Int = 5,
        candidates: Array<String> = arrayOf("你", "好"),
        comments: Array<String> = arrayOf("nǐ"),
        tabs: Array<String> = arrayOf("同标签", "次标签"),
        labels: Array<String> = arrayOf("甲 "),
        page: Int = 2,
        lastPage: Boolean = false,
        highlighted: Int = 1,
        preview: String = "预览",
        tabsRevision: Long = 30,
        selStartBytes: Int = 0,
        selEndBytes: Int = 0,
        panelRevision: Long = 0,
        tips: Array<String>? = null,
        aux: Array<String>? = null,
        stroke: String = "",
    ) = Snapshot(
        generation,
        11,
        5,
        false,
        gate,
        "",
        preedit,
        "fixture",
        false,
        page,
        lastPage,
        cursorBytes,
        candidates,
        comments,
        tabs,
        "Fixture",
        highlighted,
        preview,
        labels,
        tabsRevision = tabsRevision,
        selStartBytes = selStartBytes,
        selEndBytes = selEndBytes,
        panelRevision = panelRevision,
        panelTips = tips,
        auxiliaryCandidates = aux,
        strokeSequence = stroke,
    )

    @Test fun auxiliaryTargetsDoNotChangeEditorTextAndUseTheOriginalIndices() {
        val source = snapshot(panelRevision = 42, tips = arrayOf("error", "日期错误"),
            aux = arrayOf("", "", "", "emoji", "😀", "笑脸", "lookup", "扫描", ""))
        fun panel(s: Snapshot, mode: String = "No", direct: Boolean = false) =
            DirectRimePresentation.inputPanel(s, mode, direct, true, "状态", "", 9)
        val displayed = panel(source)
        assertEquals("a😀b", displayed.preedit.toString())
        assertEquals(3, displayed.preedit.cursor)
        assertEquals("状态", displayed.auxUp.toString())
        val row = requireNotNull(displayed.auxiliary)
        assertEquals(listOf(PanelTip("error", "日期错误")), row.tips)
        assertEquals(listOf("😀", "扫描"), row.candidates.map { it.text })
        assertEquals(AuxiliaryTarget(7, 42, 1), row.candidates.first().target)
        assertEquals(AuxiliaryTarget(7, 42, 2), row.candidates.last().target)
        val inline = panel(Snapshot.reusePresentation(source, 12), "ComposingText")
        assertTrue(inline.preedit.isEmpty())
        assertEquals(row, inline.auxiliary)
        val target = row.candidates.last().target
        assertTrue(target.matches(source))
        assertFalse(target.copy(index = 0).matches(source))
        assertFalse(target.copy(index = -1).matches(source))
        assertFalse(target.copy(index = Int.MAX_VALUE).matches(source))
        assertFalse(target.copy(revision = 43).matches(source))
        assertFalse(target.copy(inputSession = 8).matches(source))
        assertNull(panel(source, direct = true).auxiliary)
        assertNull(DirectRimePresentation.inputPanel(source, "No", false, false, "", "", 0).auxiliary)
        val filtered = snapshot(panelRevision = 42, tips = source.panelTips, aux = source.auxiliaryCandidates, stroke = "h")
        assertFalse(target.matches(filtered))
        assertEquals(AuxiliaryPanel(row.tips, emptyList()), panel(filtered).auxiliary)
        assertFalse(snapshot(panelRevision = 42, tips = source.panelTips).isUnchangedRelease(source))
        assertFalse(snapshot(panelRevision = 42, aux = source.auxiliaryCandidates).isUnchangedRelease(source))
        assertFalse(displayed == displayed.copy(auxiliary = null))
        assertNull(panel(snapshot(gate = 1, tips = source.panelTips)).auxiliary)
        assertFalse(snapshot(panelRevision = 43, tips = source.panelTips,
            aux = source.auxiliaryCandidates).isUnchangedRelease(source))
    }

    @Test fun wanxiangSymbolModeSurvivesReuseAndInvalidatesIdenticalDisplay() {
        val value = snapshot()
        val reused = Snapshot.reusePresentation(value, 12)
        assertTrue(reused.isUnchangedRelease(value))
        val ordinary = DirectRimePresentation.inputPanel(value, "No", false, true, "", "", 0)
        val command = DirectRimePresentation.inputPanel(reused, "No", false, true, "", "", 0,
            wanxiangSymbolMode = true)
        assertTrue(command.wanxiangSymbolMode)
        assertFalse(ordinary == command)
        assertEquals(ordinary, command.copy(wanxiangSymbolMode = false))
    }

    @Test fun symbolCommandsMatchRawPrefixesOnly() {
        for (letter in 'A'..'Z') assertTrue(DirectRimePresentation.isSymbolCommand("${letter}12"))
        for (code in listOf("/rc", "/rc2026", "V(2-1)")) assertTrue(DirectRimePresentation.isSymbolCommand(code))
        for (code in listOf(null, "", "ni", "/r", "/RC", "aV", "1/rc", "１２", "Ａ")) {
            assertFalse(DirectRimePresentation.isSymbolCommand(code))
        }
    }

    @Test fun mapsPreeditModesWithoutHoldingPresentationState() {
        val value = snapshot()
        val composing = DirectRimePresentation.clientPreedit(value, "ComposingText")
        assertEquals("a😀b", composing.toString())
        assertEquals(3, composing.cursor)
        assertArrayEquals(intArrayOf(TextFormatFlag.Underline.flag), composing.flags)

        val preview = DirectRimePresentation.clientPreedit(value, "CommitPreview")
        assertEquals("预览", preview.toString())
        assertEquals(2, preview.cursor)
        assertArrayEquals(intArrayOf(TextFormatFlag.Underline.flag), preview.flags)

        assertSame(FormattedText.Empty, DirectRimePresentation.clientPreedit(value, "No"))
        assertSame(FormattedText.Empty, DirectRimePresentation.clientPreedit(value, "unknown"))
    }

    @Test fun mapsPanelTextAndVersionedTabTargets() {
        val value = snapshot()
        val panel = DirectRimePresentation.inputPanel(
            value,
            "No",
            directInput = false,
            bindingUsable = true,
            statusHint = "状态提示",
            startupError = "",
            statusHintId = 44,
        )

        assertEquals("a😀b", panel.preedit.toString())
        assertEquals(3, panel.preedit.cursor)
        assertEquals("状态提示", panel.auxUp.toString())
        assertEquals(44, panel.statusHintId)
        assertEquals(listOf("同标签", "次标签"), panel.tabs.map { it.text })
        panel.tabs.forEachIndexed { index, tab ->
            assertEquals(CandidateTabActionTarget(CandidateTabActionContext(7, 30), index), tab.tabTarget)
        }

        val newer = DirectRimePresentation.inputPanel(
            snapshot(tabsRevision = 31),
            "ComposingText",
            directInput = false,
            bindingUsable = true,
            statusHint = "状态提示",
            startupError = "",
            statusHintId = 45,
        )
        assertSame(FormattedText.Empty, newer.preedit)
        assertEquals(31, newer.tabs[0].tabTarget!!.context.version)
        assertFalse(panel.tabs.contentEquals(newer.tabs))
    }

    @Test fun separatesConfirmedActiveAndRemainingPreedit() {
        val value = snapshot(preedit = "你😀nihao", cursorBytes = 12, selStartBytes = 7, selEndBytes = 9)
        val panel = DirectRimePresentation.inputPanel(value, "No", false, true, "", "", 0).preedit
        assertArrayEquals(arrayOf("你😀", "ni", "hao"), panel.strings)
        assertArrayEquals(intArrayOf(TextFormatFlag.PreeditConfirmed.flag, TextFormatFlag.Underline.flag, TextFormatFlag.PreeditRemainder.flag), panel.flags)
        assertEquals("你😀nihao", panel.toString())
        assertEquals(8, panel.cursor)
        assertArrayEquals(intArrayOf(TextFormatFlag.Underline.flag), DirectRimePresentation.clientPreedit(value, "ComposingText").flags)
    }

    @Test fun confirmedRegionGrowsOnlyWhenSelectionMovesForward() {
        fun panel(text: String, start: Int, end: Int) = DirectRimePresentation.inputPanel(
            snapshot(preedit = text, cursorBytes = text.toByteArray().size, selStartBytes = start, selEndBytes = end),
            "No", false, true, "", "", 0,
        ).preedit
        val active = TextFormatFlag.Underline.flag
        val confirmed = TextFormatFlag.PreeditConfirmed.flag
        val remainder = TextFormatFlag.PreeditRemainder.flag
        val initial = panel("nihaow", 0, 2)
        assertArrayEquals(arrayOf("ni", "haow"), initial.strings)
        assertArrayEquals(intArrayOf(active, remainder), initial.flags)
        val partial = panel("你haow", 3, 6)
        assertArrayEquals(arrayOf("你", "hao", "w"), partial.strings)
        assertArrayEquals(intArrayOf(confirmed, active, remainder), partial.flags)
        val next = panel("你好w", 6, 7)
        assertArrayEquals(arrayOf("你好", "w"), next.strings)
        assertArrayEquals(intArrayOf(confirmed, active), next.flags)
        assertEquals(3, next.cursor)
    }

    @Test fun invalidOrEmptyPreeditSelectionsStayUnformatted() {
        for ((start, end) in listOf(0 to 0, 2 to 5, 1 to 3, 1 to 99, -1 to 5, 5 to 1)) {
            val value = snapshot(selStartBytes = start, selEndBytes = end)
            val panel = DirectRimePresentation.inputPanel(value, "No", false, true, "", "", 0).preedit
            // 2 to 5 starts inside the emoji; 1 to 3 ends inside it.
            assertArrayEquals(arrayOf("a😀b"), panel.strings)
            assertArrayEquals(intArrayOf(0), panel.flags)
        }
    }

    @Test fun appliesDirectInputAndUnavailableAuxiliaryPolicies() {
        val direct = DirectRimePresentation.inputPanel(
            snapshot(),
            "No",
            directInput = true,
            bindingUsable = true,
            statusHint = "不应显示",
            startupError = "",
            statusHintId = 4,
        )
        assertSame(FormattedText.Empty, direct.auxUp)

        val blocked = DirectRimePresentation.inputPanel(
            snapshot(gate = 2),
            "No",
            directInput = true,
            bindingUsable = false,
            statusHint = "不应显示",
            startupError = "准备失败",
            statusHintId = 9,
        )
        assertEquals("准备失败", blocked.auxUp.toString())
        assertEquals(0, blocked.statusHintId)

        val gateMessage = DirectRimePresentation.inputPanel(
            snapshot(gate = 2),
            "No",
            directInput = false,
            bindingUsable = false,
            statusHint = "",
            startupError = "",
            statusHintId = 9,
        )
        assertEquals("无可用方案，请导入方案并部署", gateMessage.auxUp.toString())
    }

    @Test fun reusesTheEmptyTabArrayWithoutCachingNonEmptyTabs() {
        val first = DirectRimePresentation.inputPanel(
            snapshot(tabs = emptyArray()), "No", false, true, "", "", 0
        )
        val second = DirectRimePresentation.inputPanel(
            snapshot(tabs = emptyArray()), "No", false, true, "", "", 0
        )
        assertSame(first.tabs, second.tabs)
    }

    @Test fun emptyMenuDoesNotAdvertisePaginationWhenLastPageIsUnset() {
        val value = snapshot(candidates = emptyArray(), page = 0, lastPage = false, highlighted = 0)
        val event = DirectRimePresentation.candidateEvent(value, 1, DirectRimePresentation.candidates(value))
        assertEquals(FcitxEvent.PagedCandidateEvent.Data.Empty, (event as FcitxEvent.PagedCandidateEvent).data)
    }

    @Test fun mapsCandidateMetadataWithoutBindingSelectionVersions() {
        val value = snapshot()
        val candidates = DirectRimePresentation.candidates(value)
        assertEquals(2, candidates.size)
        assertEquals("甲 ", candidates[0].label)
        assertEquals("你", candidates[0].text)
        assertEquals("nǐ", candidates[0].comment)
        assertEquals("2 ", candidates[1].label)
        assertEquals("好", candidates[1].text)
        assertEquals("", candidates[1].comment)
        assertTrue(candidates.all { it.selectionTarget == null })

        val paged = DirectRimePresentation.candidateEvent(value, 1, candidates) as FcitxEvent.PagedCandidateEvent
        assertSame(candidates, paged.data.candidates)
        assertEquals(1, paged.data.cursorIndex)
        assertTrue(paged.data.hasPrev)
        assertTrue(paged.data.hasNext)
        assertEquals(FcitxEvent.PagedCandidateEvent.LayoutHint.NotSet, paged.data.layoutHint)
        assertNull(paged.candidateActionContext)

        val listed = DirectRimePresentation.candidateEvent(value, 0, candidates) as FcitxEvent.CandidateListEvent
        assertSame(candidates, listed.data.candidates)
        assertEquals(-1, listed.data.total)
        assertNull(listed.candidateActionContext)
    }
}
