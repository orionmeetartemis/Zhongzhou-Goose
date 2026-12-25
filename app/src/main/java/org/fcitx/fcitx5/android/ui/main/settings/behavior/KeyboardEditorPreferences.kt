/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.keyboard.NumericLayoutResolver
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDataManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.webeditor.ImeWebEditorBridgeServer
import org.fcitx.fcitx5.android.ui.main.settings.group.SettingsGroupAction
import org.fcitx.fcitx5.android.ui.main.settings.group.SettingsGroupSpecs

/** Keyboard definition tools shared by the main keyboard page and legacy editor route. */
internal class KeyboardEditorPreferences(private val fragment: Fragment) {
    private data class LayoutLayerCache(
        val path: String?,
        val lastModified: Long,
        val layers: List<String>
    )

    private var textLayoutManagerPreference: Preference? = null
    private var webEditorBridgePreference: Preference? = null
    private var numericLayoutOverridePreference: Preference? = null
    private var layoutLayerCache: LayoutLayerCache? = null

    fun addTo(screen: PreferenceScreen, @StringRes sectionTitle: Int? = null) {
        val parent: PreferenceGroup = if (sectionTitle == null) {
            screen
        } else {
            PreferenceCategory(fragment.requireContext()).apply {
                key = "keyboard_editors"
                setTitle(sectionTitle)
                screen.addPreference(this)
            }
        }
        val managerEntry = SettingsGroupSpecs.keyboardLayoutManager
        textLayoutManagerPreference = addTool(
            parent,
            "tool_text_layout_manager",
            managerEntry.title,
            buildCurrentTextLayoutFileSummary(),
        ) {
            fragment.startActivity(Intent(
                fragment.requireContext(),
                (managerEntry.action as SettingsGroupAction.Launch).activityClass,
            ))
        }
        addTool(
            parent,
            "tool_text_layout_editor",
            R.string.edit_text_keyboard_layout,
            "",
        ) {
            fragment.startActivity(Intent(fragment.requireContext(), TextKeyboardLayoutEditorActivity::class.java))
        }
        numericLayoutOverridePreference = addTool(
            parent,
            "tool_numeric_layout_override",
            R.string.numeric_layout_override_title,
            buildNumericLayoutOverrideSummary(),
        ) {
            showNumericLayoutOverrideDialog()
        }
        addTool(
            parent,
            "tool_popup_editor",
            R.string.edit_popup_preset,
            "",
        ) {
            fragment.startActivity(Intent(fragment.requireContext(), PopupEditorActivity::class.java))
        }
        webEditorBridgePreference = addTool(
            parent,
            "tool_web_editor_bridge",
            R.string.web_editor_bridge_title,
            "",
        ) {
            toggleWebEditorBridge()
        }
    }

    fun onResume() {
        textLayoutManagerPreference?.summary = buildCurrentTextLayoutFileSummary()
        numericLayoutOverridePreference?.summary = buildNumericLayoutOverrideSummary()
        updateWebEditorBridgeStatus()
    }

    private fun addTool(
        parent: PreferenceGroup,
        key: String,
        titleRes: Int,
        summary: CharSequence,
        onClick: () -> Unit,
    ): Preference = Preference(fragment.requireContext()).apply {
        this.key = key
        setTitle(titleRes)
        setSummary(summary)
        isSingleLineTitle = false
        isIconSpaceReserved = false
        setOnPreferenceClickListener {
            onClick()
            true
        }
    }.also(parent::addPreference)

    private fun buildCurrentTextLayoutFileSummary() = fragment.getString(
        R.string.text_keyboard_layout_file_select_summary,
        displayProfile(currentTextLayoutProfile()),
    )

    private fun currentTextLayoutProfile() =
        UserConfigFiles.normalizeTextKeyboardLayoutProfile(
            AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.getValue()
        ) ?: UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE

    private fun displayProfile(profile: String) =
        if (profile == UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE) {
            fragment.getString(R.string.default_)
        } else {
            profile
        }

