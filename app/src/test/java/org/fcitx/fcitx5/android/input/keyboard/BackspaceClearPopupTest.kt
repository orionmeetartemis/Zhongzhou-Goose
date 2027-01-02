/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.FcitxKeyMapping
import org.fcitx.fcitx5.android.data.prefs.SplitKeyboardStateManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.StatisticsInputConnectionShadow
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** 长按退格的提示条：显示 "Esc" 时上滑不得清空正文。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-mdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class, StatisticsInputConnectionShadow::class])
class BackspaceClearPopupTest {
    private val host = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
    private val edits = mutableListOf<String>()
    private var escapes = 0
    private var allowSelectAll = true
    private var batches = 0
    private lateinit var keyboard: NumberKeyboard
    private var downTime = 0L

    @Before fun setup() {
        StatisticsInputConnectionShadow.editorInfo = EditorInfo()
        StatisticsInputConnectionShadow.connection =
            object : BaseInputConnection(View(RuntimeEnvironment.getApplication()), false) {
                override fun beginBatchEdit(): Boolean {
                    batches++
                    return true
                }

                override fun endBatchEdit(): Boolean {
                    batches--
                    return true
                }

                override fun performContextMenuAction(id: Int): Boolean {
                    if (id != android.R.id.selectAll) return false
                    edits += "selectAll"
                    return allowSelectAll
                }

                override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                    edits += "commit:$text"
                    return true
                }
            }
        SplitKeyboardStateManager.init(RuntimeEnvironment.getApplication())
        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        keyboard = NumberKeyboard(service, ThemePreset.PixelLight)
        keyboard.keyActionListener = KeyActionListener { action, _ ->
            if (action is KeyAction.SymAction && action.sym.sym == FcitxKeyMapping.FcitxKey_Escape) escapes++
        }
        host.get().setContentView(FrameLayout(host.get()).apply {
            addView(keyboard, FrameLayout.LayoutParams(360, 240).apply { topMargin = 300 })
        })
        idle(50)
    }

    @After fun cleanup() {
        keyboard.onDetach()
        StatisticsInputConnectionShadow.connection = null
        StatisticsInputConnectionShadow.editorInfo = null
        host.pause().stop().destroy()
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun touch(action: Int, y: Float) {
        val key = checkNotNull(keyboard.backspace)
        if (action == MotionEvent.ACTION_DOWN) downTime = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, key.width / 2f, y, 0)
        try { key.dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun holdThenSwipeUp(whileHeld: () -> Unit = {}) {
        touch(MotionEvent.ACTION_DOWN, 10f)
        idle(CustomGestureView.longPressDelay + 200L)
        whileHeld()
        touch(MotionEvent.ACTION_MOVE, -20f)
        touch(MotionEvent.ACTION_UP, -20f)
        idle(50)
    }

    @Test fun swipingToTheEscHintAfterTheCodeIsGoneKeepsTheText() {
        keyboard.onCompositionStateChanged(true)
        holdThenSwipeUp { keyboard.onCompositionStateChanged(false) }
        assertEquals(emptyList<String>(), edits)
        assertEquals(0, escapes)
    }

    @Test fun swipingToTheEscHintWhileComposingOnlyClearsTheCode() {
        keyboard.onCompositionStateChanged(true)
        holdThenSwipeUp()
        assertEquals(emptyList<String>(), edits)
        assertEquals(1, escapes)
    }

    @Test fun rejectedSelectAllNeverOverwritesAPartialSelection() {
        allowSelectAll = false
        holdThenSwipeUp()
        assertEquals(listOf("selectAll"), edits)
        assertEquals(0, batches)
    }

    @Test fun cancellingAHoldInTheClearAreaKeepsText() {
        touch(MotionEvent.ACTION_DOWN, 10f)
        idle(CustomGestureView.longPressDelay + 200L)
        touch(MotionEvent.ACTION_CANCEL, -20f)
        assertEquals(emptyList<String>(), edits)
        assertEquals(0, escapes)
    }

    @Test fun swipingToTheClearHintStillClearsTheText() {
        holdThenSwipeUp()
        assertEquals(listOf("selectAll", "commit:"), edits)
        assertEquals(0, escapes)
    }
}
