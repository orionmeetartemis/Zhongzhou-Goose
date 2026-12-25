package org.fcitx.fcitx5.android.input.keyboard

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.core.view.allViews
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.prefs.SplitKeyboardStateManager
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePrefs.KeyRippleMode
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class KeyRippleModeRenderingTest {
    private fun layout(view: View, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    private fun dispatch(view: View, start: Long, action: Int, offset: Long, vararg points: Pair<Float, Float>) {
        val ids = Array(points.size) { index -> MotionEvent.PointerProperties().apply {
            id = index
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }
        val coords = Array(points.size) { index -> MotionEvent.PointerCoords().apply {
            x = points[index].first
            y = points[index].second
            pressure = 1f
            size = 1f
        } }
        val event = MotionEvent.obtain(start, start + offset, action, points.size, ids, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { assertTrue(view.dispatchTouchEvent(event)) } finally { event.recycle() }
    }

    @Test fun onlySpreadCreatesWavesAcrossModeChangesAndTwoFingerCancellation() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val pref = ThemeManager.prefs.keyRippleMode
        val previous = pref.getValue()
        try {
            pref.setValue(KeyRippleMode.None)
            SplitKeyboardStateManager.init(activity.get())
            val rows = listOf(listOf(AlphabetKey("a", "1", weight = 0.5f), AlphabetKey("b", "2", weight = 0.5f)))
            val keyboard = object : BaseKeyboard(activity.get(), ThemePreset.PixelLight, { rows }) {
                override fun currentLayoutSignature() = "ripple-mode-test"
                fun reloadRows() = reloadLayout()
            }
            activity.get().setContentView(keyboard)
            keyboard.setLayoutVariantOverride(LayoutVariant.Docked)
            val actions = mutableListOf<KeyAction>()
            keyboard.keyActionListener = KeyActionListener { action, _ -> actions += action }
            var previousLayer: KeyboardWaterRippleView? = null
            for (mode in listOf(KeyRippleMode.None, KeyRippleMode.Spread, KeyRippleMode.KeyOnly, KeyRippleMode.Spread)) {
                pref.setValue(mode)
                keyboard.reloadRows()
                layout(keyboard, 400, 160)
                previousLayer?.let { old ->
                    assertFalse(old.isAttachedToWindow)
                    assertTrue(ReflectionHelpers.getField<Collection<*>>(old, "ripples").isEmpty())
                }
                val layer = keyboard.allViews.filterIsInstance<KeyboardWaterRippleView>().singleOrNull()
                assertEquals(mode == KeyRippleMode.Spread, layer != null)
                previousLayer = layer
                val keys = keyboard.allViews.filterIsInstance<KeyView>().toList()
                assertEquals(2, keys.size)
                val points = keys.map { key ->
                    assertEquals(mode != KeyRippleMode.None, key.getChildAt(0).foreground is RippleDrawable)
                    assertEquals(mode == KeyRippleMode.Spread, key.onWaterRippleRequest != null)
                    val rect = Rect(0, 0, key.width, key.height)
                    keyboard.offsetDescendantRectToMyCoords(key, rect)
                    rect.exactCenterX() to rect.exactCenterY()
                }
                val start = SystemClock.uptimeMillis()
                dispatch(keyboard, start, MotionEvent.ACTION_DOWN, 0, points[0])
                dispatch(keyboard, start, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    20, points[0], points[1])
                assertTrue(keys.all { it.isPressed })
                layer?.let { assertEquals(2, ReflectionHelpers.getField<Collection<*>>(it, "ripples").size) }
                dispatch(keyboard, start, MotionEvent.ACTION_CANCEL, 40, points[0], points[1])
                assertTrue(keys.none { it.isPressed })
                assertTrue(actions.isEmpty())
            }
        } finally {
            activity.get().finish()
            activity.pause().stop().destroy()
            pref.setValue(previous)
        }
    }

    @Test fun keyOnlyHotspotUsesTheActualContactInInsetKeycapCoordinates() {
        val pref = ThemeManager.prefs.keyRippleMode
        val previous = pref.getValue()
        try {
            pref.setValue(KeyRippleMode.KeyOnly)
            val key = TextKeyView(RuntimeEnvironment.getApplication(), ThemePreset.PixelLight, KeyDef.Appearance.Text("key", 16f))
            key.layoutMarginLeft = 0.25f
            layout(key, 200, 80)
            val face = key.getChildAt(0)
            assertEquals(50, face.left)
            assertTrue(face.foreground is RippleDrawable)
            var hotspot: Pair<Float, Float>? = null
            face.foreground = object : RippleDrawable(ColorStateList.valueOf(Color.BLUE), null, ColorDrawable(Color.WHITE)) {
                override fun setHotspot(x: Float, y: Float) {
                    hotspot = x to y
                    super.setHotspot(x, y)
                }
            }
            var spreadRequests = 0
            key.onWaterRippleRequest = { _, _, _ -> spreadRequests++ }
            val start = SystemClock.uptimeMillis()
            dispatch(key, start, MotionEvent.ACTION_DOWN, 0, 74.5f to 29f)
            assertEquals(24.5f to 29f, hotspot)
            assertTrue(android.R.attr.state_pressed in face.drawableState)
            dispatch(key, start, MotionEvent.ACTION_UP, 30, 74.5f to 29f)
            assertFalse(android.R.attr.state_pressed in face.drawableState)
            assertEquals(0, spreadRequests)
        } finally {
            pref.setValue(previous)
        }
    }
}
