/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.prefs

import android.content.Context
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.config.ButtonsLayoutConfig
import org.fcitx.fcitx5.android.input.config.ConfigurableButton
import org.fcitx.fcitx5.android.input.config.hasVoiceInputButton
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class LegacySettingsMigrationTest {
    private val context = RuntimeEnvironment.getApplication()
    private val storage = context.getSharedPreferences("legacy-settings-test", Context.MODE_PRIVATE)
    private val buttonsFile = File(context.filesDir, "legacy-settings-test/ButtonsLayout.json")

    @Before
    fun clearStorage() {
        assertTrue(storage.edit().clear().commit())
        buttonsFile.parentFile?.deleteRecursively()
    }

    @Test
    fun legacyVoiceButtonIsPersistedAndRetiredSwitchesAreRemoved() {
        assertTrue(
            storage.edit()
                .putInt("app_prefs_migration_version", 3)
                .putBoolean("show_voice_input_button", true)
                .putBoolean("show_lang_switch_key", false)
                .commit()
        )

        AppPrefsMigration.apply(storage, buttonsFile)

        assertEquals(4, storage.getInt("app_prefs_migration_version", 0))
        assertFalse(storage.contains("show_voice_input_button"))
        assertFalse(storage.contains("show_lang_switch_key"))
        val migrated = Json.decodeFromString<ButtonsLayoutConfig>(buttonsFile.readText())
        assertEquals(
            ButtonsLayoutConfig.default().kawaiiBarButtons + ConfigurableButton("voice_input"),
            migrated.kawaiiBarButtons
        )
        assertTrue(migrated.hasVoiceInputButton())
        val uiKeys = AppPrefs(storage).keyboard.managedPreferencesUi.map { it.key }
        assertFalse("show_voice_input_button" in uiKeys)
        assertFalse("show_lang_switch_key" in uiKeys)
    }

    @Test
    fun failedVoiceButtonMigrationKeepsLegacyPreferenceForRetry() {
        buttonsFile.parentFile!!.mkdirs()
        buttonsFile.writeText("{")
        assertTrue(
            storage.edit()
                .putInt("app_prefs_migration_version", 3)
                .putBoolean("show_voice_input_button", true)
                .commit()
        )

        AppPrefsMigration.apply(storage, buttonsFile)

        assertEquals(3, storage.getInt("app_prefs_migration_version", 0))
        assertTrue(storage.getBoolean("show_voice_input_button", false))
        assertEquals("{", buttonsFile.readText())
    }

    @Test
    fun restoredLegacyVoicePreferenceIsMigratedEvenAfterVersionBump() {
        assertTrue(
            storage.edit()
                .putInt("app_prefs_migration_version", 4)
                .putBoolean("show_voice_input_button", true)
                .commit()
        )

        AppPrefsMigration.apply(storage, buttonsFile)

        assertEquals(4, storage.getInt("app_prefs_migration_version", 0))
        assertFalse(storage.contains("show_voice_input_button"))
        assertTrue(Json.decodeFromString<ButtonsLayoutConfig>(buttonsFile.readText()).hasVoiceInputButton())
    }

    @Test
    fun retiredLanguageSwitchPreferenceIsRemovedWithoutRewritingLayouts() {
        assertTrue(
            storage.edit()
                .putInt("app_prefs_migration_version", 3)
                .putBoolean("show_lang_switch_key", false)
                .commit()
        )

        AppPrefsMigration.apply(storage)

        assertEquals(4, storage.getInt("app_prefs_migration_version", 0))
        assertFalse(storage.contains("show_lang_switch_key"))
        assertFalse(buttonsFile.exists())
    }
}
