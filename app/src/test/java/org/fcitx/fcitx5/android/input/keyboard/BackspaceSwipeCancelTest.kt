/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.SurroundingText
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxImmediateState
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.SplitKeyboardStateManager
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.StatisticsInputConnectionShadow
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.cursor.CursorTracker
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import org.mechdancer.dependency.plusAssign
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** 退格键左滑后，只有正常松手才删除；触摸被系统取消时保留文字和编码。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-mdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class, StatisticsInputConnectionShadow::class])
class BackspaceSwipeCancelTest {
    private val host = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
    private val engineJobs = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
    private val preedit = PreeditEmptyStateComponent()
    private var text = "abcdef"
    private var start = text.length
    private var end = text.length
    private lateinit var keyboard: NumberKeyboard
    private var downTime = 0L

    @Before fun setup() {
        StatisticsInputConnectionShadow.editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        StatisticsInputConnectionShadow.connection =
            object : BaseInputConnection(View(RuntimeEnvironment.getApplication()), false) {
                override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int) =
                    SurroundingText(text, start, end, 0)

                override fun setSelection(newStart: Int, newEnd: Int): Boolean {
                    start = newStart
                    end = newEnd
                    return true
                }

                override fun commitText(value: CharSequence?, newCursorPosition: Int): Boolean {
                    text = text.replaceRange(start, end, value ?: "")
                    start += value?.length ?: 0
                    end = start
                    return true
                }
            }
        ReflectionHelpers.getField<CursorTracker>(service, "selection").resetTo(start, end)
        service.fcitx = object : FcitxConnection {
            override val lifecycleScope get() = engineJobs
            override fun <T> runImmediately(block: FcitxImmediateState.() -> T): T = error("No native runtime")
            override suspend fun <T> runOnReady(block: suspend FcitxAPI.() -> T): T = error("No native runtime")
            override fun runIfReady(block: suspend FcitxAPI.() -> Unit) = Unit
        }
        val theme: Theme = ThemePreset.PixelLight
        val actions = CommonKeyActionListener()
        DynamicScope().apply {
            this += service.wrapToUniqueComponent()
            this += theme.wrapToUniqueComponent()
            this += preedit
            this += HorizontalCandidateComponent()
            this += actions
        }
        SplitKeyboardStateManager.init(RuntimeEnvironment.getApplication())
        keyboard = NumberKeyboard(host.get(), theme)
        keyboard.keyActionListener = actions.listener
        host.get().setContentView(FrameLayout(host.get()).apply {
            addView(keyboard, FrameLayout.LayoutParams(360, 240))
        })
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After fun cleanup() {
        keyboard.onDetach()
        ReflectionHelpers.getField<Channel<Job>>(service, "jobs").cancel()
        engineJobs.cancel()
        StatisticsInputConnectionShadow.connection = null
        StatisticsInputConnectionShadow.editorInfo = null
        host.pause().stop().destroy()
    }

    private fun touch(action: Int, dx: Float) {
        val key = checkNotNull(keyboard.backspace)
        if (action == MotionEvent.ACTION_DOWN) downTime = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action,
            key.width / 2f + dx, key.height / 2f, 0)
        try { key.dispatchTouchEvent(event) } finally { event.recycle() }
    }

    private fun swipeLeft(finish: Int) {
        touch(MotionEvent.ACTION_DOWN, 0f)
        touch(MotionEvent.ACTION_MOVE, -25f)
        touch(finish, -25f)
    }

    /** 左滑清空编码会向引擎提交一个任务。 */
    private fun engineRequests(): Int {
        val jobs = ReflectionHelpers.getField<Channel<Job>>(service, "jobs")
        return generateSequence { jobs.tryReceive().getOrNull() }.onEach { it.cancel() }.count()
    }

    @Test fun cancelledSwipeKeepsTheSelectedText() {
        swipeLeft(MotionEvent.ACTION_CANCEL)
        assertEquals("abcdef", text)
        assertEquals("cursor returns to where the swipe began", 6 to 6, start to end)
    }

    @Test fun flaggedReleaseCancelsTheSwipe() {
        touch(MotionEvent.ACTION_DOWN, 0f)
        touch(MotionEvent.ACTION_MOVE, -25f)
        val key = checkNotNull(keyboard.backspace)
        val pointer = MotionEvent.PointerProperties().apply { id = 0 }
        val coords = MotionEvent.PointerCoords().apply { x = key.width / 2f - 25f; y = key.height / 2f }
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
            1, arrayOf(pointer), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, 0, MotionEvent.FLAG_CANCELED)
        try { key.dispatchTouchEvent(event) } finally { event.recycle() }
        assertEquals("abcdef", text)
        assertEquals(6 to 6, start to end)
    }

    @Test fun interceptedTouchesCancelTheSelectionAndResetTheSwipe() {
        val workaround = AppPrefs.getInstance().advanced.vivoKeypressWorkaround
        val previous = workaround.getValue()
        try {
            workaround.setValue(true)
            val key = checkNotNull(keyboard.backspace)
            val bounds = Rect(0, 0, key.width, key.height)
            keyboard.offsetDescendantRectToMyCoords(key, bounds)
            val down = SystemClock.uptimeMillis()
            fun send(action: Int, dx: Float) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                    bounds.exactCenterX() + dx, bounds.exactCenterY(), 0)
                try { keyboard.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN, 0f)
            send(MotionEvent.ACTION_MOVE, -25f)
            assertEquals(4 to 6, start to end)
            send(MotionEvent.ACTION_CANCEL, -25f)
            assertEquals(6 to 6, start to end)
            assertEquals("abcdef", text)
            swipeLeft(MotionEvent.ACTION_UP)
            assertEquals("abcd", text)
        } finally {
            workaround.setValue(previous)
        }
    }

    @Test fun releasedSwipeDeletesTheSelectedText() {
        swipeLeft(MotionEvent.ACTION_UP)
        assertEquals("abcd", text)
    }

    @Test fun cancelledSwipeKeepsTheCode() {
        ReflectionHelpers.setField(preedit, "isEmpty", false)
        swipeLeft(MotionEvent.ACTION_CANCEL)
        assertEquals(0, engineRequests())
        assertEquals("abcdef", text)
    }

    @Test fun releasedSwipeClearsTheCode() {
        ReflectionHelpers.setField(preedit, "isEmpty", false)
        swipeLeft(MotionEvent.ACTION_UP)
        assertEquals(1, engineRequests())
        assertEquals("abcdef", text)
    }
}
