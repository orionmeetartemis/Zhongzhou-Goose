/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.bar.ui.idle

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.MarginLayoutParams
import android.widget.FrameLayout
import android.widget.ImageView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.IconThemeManager
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.action.ButtonAction
import org.fcitx.fcitx5.android.input.action.JsAppButtonAction
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.bar.ToolbarMetrics
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import org.fcitx.fcitx5.android.input.config.ButtonIconFile
import org.fcitx.fcitx5.android.input.config.ButtonsLayoutConfig
import org.fcitx.fcitx5.android.input.config.ConfigurableButton
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.view

private const val LANGUAGE_SWITCH_ID = "language_switch"
private const val VOICE_INPUT_ID = "voice_input"

/** Ordered theme slots; voice input retains its former system slot as a last fallback. */
internal fun resolveButtonIconSlots(
    action: ButtonAction,
    active: Boolean,
    asciiMode: Boolean
): List<String> = buildList {
    if (active) action.iconSlotActive?.let(::add)
    if (asciiMode && action.id == LANGUAGE_SWITCH_ID) action.iconSlotAlt?.let(::add)
    action.iconSlot?.let(::add)
    if (action.id == VOICE_INPUT_ID) add("system.voice_input")
}.distinct()

/**
 * The configurable button strip in the middle of the Kawaii Bar.
 *
 * One [ToolButton] is created per configured button or folder and kept for the lifetime of the strip; the
 * row itself ([KawaiiBarRowLayout]) only decides widths and positions. There is deliberately no
 * adapter and no view recycling: with at most a handful of static buttons, recycling bought
 * nothing and its recycled holders (created without an icon) were a way for the strip to end up
 * blank.
 */
