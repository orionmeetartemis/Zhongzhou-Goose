/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * User choices override the defaults supplied by a kit. Empty means explicit unlink;
 * a missing user key inherits just this component, not the other one. Standalone older
 * themes can still declare their own font set. No matching by display name.
 */
internal enum class ThemeResource(private val prefix: String) {
    ICONS("theme_user_icons:"),
    FONTS("theme_user_fonts:");

    fun key(themeName: String) = prefix + themeName

    private fun presetKey(themeName: String) = "kit:" + key(themeName)

    fun read(storage: SharedPreferences, theme: Theme): String? {
        val legacy = if (this == FONTS) (theme as? Theme.Custom)?.boundFontSet else null
        val preset = if (theme is Theme.Custom) storage.getString(presetKey(theme.name), legacy) else null
        return storage.getString(key(theme.name), preset)?.trim()?.takeIf(String::isNotEmpty)
    }

    companion object {
        /** Record the actual installed component names, including import collision suffixes.
         * Separate keys make an installer racing a manual unlink harmless. */
        fun installDefaults(names: List<String>, iconTheme: String?, fontSet: String?) {
            if (names.isEmpty()) return
            ThemeManager.prefs.normalModeTheme.sharedPreferences.edit {
                for (name in names) {
                    putString(ICONS.presetKey(name), iconTheme)
                    putString(FONTS.presetKey(name), fontSet)
                }
            }
        }

        fun forget(editor: SharedPreferences.Editor, name: String) {
            for (resource in entries) editor.remove(resource.key(name)).remove(resource.presetKey(name))
        }

        /** Include the bindings in the same preference transaction as a theme rename. */
        fun move(
            storage: SharedPreferences, editor: SharedPreferences.Editor, old: String, new: String,
            previous: MutableMap<String, String?>? = null,
        ) {
            if (old == new) return
            fun transfer(source: String, target: String) {
                val value = storage.getString(source, null)
                previous?.put(source, value)
                previous?.put(target, storage.getString(target, null))
                editor.remove(source).putString(target, value)
            }
            for (resource in entries) {
                transfer(resource.key(old), resource.key(new))
                transfer(resource.presetKey(old), resource.presetKey(new))
            }
        }
    }
}
