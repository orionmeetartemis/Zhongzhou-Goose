/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.group

import android.app.Activity
import android.content.Context
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.behavior.FontsetEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardGroupFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.TextKeyboardLayoutProfileManagerActivity
import org.fcitx.fcitx5.android.ui.main.settings.icon.IconThemeListActivity
import org.fcitx.fcitx5.android.ui.main.settings.voice.JsVoicePluginsActivity

/** 分组内一条目的跳转目标。 */
sealed interface SettingsGroupAction {
    data class Route(val route: SettingsRoute) : SettingsGroupAction
    data class Launch(val activityClass: Class<out Activity>) : SettingsGroupAction
}

/** 分组内一条设置入口。 */
data class SettingsGroupEntry(
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
    @StringRes val summary: Int? = null,
    val action: SettingsGroupAction,
    @StringRes val sectionTitle: Int? = null,
    val singleLineSummary: Boolean = false
) {
    companion object {
        fun route(
            @StringRes title: Int,
            @DrawableRes icon: Int,
            route: SettingsRoute,
            @StringRes summary: Int? = null,
            @StringRes sectionTitle: Int? = null,
            singleLineSummary: Boolean = false
        ) = SettingsGroupEntry(title, icon, summary, SettingsGroupAction.Route(route), sectionTitle,
            singleLineSummary)

        fun activity(
            @StringRes title: Int,
            @DrawableRes icon: Int,
            activityClass: Class<out Activity>,
            @StringRes summary: Int? = null,
            @StringRes sectionTitle: Int? = null,
            singleLineSummary: Boolean = false
        ) = SettingsGroupEntry(title, icon, summary, SettingsGroupAction.Launch(activityClass),
            sectionTitle, singleLineSummary)
    }
}

/**
 * 设置首页的一级分组。
 *
 * 设计说明：分组页用**一张规格表 + 一个通用 Fragment** 实现，而不是为每个分组
 * 各写一个 Fragment——分组的全部内容就是「若干条带图标的跳转入口」，没有各自
 * 独有的状态或逻辑，建多个几乎相同的类只会增加维护面。
 *
 * 分组成立的标准是「用户想调某样东西时会怎么找」，而不是「代码里存在哪个类」。
 * 注意「键盘」一组没有出现在这里：它直接复用既有的 VirtualKeyboard 页
 * （那边已是五个子分组的列表），另建一个分组页只会产生两个重复入口。
 */
data class SettingsGroupSpec(
    val id: String,
    @StringRes val title: Int,
    @StringRes val summary: Int,
    @DrawableRes val icon: Int,
    /** 条目在页面上的显示顺序。需要 Context 是因为 rime 配置页的标题要参与路由参数。 */
    val entries: (Context) -> List<SettingsGroupEntry>
)

object SettingsGroupSpecs {

    /** Additional tool in the existing keyboard editors group; the quick selector stays. */
    val keyboardLayoutManager = SettingsGroupEntry.activity(
        R.string.text_keyboard_layout_manage_title,
        R.drawable.ic_baseline_keyboard_24,
        TextKeyboardLayoutProfileManagerActivity::class.java
    )

    const val ID_INPUT = "input"
    const val ID_APPEARANCE = "appearance"
    const val ID_CONVENIENCE = "convenience"
    const val ID_RIME_DATA_UPDATES = "rime-data-updates"

