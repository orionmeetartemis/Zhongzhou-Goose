package org.fcitx.fcitx5.android.input

import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class CombinationKeyMetaStateTest {
    private class RecordingConnection(context: Context) : BaseInputConnection(View(context), false) {
        val events = mutableListOf<KeyEvent>()
        override fun sendKeyEvent(event: KeyEvent): Boolean { events += event; return true }
    }

    private val ctrlOn = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    private val shiftOn = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
    private val altOn = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON

    private fun serviceWith(connection: RecordingConnection): FcitxInputMethodService {
        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        ReflectionHelpers.setField(service, "mStartedInputConnection", connection)
        return service
    }

    @Test fun modifiersGoDownAndUpWithTheirOwnMetaState() {
        val connection = RecordingConnection(RuntimeEnvironment.getApplication())
        val service = serviceWith(connection)

        service.sendCombinationKeyEvents(KeyEvent.KEYCODE_Z, ctrl = true, shift = true)

        assertEquals(
            listOf(
                KeyEvent.KEYCODE_CTRL_LEFT to (KeyEvent.ACTION_DOWN to ctrlOn),
                KeyEvent.KEYCODE_SHIFT_LEFT to (KeyEvent.ACTION_DOWN to (ctrlOn or shiftOn)),
                KeyEvent.KEYCODE_Z to (KeyEvent.ACTION_DOWN to (ctrlOn or shiftOn)),
                KeyEvent.KEYCODE_Z to (KeyEvent.ACTION_UP to (ctrlOn or shiftOn)),
                KeyEvent.KEYCODE_SHIFT_LEFT to (KeyEvent.ACTION_UP to ctrlOn),
                KeyEvent.KEYCODE_CTRL_LEFT to (KeyEvent.ACTION_UP to 0)
            ),
            connection.events.map { it.keyCode to (it.action to it.metaState) }
        )
    }

    @Test fun altIsReleasedAfterTheOtherModifiers() {
        val connection = RecordingConnection(RuntimeEnvironment.getApplication())
        val service = serviceWith(connection)

        service.sendCombinationKeyEvents(KeyEvent.KEYCODE_A, alt = true, ctrl = true)

        assertEquals(
            listOf(
                KeyEvent.KEYCODE_ALT_LEFT to (KeyEvent.ACTION_DOWN to altOn),
                KeyEvent.KEYCODE_CTRL_LEFT to (KeyEvent.ACTION_DOWN to (altOn or ctrlOn)),
                KeyEvent.KEYCODE_A to (KeyEvent.ACTION_DOWN to (altOn or ctrlOn)),
                KeyEvent.KEYCODE_A to (KeyEvent.ACTION_UP to (altOn or ctrlOn)),
                KeyEvent.KEYCODE_CTRL_LEFT to (KeyEvent.ACTION_UP to altOn),
                KeyEvent.KEYCODE_ALT_LEFT to (KeyEvent.ACTION_UP to 0)
            ),
            connection.events.map { it.keyCode to (it.action to it.metaState) }
        )
    }
}
