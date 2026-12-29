/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.Context
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import kotlinx.serialization.json.JsonObject
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.config.SchemaKeyboardBindings
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.config.UserJsonConfigStore
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutLoader
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutResolver
import org.fcitx.fcitx5.android.input.keyboard.NumericLayoutResolver
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDataManager

/** Read-only view for selectors. Never create, activate or edit a profile here. */
internal class CurrentLayoutSource(private val fragment: Fragment) {
    private val model by fragment.activityViewModels<MainViewModel>()

    fun current(): CurrentLayout {
        // Settings can outlive the keyboard window or open before the first input session.
        val ime = runCatching { model.fcitx.runImmediately { inputMethodEntryCached } }
            .getOrNull()?.takeIf { it.uniqueName.isNotBlank() } ?: TextKeyboard.ime
        return CurrentLayout.read(ime)
    }
}

internal class CurrentLayout private constructor(
    val profile: String,
    private val root: JsonObject,
    private val ime: InputMethodEntry?,
) {
    companion object {
        fun read(ime: InputMethodEntry?): CurrentLayout {
            val global = UserConfigFiles.normalizeTextKeyboardLayoutProfile(
                AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.getValue()
            ) ?: UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE
            val bound = SchemaKeyboardBindings.boundProfile(ime, TextKeyboard.isPasswordDefaultLayout())
            if (bound != null && bound != global) {
                val file = UserConfigFiles.textKeyboardLayoutJson(bound)
                UserJsonConfigStore.readJson<JsonObject>(file, stripLineComments = true)?.let {
                    return CurrentLayout(bound, it.value, ime)
                }
            }
            val root = ConfigProviders.readTextKeyboardLayout<JsonObject>()?.value ?: JsonObject(emptyMap())
            return CurrentLayout(global, root, ime)
        }
    }

    fun entries(context: Context) = LayoutDataManager(context)
        .parseJsonText(root.toString(), profile, fallbackToDefault = false).keys
        .filter { it != NumericLayoutResolver.BUILTIN && NumericLayoutResolver.normalizePreference(it).isNotEmpty() }
        .sorted()

    fun numericKey(preference: String): String? =
        NumericLayoutResolver.resolve(root, preference, NumericLayoutResolver.preferredBasesFor(ime))

    fun editingKey(preference: String): String? =
        TextEditingLayoutLoader.resolveKey(root, preference, TextEditingLayoutLoader.preferredBasesFor(ime))

    // The checked option is not the effective fallback. Resolve legacy bare layer names to
    // their actual entry; null means an unavailable selection, not an explicit built-in.
    fun numericSelection(raw: String): String? = when (val value = NumericLayoutResolver.normalizePreference(raw)) {
        "", NumericLayoutResolver.BUILTIN -> value
        else -> NumericLayoutResolver.resolveExplicit(root, value, NumericLayoutResolver.preferredBasesFor(ime))
    }

    fun editingSelection(raw: String): String? = when (val value = raw.trim()) {
        "", TextEditingLayoutResolver.BUILTIN -> value
        else -> TextEditingLayoutLoader.explicitKey(root, value, TextEditingLayoutLoader.preferredBasesFor(ime))
    }

    fun hasSwipeBar() = TextEditingLayoutLoader.swipeBar(root) != null
}
