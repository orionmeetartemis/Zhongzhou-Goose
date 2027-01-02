/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.text.InputType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.input.EditorSessionTracker
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.InputViewTaskDispatcher
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.config.ConfigProvider
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.keyboard.KeyAction.LayerSwitchMode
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
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** 离开单次层或结束语音后，应回到之前显示的键盘。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class KeyboardWindowLayerTest {
    private val previousProvider = ConfigProviders.provider
    private val previousIme = TextKeyboard.ime
    private val previousPassword = TextKeyboard.isPasswordDefaultLayout()
    private val previousNumeric = TextKeyboard.snapshotNumericLayoutOverride()
    private lateinit var window: KeyboardWindow

    /** 当前强制显示的层；null 表示主键盘。 */
    private val shown: String? get() = TextKeyboard.snapshotNumericLayoutOverride().forcedKey

    @Before fun setup() {
        val layouts = Json.parseToJsonElement(
            """{"default":[[]],"数字":[[{"type":"SpaceKey"}]],"A":[[]],"B":[[]],"C":[[]]}"""
        ).jsonObject
        ConfigProviders.provider = object : ConfigProvider by previousProvider {
            override fun textKeyboardLayoutJson(): JsonObject = layouts
        }
        TextKeyboard.ime = InputMethodEntry("rime")
        TextKeyboard.setPasswordDefaultLayout(false)
        TextKeyboard.setNumericLayoutKey(null)

        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        service.editorSession.start(EditorSessionTracker.Editor("editor", 1, InputType.TYPE_CLASS_TEXT, 0), false)
        window = KeyboardWindow()
        // 只检查层状态：没有所属 InputView，排队的界面更新不会执行。
        ReflectionHelpers.setField(window, "viewTasks\$delegate",
            lazyOf(InputViewTaskDispatcher(service, Any()) { null }))
        DynamicScope().apply {
            this += service.wrapToUniqueComponent()
            this += PreeditEmptyStateComponent().apply { ReflectionHelpers.setField(this, "isEmpty", false) }
            this += CommonKeyActionListener()
            this += window
        }
    }

    @After fun cleanup() {
        ConfigProviders.provider = previousProvider
        TextKeyboard.ime = previousIme
        TextKeyboard.setPasswordDefaultLayout(previousPassword)
        TextKeyboard.restoreNumericLayoutOverride(previousNumeric)
    }

    private fun to(layer: String) = window.switchLayer(LayerSwitchMode.TO, layer)
    private fun oneShot(layer: String) = window.switchLayer(LayerSwitchMode.OSL, layer)
    private fun back() = window.switchLayer(LayerSwitchMode.BACK, "")
    private fun numberPad() = window.switchLayout(NumberKeyboard.Name, fromUserKey = true)

    @Test fun backFromAOneShotLayerReturnsToTheLatchedLayer() {
        to("A")
        to("C")
        oneShot("B")
        assertEquals("B", shown)
        back()
        assertEquals("C", shown)
        // 层历史没有被单次层的返回消耗掉。
        back()
        assertEquals("A", shown)
        back()
        assertEquals(null, shown)
    }

    @Test fun cancelledSwipeDoesNotConsumeTheOneShotLayer() {
        to("A")
        oneShot("B")
        val listener = ReflectionHelpers.getField<KeyActionListener>(window, "keyActionListener")
        listener.onKeyAction(KeyAction.MoveSelectionAction(-1), KeyActionListener.Source.Keyboard)
        assertEquals("B", shown)
        listener.onKeyAction(KeyAction.DeleteSelectionAction(-1, cancelled = true), KeyActionListener.Source.Keyboard)
        assertEquals("B", shown)
        window.consumeOneShotLayer()
        assertEquals("A", shown)
    }

    @Test fun backFromAOneShotLayerReturnsToTheNumberPad() {
        numberPad()
        assertEquals("数字", shown)
        oneShot("B")
        back()
        assertEquals("数字", shown)
        back()
        assertEquals(null, shown)
    }

    @Test fun usingAOneShotLayerOverTheNumberPadReturnsToTheNumberPad() {
        to("A")
        numberPad()
        oneShot("B")
        window.consumeOneShotLayer()
        assertEquals("数字", shown)
    }

    @Test fun finishingVoiceInputKeepsTheNumberPad() {
        to("A")
        numberPad()
        ReflectionHelpers.setField(window, "currentKeyboardName", TextKeyboard.Name)
        window.onVoiceInputStarted()
        // 语音期间编辑器重启，切到了内置数字键盘。
        ReflectionHelpers.setField(window, "currentKeyboardName", NumberKeyboard.Name)
        window.onVoiceInputFinished()
        assertEquals("数字", shown)
    }

    @Test fun backFromTheNumberPadStillReturnsToTheEarlierLayer() {
        to("A")
        numberPad()
        back()
        assertEquals("A", shown)
        back()
        assertEquals(null, shown)
    }
}
