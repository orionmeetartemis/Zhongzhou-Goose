/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.descendants
import com.google.android.material.materialswitch.MaterialSwitch
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeColorEditorActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import splitties.dimensions.dp

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class KeyEditorFormColorTest {
    private val backgroundTitle = R.string.text_keyboard_layout_key_background_color
    private val textTitle = R.string.text_keyboard_layout_key_text_color

    private fun page(block: (Activity) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java)
        controller.get().setTheme(R.style.Theme_FcitxSettings_Base_Light)
        controller.setup()
        try { block(controller.get()) } finally {
            ShadowDialog.getShownDialogs().toList().forEach { it.dismiss() }
            controller.pause().stop().destroy()
        }
    }

    private fun options(key: Map<String, Any?>) = Intent().putExtra(
        KeyEditorForm.EXTRA_KEY_DATA, KeyEditorForm.toSerializableMap(key))

    private fun row(form: KeyEditorForm, title: Int) = (form.view as ViewGroup).descendants
        .filterIsInstance<TextView>().single { it.text.toString() == form.getString(title) }.parent as LinearLayout

    private fun select(dialog: AlertDialog, position: Int) {
        val list = dialog.listView
        assertTrue(list.performItemClick(list.adapter.getView(position, null, list), position,
            list.adapter.getItemId(position)))
    }

    private fun latest() = ShadowDialog.getLatestDialog() as AlertDialog

    @Test fun sharedOptionsKeepTypedKeyContentThroughResetTokenChangeAndCustomResult() = page { activity ->
        var input: ThemeColorEditorActivity.EditorInput? = null
        val form = KeyEditorForm(activity, options(mapOf("type" to "MacroKey", "label" to "Before",
            "textColor" to 0, "textColorMonet" to "theme:accentKeyTextColor")), launchColor = { input = it })
        activity.setContentView(form.view)
        (form.view as ViewGroup).descendants.filterIsInstance<EditText>()
            .single { it.text.toString() == "Before" }.setText("After")
        assertTrue(row(form, textTitle).performClick())
        select(latest(), 0)
        val reset = form.validatedDraft(false)!!
        assertEquals("After", reset["label"])
        assertFalse(reset.containsKey("textColor"))
        assertFalse(reset.containsKey("textColorMonet"))

        assertTrue(row(form, textTitle).performClick())
        select(latest(), 2)
        select(latest(), 11)
        assertEquals("After", form.validatedDraft(false)!!["label"])
        assertEquals("theme:accentKeyTextColor", form.validatedDraft(false)!!["textColorMonet"])

        assertTrue(row(form, textTitle).performClick())
        select(latest(), 1)
        assertEquals(ThemeColorEditorActivity.EditorInput("textColor", textTitle,
            ThemeManager.activeTheme.accentKeyTextColor), input)
        form.acceptColorResult(null)
        assertEquals("theme:accentKeyTextColor", form.validatedDraft(false)!!["textColorMonet"])
        form.acceptColorResult(ThemeColorEditorActivity.EditorResult("textColor", 0))
        val saved = form.validatedDraft(false)!!
        assertEquals("After", saved["label"])
        assertEquals(0, saved["textColor"])
        assertFalse(saved.containsKey("textColorMonet"))
    }

    @Test fun customLaunchStillUsesInheritedReferenceThenStaticThenThemeFallback() = page { activity ->
        val inheritedValues = listOf(
            mapOf<String, Any?>("backgroundColorMonet" to "theme:accentKeyBackgroundColor", "backgroundColor" to 0),
            mapOf<String, Any?>("backgroundColorMonet" to "theme:missing", "backgroundColor" to 0),
            emptyMap())
        val expected = listOf(ThemeManager.activeTheme.accentKeyBackgroundColor, 0, ThemeManager.activeTheme.keyBackgroundColor)
        for ((index, inherited) in inheritedValues.withIndex()) {
            var input: ThemeColorEditorActivity.EditorInput? = null
            val args = options(mapOf("type" to "AlphabetKey", "main" to "a", "alt" to "A", "independentColor" to true))
                .putExtra(KeyEditorForm.EXTRA_COMPOSE_OVERRIDE_EDITOR_MODE, true)
                .putExtra("base_key_color_data", KeyEditorForm.toSerializableMap(inherited))
            val form = KeyEditorForm(activity, args, launchColor = { input = it })
            activity.setContentView(form.view)
            assertTrue(row(form, backgroundTitle).performClick())
            select(latest(), 1)
            assertEquals(ThemeColorEditorActivity.EditorInput("backgroundColor", backgroundTitle, expected[index]), input)
        }
    }

    @Test fun sharedRowsKeepPerTypeAvailabilityAndPlaceholderAndComposeGuards() = page { activity ->
        fun present(form: KeyEditorForm, title: Int) = (form.view as ViewGroup).descendants
            .filterIsInstance<TextView>().any { it.text.toString() == activity.getString(title) }
        for ((type, alt, active) in listOf(Triple("AlphabetKey", true, false), Triple("MacroKey", true, false),
            Triple("StickyModifierKey", true, true), Triple("SymbolKey", false, false))) {
            val form = KeyEditorForm(activity, options(mapOf("type" to type, "main" to "a", "alt" to "A", "label" to "Key")))
            assertEquals(alt, present(form, R.string.text_keyboard_layout_key_alt_text_color))
            assertEquals(active, present(form, R.string.text_keyboard_layout_key_active_background_color))
            assertEquals(active, present(form, R.string.text_keyboard_layout_key_active_text_color))
        }
        val placeholder = KeyEditorForm(activity, options(mapOf("type" to "PlaceholderKey", "main" to "Gap")))
        val disabled = row(placeholder, backgroundTitle)
        assertFalse(disabled.isClickable)
        assertEquals(0.55f, disabled.alpha, 0f)
        (placeholder.view as ViewGroup).descendants.filterIsInstance<MaterialSwitch>().single().isChecked = true
        assertTrue(row(placeholder, backgroundTitle).isClickable)
        placeholder.acceptColorResult(ThemeColorEditorActivity.EditorResult("backgroundColor", 0))
        assertEquals(0, placeholder.validatedDraft(false)!!["backgroundColor"])
        assertEquals(false, placeholder.validatedDraft(false)!!["transparent"])

        val compose = KeyEditorForm(activity, options(mapOf("type" to "AlphabetKey", "main" to "a", "alt" to "A"))
            .putExtra(KeyEditorForm.EXTRA_COMPOSE_OVERRIDE_EDITOR_MODE, true)
            .putExtra("base_key_color_data", KeyEditorForm.toSerializableMap(mapOf("backgroundColor" to 0x40123456))))
        val inherited = row(compose, backgroundTitle)
        assertFalse(inherited.isClickable)
        assertFalse(inherited.performClick())
        assertTrue(inherited.background is RippleDrawable)
        assertEquals(activity.dp(56), inherited.minimumHeight)
        val values = inherited.getChildAt(1) as LinearLayout
        assertEquals("#40123456", (values.getChildAt(0) as TextView).text.toString())
        assertEquals(0x40123456, (values.getChildAt(1).background as GradientDrawable).color!!.defaultColor)
    }
}
