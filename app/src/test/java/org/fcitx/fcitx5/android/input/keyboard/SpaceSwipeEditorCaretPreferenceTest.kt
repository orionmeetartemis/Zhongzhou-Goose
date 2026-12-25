/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.Context
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceUi
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardGroupFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 「编码区为空时划动空格键移动输入框光标」的可见性规则。
 *
 * 这条开关只在光标模式（`space_swipe_move_cursor`）开启时才有意义：模式关闭时空格划动
 * 根本不接管手势，开关留着可点只会让人以为它还在生效。因此它跟着光标模式置灰，但
 * **只改可点状态，不动已保存的值**——用户重新打开光标模式时应当拿回原来的选择。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class SpaceSwipeEditorCaretPreferenceTest {

    private val context = RuntimeEnvironment.getApplication()
    private val storage = context.getSharedPreferences("space-swipe-editor-caret-test", Context.MODE_PRIVATE)

    private fun caretUi(): ManagedPreferenceUi<*> {
        val prefs = AppPrefs(storage).keyboard
        return prefs.managedPreferencesUi.single { it.key == prefs.spaceSwipeEditorCaret.key }
    }

    @Test
    fun followsTheCursorModeSwitchWithoutChangingTheStoredValue() {
        val prefs = AppPrefs(storage).keyboard
        assertTrue("默认开启：光标模式默认也是开的", prefs.spaceSwipeEditorCaret.getValue())
        assertTrue(caretUi().isEnabled())

        prefs.spaceSwipeMoveCursor.setValue(false)
        assertFalse("光标模式关掉后这条设置没有意义，应置灰", caretUi().isEnabled())
        assertTrue("置灰只影响可点状态，不能改掉用户已保存的值", prefs.spaceSwipeEditorCaret.getValue())

        prefs.spaceSwipeMoveCursor.setValue(true)
        assertTrue(caretUi().isEnabled())
    }

    @Test
    fun restoredOffValueKeepsTheSwitchGreyedOut() {
        assertTrue(
            storage.edit().putBoolean("space_swipe_move_cursor", false).commit()
        )
        assertFalse(caretUi().isEnabled())
    }

    @Test
    fun livesInTheBehaviorGroupNextToTheCursorModeSwitch() {
        val behavior = KeyboardGroupFragment.KEYS_BY_GROUP.getValue(KeyboardGroupFragment.GROUP_BEHAVIOR)
        assertTrue("space_swipe_editor_caret" in behavior)
        assertTrue("space_swipe_move_cursor" in behavior)
        val prefs = AppPrefs(storage).keyboard
        assertEquals(
            context.getString(R.string.space_swipe_editor_caret),
            caretUi().createUi(context).title.toString()
        )
        assertEquals(R.string.space_swipe_editor_caret, (caretUi() as ManagedPreferenceUi.Switch).title)
        assertTrue(prefs.spaceSwipeEditorCaret.key == "space_swipe_editor_caret")
    }
}
