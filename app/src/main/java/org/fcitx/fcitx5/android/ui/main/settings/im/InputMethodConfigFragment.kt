/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.im

import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreference
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.modified.MySwitchPreference
import org.fcitx.fcitx5.android.ui.main.settings.FcitxPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.assistant.rime.RimeAssistantActivity
import org.fcitx.fcitx5.android.utils.lazyRoute
import org.fcitx.fcitx5.android.utils.settingsColor
import org.fcitx.fcitx5.android.utils.toast

class InputMethodConfigFragment : FcitxPreferenceFragment() {
    private val mainModel: MainViewModel by activityViewModels()
    val args by lazyRoute<SettingsRoute.InputMethodConfig>()

    override fun getPageTitle(): String = args.name

    override suspend fun obtainConfig(fcitx: FcitxAPI): RawConfig =
        fcitx.getImConfig(args.uniqueName)

    override suspend fun saveConfig(fcitx: FcitxAPI, newConfig: RawConfig) {
        fcitx.setImConfig(args.uniqueName, newConfig)
    }

    override fun decoratePreferenceScreen(screen: PreferenceScreen) {
        if (args.uniqueName != RIME_UNIQUE_NAME) return
        if (args.dataOnly) return
        screen.addPreference(Preference(screen.context).apply {
            key = "rime_user_dictionaries"
            order = -100
            setTitle(R.string.user_dictionaries)
            setSummary(R.string.user_dictionaries_summary)
            isIconSpaceReserved = false
            widgetLayoutResource = R.layout.preference_settings_navigation
            intent = Intent(context, RimeUserDictionariesActivity::class.java)
        })
        screen.addPreference(object : Preference(screen.context) {
            override fun onBindViewHolder(holder: PreferenceViewHolder) {
                super.onBindViewHolder(holder)
                (holder.findViewById(android.R.id.summary) as? TextView)?.apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
            }
        }.apply {
            key = "rime_engine_variants"
            setTitle(R.string.rime_engine_variants_title)
            setSummary(R.string.rime_engine_variants_summary)
            isIconSpaceReserved = false
            isSingleLineTitle = false
            widgetLayoutResource = R.layout.preference_settings_navigation
            intent = Intent(context, RimeEngineManagerActivity::class.java)
        })
        addAssistant(screen)
        screen.addPreference(Preference(screen.context).apply {
            key = "rime_resource_imports"
            setTitle(R.string.rime_resource_imports)
            setSummary(R.string.rime_resource_imports_summary)
            isIconSpaceReserved = false
            widgetLayoutResource = R.layout.preference_settings_navigation
            intent = Intent(context, RimeResourceImportsActivity::class.java)
        })
        addCleanDeployment(screen)
    }

    private fun addAssistant(screen: PreferenceScreen) {
        screen.addPreference(Preference(screen.context).apply {
            key = "rime_configuration_assistant"
            setTitle(R.string.rime_assistant_title)
            setSummary(R.string.rime_assistant_summary)
            isIconSpaceReserved = false
            isSingleLineTitle = false
            widgetLayoutResource = R.layout.preference_settings_navigation
            intent = Intent(context, RimeAssistantActivity::class.java)
        })
    }

    private fun addCleanDeployment(screen: PreferenceScreen) {
        screen.addPreference(Preference(screen.context).apply {
            key = "rime_clean_deploy"
            setTitle(R.string.rime_clean_deploy)
            setSummary(R.string.rime_clean_deploy_summary)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                confirmCleanDeployment()
                true
            }
        })
    }

    override fun postDecoratePreferenceScreen(screen: PreferenceScreen) {
        if (args.uniqueName != RIME_UNIQUE_NAME) return
        for ((key, action) in maintenanceActions) {
            screen.findPreference<Preference>(key)?.setOnPreferenceClickListener {
                mainModel.maintain(requireContext(), action)
                true
            }
        }
        if (!args.dataOnly) {
            screen.addRimeInputSwitches()
            return
        }
        screen.title = getPageTitle()
        for (key in listOf("SchemaSelector", "PreeditMode")) {
            screen.findPreference<Preference>(key)?.let(screen::removePreference)
        }
        addAssistant(screen)
        addCleanDeployment(screen)
        val tint = requireContext().settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
        for (index in 0 until screen.preferenceCount) {
            val entry = screen.getPreference(index)
            val drawable = when (entry.key) {
                "UserDataDir" -> R.drawable.ic_settings_folder
                "DataDirManager" -> R.drawable.ic_settings_folder_manage
                "ImportProfile" -> R.drawable.ic_settings_archive_import
                "rime_configuration_assistant" -> R.drawable.ic_baseline_tune_24
                "DeployAction", "rime_clean_deploy" -> R.drawable.ic_settings_deploy_24
                "SynchronizeAction" -> R.drawable.ic_baseline_sync_24
                else -> continue
            }
            entry.icon = ContextCompat.getDrawable(entry.context, drawable)?.mutate()?.apply { setTint(tint) }
            if (entry.key !in maintenanceKeys) entry.widgetLayoutResource = R.layout.preference_settings_navigation
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        mainModel.maintenance.observe(viewLifecycleOwner) { running ->
            for (key in maintenanceKeys) findPreference<Preference>(key)?.isEnabled = running == null
        }
    }

    private fun confirmCleanDeployment() {
        if (mainModel.maintenance.value != null) return
        val owner = viewLifecycleOwner
        owner.lifecycleScope.launch {
            try {
                val target = mainModel.fcitx.runOnReady { getAddonSubConfig("rime", "clean-deploy-target") }
                val path = requireNotNull(target.findByName("Target")?.findByName("Path")?.value)
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.rime_clean_deploy)
                    .setMessage(getString(R.string.rime_clean_deploy_confirm, path))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                            mainModel.maintain(requireContext(), MainViewModel.Maintenance.CLEAN, target)
                        }
                    }.show()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { context?.toast(error) }
        }
    }

    companion object {
        private const val RIME_UNIQUE_NAME = "rime"
        private val maintenanceActions = mapOf(
            "DeployAction" to MainViewModel.Maintenance.DEPLOY,
            "SynchronizeAction" to MainViewModel.Maintenance.SYNC,
        )
        private val maintenanceKeys = maintenanceActions.keys + "rime_clean_deploy"
    }
}

internal fun PreferenceScreen.addRimeInputSwitches() {
    fun addSwitch(pref: ManagedPreference.PBool, title: Int, summary: Int) {
        addPreference(MySwitchPreference(context).apply {
            key = pref.key
            setTitle(title)
            setSummary(summary)
            setDefaultValue(pref.defaultValue)
            isIconSpaceReserved = false
            isSingleLineTitle = false
        })
    }
    val keyboard = AppPrefs.getInstance().keyboard
    addSwitch(keyboard.useSingleRimeSession, R.string.use_single_rime_session, R.string.use_single_rime_session_summary)
    addSwitch(keyboard.startInChineseMode, R.string.start_in_chinese_mode, R.string.start_in_chinese_mode_summary)
    addSwitch(keyboard.allowImeInPasswordFields, R.string.allow_ime_in_password_fields, R.string.allow_ime_in_password_fields_summary)
}
