/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import androidx.core.content.ContextCompat
import androidx.transition.Transition
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.EditorSessionTracker
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.wm.EssentialWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.mechdancer.dependency.manager.must

/**
 * 符号 / 表情 / 颜文字面板窗口。
 *
 * 面板独占键盘区域，左侧、底部和顶部分组由 [SymbolPanelStyle] 决定，
 * 见 `AppPrefs.symbols.symbolPanelStyle`。
 *
 * ### 为什么是 [InputWindow.SimpleInputWindow] 而不是 `ExtendedInputWindow`
 *
 * 本项目里 `ExtendedInputWindow` 会让工具栏（Kawaii Bar）整体切换到「标题栏」形态
 * （`KawaiiBarStateMachine.State.Title`），把主键盘那套按钮整片换掉。这不是想要的效果：
 * 用户要求**工具栏保持主键盘原样**，只把最左侧按钮换成返回箭头。
 *
 * 因此这里用普通窗口：窗口切换时工具栏不做任何形态切换，仍显示 `IdleUi`（主键盘工具栏），
 * 再由 `KawaiiBarComponent` 通过 `IdleUi.setBackToKeyboardMode` 只替换最左图标。
 *
 * 布局按键、宏以及天鹅风格的表情底栏都沿用同一面板切换入口。
 */
class PickerWindow(
    override val key: Key,
    private val catalogType: SymbolCatalogType,
    private val columns: Int,
    private val textSize: Float,
    private val policy: PickerPolicy = DefaultPickerPolicy()
) : InputWindow.SimpleInputWindow<PickerWindow>(PickerWindow::class), EssentialWindow {

    enum class Key : EssentialWindow.Key {
        Symbol,
        Emoji,
        Kaomoji;

        companion object {
            /**
             * 颜文字面板的旧名。
             *
             * 2026-09-28 之前这个枚举叫 `Emoticon`，该名字**已经写进用户数据**：
             * 布局按键的 `subLabel`、宏的切层 `target`、`lastPickerType` 偏好。
             * 改名后必须继续能解析，否则存量用户的按键会变成「无效目标」而静默失效。
             */
            private const val LEGACY_KAOMOJI = "Emoticon"

            /**
             * 把布局文件 / 宏里保存的目标名解析成面板 [Key]。
             *
             * 命名沿用枚举名（`Symbol` / `Emoji` / `Kaomoji`），大小写不敏感；
             * 旧名 `Emoticon` 作为别名一并接受（见 [LEGACY_KAOMOJI]）。
             *
             * 返回 null 表示该目标不是符号面板，调用方应继续按文本层处理。
             */
            fun ofName(raw: String?): Key? {
                if (raw.isNullOrBlank()) return null
                val trimmed = raw.trim()
                if (trimmed.equals(LEGACY_KAOMOJI, ignoreCase = true)) return Kaomoji
                return entries.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }
            }

            /**
             * 三个面板的层目标名，供宏编辑器的「切层目标」候选列表使用。
             *
             * 这几个名字同时是 [KeyAction.LayoutSwitchAction] 与
             * [KeyAction.LayerSwitchAction] 的合法目标（见 [KeyboardWindow.switchLayout]
             * 和 `handleLayerSwitchAction` 的 picker 路由），因此布局编辑器与宏编辑器
             * 共用同一份定义，避免两处漂移。
             */
            val layerTargetNames: List<String> = entries.map { it.name }
        }
    }

    private val theme by manager.theme()
    private val service by manager.inputMethodService()
    private val windowManager: InputWindowManager by manager.must()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val popup: PopupComponent by manager.must()

    private lateinit var pickerLayout: PickerLayout
    private var editor: EditorSessionTracker.Token? = null
    private var sourceFieldName: String? = null

    internal fun belongsToEditor(fieldName: String?) = editor?.isCurrent() == true && fieldName == sourceFieldName

    override fun enterAnimation(lastWindow: InputWindow): Transition? = null

    override fun exitAnimation(nextWindow: InputWindow): Transition? = null

    private val keyActionListener = KeyActionListener { it, source ->
        when (it) {
            KeyAction.ClosePickerAction -> {
                if (windowManager.isAttached(this)) windowManager.attachWindow(KeyboardWindow)
            }
            is KeyAction.LayoutSwitchAction -> {
                (windowManager.getEssentialWindow(KeyboardWindow) as KeyboardWindow).switchLayout(it.act, fromUserKey = true)
                ContextCompat.getMainExecutor(context).execute {
                    windowManager.attachWindow(KeyboardWindow)
                }
            }

            is KeyAction.PickerSwitchAction -> {
                // 交给 CommonKeyActionListener：它还会调用
                // KeyboardWindow.prepareCompanionKeyboardHeightPercentOverride()，
                // 保证面板沿用主键盘的高度；自己 attach 会漏掉这一步导致高度跳变。
                commonKeyActionListener.listener.onKeyAction(it, source)
            }

            is KeyAction.FcitxKeyAction -> {
                // we want the behavior of CommitAction (commit the character as-is),
                // but don't want to include it in recently used list
                commonKeyActionListener.listener.onKeyAction(KeyAction.CommitAction(it.act), source)
            }

            else -> {
                commonKeyActionListener.listener.onKeyAction(it, source)
            }
        }
    }

    private val popupActionListener: PopupActionListener by lazy {
        PopupActionListener { popup.listener.onPopupAction(it) }
    }

    override fun onCreateView() = PickerLayout(
        context,
        theme,
        catalogType,
        columns,
        textSize,
        policy,
        keyActionListener,
        popupActionListener,
        service.backspaceBoundaryGuard,
        ::openSearch
    ).apply {
        pickerLayout = this
    }

    override fun onAttached() {
        editor = service.editorSession.capture()
        sourceFieldName = service.currentInputEditorInfo?.fieldName
        pickerLayout.symbolPanel.apply {
            // 重建同时会按当前字体配置重新绑定可见项
            attach()
            refresh()
            scrollToTop()
        }
    }

    override fun onDetached() {
        editor = null
        pickerLayout.symbolPanel.detach()
        popup.dismissAll()
    }

    private fun openSearch(panel: SymbolPanelUi) {
        val editor = service.editorSession.capture() ?: return
        val connection = service.applicationInputConnection ?: return
        val inputView = service.inputView ?: return
        if (!editor.isCurrent() || !windowManager.isAttached(this)) return
        val keyboard = windowManager.getEssentialWindow(KeyboardWindow) as KeyboardWindow
        keyboard.preparePickerSearchInput {
            if (!editor.isCurrent() || service.applicationInputConnection !== connection ||
                service.inputView !== inputView || !windowManager.isAttached(this)
            ) return@preparePickerSearchInput
            windowManager.attachWindow(KeyboardWindow)
            PickerSearch(service, catalogType, panel) {
                // Dismissal can happen during onStartInput, before the new editor generation is installed.
                ContextCompat.getMainExecutor(context).execute {
                    if (editor.isCurrent() && service.applicationInputConnection === connection &&
                        service.inputView === inputView && service.isInputViewShown &&
                        service.jsAppInputConnection == null && windowManager.isAttached(keyboard)
                    ) {
                        keyboard.prepareCompanionKeyboardHeightPercentOverride()
                        windowManager.attachWindow(key)
                    }
                }
            }.show()
        }
    }
}
