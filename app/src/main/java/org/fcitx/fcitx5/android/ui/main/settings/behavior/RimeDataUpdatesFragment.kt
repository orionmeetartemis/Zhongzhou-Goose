/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.rimeupdate.RimeSchemeUpdateActivity
import org.fcitx.fcitx5.android.ui.main.settings.PreferenceScreenFactory
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.assistant.rime.RimeAssistantActivity
import org.fcitx.fcitx5.android.ui.main.settings.im.RimeImportActivity
import org.fcitx.fcitx5.android.ui.main.wanxiang.WanxiangUpdateActivity
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.fcitx.fcitx5.android.utils.settingsColor
import org.fcitx.fcitx5.android.utils.toast

/** One page for scheme updates and Rime data/deployment, grouped without intermediate menus. */
class RimeDataUpdatesFragment : PaddingPreferenceFragment() {
    private val viewModel: MainViewModel by activityViewModels()

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val context = requireContext()
        preferenceScreen = preferenceManager.createPreferenceScreen(context).apply {
            val updates = PreferenceCategory(context).apply {
                setTitle(R.string.wanxiang_group)
            }
            addPreference(updates)
            updates.addPreference(navigationPreference(
                key = "wanxiang_update",
                title = R.string.wanxiang_update,
                summary = R.string.wanxiang_update_summary,
                icon = R.drawable.ic_baseline_sync_24,
            ) {
                startActivity(Intent(context, WanxiangUpdateActivity::class.java))
            })
            updates.addPreference(navigationPreference(
                key = "scheme_update",
                title = R.string.scheme_update_title,
                summary = R.string.scheme_update_summary,
                icon = R.drawable.ic_settings_download,
            ) {
                startActivity(Intent(context, RimeSchemeUpdateActivity::class.java))
            })

            val data = PreferenceCategory(context).apply {
                setTitle(R.string.settings_rime_section_data)
            }
            addPreference(data)
            data.addPreference(PreferenceScreenFactory.rimeUserDataDirPreference(
                context,
                getString(R.string.direct_rime_user_data_dir),
            ).apply {
                key = "UserDataDir"
                summary = getString(R.string.direct_rime_user_data_dir_summary)
                applyTintedIcon(R.drawable.ic_settings_folder)
                widgetLayoutResource = R.layout.preference_settings_navigation
            })
            data.addPreference(navigationPreference(
                key = "DataDirManager",
                title = R.string.direct_rime_data_dir_manager,
                summary = R.string.direct_rime_data_dir_manager_summary,
                icon = R.drawable.ic_settings_folder_manage,
            ) {
                navigateWithAnim(SettingsRoute.AddonDirProfileManager(
                    getString(R.string.direct_rime_data_dir_manager),
                    "rime",
                    "profile-manager",
                ))
            })
            data.addPreference(navigationPreference(
                key = "ImportProfile",
                title = R.string.direct_rime_import,
                summary = R.string.direct_rime_import_description,
                icon = R.drawable.ic_settings_archive_import,
            ) {
                startActivity(Intent(context, RimeImportActivity::class.java))
            })
            data.addPreference(navigationPreference(
                key = "rime_configuration_assistant",
                title = R.string.rime_assistant_title,
                summary = R.string.rime_assistant_summary,
                icon = R.drawable.ic_baseline_tune_24,
            ) {
                startActivity(Intent(context, RimeAssistantActivity::class.java))
            })
            data.addPreference(actionPreference(
                key = "DeployAction",
                title = R.string.direct_rime_redeploy,
                summary = R.string.direct_rime_redeploy_summary,
                icon = R.drawable.ic_settings_deploy_24,
            ) {
                viewModel.maintain(context, MainViewModel.Maintenance.DEPLOY)
            })
            data.addPreference(actionPreference(
                key = "SynchronizeAction",
                title = R.string.direct_rime_sync_user_dictionary,
                summary = R.string.direct_rime_sync_user_dictionary_summary,
                icon = R.drawable.ic_baseline_sync_24,
            ) {
                viewModel.maintain(context, MainViewModel.Maintenance.SYNC)
            })
            data.addPreference(actionPreference(
                key = "rime_clean_deploy",
                title = R.string.rime_clean_deploy,
                summary = R.string.rime_clean_deploy_summary,
                icon = R.drawable.ic_settings_deploy_24,
            ) {
                confirmCleanDeployment()
            })
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewModel.maintenance.observe(viewLifecycleOwner) { running ->
            MAINTENANCE_KEYS.forEach { key ->
                findPreference<Preference>(key)?.isEnabled = running == null
            }
        }
    }

    private fun navigationPreference(
        key: String,
        @StringRes title: Int,
        @StringRes summary: Int,
        @DrawableRes icon: Int,
        onClick: () -> Unit,
    ): Preference = Preference(requireContext()).apply {
        this.key = key
        setTitle(title)
        setSummary(summary)
        applyTintedIcon(icon)
        widgetLayoutResource = R.layout.preference_settings_navigation
        setOnPreferenceClickListener {
            onClick()
            true
        }
    }

    private fun actionPreference(
        key: String,
        @StringRes title: Int,
        @StringRes summary: Int,
        @DrawableRes icon: Int,
        onClick: () -> Unit,
    ): Preference = Preference(requireContext()).apply {
        this.key = key
        setTitle(title)
        setSummary(summary)
        applyTintedIcon(icon)
        setOnPreferenceClickListener {
            onClick()
            true
        }
    }

    private fun Preference.applyTintedIcon(@DrawableRes icon: Int) {
        val tint = requireContext().settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
        this.icon = ContextCompat.getDrawable(requireContext(), icon)?.mutate()?.apply { setTint(tint) }
    }

    private fun confirmCleanDeployment() {
        if (viewModel.maintenance.value != null) return
        val owner = viewLifecycleOwner
        owner.lifecycleScope.launch {
            try {
                val target = viewModel.fcitx.runOnReady { getAddonSubConfig("rime", "clean-deploy-target") }
                val path = requireNotNull(target.findByName("Target")?.findByName("Path")?.value)
                MaterialAlertDialogBuilder(requireContext()).setTitle(R.string.rime_clean_deploy)
                    .setMessage(getString(R.string.rime_clean_deploy_confirm, path))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                            viewModel.maintain(requireContext(), MainViewModel.Maintenance.CLEAN, target)
                        }
                    }.show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                context?.toast(error)
            }
        }
    }

    private companion object {
        val MAINTENANCE_KEYS = setOf("DeployAction", "SynchronizeAction", "rime_clean_deploy")
    }
}
