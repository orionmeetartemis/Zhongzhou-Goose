/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.utils.FileUtil
import org.fcitx.fcitx5.android.utils.copyBoundedTo

import com.google.android.material.dialog.MaterialAlertDialogBuilder

import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.settings.voice.JsVoicePluginsActivity
import org.fcitx.fcitx5.android.utils.queryFileName
import org.fcitx.fcitx5.android.utils.toast

/**
 * Sub-fragment showing only the preferences belonging to one keyboard settings group.
 * Extends [ManagedPreferenceFragment] to inherit consistent lifecycle, visibility
 * evaluation and styling, then filters out items not belonging to the requested group.
 */
class KeyboardGroupFragment : ManagedPreferenceFragment(AppPrefs.getInstance().keyboard) {

    private val group: Int get() = arguments?.getInt("group", -1) ?: -1
    private val viewModel: MainViewModel by activityViewModels()

    private var customKeySoundPreference: Preference? = null
    private val keyboardEditors by lazy { KeyboardEditorPreferences(this) }

    private val customKeySoundLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        importKeySound(uri)
    }
    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val groupKeys = KEYS_BY_GROUP[group] ?: emptySet()

        // Remove managed preferences not belonging to this group
        val toRemove = mutableListOf<Preference>()
        for (i in 0 until screen.preferenceCount) {
            val pref = screen.getPreference(i)
            if (pref.key.isNotEmpty() && pref.key !in groupKeys) {
                toRemove.add(pref)
            }
        }
        toRemove.forEach { screen.removePreference(it) }

        // Group 5 extras: keyboard definition tools
        if (group == GROUP_EDITORS) {
            // Kept for a nav state restored from an old build. New UI exposes these tools
            // directly on KeyboardSettingsFragment.
            keyboardEditors.addTo(screen)
        }

        // Group 2 extras: imported sound files used for all keys
        if (group == GROUP_FEEDBACK) {
            customKeySoundPreference = addTool(
                screen,
                AppPrefs.getInstance().keyboard.customKeySound.key,
                R.string.custom_key_sound,
                buildCustomKeySoundSummary()
            ) { showCustomKeySoundDialog() }
        }

        // Group 3 extras: edit buttons (toolbar customization)
        if (group == GROUP_TOOLBAR) {
            addTool(screen, "tool_edit_buttons",
                R.string.edit_buttons, R.string.edit_buttons_summary
            ) { startActivity(Intent(requireContext(), ButtonsCustomizerActivity::class.java)) }
        }

        // Group 6 extras: JS voice plugin manager.
        // 插件数量由用户决定（可以导入任意多个），所以分组页只留一条入口，图案与排序在管理页里，
        // 而不是像内置两家那样每条插件一行。
        if (group == GROUP_VOICE) {
            addTool(
                screen,
                "tool_js_voice_plugins",
                R.string.js_voice_plugins_title,
                R.string.js_voice_plugins_summary
            ) { startActivity(JsVoicePluginsActivity.intent(requireContext())) }
        }
    }

    override fun onResume() {
        super.onResume()
        if (group == GROUP_VOICE) {
            val preferred = AppPrefs.getInstance().keyboard.preferredVoiceInput
            findPreference<ListPreference>(preferred.key)?.let {
                ManagedPreferenceUi.VoiceInputList.refreshEntries(it)
                // Removing the selected plugin can also reset this setting on the manager page.
                it.value = preferred.getValue()
            }
        }
        if (group == GROUP_FEEDBACK) {
            customKeySoundPreference?.summary = buildCustomKeySoundSummary()
        }
        if (group == GROUP_EDITORS) {
            keyboardEditors.onResume()
        }
    }

    // ---- helpers ----

    private fun addTool(
        screen: PreferenceScreen, key: String, titleRes: Int, summary: CharSequence,
        onClick: () -> Unit
    ): Preference = Preference(requireContext()).apply {
        this.key = key
        setTitle(titleRes)
        setSummary(summary)
        isSingleLineTitle = false
        isIconSpaceReserved = false
        setOnPreferenceClickListener { onClick(); true }
    }.also { screen.addPreference(it) }

    private fun addTool(
        screen: PreferenceScreen, key: String, titleRes: Int, summaryRes: Int,
        onClick: () -> Unit
    ): Preference = addTool(screen, key, titleRes, getString(summaryRes), onClick)

    private fun buildCustomKeySoundSummary(): String {
        val selected = AppPrefs.getInstance().keyboard.customKeySound.getValue()
        return selected.ifBlank { getString(R.string.custom_key_sound_system_default) }
    }

    private fun showCustomKeySoundDialog() {
        val files = UserConfigFiles.listKeySoundFiles()
        val items = listOf(getString(R.string.custom_key_sound_system_default)) + files
        val selected = AppPrefs.getInstance().keyboard.customKeySound.getValue()
        val checked = if (selected.isBlank()) 0 else (files.indexOf(selected) + 1).coerceAtLeast(0)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.custom_key_sound)
            .setSingleChoiceItems(items.toTypedArray(), checked) { dialog, which ->
                AppPrefs.getInstance().keyboard.customKeySound.setValue(
                    if (which == 0) "" else files[which - 1]
                )
                customKeySoundPreference?.summary = buildCustomKeySoundSummary()
                dialog.dismiss()
            }
            .setNeutralButton(R.string.custom_key_sound_import) { _, _ ->
                customKeySoundLauncher.launch(arrayOf("audio/*"))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun importKeySound(uri: Uri) {
        val resolver = requireContext().contentResolver
        val sourceName = resolver.queryFileName(uri).orEmpty()
        val safeName = sourceName
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .trim()
        val target = UserConfigFiles.keySoundFile(safeName)
        if (target == null || safeName.isBlank()) {
            requireContext().toast(R.string.custom_key_sound_invalid)
            return
        }
        lifecycleScope.launch {
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    target.parentFile?.mkdirs()
                    resolver.openInputStream(uri)?.use { input ->
                        FileUtil.writeAtomically(target) { output -> input.copyBoundedTo(output, 16L * 1024 * 1024) }
                    } ?: error("Unable to open audio file")
                }.isSuccess
            }
            if (imported) {
                AppPrefs.getInstance().keyboard.customKeySound.setValue(target.name)
                customKeySoundPreference?.summary = buildCustomKeySoundSummary()
            } else {
                requireContext().toast(R.string.custom_key_sound_invalid)
            }
        }
    }

    companion object {
        const val GROUP_LAYOUT = 0
        const val GROUP_BEHAVIOR = 1
        const val GROUP_FEEDBACK = 2
        const val GROUP_TOOLBAR = 3
        const val GROUP_EDITORS = 4

        /** 候选栏样式：从 [GROUP_TOOLBAR] 拆出，与「候选窗口」同属一族。 */
        const val GROUP_CANDIDATE = 5

        /** 语音输入：从 [GROUP_TOOLBAR] 拆出，语音是一种输入方式而非工具栏属性。 */
        const val GROUP_VOICE = 6

        val KEYS_BY_GROUP: Map<Int, Set<String>> = mapOf(
            GROUP_LAYOUT to setOf(
                "keyboard_height_percent", "keyboard_side_padding",
                "keyboard_bottom_padding", "expand_keypress_area",
            ),
            GROUP_BEHAVIOR to setOf(
                "popup_on_key_press", "keyboard_long_press_delay",
                "swipe_symbol_behavior", "stroke_gesture_enabled", "stroke_gesture_sensitivity",
                "keep_keyboard_letters_uppercase",
                "reset_keyboard_on_focus_change",
                "space_long_press_behavior", "space_key_label_mode",
                "space_swipe_move_cursor", "space_swipe_editor_caret",
            ),
            GROUP_FEEDBACK to setOf(
                "haptic_on_keypress", "haptic_on_keyup", "haptic_on_repeat",
                "button_vibration_press_milliseconds", "button_vibration_press_amplitude",
                "sound_on_keypress", "button_sound_volume", "custom_key_sound"
            ),
            // 工具栏只保留真正属于工具栏自身的项；候选栏样式与语音已各自成组。
            // 「工具栏大小」是工具栏自身尺寸，放这里才符合"工具栏的设置进工具栏组"的直觉。
            GROUP_TOOLBAR to setOf(
                "toolbar_height_percent", "toolbar_candidate_animation",
                "inline_suggestions", "toolbar_num_row_on_password",
            ),
            GROUP_CANDIDATE to setOf(
                "horizontal_candidate_style", "auxiliary_alignment", "horizontal_candidate_overflow_scroll",
                "candidate_accent", "auxiliary_gradient", "preedit_single_line", "preedit_idle_date",
                "highlight_first_candidate", "show_candidate_index_badge",
                "candidate_index_badge_position", "candidate_index_badge_content",
                "expanded_candidate_style",
                "expanded_candidate_grid_span_count_portrait",
            ),
            GROUP_VOICE to setOf(
                "preferred_voice_input",
            ),
            GROUP_EDITORS to emptySet(),
        )

        fun groupTitleRes(group: Int): Int = when (group) {
            GROUP_LAYOUT -> R.string.keyboard_category_layout
            GROUP_BEHAVIOR -> R.string.keyboard_category_behavior
            GROUP_FEEDBACK -> R.string.keyboard_category_feedback
            GROUP_TOOLBAR -> R.string.keyboard_category_toolbar
            GROUP_EDITORS -> R.string.keyboard_category_editors
            GROUP_CANDIDATE -> R.string.keyboard_category_candidate
            GROUP_VOICE -> R.string.keyboard_category_voice
            else -> throw IllegalArgumentException("Unknown group: $group")
        }
    }
}