    private fun buildNumericLayoutOverrideSummary(): String {
        val value = AppPrefs.getInstance().keyboard.numericLayoutOverride.getValue().trim()
        val entries = collectLayoutLayerEntries()
        val autoKey = NumericLayoutResolver.autoDetect(entries, NUMERIC_PREFERRED_BASES)
        val autoSummary = fragment.getString(
            R.string.numeric_layout_override_auto_summary,
            autoKey ?: fragment.getString(R.string.numeric_layout_override_builtin),
        )
        return when {
            value.isEmpty() -> autoSummary
            value == NumericLayoutResolver.BUILTIN ->
                fragment.getString(R.string.numeric_layout_override_builtin)
            value == NumericLayoutResolver.WANXIANG -> fragment.getString(R.string.wanxiang_number_pad)
            value in entries -> value
            else -> fragment.getString(R.string.numeric_layout_override_unavailable, value) +
                " · " + autoSummary
        }
    }

    private fun collectLayoutLayerEntries(): List<String> {
        val file = ConfigProviders.provider.textKeyboardLayoutFile() ?: return emptyList()
        val path = file.absolutePath
        val lastModified = file.takeIf { it.exists() }?.lastModified() ?: 0L
        layoutLayerCache?.takeIf {
            it.path == path && it.lastModified == lastModified
        }?.let { return it.layers }
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        val parsed = runCatching {
            LayoutDataManager(fragment.requireContext()).parseJsonText(
                text,
                file.name,
                fallbackToDefault = false,
            )
        }.getOrNull() ?: return emptyList()
        return parsed.keys.sorted().also {
            layoutLayerCache = LayoutLayerCache(path, lastModified, it)
        }
    }

    private fun showNumericLayoutOverrideDialog() {
        val auto = fragment.getString(R.string.numeric_layout_override_auto)
        val builtin = fragment.getString(R.string.numeric_layout_override_builtin)
        val layers = collectLayoutLayerEntries()
        val choices = listOf(
            "" to auto,
            NumericLayoutResolver.BUILTIN to builtin,
            NumericLayoutResolver.WANXIANG to fragment.getString(R.string.wanxiang_number_pad),
        ) + layers.map { it to it }
        val current = AppPrefs.getInstance().keyboard.numericLayoutOverride.getValue().trim()
        val checked = choices.indexOfFirst { it.first == current }.coerceAtLeast(0)
        MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(R.string.numeric_layout_override_title)
            .setSingleChoiceItems(choices.map { it.second }.toTypedArray(), checked) { dialog, which ->
                val value = choices[which].first
                AppPrefs.getInstance().keyboard.numericLayoutOverride.setValue(value)
                numericLayoutOverridePreference?.summary = buildNumericLayoutOverrideSummary()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
            .show()
    }

    private fun toggleWebEditorBridge() {
        val session = ImeWebEditorBridgeServer.currentSession()
        if (session != null) {
            showWebEditorBridgeDialog(session)
        } else {
            runCatching { ImeWebEditorBridgeServer.start() }
                .onSuccess(::showWebEditorBridgeDialog)
                .onFailure {
                    toast(it.localizedMessage ?: fragment.getString(R.string.web_editor_bridge_start_failed, ""))
                }
        }
    }

    private fun updateWebEditorBridgeStatus() {
        val session = ImeWebEditorBridgeServer.currentSession()
        webEditorBridgePreference?.summary = if (session != null) {
            fragment.getString(R.string.web_editor_bridge_running_status, session.host, session.port)
        } else {
            fragment.getString(R.string.web_editor_bridge_summary)
        }
    }

    private fun showWebEditorBridgeDialog(session: ImeWebEditorBridgeServer.Session) {
        val message = fragment.getString(
            R.string.web_editor_bridge_running_message,
            session.editorUrl,
            session.apiBaseUrl,
        ) + "\n\n" + fragment.getString(
            R.string.web_editor_bridge_pairing_code,
            session.pairingCode,
        )
        MaterialAlertDialogBuilder(fragment.requireContext())
            .setTitle(R.string.web_editor_bridge_title)
            .setMessage(message)
            .setPositiveButton(R.string.web_editor_bridge_open) { _, _ ->
                fragment.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.editorUrl)))
            }
            .setNeutralButton(R.string.web_editor_bridge_stop) { _, _ ->
                ImeWebEditorBridgeServer.stop()
                updateWebEditorBridgeStatus()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
            .setOnDismissListener {
                updateWebEditorBridgeStatus()
            }
    }

    private fun toast(message: String) {
        Toast.makeText(fragment.requireContext(), message, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        val NUMERIC_PREFERRED_BASES = listOf("rime", "default")
    }
}
