/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main

import android.content.Context
import android.content.Intent
import android.widget.TextView
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.update.ReleaseInfo
import org.fcitx.fcitx5.android.ui.main.update.UpdateCheckActivity
import org.fcitx.fcitx5.android.ui.main.update.UpdateRepository
import org.fcitx.fcitx5.android.utils.Const
import org.fcitx.fcitx5.android.utils.settingsColor
import org.fcitx.fcitx5.android.utils.setup

/** The title opens About. The version line goes straight to the updater. */
internal class SettingsHomeAboutPreference(context: Context, openAbout: () -> Unit) : Preference(context) {
    init {
        isPersistent = false
        setup(context.getString(R.string.about), Const.versionName, R.drawable.ic_baseline_info_24, openAbout)
        widgetLayoutResource = R.layout.preference_settings_navigation
    }

    fun showRelease(release: ReleaseInfo?) {
        summary = if (release != null && UpdateRepository.isUpdateAvailable(release)) {
            buildSpannedString {
                append(Const.versionName)
                color(context.settingsColor(androidx.appcompat.R.attr.colorPrimary)) {
                    append(context.getString(R.string.update_new_version_badge))
                }
            }
        } else Const.versionName
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val version = holder.findViewById(android.R.id.summary) as TextView
        version.maxLines = Int.MAX_VALUE
        version.isFocusable = true
        version.setOnClickListener { context.startActivity(Intent(context, UpdateCheckActivity::class.java)) }
    }
}
