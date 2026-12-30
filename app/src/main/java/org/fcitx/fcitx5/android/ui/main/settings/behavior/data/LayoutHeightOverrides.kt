/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils as Layout

/** Only layout overrides, never the current global preference. Ordinary/split share one owner. */
internal object LayoutHeightOverrides {
    fun resolve(entry: String, portrait: Map<String, Int>, landscape: Map<String, Int>, horizontal: Boolean): Int? {
        val owner = Layout.auxBarOwnerKey(entry)
        val base = Layout.baseLayoutNameFromEntryKey(owner)
        fun Map<String, Int>.valid(key: String) = this[key]?.takeIf { it in 10..90 }
        return if (horizontal) landscape.valid(owner) ?: portrait.valid(owner) ?:
            landscape.valid(base) ?: portrait.valid(base)
        else portrait.valid(owner) ?: portrait.valid(base)
    }

    /** JSON has no height equivalent of aux_bar:null: absence would inherit the new parent. */
    fun requireCopyable(
        source: String, target: String,
        portrait: Map<String, Int>, landscape: Map<String, Int>,
        targetPortrait: Map<String, Int> = portrait, targetLandscape: Map<String, Int> = landscape,
    ) {
        val parent = Layout.baseLayoutNameFromEntryKey(target)
        if (Layout.auxBarOwnerKey(target) == parent) return
        for (horizontal in listOf(false, true)) {
            require(resolve(source, portrait, landscape, horizontal) != null ||
                resolve(parent, targetPortrait, targetLandscape, horizontal) == null) {
                "源布局${if (horizontal) "横屏" else "竖屏"}跟随全局高度，目标父布局有高度覆盖，无法无损复制"
            }
        }
    }
}