class ButtonsBarUi(
    override val ctx: Context,
    private val theme: Theme,
    private var buttons: List<ConfigurableButton> = ButtonsLayoutConfig.default().kawaiiBarButtons
) : Ui {

    override val root = view(::KawaiiBarRowLayout) { }

    // Map to store button references by ID
    private val buttonMap = mutableMapOf<String, ToolButton>()
    private val presses = ToolButton.PressTracker()

    /**
     * 语言切换按钮当前是否处于 ASCII mode。
     *
     * 由 [KawaiiBarComponent.onImeUpdate] 按 IME 状态推送：只有这个按钮的图标随方案状态变化，
     * 其余按钮不受影响。
     */
    private var asciiMode = false
    // Keep per-button active state so a rebuilt button always restores its correct tint.
    private val buttonActiveMap = mutableMapOf<String, Boolean>()

    // Click listeners for each button
    private val clickListeners = mutableMapOf<String, View.OnClickListener>()
    private val longClickListeners = mutableMapOf<String, View.OnLongClickListener>()

    init {
        buildButtons()
    }

    private fun buildButtons() {
        presses.clear()
        root.removeAllViews()
        buttonMap.clear()
        val scale = KawaiiBarComponent.resolveScale()
        // 横向足迹固定 44dp，**不随「工具栏大小」变化**：见 ToolbarMetrics 的类注释。
        // 足迹跟着百分比长大的话，8 个按钮很快就不再满足「平分宽度」，整行退回横向滚动，
        // 用户只看得见 3 个——那正是这次要修的现象。
        val footprintDp = ToolbarMetrics.BUTTON_FOOTPRINT_DP
        buttons.forEach { config ->
            val button = ToolButton(ctx, 0, theme, barStyle = true)
            presses.watch(button)
            button.layoutParams = MarginLayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                // Horizontal margin for spacing between buttons
                marginStart = ctx.dp(2)
                marginEnd = ctx.dp(2)
            }
            button.contentDescription = if (config.isFolder) {
                ctx.getString(R.string.toolbar_folder_count,
                    config.label ?: ctx.getString(R.string.toolbar_folder), config.members.size)
            } else {
                config.label ?: getDefaultLabel(config.id)
            }
            button.tag = config.id
            button.setOnClickListener(clickListeners[config.id])
            button.setOnLongClickListener(longClickListeners[config.id])
            applyIconAndText(button, config)
            button.applyHorizontalFootprint(footprintDp)
            button.minimumHeight = KawaiiBarComponent.resolveHeightPx(ctx)
            button.applyToolbarScale(scale)
            button.setActive(buttonActiveMap[config.cover.id] == true)
            if (config.isFolder) {
                val indicator = ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_baseline_expand_less_24)
                    setColorFilter(theme.keyTextColor)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                button.addView(indicator, FrameLayout.LayoutParams(ctx.dp(14), ctx.dp(14), Gravity.END or Gravity.TOP))
            }
            buttonMap[config.id] = button
            root.addView(button)
        }
    }

    fun updateConfig(newButtons: List<ConfigurableButton>) {
        if (newButtons != buttons) {
            for (button in buttons) {
                if (button.isFolder) {
                    clickListeners.remove(button.id)
                    longClickListeners.remove(button.id)
                }
            }
            buttons = newButtons
            buildButtons()
        }
    }

    /**
     * Re-resolve every button's icon and label from the current icon theme / button config.
     *
     * Call this when icon theme settings or icon files changed on disk. The icons are resolved
     * once per button instead of on every layout pass, so this is the only path that has to run
     * after such a change.
     */
    fun reloadIcons() {
        buttons.forEach { config ->
            val button = buttonMap[config.id] ?: return@forEach
            applyIconAndText(button, config)
        }
    }

    /**
     * 切换语言按钮的 ASCII 状态并刷新它的图标。
     *
     * 只重刷语言切换按钮：其余按钮的图标与方案状态无关，整行重刷会白白重新解码一遍图标。
     */
    fun setAsciiMode(ascii: Boolean) {
        if (asciiMode == ascii) return
        asciiMode = ascii
        buttons.forEach { config ->
            if (config.cover.id != LANGUAGE_SWITCH_ID) return@forEach
            val button = buttonMap[config.id] ?: return@forEach
            applyIconAndText(button, config)
        }
    }

    fun setOnClickListener(buttonId: String, listener: View.OnClickListener?) {
        if (listener != null) {
            clickListeners[buttonId] = listener
        } else {
            clickListeners.remove(buttonId)
        }
        buttonMap[buttonId]?.setOnClickListener(listener)
    }

    fun setOnLongClickListener(buttonId: String, listener: View.OnLongClickListener?) {
        if (listener != null) {
            longClickListeners[buttonId] = listener
        } else {
            longClickListeners.remove(buttonId)
        }
        buttonMap[buttonId]?.setOnLongClickListener(listener)
    }

    private fun applyIconAndText(button: ToolButton, config: ConfigurableButton) {
        button.bindToolbarIcon(config.cover, buttonActiveMap[config.cover.id] == true, asciiMode)
    }

    private fun getDefaultLabel(buttonId: String): String {
        // Return default label from ButtonAction
        return ButtonAction.fromId(buttonId)?.let { action ->
            ctx.getString(action.defaultLabelRes)
        } ?: when (buttonId) {
            "floating_toggle" -> ctx.getString(R.string.floating_keyboard)
            else -> buttonId
        }
    }

    fun getButton(buttonId: String): ToolButton? = buttonMap[buttonId]

    fun clearTransientPressState() {
        presses.clear()
    }

    fun setFloatingState(isFloating: Boolean) {
        setButtonActiveState("floating_toggle", isFloating)
    }

    fun setOneHandKeyboardState(isOneHanded: Boolean) {
        setButtonActiveState("one_handed_keyboard", isOneHanded)
    }

    private fun setButtonActiveState(buttonId: String, active: Boolean) {
        val previous = buttonActiveMap.put(buttonId, active)
        if (previous == active) return
        val config = buttons.firstOrNull { it.cover.id == buttonId } ?: return
        val button = buttonMap[config.id] ?: return
        button.setActive(active)
        applyIconAndText(button, config)
    }

    /**
     * Re-run the row layout.
     *
     * The row derives every button's width from the width it is measured with, so a plain layout
     * request is all that is needed to bring it back in sync — there is no cached flex/scroll
     * state to invalidate, and no rebind to schedule.
     *
     * 「工具栏大小」变化也走这里（[KawaiiBarComponent.refreshButtonsLayout]）：几何值全部
     * 现读偏好，但按钮的 minimumHeight 与图标缩放是**写进 View 实例**的，必须逐个重放，
     * 否则设置页调完大小后行高变了、图标却还是旧的。
     */
    fun refreshLayout() {
        applyToolbarScale()
        root.requestLayout()
        root.invalidate()
    }

    /** 把当前的「工具栏大小」重新应用到每个按钮（尺寸设置变化后调用）。 */
    private fun applyToolbarScale() {
        val scale = KawaiiBarComponent.resolveScale()
        val height = KawaiiBarComponent.resolveHeightPx(ctx)
        buttonMap.values.forEach { button ->
            button.applyHorizontalFootprint(ToolbarMetrics.BUTTON_FOOTPRINT_DP)
            button.minimumHeight = height
            button.applyToolbarScale(scale)
        }
    }

    /**
     * Update all buttons' active state based on their ButtonAction.isActive() method.
     */
    fun updateButtonsState(service: FcitxInputMethodService) {
        ButtonAction.allConfigurableActions.forEach { action ->
            setButtonActiveState(action.id, action.isActive(service))
        }
    }
}

