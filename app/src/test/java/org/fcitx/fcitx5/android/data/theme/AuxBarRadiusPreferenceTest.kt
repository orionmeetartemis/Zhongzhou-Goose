/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import android.content.Context
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class AuxBarRadiusPreferenceTest {
    private val storage = RuntimeEnvironment.getApplication()
        .getSharedPreferences("aux-bar-radius-test", Context.MODE_PRIVATE)

    @Before fun clearPreferences() {
        assertTrue(storage.edit().clear().commit())
    }

    @Test fun existingKeyRadiusIsMigratedOnce() {
        assertTrue(storage.edit().putInt("key_radius", 0).commit())
        val prefs = ThemePrefs(storage)
        assertEquals(0, prefs.auxBarRadius.getValue())
        prefs.auxBarRadius.setValue(19)
        prefs.keyRadius.setValue(30)
        assertEquals(19, ThemePrefs(storage).auxBarRadius.getValue())
    }

    @Test fun freshInstallStartsAtTwelveAndRemainsIndependent() {
        val prefs = ThemePrefs(storage)
        assertEquals(12, prefs.auxBarRadius.getValue())
        prefs.keyRadius.setValue(4)
        assertEquals(12, ThemePrefs(storage).auxBarRadius.getValue())
    }
}
