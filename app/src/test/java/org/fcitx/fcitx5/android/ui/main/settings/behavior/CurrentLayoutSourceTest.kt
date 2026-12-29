/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.DirectRimeInputMethodEntryCache
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.SchemaKeyboardBindings
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.editing.TextEditingLayout
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutLoader
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutResolver
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.keyboard.NumericLayoutResolver
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class CurrentLayoutSourceTest {
    private fun rows(name: String) = """[[{"type":"MacroKey","label":"$name","tap":{"macro":[{"type":"edit","action":"copy"}]}}]]"""

    private fun file(profile: String) = requireNotNull(UserConfigFiles.textKeyboardLayoutJson(profile)).apply {
        parentFile!!.mkdirs()
        writeText("""{
            "rime": {"default":${rows("base")}, "__layer__:数字":${rows("number")},
                     "__layer__:editor":{"default":${rows(profile)}}},
            "text_editor":${rows("bar-$profile")}, "$profile":${rows("extra")}
        }""")
        assertTrue(setLastModified(1_700_000_000_000L))
    }

    private fun label(layout: TextEditingLayout?): String =
        (requireNotNull(layout).rows.single().single().appearance as KeyDef.Appearance.AltText).displayText.toString()

    @Test fun selectorsAndRuntimeFollowTheSameProfileAndDoNotActivateIt() {
        val context = FcitxApplication.getInstance()
        val prefs = AppPrefs.getInstance()
        val cache = DirectRimeInputMethodEntryCache()
        val keyboard = prefs.keyboard
        val oldIme = TextKeyboard.ime
        val oldGlobal = keyboard.textKeyboardLayoutProfile.getValue()
        val oldBindings = keyboard.schemaKeyboardBindings.getValue()
        val oldNumeric = keyboard.numericLayoutOverride.getValue()
        val oldEditing = prefs.textEditing.layoutOverride.getValue()
        val global = file("global")
        val local = file("local")
        try {
            keyboard.textKeyboardLayoutProfile.setValue("global")
            keyboard.schemaKeyboardBindings.setValue("")
            keyboard.numericLayoutOverride.setValue("")
            prefs.textEditing.layoutOverride.setValue("")
            SchemaKeyboardBindings.bind("a", "local")
            fun check(schema: String, ascii: Boolean, profile: String) {
                TextKeyboard.ime = cache.get(ascii, schema, "同名方案", "中州韵")
                val source = CurrentLayout.read(TextKeyboard.ime)
                assertTrue(profile in source.entries(context))
                assertEquals(profile, source.profile)
                assertEquals("rime:__layer__:数字", source.numericKey(""))
                assertEquals("rime:__layer__:数字", source.numericSelection("数字"))
                assertEquals("rime:__layer__:editor", source.editingSelection("editor"))
                assertEquals(profile, source.numericSelection(profile))
                assertEquals(profile, source.editingSelection(profile))
                assertNull(source.numericSelection("missing"))
                assertNull(source.editingSelection("missing"))
                assertEquals("rime:__layer__:editor", source.editingKey("missing"))
                assertEquals("rime:__layer__:数字", source.numericKey("missing"))
                assertTrue(source.hasSwipeBar())
                assertEquals(TextKeyboard.resolveNumericLayoutKey(), source.numericKey(""))
                assertEquals(profile, label(TextEditingLayoutLoader.load()))
                assertEquals("bar-$profile", label(TextEditingLayoutLoader.loadSwipeBar()))
                assertEquals("global", keyboard.textKeyboardLayoutProfile.getValue())
                assertEquals("local", SchemaKeyboardBindings.profile("a"))
                assertNull(SchemaKeyboardBindings.profile("b"))
            }
            check("a", false, "local")
            check("b", false, "global")
            check("a", true, "local")
            val before = local.readText()
            // A full backup may restore the old string out of band. Reads must never rewrite it.
            val pref = keyboard.numericLayoutOverride
            assertTrue(pref.sharedPreferences.edit().putString(pref.key, "@wanxiang-number").commit())
            val source = CurrentLayout.read(TextKeyboard.ime)
            assertEquals("", source.numericSelection(pref.getValue()))
            assertEquals("rime:__layer__:数字", TextKeyboard.resolveNumericLayoutKey())
            assertEquals("@wanxiang-number", pref.getValue())
            assertEquals(before, local.readText())
            pref.setValue(NumericLayoutResolver.BUILTIN)
            prefs.textEditing.layoutOverride.setValue(TextEditingLayoutResolver.BUILTIN)
            assertNull(source.numericKey(pref.getValue()))
            assertNull(TextKeyboard.resolveNumericLayoutKey())
            assertNull(source.editingKey(prefs.textEditing.layoutOverride.getValue()))
            assertNull(TextEditingLayoutLoader.load())
            assertEquals("bar-local", label(TextEditingLayoutLoader.loadSwipeBar()))
            pref.setValue("")
            prefs.textEditing.layoutOverride.setValue("")
            // A valid bound file with missing entries must not borrow any from global.
            val missing = """{"rime":${rows("base")},"text_editor":[[{"type":"bad"}]]}"""
            local.writeText(missing)
            TextKeyboard.invalidateLayoutCache()
            val bound = CurrentLayout.read(TextKeyboard.ime)
            assertEquals("local", bound.profile)
            assertNull(bound.numericKey("@wanxiang-number"))
            assertNull(bound.editingKey("removed"))
            assertTrue(!bound.hasSwipeBar())
            assertNull(TextKeyboard.resolveNumericLayoutKey())
            assertNull(TextEditingLayoutLoader.load())
            assertNull(TextEditingLayoutLoader.loadSwipeBar())
            assertEquals(missing, local.readText())
            assertTrue(local.delete())
            check("a", false, "global")
            local.writeText("{")
            check("a", false, "global")
        } finally {
            TextKeyboard.ime = oldIme
            keyboard.textKeyboardLayoutProfile.setValue(oldGlobal)
            keyboard.schemaKeyboardBindings.setValue(oldBindings)
            keyboard.numericLayoutOverride.setValue(oldNumeric)
            prefs.textEditing.layoutOverride.setValue(oldEditing)
            TextKeyboard.handleLayoutSourceChanged()
            local.delete()
            global.delete()
        }
    }
}
