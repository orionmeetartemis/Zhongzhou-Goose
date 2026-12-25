/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.InputMethodEntry

/**
 * Layout state owned by one [TextKeyboard] instance.
 *
 * Layout resolution used to read the shared `TextKeyboard.ime` companion field, so any
 * instance receiving an input method update — notably the keyboard previews in settings —
 * replaced the layout context of the real keyboard. Every keyboard now resolves its layout
 * and its aux bar from its own state, while the companion field keeps mirroring the real
 * input method for window-level callers such as keyboard height resolution.
 */
internal class TextKeyboardLayoutState(
    var ime: InputMethodEntry? = null,
    val isPreview: Boolean = false,
) {
    /**
     * 本次布局要用的排列（普通 / 分体），由 [BaseKeyboard] 每趟布局开始时写入，
     * 见 `BaseKeyboard.reloadLayout`。
     *
     * 放在实例状态里而不是读全局：设置页的预览键盘可能被强制成另一种排列（用户正在编辑
     * 的正是那一份），它绝不能顺手把真实键盘的排列也改掉。
     */
    var variant: LayoutVariant = LayoutVariant.Docked

    /** Aux bar config resolved by the last layout pass of this keyboard. */
    var auxBarConfig: AuxBarConfig? = null

    var candidateFilterSource: CandidateFilterSource = CandidateFilterSource()

    /** Legacy aux_bar.keys only; never replace this list with T9 function keys. */
    var auxBarKeys: List<Map<String, Any?>> = emptyList()

    val isAuxBarT9: Boolean
        get() = auxBarConfig?.let {
            it.pinLastKey && (it.position == AuxBarPosition.Left || it.position == AuxBarPosition.Right)
        } == true

    val effectiveAuxBarKeys: List<Map<String, Any?>>
        get() = if (isAuxBarT9) (auxBarConfig?.t9 ?: AuxBarT9Config()).keys else auxBarKeys

    /** Inputs that affect how a raw auxiliary key is resolved into its appearance and actions. */
    data class AuxBarKeyContext(
        val subModeLabel: String,
        val schemaId: String,
        val subModeName: String,
        val legacyTargetIsUp: Boolean
    )

    private var cachedAuxBarKeySource: List<Map<String, Any?>>? = null
    private var cachedAuxBarKeyContext: AuxBarKeyContext? = null
    private var cachedAuxBarKeyIsT9: Boolean = false
    private var cachedAuxBarKeyDefs: List<KeyDef> = emptyList()

    /** Cache the effective source and mode; toggling T9 must not reuse legacy definitions. */
    fun resolveAuxBarKeyDefs(context: AuxBarKeyContext, resolve: () -> List<KeyDef>): List<KeyDef> {
        val source = effectiveAuxBarKeys
        val isT9 = isAuxBarT9
        if (cachedAuxBarKeySource === source && cachedAuxBarKeyContext == context &&
            cachedAuxBarKeyIsT9 == isT9) {
            return cachedAuxBarKeyDefs
        }
        return resolve().also {
            cachedAuxBarKeySource = source
            cachedAuxBarKeyContext = context
            cachedAuxBarKeyIsT9 = isT9
            cachedAuxBarKeyDefs = it
        }
    }

    fun getLayout(variant: LayoutVariant): List<List<KeyDef>> {
        this.variant = variant
        return TextKeyboard.getLayout(this)
    }

    fun getAuxBarKeyDefs(): List<KeyDef> = TextKeyboard.getAuxBarKeyDefs(this)
}
