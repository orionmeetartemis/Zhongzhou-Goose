/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.dialog

import androidx.appcompat.app.AlertDialog
import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.SettingsUiPreferences
import org.fcitx.fcitx5.android.core.FcitxAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.core.RimeSchemaMenu
import timber.log.Timber

/** Rime 方案切换菜单，选中方案由原生引擎的方案 ID 标识。 */
object RimeSchemaMenuDialog {
    suspend fun build(
        fcitx: FcitxAPI,
        service: FcitxInputMethodService,
        context: Context,
        canSelect: () -> Boolean = { true }
    ): AlertDialog {
        val inputSession = fcitx.inputSession
        val themed = SettingsUiPreferences.themedContext(context, SettingsUiPreferences.read(context))
        val builder = MaterialAlertDialogBuilder(themed)
        val dialogContext = builder.context
        val menu = runCatching { fcitx.rimeSchemaMenu() }
            .onFailure { Timber.w(it, "Failed to resolve rime schema menu") }
            .getOrElse { RimeSchemaMenu(inputSession, "", emptyList()) }
        val entries = menu.entries.mapIndexed { index, entry -> entry.label to index }
        val enabledIndex = menu.entries.indexOfFirst { it.id == menu.activeId }
        lateinit var dialog: AlertDialog
        val root = buildSchemaMenuChoices(dialogContext, entries, enabledIndex) { index ->
            val schemaId = menu.entries[index].id
            if (menu.inputSession == inputSession && canSelect()) service.postRimeSchemaSwitch(menu.inputSession) { session ->
                if (withContext(Dispatchers.Main.immediate) { canSelect() }) {
                    selectRimeSchema(schemaId, session)
                }
            }
            dialog.dismiss()
        }
        dialog = builder
            .setTitle(R.string.rime_schema_menu)
            .setView(root)
            .create()
        return dialog
    }
}