    private val all: List<SettingsGroupSpec> = listOf(
        SettingsGroupSpec(
            id = ID_RIME_DATA_UPDATES,
            title = R.string.settings_home_rime_data_updates,
            summary = R.string.settings_home_rime_data_updates_summary,
            icon = R.drawable.ic_baseline_sync_24,
            entries = { context ->
                listOf(
                    SettingsGroupEntry.route(
                        R.string.wanxiang_group,
                        R.drawable.ic_baseline_sync_24,
                        SettingsRoute.RimeSchemeUpdates,
                        R.string.settings_home_rime_scheme_updates_summary
                    ),
                    SettingsGroupEntry.route(
                        R.string.settings_rime_section_data,
                        R.drawable.ic_settings_folder_manage,
                        SettingsRoute.rimeData(context),
                        R.string.rime_data_management_summary
                    )
                )
            }
        ),

        SettingsGroupSpec(
            id = ID_INPUT,
            title = R.string.settings_group_input,
            summary = R.string.settings_group_input_summary,
            icon = R.drawable.ic_status_rime,
            entries = {
                listOf(
                    // 候选栏样式与候选窗口同属「候选」族，两处都留在本组；
                    // 键盘页不再重复挂这一项（同一目标两条路径会让用户怀疑哪个是真的）。
                    SettingsGroupEntry.route(
                        R.string.keyboard_category_candidate,
                        R.drawable.ic_baseline_list_alt_24,
                        SettingsRoute.KeyboardGroup(KeyboardGroupFragment.GROUP_CANDIDATE)
                    ),
                    SettingsGroupEntry.route(
                        R.string.candidates_window,
                        R.drawable.ic_baseline_tune_24,
                        SettingsRoute.CandidatesWindow
                    ),
                    SettingsGroupEntry.route(
                        R.string.keyboard_category_voice,
                        R.drawable.ic_baseline_keyboard_voice_24,
                        SettingsRoute.KeyboardGroup(KeyboardGroupFragment.GROUP_VOICE)
                    )
                )
            }
        ),

        SettingsGroupSpec(
            id = ID_APPEARANCE,
            title = R.string.settings_group_appearance,
            summary = R.string.settings_group_appearance_summary,
            icon = R.drawable.ic_baseline_palette_24,
            entries = {
                listOf(
                    SettingsGroupEntry.route(
                        R.string.theme,
                        R.drawable.ic_baseline_palette_24,
                        SettingsRoute.Theme,
                        sectionTitle = R.string.settings_section_keyboard_appearance
                    ),
                    SettingsGroupEntry.activity(
                        R.string.icon_theme,
                        R.drawable.ic_icon_theme_24,
                        IconThemeListActivity::class.java,
                        sectionTitle = R.string.settings_section_keyboard_appearance
                    ),
                    // 原先藏在「增强选项」这个空容器里，现在放到外观下。
                    SettingsGroupEntry.activity(
                        R.string.edit_fontset,
                        R.drawable.ic_baseline_text_format_24,
                        FontsetEditorActivity::class.java,
                        sectionTitle = R.string.settings_section_keyboard_appearance
                    ),
                    SettingsGroupEntry.route(
                        R.string.settings_ui_appearance,
                        R.drawable.ic_baseline_palette_24,
                        SettingsRoute.SettingsUiAppearance,
                        R.string.settings_ui_appearance_summary,
                        R.string.settings_section_settings_ui
                    )
                    // 「弹出字符设定」编辑长按按键弹出的字符映射，属于键盘内容定义。
                    // 它现在与其它布局工具直接显示在「键盘布局与操作」页；保留的
                    // GROUP_EDITORS 路由只用于恢复旧导航状态。
                )
            }
        ),

        SettingsGroupSpec(
            id = ID_CONVENIENCE,
            title = R.string.settings_group_convenience,
            summary = R.string.settings_group_convenience_summary,
            icon = R.drawable.ic_clipboard,
            entries = {
                listOf(
                    SettingsGroupEntry.route(
                        R.string.clipboard,
                        R.drawable.ic_clipboard,
                        SettingsRoute.Clipboard
                    ),
                    SettingsGroupEntry.route(
                        R.string.text_editing,
                        R.drawable.ic_cursor_move,
                        SettingsRoute.TextEditing
                    ),
                    SettingsGroupEntry.route(
                        R.string.emoji_and_symbols,
                        R.drawable.ic_baseline_emoji_symbols_24,
                        SettingsRoute.Symbol
                    ),
                    SettingsGroupEntry.activity(
                        R.string.js_voice_plugins_title,
                        R.drawable.ic_baseline_extension_24,
                        JsVoicePluginsActivity::class.java,
                        R.string.js_voice_plugins_summary
                    ),
                    SettingsGroupEntry.activity(
                        R.string.stats_title,
                        R.drawable.ic_baseline_list_alt_24,
                        org.fcitx.fcitx5.android.ui.main.stats.InputStatsActivity::class.java,
                        R.string.stats_summary
                    )
                )
            }
        )
    )

    fun find(id: String): SettingsGroupSpec? = all.firstOrNull { it.id == id }
}
