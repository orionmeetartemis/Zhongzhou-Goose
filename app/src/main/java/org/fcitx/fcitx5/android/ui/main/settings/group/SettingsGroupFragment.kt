/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.group

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.widget.TextView
import androidx.fragment.app.activityViewModels
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.im.addRimeInputPreferences
import org.fcitx.fcitx5.android.ui.main.settings.search.scrollToPendingPreference
import org.fcitx.fcitx5.android.utils.lazyRoute
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.setup

/**
 * 通用分组页：按 [SettingsGroupSpec] 渲染一组带图标的跳转入口。
 *
 * 找不到分组规格时（例如规格表被改而路由仍指向旧 id）只显示空页，不崩溃——
 * 设置页因为一个过期路由而闪退的代价远大于空白页。
 */
class SettingsGroupFragment : PaddingPreferenceFragment() {

    private class EntryPreference(
        context: Context,
        private val singleLineSummary: Boolean
    ) : Preference(context) {
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            if (!singleLineSummary) return
            (holder.findViewById(android.R.id.summary) as? TextView)?.apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        }
    }

    private val args by lazyRoute<SettingsRoute.SettingsGroup>()
    private val viewModel: MainViewModel by activityViewModels()

    private val spec: SettingsGroupSpec? get() = SettingsGroupSpecs.find(args.id)

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            val spec = this@SettingsGroupFragment.spec ?: return@apply
            if (spec.id == SettingsGroupSpecs.ID_INPUT) {
                addPreference(ListPreference(context).apply {
                    key = "PreeditMode"
                    isPersistent = false
                    setTitle(R.string.direct_rime_preedit_mode)
                    dialogTitle = title
                    entries = resources.getStringArray(R.array.direct_rime_preedit_labels)
                    entryValues = MainViewModel.PREEDIT_MODES.toTypedArray()
                    isIconSpaceReserved = false
                    isEnabled = false
                    setOnPreferenceChangeListener { _, value ->
                        viewModel.requestPreeditMode(value as String)
                        false
                    }
                })
                addRimeInputPreferences()
            }

            var activeSection: Int? = null
            spec.entries(requireContext()).forEach { entry ->
                if (entry.sectionTitle != null && entry.sectionTitle != activeSection) {
                    addPreference(PreferenceCategory(context).apply {
                        title = getString(entry.sectionTitle)
                        isIconSpaceReserved = false
                    })
                    activeSection = entry.sectionTitle
                }
                addPreference(EntryPreference(context, entry.singleLineSummary).apply {
                    setup(getString(entry.title), entry.summary?.let(::getString), entry.icon) {
                        launch(entry.action)
                    }
                    widgetLayoutResource = R.layout.preference_settings_navigation
                })
            }
        }
    }

    /**
     * 搜索跳转的滚动定位。
     *
     * 本页不是 `ManagedPreferenceFragment` 的子类（它不持有 provider），
     * 所以不会自动接入，需要像 `KeyboardModesFragment` 那样手工调用。
     * 放在 `onViewCreated`（super 之后）：`onCreatePreferences` 执行时 `listView`
     * 还可能为空。
     */
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        findPreference<ListPreference>("PreeditMode")?.let { preference ->
            viewModel.preeditState.observe(viewLifecycleOwner) { state ->
                state.value?.let { preference.value = it }
                preference.isEnabled = !state.busy && (state.value != null || state.failed)
                preference.summary = when {
                    state.failed -> getString(R.string.rime_runtime_settings_retry)
                    state.value == null -> getString(R.string.loading)
                    else -> preference.entry
                }
            }
            viewModel.requestPreeditMode()
        }
        scrollToPendingPreference(viewModel)
    }

    override fun onDisplayPreferenceDialog(preference: Preference) {
        if (preference.key == "PreeditMode" && viewModel.preeditState.value?.failed == true) {
            viewModel.requestPreeditMode()
        } else super.onDisplayPreferenceDialog(preference)
    }

    private fun launch(action: SettingsGroupAction) = when (action) {
        is SettingsGroupAction.Route -> navigateWithAnim(action.route)
        is SettingsGroupAction.Launch ->
            startActivity(Intent(requireContext(), action.activityClass))
    }
}
