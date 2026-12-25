/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

/**
 * 空格键划动手势的归属判定。
 *
 * 空格键是唯一一个手势语义被设置开关接管的键，两种模式互斥：
 *
 * 1. **光标模式**——「划动空格键以移动光标」（`spaceSwipeMoveCursor`）开启：横向/纵向
 *    划动移动光标，按键自身配置的划动动作不生效。
 * 2. **划动动作模式**——开关关闭且按键配了划动动作：划动触发该动作。
 *
 * 两者都不成立时不参与划动手势（保持 `swipeEnabled = false`），这样手指在空格键上
 * 移动不会取消长按——语音输入的「按住说话」依赖长按判定，误取消会让录音半途中断。
 *
 * 抽成纯函数是为了让这条优先级规则可以被单元测试直接覆盖：它是本功能里最容易在
 * 后续改动中被改反的一处，而 `BaseKeyboard` 依赖 `AppPrefs`/`Context`，无法在 JVM
 * 测试里构造。
 */
internal fun resolveSpaceSwipeEnabled(
    cursorSwipeEnabled: Boolean,
    swipeAction: MacroAction?
): Boolean = cursorSwipeEnabled || swipeAction != null

/**
 * 空格键在「光标模式」下每走一步应当作用于谁。
 *
 * 上屏字词后预测插件会继续给出候选，此时编码区是空的：Rime 的上下文仍在组句状态
 * （候选来自空输入的预测段），方向键被 navigator 消费掉并返回「已处理」，于是按键
 * 既没有移动编码区光标（没有内容可移动），也没有落到编辑器，表现为划动无反应。
 * 编码区为空时把这一步转给编辑器光标，是否这么做由独立开关控制。
 */
internal enum class SpaceCursorTarget {
    /** 编码区有内容：交给 Rime 移动编码区光标。 */
    Rime,

    /** 编码区为空但有候选（预测）：直接移动编辑器内的文字光标。 */
    Editor,
}

/**
 * 判定一次空格划动的落点。
 *
 * 默认（包括开关关闭、编码区有内容）一律交给 Rime，与加开关之前完全一致。
 * 只有「开关打开 + 编码区为空 + 候选栏仍有内容」这一种组合改走编辑器：那时 Rime
 * 只是因为预测段仍在组句，编码区并没有可移动的内容。
 *
 * 编码区为空且没有候选时也不必介入：那种状态下方向键本来就不被 Rime 消费，
 * 会沿用既有的转发路径落到编辑器光标。
 */
internal fun resolveSpaceCursorTarget(
    editorCaretSwitchOn: Boolean,
    hasPreedit: Boolean,
    hasCandidates: Boolean
): SpaceCursorTarget = when {
    !editorCaretSwitchOn -> SpaceCursorTarget.Rime
    hasPreedit -> SpaceCursorTarget.Rime
    hasCandidates -> SpaceCursorTarget.Editor
    else -> SpaceCursorTarget.Rime
}

/**
 * 合成态的明细快照。
 *
 * [KeyboardWindow] 原本只向键盘广播合并后的「合成中」布尔值（编码区有内容**或**候选栏
 * 有内容），而空格划动要区分这两者才能判断方向键会不会被 Rime 的组句状态消费，所以
 * 额外发布这份明细。[composing] 与既有布尔值同义，避免同一判断在两处各写一遍。
 */
internal data class SpaceCompositionSnapshot(
    val hasPreedit: Boolean,
    val hasCandidates: Boolean,
) {
    val composing: Boolean get() = hasPreedit || hasCandidates
}
