/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutResolver
import org.fcitx.fcitx5.android.input.keyboard.NumberKeyboard
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils

/** Explicit additions to the document in the editor; no profile or preference changes. */
internal object LayoutPurposeTemplates {
    val purposes = mapOf(
        "数字" to R.string.layout_template_number,
        "editor" to R.string.layout_template_editor,
        TextEditingLayoutResolver.TEXT_EDITOR_LAYOUT to R.string.layout_template_foxy,
    )

    fun rows(context: Context, purpose: String): List<List<Map<String, Any?>>> {
        require(purpose in purposes)
        if (purpose == "数字") return NumberKeyboard.Layout.map { row -> row.map(LayoutJsonUtils::keyDefToJson) }
        val json = context.assets.open("layout_templates/editing.json").bufferedReader().use { it.readText() }
        return LayoutJsonUtils.parseLayoutRows(Json.parseToJsonElement(json).jsonObject.getValue(purpose).jsonArray)
    }

    /** Called after the original snapshot was captured: a new template is a discardable, unsaved edit. */
    fun prepare(manager: LayoutDataManager, target: String, draft: List<List<Map<String, Any?>>>): Boolean {
        require(target in purposes && manager.lastLoadWarning == null) { "找不到目标布局：$target" }
        // A metadata-only, mode-only or split-only owner also occupies the name.
        if (target in manager.layoutNames()) return false
        manager.entries[target] = manager.copyLayout(draft)
        return true
    }
}
