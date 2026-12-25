/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog

import android.app.Activity
import android.content.Intent
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.appcompat.app.AlertDialog
import androidx.core.view.descendants
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.keyboard.AuxBarT9Config
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeColorEditorActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class AuxBarT9SymbolsDialogTest {
    class Host : FragmentActivity() {
        override fun onCreate(savedInstanceState: android.os.Bundle?) {
            setTheme(R.style.Theme_FcitxSettings_Base_Light)
            super.onCreate(savedInstanceState)
        }
    }
    private fun exercise(block: (FragmentActivity) -> Unit) {
        val page = Robolectric.buildActivity(Host::class.java)
        page.setup()
        try { block(page.get()) } finally {
            ShadowDialog.getShownDialogs().toList().forEach { it.dismiss() }
            page.pause().stop().destroy()
        }
    }
    private fun show(activity: FragmentActivity, original: AuxBarT9Config, confirm: (AuxBarT9Config) -> Unit): AlertDialog {
        activity.supportFragmentManager.setFragmentResultListener(AuxBarT9SymbolsDialog.RESULT_KEY, activity) { _, result ->
            assertEquals("rime", result.getString(AuxBarT9SymbolsDialog.ENTRY))
            assertEquals("profile", result.getString(AuxBarT9SymbolsDialog.PROFILE))
            confirm(original.copy(symbols = result.getStringArrayList(AuxBarT9SymbolsDialog.SYMBOLS)!!.toList(),
                backgroundColor = if (result.containsKey(AuxBarT9SymbolsDialog.BACKGROUND_COLOR))
                    result.getInt(AuxBarT9SymbolsDialog.BACKGROUND_COLOR) else null,
                backgroundColorRef = result.getString(AuxBarT9SymbolsDialog.BACKGROUND_REF),
                textColor = if (result.containsKey(AuxBarT9SymbolsDialog.TEXT_COLOR))
                    result.getInt(AuxBarT9SymbolsDialog.TEXT_COLOR) else null,
                textColorRef = result.getString(AuxBarT9SymbolsDialog.TEXT_REF),
                shadowColor = if (result.containsKey(AuxBarT9SymbolsDialog.SHADOW_COLOR))
                    result.getInt(AuxBarT9SymbolsDialog.SHADOW_COLOR) else null,
                shadowColorRef = result.getString(AuxBarT9SymbolsDialog.SHADOW_REF)))
        }
        return AuxBarT9SymbolsDialog.show(activity, original, 0xff121212.toInt(), "rime", "profile")
    }
    private fun choose(dialog: AlertDialog, position: Int) {
        dialog.listView.performItemClick(dialog.listView.adapter.getView(position, null, dialog.listView), position, position.toLong())
    }
    private fun settle(activity: FragmentActivity) {
        activity.supportFragmentManager.executePendingTransactions()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }
    private fun input(dialog: AlertDialog) = (dialog.window!!.decorView as ViewGroup)
        .descendants.filterIsInstance<EditText>().single()
    private fun background(dialog: AlertDialog) = dialog.window!!.decorView
        .findViewWithTag<android.view.View>(AuxBarT9SymbolsDialog.BACKGROUND_BUTTON_TAG)

    @Test fun confirmationTrimsBlankLinesAndPreservesMultiCharacterSymbolsAndKeys() = exercise { activity ->
        val key = mapOf<String, Any?>("type" to "BackspaceKey", "tap" to mapOf("text" to "old"))
        val original = AuxBarT9Config(keys = listOf(key))
        var saved: AuxBarT9Config? = null
        val dialog = show(activity, original) { saved = it }
        input(dialog).setText("  …  \n\n  :-) \n   \n中文\n")
        assertNull(saved)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle(activity)
        assertEquals(listOf("…", ":-)", "中文"), saved!!.symbols)
        assertEquals(listOf(key), saved!!.keys)
        assertNull(saved!!.backgroundColor)
        assertNull(saved!!.textColor)
        assertNull(saved!!.shadowColor)
        assertEquals(AuxBarT9Config.DEFAULT_SYMBOLS, original.symbols)
    }

    @Test fun cancelAfterEditingSymbolsOrConfirmingNestedColorDoesNotPublishDraft() = exercise { activity ->
        val original = AuxBarT9Config(backgroundColor = 0x40123456)
        var calls = 0
        val dialog = show(activity, original) { calls++ }
        input(dialog).setText("not committed")
        background(dialog).performClick()
        val color = ShadowDialog.getLatestDialog() as AlertDialog
        choose(color, 0)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        settle(activity)
        assertEquals(0, calls)
        assertEquals(0x40123456, original.backgroundColor)
    }

    @Test fun existingCustomColorActivityRetainsAlphaAndThemeResetCommitsOnlyWithSymbols() = exercise { activity ->
        var saved: AuxBarT9Config? = null
        val original = AuxBarT9Config(backgroundColor = 0x40123456)
        val dialog = show(activity, original) { saved = it }
        input(dialog).setText("draft\n:-)")
        background(dialog).performClick()
        val options = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals(activity.getString(R.string.text_keyboard_layout_key_color_mode_theme), options.listView.adapter.getItem(0))
        assertEquals(activity.getString(R.string.text_keyboard_layout_key_color_mode_custom), options.listView.adapter.getItem(1))
        assertEquals(activity.getString(R.string.text_keyboard_layout_key_color_mode_theme_key_pick), options.listView.adapter.getItem(2))
        choose(options, 1)
        val launched = org.robolectric.Shadows.shadowOf(activity).nextStartedActivityForResult.intent
        assertEquals(ThemeColorEditorActivity::class.java.name, launched.component!!.className)
        val initial = launched.getParcelableExtra<ThemeColorEditorActivity.EditorInput>(ThemeColorEditorActivity.EXTRA_INPUT)!!
        assertEquals(0x40123456, initial.initialColor)
        org.robolectric.Shadows.shadowOf(activity).receiveResult(launched, Activity.RESULT_OK, Intent().putExtra(
            ThemeColorEditorActivity.EXTRA_RESULT, ThemeColorEditorActivity.EditorResult(initial.fieldName, 0x00123456)))
        settle(activity)
        assertEquals("draft\n:-)", input(dialog).text.toString())
        assertNull(saved)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle(activity)
        assertEquals(0x00123456, saved!!.backgroundColor)
        assertNull(saved!!.backgroundColorRef)
        assertEquals(listOf("draft", ":-)"), saved!!.symbols)
        settle(activity)
        val reset = show(activity, saved!!) { saved = it }
        background(reset).performClick()
        choose(ShadowDialog.getLatestDialog() as AlertDialog, 0)
        assertEquals(0x00123456, saved!!.backgroundColor)
        reset.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle(activity)
        assertNull(saved!!.backgroundColor)
        assertNull(saved!!.backgroundColorRef)
    }

    @Test fun blankOnlyInputIsAnExplicitEmptySymbolListAndNestedCancelKeepsColor() = exercise { activity ->
        var saved: AuxBarT9Config? = null
        val dialog = show(activity, AuxBarT9Config(backgroundColor = 0x00123456)) { saved = it }
        input(dialog).setText("\n \n\t")
        background(dialog).performClick()
        (ShadowDialog.getLatestDialog() as AlertDialog).cancel()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle(activity)
        assertTrue(saved!!.symbols.isEmpty())
        assertEquals(0x00123456, saved!!.backgroundColor)
    }

    @Test fun themeColorReferenceUsesTheSamePickerAndPublishesOnlyAfterConfirmation() = exercise { activity ->
        var saved: AuxBarT9Config? = null
        val dialog = show(activity, AuxBarT9Config(backgroundColor = 0x40123456)) { saved = it }
        background(dialog).performClick()
        choose(ShadowDialog.getLatestDialog() as AlertDialog, 2)
        val tokens = ShadowDialog.getLatestDialog() as AlertDialog
        choose(tokens, 4) // keyTextColor, in the original key editor's unchanged token order.
        assertNull(saved)
        assertTrue((background(dialog) as ViewGroup).descendants.filterIsInstance<TextView>()
            .any { it.text.toString().contains("key Text Color") })
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle(activity)
        assertEquals("theme:keyTextColor", saved!!.backgroundColorRef)
        assertNull(saved!!.backgroundColor)
    }

    @Test fun customColorPageCancellationPreservesReferenceAndSymbolsDraft() = exercise { activity ->
        var saved: AuxBarT9Config? = null
        val original = AuxBarT9Config(backgroundColorRef = "theme:keyTextColor")
        val dialog = show(activity, original) { saved = it }
        input(dialog).setText("unchanged draft")
        background(dialog).performClick()
        choose(ShadowDialog.getLatestDialog() as AlertDialog, 1)
        val launched = org.robolectric.Shadows.shadowOf(activity).nextStartedActivityForResult.intent
        org.robolectric.Shadows.shadowOf(activity).receiveResult(launched, Activity.RESULT_CANCELED, null)
        settle(activity)
        assertNull(saved)
        assertEquals("unchanged draft", input(dialog).text.toString())
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle(activity)
        assertEquals("theme:keyTextColor", saved!!.backgroundColorRef)
        assertEquals(listOf("unchanged draft"), saved!!.symbols)
    }

    @Test fun threeColorRowsKeepIndependentDraftsAndReturnTheChosenFieldOnly() = exercise { activity ->
        val original = AuxBarT9Config(backgroundColor = 0x40123456,
            textColor = 0xff112233.toInt(), shadowColorRef = "theme:keyShadowColor")
        var saved: AuxBarT9Config? = null
        val dialog = show(activity, original) { saved = it }
        val decor = dialog.window!!.decorView
        val tags = listOf(AuxBarT9SymbolsDialog.TEXT_BUTTON_TAG,
            AuxBarT9SymbolsDialog.BACKGROUND_BUTTON_TAG, AuxBarT9SymbolsDialog.SHADOW_BUTTON_TAG)
        tags.forEach { assertNotNull(decor.findViewWithTag<android.view.View>(it)) }
        input(dialog).setText("draft\n:-)")
        decor.findViewWithTag<android.view.View>(AuxBarT9SymbolsDialog.TEXT_BUTTON_TAG).performClick()
        choose(ShadowDialog.getLatestDialog() as AlertDialog, 1)
        val launched = org.robolectric.Shadows.shadowOf(activity).nextStartedActivityForResult.intent
        val initial = launched.getParcelableExtra<ThemeColorEditorActivity.EditorInput>(ThemeColorEditorActivity.EXTRA_INPUT)!!
        assertEquals("aux_t9_text", initial.fieldName)
        assertEquals(0xff112233.toInt(), initial.initialColor)
        org.robolectric.Shadows.shadowOf(activity).receiveResult(launched, Activity.RESULT_OK, Intent().putExtra(
            ThemeColorEditorActivity.EXTRA_RESULT, ThemeColorEditorActivity.EditorResult(initial.fieldName, 0)))
        settle(activity)
        assertNull(saved)
        assertEquals("draft\n:-)", input(dialog).text.toString())
        decor.findViewWithTag<android.view.View>(AuxBarT9SymbolsDialog.SHADOW_BUTTON_TAG).performClick()
        choose(ShadowDialog.getLatestDialog() as AlertDialog, 0)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        settle(activity)
        assertEquals(0, saved!!.textColor)
        assertNull(saved!!.textColorRef)
        assertEquals(original.backgroundColor, saved!!.backgroundColor)
        assertNull(saved!!.shadowColor)
        assertNull(saved!!.shadowColorRef)
        assertEquals(listOf("draft", ":-)"), saved!!.symbols)
    }

    @Test fun cancelAfterChangingTextAndShadowDoesNotPublishAnyColorDraft() = exercise { activity ->
        val original = AuxBarT9Config(textColor = 0xff112233.toInt(),
            shadowColor = 0x40123456, backgroundColor = 0)
        var calls = 0
        val dialog = show(activity, original) { calls++ }
        for (tag in listOf(AuxBarT9SymbolsDialog.TEXT_BUTTON_TAG, AuxBarT9SymbolsDialog.SHADOW_BUTTON_TAG)) {
            dialog.window!!.decorView.findViewWithTag<android.view.View>(tag).performClick()
            choose(ShadowDialog.getLatestDialog() as AlertDialog, 0)
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        settle(activity)
        assertEquals(0, calls)
        assertEquals(0xff112233.toInt(), original.textColor)
        assertEquals(0x40123456, original.shadowColor)
        assertEquals(0, original.backgroundColor)
    }

    @Test fun recreatedDialogKeepsTypedSymbolsAndSelectedReferenceWithoutPublishingDraft() {
        val page = Robolectric.buildActivity(Host::class.java)
        page.setup()
        try {
            var calls = 0
            val first = show(page.get(), AuxBarT9Config(backgroundColor = 0x40123456,
                textColor = 0, textColorRef = "theme:keyTextColor",
                shadowColor = 0x00123456, shadowColorRef = "theme:keyShadowColor")) { calls++ }
            input(first).setText("pending\n:-)")
            background(first).performClick()
            choose(ShadowDialog.getLatestDialog() as AlertDialog, 2)
            choose(ShadowDialog.getLatestDialog() as AlertDialog, 4)
            assertEquals(0, calls)
            page.recreate()
            val activity = page.get()
            val fragment = activity.supportFragmentManager.fragments.filterIsInstance<AuxBarT9SymbolsDialog>().single()
            val restored = fragment.requireDialog() as AlertDialog
            assertEquals("pending\n:-)", input(restored).text.toString())
            var saved: android.os.Bundle? = null
            activity.supportFragmentManager.setFragmentResultListener(AuxBarT9SymbolsDialog.RESULT_KEY, activity) { _, value -> saved = value }
            restored.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            settle(activity)
            assertEquals("rime", saved!!.getString(AuxBarT9SymbolsDialog.ENTRY))
            assertEquals("profile", saved!!.getString(AuxBarT9SymbolsDialog.PROFILE))
            assertEquals(listOf("pending", ":-)"), saved!!.getStringArrayList(AuxBarT9SymbolsDialog.SYMBOLS))
            assertEquals("theme:keyTextColor", saved!!.getString(AuxBarT9SymbolsDialog.BACKGROUND_REF))
            assertFalse(saved!!.containsKey(AuxBarT9SymbolsDialog.BACKGROUND_COLOR))
            assertEquals(0, saved!!.getInt(AuxBarT9SymbolsDialog.TEXT_COLOR))
            assertTrue(saved!!.containsKey(AuxBarT9SymbolsDialog.TEXT_COLOR))
            assertEquals("theme:keyTextColor", saved!!.getString(AuxBarT9SymbolsDialog.TEXT_REF))
            assertEquals(0x00123456, saved!!.getInt(AuxBarT9SymbolsDialog.SHADOW_COLOR))
            assertEquals("theme:keyShadowColor", saved!!.getString(AuxBarT9SymbolsDialog.SHADOW_REF))
        } finally {
            ShadowDialog.getShownDialogs().toList().forEach { it.dismiss() }
            page.pause().stop().destroy()
        }
    }
}