/** Keep the same visual identity while arranging a folder and when opening it on the keyboard. */
internal fun ToolButton.bindFolderMemberIcon(
    member: ConfigurableButton,
    action: ButtonAction? = ButtonAction.fromId(member.id),
    active: Boolean = false,
    asciiMode: Boolean = false
) {
    val label = member.label
    if (action is JsAppButtonAction && action.defaultIcon == R.drawable.ic_baseline_code_24 &&
        member.text.isNullOrEmpty() && member.icon.isNullOrEmpty() && !label.isNullOrBlank()
    ) {
        val count = minOf(2, label.codePointCount(0, label.length))
        setText(label.substring(0, label.offsetByCodePoints(0, count)))
    } else {
        bindToolbarIcon(member, active, asciiMode, action)
    }
}

/** The row, editor preview and expanded folders share icon precedence and ASCII/active slots. */
internal fun ToolButton.bindToolbarIcon(
    config: ConfigurableButton, active: Boolean, asciiMode: Boolean,
    action: ButtonAction? = ButtonAction.fromId(config.id)
) {
    if (action != null) {
        for (slot in resolveButtonIconSlots(action, active, asciiMode)) {
            themedIcon(slot)?.let {
                setIconFromDrawable(it.drawable, tintWithTheme = it.tintWithTheme)
                return
            }
            IconThemeManager.resolveIconText(slot)?.let {
                setText(it)
                return
            }
        }
    }
    if (!config.text.isNullOrEmpty()) {
        setText(config.text)
        return
    }
    val alt = asciiMode && config.id == LANGUAGE_SWITCH_ID
    val icon = if (alt) config.iconAscii ?: config.icon else config.icon
    if (icon != null) {
        if (icon.startsWith(ButtonIconFile.PREFIX)) {
            ButtonIconFile.loadDrawable(icon)?.let {
                setIconFromDrawable(it, tintWithTheme = ButtonIconFile.shouldTintIcon(icon))
                return
            }
        } else {
            val resource = resources.getIdentifier(icon, "drawable", context.packageName)
            if (resource != 0) {
                setIcon(resource)
                return
            }
        }
    }
    val default = (if (alt) action?.defaultIconAlt else null) ?: action?.defaultIcon
    setIcon(default ?: R.drawable.ic_baseline_more_horiz_24)
}
