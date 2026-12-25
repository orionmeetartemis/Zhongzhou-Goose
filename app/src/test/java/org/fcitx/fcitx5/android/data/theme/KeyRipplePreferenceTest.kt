package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.KeyRippleMode
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class KeyRipplePreferenceTest {
    private val storage = RuntimeEnvironment.getApplication()
        .getSharedPreferences("key-ripple-test", Context.MODE_PRIVATE)
    private val legacy = "key_ripple_effect"
    private val current = "key_ripple_mode"

    @Before fun clearTestPreferences() {
        assertTrue(storage.edit().clear().commit())
    }

    @Test fun freshInstallationExposesOnlyOneThreeWaySettingWithoutWritingItsDefault() {
        val prefs = ThemePrefs(storage)
        assertEquals(KeyRippleMode.None, prefs.keyRippleMode.getValue())
        assertFalse(storage.contains(current))
        assertFalse(prefs.managedPreferences.containsKey(legacy))
        assertFalse(prefs.managedPreferencesUi.any { it.key == legacy })
        val item = prefs.managedPreferencesUi.single { it.key == current } as ManagedPreferenceUi.StringList<*>
        assertEquals(listOf(KeyRippleMode.None, KeyRippleMode.Spread, KeyRippleMode.KeyOnly), item.entryValues)
        assertEquals(listOf(R.string.none, R.string.key_ripple_spread, R.string.key_ripple_key_only), item.entryLabels)
    }

    @Test fun restoredLegacyBooleansAreMigratedOnceWithoutChangingUnrelatedPreferences() {
        for ((enabled, expected) in listOf(false to KeyRippleMode.None, true to KeyRippleMode.Spread)) {
            assertTrue(storage.edit().clear().putBoolean(legacy, enabled).putInt("other", 17).commit())
            val mode = ThemePrefs(storage).keyRippleMode
            assertEquals(expected, mode.getValue())
            assertEquals(expected.name, storage.getString(current, null))
            assertFalse(storage.contains(legacy))
            assertEquals(17, storage.getInt("other", 0))
            mode.setValue(KeyRippleMode.KeyOnly)
            assertEquals(KeyRippleMode.KeyOnly, ThemePrefs(storage).keyRippleMode.getValue())
        }
    }

    @Test fun explicitNewModesTakePrecedenceOverStaleLegacyValues() {
        for (mode in KeyRippleMode.entries) {
            assertTrue(storage.edit().putString(current, mode.name).putBoolean(legacy, mode == KeyRippleMode.None).commit())
            assertEquals(mode, ThemePrefs(storage).keyRippleMode.getValue())
            assertFalse(storage.contains(legacy))
        }
    }

    @Test fun wrongTypesAndUnknownValuesDoNotEnableAnAnimation() {
        assertTrue(storage.edit().putString(legacy, "true").commit())
        assertEquals(KeyRippleMode.None, ThemePrefs(storage).keyRippleMode.getValue())
        assertFalse(storage.contains(legacy))
        for (invalid in listOf("unrecognized", true)) {
            val editor = storage.edit().putBoolean(legacy, true)
            if (invalid is String) editor.putString(current, invalid) else editor.putBoolean(current, true)
            assertTrue(editor.commit())
            assertEquals(KeyRippleMode.None, ThemePrefs(storage).keyRippleMode.getValue())
            assertFalse(storage.contains(legacy))
        }
    }
}
