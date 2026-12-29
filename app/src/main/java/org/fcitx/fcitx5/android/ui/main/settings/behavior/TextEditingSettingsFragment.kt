/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutResolver
import org.fcitx.fcitx5.android.input.editing.TextEditingStyle

/**
 * 文本编辑布局可为常规风格选择当前 profile 中的任意布局；Foxy 风格仍使用独立的
 * text_editor 底栏，并启用触控板参数。
 */
class TextEditingSettingsFragment :
    ManagedPreferenceFragment(AppPrefs.getInstance().textEditing) {

    private val textEditing = AppPrefs.getInstance().textEditing
    private val promptPreferences = mutableListOf<Preference>()
    private var layoutOverridePreference: Preference? = null

    private val layouts = CurrentLayoutSource(this)

    private val styleChangeListener = ManagedPreferenceProvider.OnChangeListener { key ->
        if (key == textEditing.style.key) updateFoxyPreferencesEnabled()
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val context = requireContext()
        val prompts = listOf(
            textEditing.cursorPromptMove to R.string.text_editing_cursor_prompt_move,
            textEditing.cursorPromptLongPress to R.string.text_editing_cursor_prompt_long_press,
            textEditing.cursorPromptSelecting to R.string.text_editing_cursor_prompt_selecting,
            textEditing.cursorPromptReleaseSelection to R.string.text_editing_cursor_prompt_release_selection
        )
        prompts.forEach { (managed, titleRes) ->
            promptPreferences += EditTextPreference(context).apply {
                key = managed.key
                title = context.getString(titleRes)
                dialogTitle = context.getString(titleRes)
                summaryProvider = Preference.SummaryProvider<EditTextPreference> { preference ->
                    preference.text?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.text_editing_prompt_default)
                }
                setDefaultValue(managed.defaultValue)
                isIconSpaceReserved = false
                isSingleLineTitle = false
            }.also(screen::addPreference)
        }

        layoutOverridePreference = Preference(context).apply {
            key = textEditing.layoutOverride.key
            title = context.getString(R.string.text_editing_layout_override_title)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                showLayoutOverrideDialog()
                true
            }
        }.also(screen::addPreference)

        textEditing.registerOnChangeListener(styleChangeListener)
        updateFoxyPreferencesEnabled()
    }

    private fun buildLayoutOverrideSummary(): String {
        val value = textEditing.layoutOverride.getValue().trim()
        val source = layouts.current()
        if (textEditing.style.getValue() == TextEditingStyle.FoxySwipe) {
            return getString(if (source.hasSwipeBar()) R.string.text_editing_foxy_custom_bar
                else R.string.text_editing_foxy_builtin_bar)
        }
        val selected = source.editingSelection(value)
        val builtin = getString(R.string.text_editing_layout_override_builtin)
        if (selected == TextEditingLayoutResolver.BUILTIN) return builtin
        if (!selected.isNullOrEmpty()) return selected
        val auto = getString(R.string.text_editing_layout_override_auto_summary, source.editingKey("") ?: builtin)
        return if (selected == null) {
            getString(R.string.text_editing_layout_override_unavailable, value) + " · " + auto
        } else auto
    }

    private fun showLayoutOverrideDialog() {
        val source = layouts.current()
        val entries = source.entries(requireContext())
        val items = listOf(
            getString(R.string.text_editing_layout_override_auto),
            getString(R.string.text_editing_layout_override_builtin)
        ) + entries
        val values = listOf("", TextEditingLayoutResolver.BUILTIN) + entries
        val current = source.editingSelection(textEditing.layoutOverride.getValue()).orEmpty()
        val checked = values.indexOf(current).coerceAtLeast(0)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.text_editing_layout_override_title)
            .setSingleChoiceItems(items.toTypedArray(), checked) { dialog, which ->
                textEditing.layoutOverride.setValue(values[which])
                layoutOverridePreference?.summary = buildLayoutOverrideSummary()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateFoxyPreferencesEnabled() {
        val enabled = textEditing.style.getValue() == TextEditingStyle.FoxySwipe
        promptPreferences.forEach { it.isEnabled = enabled }
        layoutOverridePreference?.isEnabled = !enabled
        layoutOverridePreference?.summary = buildLayoutOverrideSummary()
    }

    override fun onResume() {
        super.onResume()
        updateFoxyPreferencesEnabled()
    }

    override fun onDestroy() {
        textEditing.unregisterOnChangeListener(styleChangeListener)
        super.onDestroy()
    }
}
