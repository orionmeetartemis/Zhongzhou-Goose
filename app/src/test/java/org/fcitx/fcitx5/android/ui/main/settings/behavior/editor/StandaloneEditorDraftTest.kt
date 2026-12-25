/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import android.app.Activity
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.Parcel
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.menu.MenuBuilder
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.BundledPresets
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.font.FontProviders
import org.fcitx.fcitx5.android.input.keyboard.MacroStep
import org.fcitx.fcitx5.android.ui.main.settings.behavior.FontsetEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.PopupEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.MacroEditorDialogFragment
import org.fcitx.fcitx5.android.utils.FileUtil
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class StandaloneEditorDraftTest {

    @Test fun editingDuringPopupSaveKeepsTheLaterDraftDirtyAndBlocksOverlappingExports() {
        val editor = Robolectric.buildActivity(PopupEditorActivity::class.java).setup()
        val activity = editor.get()
        val file = requireNotNull(UserConfigFiles.popupPresetJson())
        val previous = file.takeIf { it.isFile }?.readBytes()
        try {
            val main = shadowOf(Looper.getMainLooper())
            main.idle()
            val entries = popupEntries(activity)
            entries["draft-key"] = mutableListOf(JsonPrimitive("before"))
            val menu = MenuBuilder(activity)
            activity.onCreateOptionsMenu(menu)
            val save = menu.getItem(0)
            val export = menu.getItem(1)
            fun assertBackConfirmsDiscard() {
                activity.onBackPressedDispatcher.onBackPressed()
                assertFalse(activity.isFinishing)
                val dialog = ShadowDialog.getLatestDialog() as AlertDialog
                assertTrue(dialog.isShowing)
                dialog.dismiss()
            }

            // Hold the real writer at the file boundary until the list has changed in place.
            val locks = ReflectionHelpers.getStaticField<Array<Any>>(FileUtil::class.java, "writeLocks")
            val lock = locks[(file.canonicalPath.hashCode() and Int.MAX_VALUE) % locks.size]
            synchronized(lock) {
                assertTrue(activity.onOptionsItemSelected(save))
                main.idle()
                val values = entries.remove("draft-key")!!
                assertBackConfirmsDiscard()
                values[0] = JsonPrimitive("after")
                entries["draft-key"] = values
                ReflectionHelpers.callInstanceMethod<Void>(activity, "updateSaveButtonState")
                assertFalse(save.isEnabled)
                assertFalse(export.isEnabled)
                assertTrue(activity.onOptionsItemSelected(export))
            }
            val deadline = System.nanoTime() + 5_000_000_000L
            while (!export.isEnabled && System.nanoTime() < deadline) {
                Thread.sleep(5)
                main.idle()
            }
            assertTrue(export.isEnabled)
            val saved = Json.decodeFromString<Map<String, List<String>>>(file.readText())
            assertEquals(listOf("before"), saved["draft-key"])
            assertEquals(listOf(JsonPrimitive("after")), entries["draft-key"])
            assertTrue(save.isEnabled)
            assertBackConfirmsDiscard()
        } finally {
            finish(editor)
            if (previous == null) file.delete() else file.writeBytes(previous)
        }
    }

    private fun parcel(state: Bundle): Bundle {
        val p = Parcel.obtain()
        return try { p.writeBundle(state); p.setDataPosition(0); p.readBundle(javaClass.classLoader)!! }
        finally { p.recycle() }
    }
    private fun <T : Activity> state(controller: ActivityController<T>): Bundle {
        val bundle = Bundle()
        controller.pause().saveInstanceState(bundle).stop().destroy()
        return parcel(bundle)
    }
    private fun <T : Activity> finish(controller: ActivityController<T>) {
        controller.get().finish(); controller.pause().stop().destroy()
    }
    private fun macroIntent() = Intent().putExtra(MacroEditorDialogFragment.EXTRA_MACRO_STEPS_JSON,
        Json.encodeToString<List<MacroStep>>(listOf(MacroStep.Text("original"))))
        .putExtra(MacroEditorDialogFragment.EXTRA_TARGET_TOKEN, "original-slot")
    private fun steps(a: MacroEditorDialogFragment): MutableList<MacroEditorDialogFragment.MacroStepData> =
        ReflectionHelpers.getField(a, "steps")
    private fun macroDirty(a: MacroEditorDialogFragment): Boolean {
        ReflectionHelpers.callInstanceMethod<Void>(a, "updateSaveButtonState")
        return ReflectionHelpers.getField(a, "hasChanges")
    }
    private fun popupEntries(a: PopupEditorActivity): MutableMap<String, MutableList<JsonElement>> =
        ReflectionHelpers.getField(a, "entries")

    @Test fun macroRestoresItsDraftAndOriginalBaselineAcrossTwoFreshActivities() {
        val first = launchMacroEditorTestHost(macroIntent())
        steps(first.get().macroEditorFragment()).single().text = "edited"
        val second = launchMacroEditorTestHost(macroIntent(), state(first))
        assertEquals("edited", steps(second.get().macroEditorFragment()).single().text)
        assertTrue(macroDirty(second.get().macroEditorFragment()))
        val third = launchMacroEditorTestHost(macroIntent(), state(second))
        try {
            assertEquals("edited", steps(third.get().macroEditorFragment()).single().text)
            assertTrue(macroDirty(third.get().macroEditorFragment()))
            steps(third.get().macroEditorFragment()).single().text = "original"
            assertFalse(macroDirty(third.get().macroEditorFragment()))
            assertEquals("original-slot", third.get().intent.getStringExtra(MacroEditorDialogFragment.EXTRA_TARGET_TOKEN))
        } finally { finish(third) }
    }

    @Test fun aLargeMacroDraftOnlyParcelsItsFileName() {
        val first = launchMacroEditorTestHost(macroIntent())
        val text = "私有草稿".repeat(70_000)
        steps(first.get().macroEditorFragment()).single().text = text
        val saved = state(first)
        val p = Parcel.obtain()
        try { p.writeBundle(saved); assertTrue("The draft must not enter the Binder payload", p.dataSize() < 64 * 1024) }
        finally { p.recycle() }
        val second = launchMacroEditorTestHost(macroIntent(), saved)
        try { assertEquals(text, steps(second.get().macroEditorFragment()).single().text); assertTrue(macroDirty(second.get().macroEditorFragment())) }
        finally { finish(second) }
    }

    @Test fun independentMacroEditorsDoNotOverwriteEachOthersDrafts() {
        val a = launchMacroEditorTestHost(macroIntent())
        val textA = "a".repeat(70_000)
        val textB = "b".repeat(70_000)
        steps(a.get().macroEditorFragment()).single().text = textA
        val stateA = state(a)

        val b = launchMacroEditorTestHost(macroIntent())
        steps(b.get().macroEditorFragment()).single().text = textB
        val stateB = state(b)
        // The file reference is nested in the DialogFragment state, not at the Activity root.
        val restoredA = launchMacroEditorTestHost(macroIntent(), stateA)
        val restoredB = launchMacroEditorTestHost(macroIntent(), stateB)
        try {
            assertEquals(textA, steps(restoredA.get().macroEditorFragment()).single().text)
            assertEquals(textB, steps(restoredB.get().macroEditorFragment()).single().text)
        }
        finally { finish(restoredA); finish(restoredB) }
    }

    @Test fun popupRestoresInsertedRowsAndItsOriginalComparisonSnapshot() {
        val first = Robolectric.buildActivity(PopupEditorActivity::class.java).setup()
        val before = popupEntries(first.get()).mapValues { it.value.toList() }
        popupEntries(first.get())["draft-key"] = mutableListOf(JsonPrimitive("one"), JsonPrimitive("two"))
        val second = Robolectric.buildActivity(PopupEditorActivity::class.java).setup(state(first))
        try {
            assertEquals(listOf(JsonPrimitive("one"), JsonPrimitive("two")), popupEntries(second.get())["draft-key"])
            assertTrue(ReflectionHelpers.callInstanceMethod(second.get(), "hasChanges"))
            popupEntries(second.get()).clear(); popupEntries(second.get()).putAll(before.mapValues { it.value.toMutableList() })
            assertFalse(ReflectionHelpers.callInstanceMethod(second.get(), "hasChanges"))
        } finally { finish(second) }
    }

    @Test fun popupStartsFromTheBundledDefaultsTheKeyboardUses() {
        UserConfigFiles.popupPresetJson()?.delete()
        val bundled = requireNotNull(BundledPresets.readBundledPopupPreset())
            .mapValues { (_, values) -> values.map { it.trim() }.filter { it.isNotEmpty() } }
        // The compiled PopupPreset adds "@" and more accents to "A"; the keyboard shows the asset.
        assertFalse("@" in bundled.getValue("A"))
        val editor = Robolectric.buildActivity(PopupEditorActivity::class.java).setup()
        try {
            val entries = popupEntries(editor.get())
            for ((key, values) in bundled) assertEquals(key, values.map(::JsonPrimitive), entries[key])
            assertFalse(ReflectionHelpers.callInstanceMethod(editor.get(), "hasChanges"))
        } finally { finish(editor) }
    }

    @Test fun fractionalFontSizesAreShownAndKeptWhenTheSliderIsUntouched() {
        assertEquals("10.67", FontsetEditorActivity.formatFontSize(10.67f))
        assertEquals("20", FontsetEditorActivity.formatFontSize(20f))
        assertEquals("12.5", FontsetEditorActivity.formatFontSize(12.5f))
        val editor = Robolectric.buildActivity(FontsetEditorActivity::class.java).setup()
        try {
            val views: Map<String, TextView> = ReflectionHelpers.getField(editor.get(), "fontSizeViews")
            val sizes: Map<String, Float> = ReflectionHelpers.getField(editor.get(), "selectedFontSizes")
            val label = views.getValue("key_alt_font")
            assertEquals("10.67 sp", label.text.toString())
            label.performClick()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(10.67f, sizes.getValue("key_alt_font"), 0f)
            assertEquals("10.67 sp", label.text.toString())
            val menu = MenuBuilder(editor.get())
            editor.get().onCreateOptionsMenu(menu)
            assertFalse(menu.getItem(0).isEnabled)
        } finally { finish(editor) }
    }

    @Test fun nonFiniteSavedFontSizeFallsBackToTheDefault() {
        val provider = ConfigProviders.provider
        val config = requireNotNull(provider.fontsetFile())
        val previous = config.takeIf { it.isFile }?.readBytes()
        provider.writeFontsetPathMap(mapOf("key_alt_font_size" to listOf("NaN"))).getOrThrow()
        try {
            assertFalse(FontProviders.hasCustomFontSizes())
            assertNull(FontProviders.parseConfiguredSize("Infinity"))
            assertNull(FontProviders.parseConfiguredSize("-Infinity"))
            assertEquals(72f, FontProviders.parseConfiguredSize("99"))

            val editor = Robolectric.buildActivity(FontsetEditorActivity::class.java).setup()
            try {
                val views: Map<String, TextView> = ReflectionHelpers.getField(editor.get(), "fontSizeViews")
                val sizes: Map<String, Float> = ReflectionHelpers.getField(editor.get(), "selectedFontSizes")
                assertEquals(10.67f, sizes.getValue("key_alt_font"), 0f)
                assertEquals("10.67 sp", views.getValue("key_alt_font").text.toString())
            } finally { finish(editor) }
        } finally {
            if (previous == null) config.delete() else config.writeBytes(previous)
        }
    }

    @Test fun fontSelectionsSizesAndDirtySaveButtonSurviveAParcelRoundTrip() {
        val first = Robolectric.buildActivity(FontsetEditorActivity::class.java).setup()
        val fonts: MutableMap<String, MutableList<String>> = ReflectionHelpers.getField(first.get(), "selectedFonts")
        val sizes: MutableMap<String, Float> = ReflectionHelpers.getField(first.get(), "selectedFontSizes")
        fonts["key_main_font"] = mutableListOf("first.ttf", "second.ttf"); sizes["key_main_font"] = 33f
        val second = Robolectric.buildActivity(FontsetEditorActivity::class.java).setup(state(first))
        try {
            val restored: Map<String, List<String>> = ReflectionHelpers.getField(second.get(), "selectedFonts")
            val restoredSizes: Map<String, Float> = ReflectionHelpers.getField(second.get(), "selectedFontSizes")
            assertEquals(listOf("first.ttf", "second.ttf"), restored["key_main_font"])
            assertEquals(33f, restoredSizes["key_main_font"])
            val menu = MenuBuilder(second.get()); second.get().onCreateOptionsMenu(menu)
            assertTrue(menu.getItem(0).isEnabled)
        } finally { finish(second) }
    }

    @Test fun malformedDraftsFallBackToOriginalDataWithoutBecomingDirty() {
        val saved = Bundle().apply { putString("editor_draft_inline", "{broken") }
        val macro = launchMacroEditorTestHost(macroIntent(), parcel(saved))
        try { assertEquals("original", steps(macro.get().macroEditorFragment()).single().text); assertFalse(macroDirty(macro.get().macroEditorFragment())) }
        finally { finish(macro) }
    }
}
