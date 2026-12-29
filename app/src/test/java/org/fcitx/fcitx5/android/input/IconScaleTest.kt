/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input

import android.view.View
import android.widget.TextView
import androidx.core.view.descendants
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.SplitKeyboardStateManager
import org.fcitx.fcitx5.android.data.theme.IconScale
import org.fcitx.fcitx5.android.data.theme.IconTheme
import org.fcitx.fcitx5.android.data.theme.IconThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.input.bar.ui.ToolButton
import org.fcitx.fcitx5.android.input.editing.TextEditingButton
import org.fcitx.fcitx5.android.input.keyboard.AlphabetKey
import org.fcitx.fcitx5.android.input.keyboard.AltTextKeyView
import org.fcitx.fcitx5.android.input.keyboard.BaseKeyboard
import org.fcitx.fcitx5.android.input.keyboard.IconTextKeyView
import org.fcitx.fcitx5.android.input.keyboard.ImageKeyView
import org.fcitx.fcitx5.android.input.keyboard.KeyDef
import org.fcitx.fcitx5.android.input.status.StatusAreaEntry
import org.fcitx.fcitx5.android.input.status.StatusAreaEntryUi
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.icon.IconThemeListActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 35], qualifiers = "w393dp-h851dp-xhdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class])
class IconScaleTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val theme = ThemePreset.PixelLight
    private val icon = R.drawable.ic_baseline_backspace_24
    private val pref get() = ThemeManager.prefs.iconScalePercent
    private val originalPercent = pref.getValue()
    private val originalGlobal = IconThemeManager.globalTheme
    private val originalBinding = IconThemeManager.boundThemeName
    private val originalDark = ThemeManager.activeTheme.isDark
    private val originalWide = ThemeManager.prefs.wideKeyFaceIcons.getValue()

    @Before fun isolateIconBinding() {
        // Test icons are global selections; an existing skin binding would override them.
        IconThemeManager.syncThemeBinding(null, dark = theme.isDark)
    }

    @After fun restore() {
        pref.setValue(originalPercent)
        ThemeManager.prefs.wideKeyFaceIcons.setValue(originalWide)
        IconThemeManager.selectTheme(originalGlobal)
        IconThemeManager.syncThemeBinding(originalBinding, dark = originalDark)
    }

    private fun layout(view: View, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    @Test fun restoredValuesStayOnTheSliderStepsAndResetOnlyChangesScale() {
        assertEquals(100, IconScale.DEFAULT)
        assertEquals(70, IconScale.normalize(Int.MIN_VALUE))
        assertEquals(160, IconScale.normalize(Int.MAX_VALUE))
        pref.setValue(128)
        val controller = Robolectric.buildActivity(IconThemeListActivity::class.java).setup()
        try {
            val activity = controller.get()
            val views = activity.findViewById<android.view.ViewGroup>(android.R.id.content).descendants
            val slider = views.filterIsInstance<Slider>().single()
            val reset = views.filterIsInstance<MaterialButton>().single { it.text == activity.getString(R.string.reset) }
            assertEquals(70f, slider.valueFrom)
            assertEquals(160f, slider.valueTo)
            assertEquals(5f, slider.stepSize)
            assertEquals(130f, slider.value)
            assertTrue(reset.isEnabled)
            val selected = IconThemeManager.activeTheme
            reset.performClick()
            assertEquals(100, pref.getValue())
            assertEquals(100f, slider.value)
            assertFalse(reset.isEnabled)
            assertTrue(views.filterIsInstance<TextView>().any { it.text == activity.getString(R.string.icon_scale_value, 100) })
            assertEquals(selected, IconThemeManager.activeTheme)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test fun toolbarScalesOnlyTheImageAndKeepsTheGapInATallBar() {
        for (percent in listOf(70, 100, 160)) {
            pref.setValue(percent)
            val button = ToolButton(context, icon, theme)
            button.applyToolbarScale(1f)
            layout(button, 88, 80)
            assertEquals(40, button.image.width - 2 * button.image.paddingLeft)
            assertEquals(percent / 100f, button.image.scaleX, 0.001f)
            assertEquals(button.image.scaleX, button.image.scaleY)
            assertEquals(1f, button.scaleX)
            assertEquals(1f, button.textView.scaleX)
            assertEquals(88, button.width)
            button.applyToolbarScale(2f)
            layout(button, 88, 160)
            assertEquals(80, button.image.width - 2 * button.image.paddingLeft)
            assertEquals(minOf(1f, percent / 100f), button.image.scaleX, 0.001f)
        }
    }

    @Test fun builtInKeysEditorAndStatusUseTheSameScaleWithoutChangingTheirLabels() {
        pref.setValue(160)
        val key = ImageKeyView(context, theme, KeyDef.Appearance.Image(icon))
        layout(key, 144, 120)
        assertEquals(1.6f, key.img.scaleX)
        assertEquals(144, key.bounds.width())
        val editor = TextEditingButton(context, theme, false, true, 4f)
        editor.setIcon(icon)
        layout(editor, 144, 120)
        assertEquals(1.6f, editor.imageView.scaleY)
        val status = StatusAreaEntryUi(context, theme)
        status.setEntry(StatusAreaEntry.Android("Keyboard", icon, StatusAreaEntry.Android.Type.Keyboard))
        layout(status.root, 160, 192)
        assertEquals(1.6f, status.icon.scaleX)
        assertEquals(1f, status.label.scaleX)
        assertEquals(96, status.bkg.width)
    }

    @Test fun wideSpaceKeepsItsOwnScaleAndDoesNotFallBackToTextOnANarrowKey() {
        pref.setValue(160)
        ThemeManager.prefs.wideKeyFaceIcons.setValue(true)
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 24"><rect width="48" height="24"/></svg>"""
        IconThemeManager.activeTheme = IconTheme("Wide space", icons = mapOf("keys.space" to svg),
            keyIconScale = 1.5f, spaceIconScale = 0.75f)
        val key = IconTextKeyView(context, theme, KeyDef.Appearance.Text("Space", textSize = 20f),
            themedIconSlot = "keys.space")
        layout(key, 72 + 2 * key.keyFaceHorizontalInset, 120)
        assertEquals(View.VISIBLE, key.img.visibility)
        assertEquals(36, key.img.height)
        assertEquals(72, key.img.width)
        assertEquals(1f, key.img.scaleX)
        layout(key, 240, 120)
        assertEquals(1.6f, key.img.scaleX)
        assertEquals(1.6f, key.img.scaleY)
        assertEquals("Space", key.contentDescription)
    }

    @Test fun aTightPairLimitsAllLetterIconsAndRecoversWhenTheKeyboardWidens() {
        pref.setValue(160)
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><rect width="24" height="24"/></svg>"""
        IconThemeManager.activeTheme = IconTheme("Letters", icons = "abc".associate { "keys.letter.$it" to svg })
        SplitKeyboardStateManager.init(context)
        val row = listOf(AlphabetKey("A", "!", weight = 0.5f),
            AlphabetKey("B", "?", displayText = "BC", weight = 0.5f))
        val keyboard = object : BaseKeyboard(context, theme, { listOf(row) }, { null }) {
            override fun currentLayoutSignature() = "letter-scale"
        }
        val letters = keyboard.descendants.filterIsInstance<AltTextKeyView>().toList()
        assertEquals(2, letters.size)
        layout(keyboard, 240, 160)
        val pair = letters.last()
        assertEquals("BC", pair.contentDescription)
        assertEquals(View.VISIBLE, pair.img.visibility)
        assertTrue(pair.img.scaleX < 1.6f)
        assertEquals(pair.img.scaleX, letters.first().img.scaleX)
        assertTrue(pair.img.width * pair.img.scaleX <= pair.width - 2 * pair.keyFaceHorizontalInset + 0.01f)
        layout(keyboard, 600, 160)
        assertTrue(letters.all { it.img.scaleX == 1.6f && it.img.scaleY == 1.6f })
    }
}
