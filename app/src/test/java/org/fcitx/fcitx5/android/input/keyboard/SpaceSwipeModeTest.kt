/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 空格键划动手势的归属规则。
 *
 * 两种模式互斥且开关优先级更高：
 * - 开关开启 → 光标手势接管，按键配置的划动动作**不生效**；
 * - 开关关闭 → 配了划动动作才接管。
 *
 * 这条优先级是本功能最容易在后续改动中被改反的一处（把开关与动作写成"或"之后
 * 又顺手让动作优先），所以单独钉住。
 */
class SpaceSwipeModeTest {

    private val action = MacroAction(
        listOf(MacroStep.Tap(listOf(KeyRef.Fcitx("Left"))))
    )

    @Test
    fun cursorModeTakesOverEvenWhenSwipeActionConfigured() {
        assertTrue(
            "开关开启时光标手势必须参与，即使按键配了划动动作",
            resolveSpaceSwipeEnabled(cursorSwipeEnabled = true, swipeAction = action)
        )
    }

    @Test
    fun swipeActionTakesOverWhenCursorModeDisabled() {
        assertTrue(
            "开关关闭且配了划动动作时，划动动作必须生效",
            resolveSpaceSwipeEnabled(cursorSwipeEnabled = false, swipeAction = action)
        )
    }

    @Test
    fun cursorModeAloneStillEnablesSwipe() {
        assertTrue(
            "开关开启但没有划动动作时光标手势仍要生效",
            resolveSpaceSwipeEnabled(cursorSwipeEnabled = true, swipeAction = null)
        )
    }

    @Test
    fun neitherModeLeavesSwipeDisabled() {
        assertFalse(
            "开关关闭且没有划动动作时空格键不参与手势，避免滑动取消长按（按住说话）",
            resolveSpaceSwipeEnabled(cursorSwipeEnabled = false, swipeAction = null)
        )
    }

    @Test
    fun switchOffKeepsRimeEvenWithPredictionCandidates() {
        assertEquals(
            "开关关闭时即使只剩预测候选也必须保持原有行为，一律交给 Rime",
            SpaceCursorTarget.Rime,
            resolveSpaceCursorTarget(
                editorCaretSwitchOn = false,
                hasPreedit = false,
                hasCandidates = true
            )
        )
    }

    @Test
    fun preeditKeepsRimeSoDirectionKeysStillReachRime() {
        assertEquals(
            "编码区有内容时刷新码区光标，方向键本来就由 Rime 消费",
            SpaceCursorTarget.Rime,
            resolveSpaceCursorTarget(
                editorCaretSwitchOn = true,
                hasPreedit = true,
                hasCandidates = true
            )
        )
    }

    @Test
    fun predictionCandidatesWithoutPreeditGoToEditor() {
        assertEquals(
            "编码区已空但预测候选仍在时，方向键会被 Rime 吃掉，必须改走编辑器光标",
            SpaceCursorTarget.Editor,
            resolveSpaceCursorTarget(
                editorCaretSwitchOn = true,
                hasPreedit = false,
                hasCandidates = true
            )
        )
    }

    @Test
    fun emptyCompositionKeepsRime() {
        assertEquals(
            "编码区与候选栏都为空时不必介入：那种状态下方向键本来就不会被 Rime 消费",
            SpaceCursorTarget.Rime,
            resolveSpaceCursorTarget(
                editorCaretSwitchOn = true,
                hasPreedit = false,
                hasCandidates = false
            )
        )
    }

    @Test
    fun snapshotComposingMatchesWindowMerge() {
        assertFalse(
            "编码区与候选栏都为空时不算合成态",
            SpaceCompositionSnapshot(hasPreedit = false, hasCandidates = false).composing
        )
        assertTrue(
            "只剩预测候选时 KeyboardWindow 也判定为合成态，快照必须与之一致",
            SpaceCompositionSnapshot(hasPreedit = false, hasCandidates = true).composing
        )
        assertTrue(
            "编码区有内容时为合成态",
            SpaceCompositionSnapshot(hasPreedit = true, hasCandidates = false).composing
        )
    }
}
