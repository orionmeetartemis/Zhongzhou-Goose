/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import androidx.core.content.edit

/** Robolectric can reuse ThemeManager's preferences across applications on the same SDK. */
internal fun withDefaultThemeBindings(vararg themeNames: String, test: () -> Unit) {
    val prefs = ThemeManager.prefs
    val storage = prefs.normalModeTheme.sharedPreferences
    val overrides = themeNames.flatMap { name -> ThemeResource.entries.map { it.key(name) } }
    val selection = prefs.dayNightModePrefNames + prefs.normalModeTheme.key + prefs.fixedDarkMode.key
    val keys = selection + overrides
    val saved = storage.all.filterKeys { it in keys }
    try {
        // No user key means inherit the kit. An empty string would explicitly unlink it.
        // Do not touch the manifest defaults or reset anything between installs in the test.
        storage.edit(commit = true) { keys.forEach { remove(it) } }
        test()
    } finally {
        storage.edit(commit = true) {
            for (key in keys) when (val value = saved[key]) {
                null -> remove(key)
                is String -> putString(key, value)
                is Boolean -> putBoolean(key, value)
                else -> error("Unexpected preference type for $key")
            }
        }
        ThemeManager.refreshThemes(ThemeFilesManager.listThemes())
    }
}
