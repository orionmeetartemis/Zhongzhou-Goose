/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.action

import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], qualifiers = "w360dp-h640dp-mdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class])
class KeyAltLabelToggleActionTest {

    @Test
    fun actionTogglesTheThemePreference() {
        val pref = ThemeManager.prefs.showKeyAltLabels
        val previous = pref.getValue()
        try {
            pref.setValue(true)
            KeyAltLabelToggleAction.toggle()
            assertFalse(pref.getValue())
            KeyAltLabelToggleAction.toggle()
            assertTrue(pref.getValue())
        } finally {
            pref.setValue(previous)
        }
    }

    @Test
    fun actionIsRegisteredForTheMacroAppActionPicker() {
        assertEquals("key_alt_labels_toggle", KeyAltLabelToggleAction.id)
        assertEquals(R.string.show_key_alt_labels, KeyAltLabelToggleAction.defaultLabelRes)
        assertSame(KeyAltLabelToggleAction, ButtonAction.fromId("key_alt_labels_toggle"))
        assertTrue(KeyAltLabelToggleAction in ButtonAction.allActions)
    }
}
