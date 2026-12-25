/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2025 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Intent
import android.os.Bundle
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.PaddingPreferenceFragment
import org.fcitx.fcitx5.android.ui.main.rimeupdate.RimeSchemeUpdateActivity
import org.fcitx.fcitx5.android.ui.main.wanxiang.WanxiangUpdateActivity
import org.fcitx.fcitx5.android.utils.addNavigationPreference

/**
 * 「方案更新」：万象 EVO 更新与自定义资源更新。
 */
class RimeSchemeUpdatesFragment : PaddingPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val context = requireContext()
        preferenceScreen = preferenceManager.createPreferenceScreen(context).apply {
            addNavigationPreference(R.string.wanxiang_update, R.string.wanxiang_update_summary,
                icon = R.drawable.ic_baseline_sync_24) {
                startActivity(Intent(context, WanxiangUpdateActivity::class.java))
            }
            addNavigationPreference(R.string.scheme_update_title, R.string.scheme_update_summary,
                icon = R.drawable.ic_settings_download) {
                startActivity(Intent(context, RimeSchemeUpdateActivity::class.java))
            }
        }
    }
}
