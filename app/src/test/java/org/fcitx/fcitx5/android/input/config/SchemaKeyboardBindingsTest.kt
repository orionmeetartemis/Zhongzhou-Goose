/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.config

import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.DirectRimeInputMethodEntryCache
import org.fcitx.fcitx5.android.data.BundledPresets
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class SchemaKeyboardBindingsTest {
    private val keyboard get() = AppPrefs.getInstance().keyboard
    private val bindings = SchemaKeyboardBindings

    @Before fun reset() {
        keyboard.schemaKeyboardBindings.setValue("")
    }

    @Test fun perSchemeOverridesSurviveRestoresAndCanFollowTheGlobalProfileAgain() {
        val global = keyboard.textKeyboardLayoutProfile.getValue()
        assertNull(bindings.profile("wanxiang"))
        bindings.bind("wanxiang", "普蓝")
        bindings.bind("wanxiang_9key", "万象EVO九键与14键")
        val saved = keyboard.schemaKeyboardBindings.getValue()
        bindings.bind("wanxiang", null)
        assertNull(bindings.profile("wanxiang"))
        assertEquals("万象EVO九键与14键", bindings.profile("wanxiang_9key"))
        keyboard.schemaKeyboardBindings.setValue(saved)
        assertEquals("普蓝", bindings.profile("wanxiang"))
        assertEquals(global, keyboard.textKeyboardLayoutProfile.getValue())
    }

    @Test fun equalTimestampsRemainDistinctAndInvalidBindingsFallBackToTheGlobalFile() {
        fun layout(profile: String) = requireNotNull(UserConfigFiles.textKeyboardLayoutJson(profile)).apply {
            parentFile!!.mkdirs()
            writeText("""{"rime":{"__meta__":{"keyboard_height_percent":42},"default":[[{"type":"AlphabetKey","main":"a"}]]},"source":"$profile"}""")
            assertTrue(setLastModified(1_700_000_000_000L))
        }
        val global = layout("global")
        val local = layout("custom")
        val cache = DirectRimeInputMethodEntryCache()
        val oldIme = TextKeyboard.ime
        val oldProfile = keyboard.textKeyboardLayoutProfile.getValue()
        val oldPassword = TextKeyboard.isPasswordDefaultLayout()
        try {
            keyboard.textKeyboardLayoutProfile.setValue("global")
            bindings.bind("a", "custom")
            fun expect(schema: String, ascii: Boolean, profile: String) {
                TextKeyboard.ime = cache.get(ascii, schema, "同名方案", "中州韵")
                assertEquals(profile, TextKeyboard.textLayoutJson?.get("source")?.toString()?.trim('"'))
            }
            expect("a", false, "custom")
            expect("b", false, "global")
            expect("a", true, "custom")
            TextKeyboard.setPasswordDefaultLayout(true)
            expect("a", true, "global")
            TextKeyboard.setPasswordDefaultLayout(false)
            expect("a", false, "custom")
            val original = global.readText()
            assertTrue(TextKeyboard.setCurrentLayoutHeightPercentOverride(55))
            assertTrue(local.readText().contains("55"))
            assertEquals(original, global.readText())
            assertTrue(local.delete())
            expect("a", false, "global")
            local.writeText("{")
            expect("a", false, "global")
            layout("custom")
            expect("a", false, "custom")
            bindings.bind("a", null)
            expect("a", false, "global")
        } finally {
            TextKeyboard.ime = oldIme
            TextKeyboard.setPasswordDefaultLayout(oldPassword)
            keyboard.textKeyboardLayoutProfile.setValue(oldProfile)
            bindings.bind("a", null)
            TextKeyboard.handleLayoutSourceChanged()
        }
    }

    @Test fun renameAndRemovalUpdateOnlyTheAffectedSchemes() {
        bindings.bind("a", "九键")
        bindings.bind("b", "九键")
        bindings.bind("c", "default")
        assertEquals(setOf("九键", "default"), bindings.profiles())
        bindings.replaceProfile("九键", "九键·新")
        assertEquals("九键·新", bindings.profile("a"))
        assertEquals("九键·新", bindings.profile("b"))
        bindings.replaceProfile("九键·新", null)
        assertNull(bindings.profile("a"))
        assertNull(bindings.profile("b"))
        assertEquals("default", bindings.profile("c"))
        assertEquals(setOf("default"), bindings.profiles())
        bindings.bind("c", null)
        assertTrue(bindings.profiles().isEmpty())
        assertEquals("", keyboard.schemaKeyboardBindings.getValue())
    }

    @Test fun directBootMirrorUsesTheGlobalProfileOnly() {
        val context = FcitxApplication.getInstance().createDeviceProtectedStorageContext()
        val mirror = PreferenceManager.getDefaultSharedPreferences(context)
        keyboard.textKeyboardLayoutProfile.setValue("全局")
        bindings.bind("wanxiang", "九键")
        AppPrefs.getInstance().syncToDeviceEncryptedStorage()
        assertEquals("全局", mirror.getString(keyboard.textKeyboardLayoutProfile.key, null))
        assertFalse(mirror.contains(keyboard.schemaKeyboardBindings.key))
        assertEquals("九键", bindings.profile("wanxiang"))
    }

    @Test fun malformedEntriesCannotRedirectToAnotherProfileOrRewritePreferencesOnRead() {
        val pref = keyboard.schemaKeyboardBindings
        for (invalid in listOf("{", "[]", "null", " ")) {
            pref.setValue(invalid)
            assertTrue(bindings.profiles().isEmpty())
            assertEquals(invalid, pref.getValue())
        }
        val mixed = """{"":"无效","good":"九键","bad":"../九键","number":4,"nil":null,"nested":{}}"""
        pref.setValue(mixed)
        assertEquals(setOf("九键"), bindings.profiles())
        assertEquals("九键", bindings.profile("good"))
        assertNull(bindings.profile("bad"))
        assertTrue(runCatching { bindings.bind(" ", "九键") }.isFailure)
        assertTrue(runCatching { bindings.bind("good", "../九键") }.isFailure)
        assertEquals(mixed, pref.getValue())
    }

    @Test fun presetRenameKeepsUserCopiesAndMigratesOnlyRetiredBindings() {
        fun migrate() = ReflectionHelpers.callInstanceMethod<Unit>(
            BundledPresets, "ensureLayoutProfile", ReflectionHelpers.ClassParameter.from(Boolean::class.java, false)
        )
        val original = requireNotNull(UserConfigFiles.textKeyboardLayoutJson("蓝狐狸"))
        val renamed = requireNotNull(UserConfigFiles.textKeyboardLayoutJson("普蓝"))
        original.parentFile!!.mkdirs()
        original.writeText("{}")
        renamed.writeText("{}")
        keyboard.textKeyboardLayoutProfile.setValue("default")
        bindings.bind("a", "蓝狐狸")
        migrate()
        assertEquals("蓝狐狸", bindings.profile("a"))
        assertTrue(original.delete())
        migrate()
        assertEquals("普蓝", bindings.profile("a"))
        assertEquals("default", keyboard.textKeyboardLayoutProfile.getValue())
    }
}
