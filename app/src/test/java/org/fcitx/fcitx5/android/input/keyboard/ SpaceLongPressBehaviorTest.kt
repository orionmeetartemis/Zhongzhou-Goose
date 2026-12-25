package org.fcitx.fcitx5.android.input.keyboard

import android.view.inputmethod.InputMethodManager
import androidx.preference.ListPreference
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.action.ButtonAction
import org.fcitx.fcitx5.android.input.action.LanguageSwitchAction
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.inputMethodManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import org.mechdancer.dependency.plusAssign
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowInputMethodManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class, SpaceLongPressBehaviorTest.PickerShadow::class])
class SpaceLongPressBehaviorTest {
    @Implements(InputMethodManager::class)
    class PickerShadow : ShadowInputMethodManager() {
        var requests = 0
            private set

        @Implementation fun showInputMethodPicker() { requests++ }
    }

    @Test fun systemPickerIsASeparateOptionAndOpensOnlyOnTheLongPress() {
        val keyboard = AppPrefs.getInstance().keyboard
        val preference = keyboard.spaceKeyLongPressBehavior
        val list = keyboard.managedPreferencesUi.single { it.key == preference.key }
            .createUi(appContext) as ListPreference
        val options = list.entries.zip(list.entryValues).toMap()
        assertEquals("ShowPicker", options[appContext.getString(R.string.space_behavior_picker)])
        assertEquals(SpaceLongPressBehavior.None, preference.getValue())

        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        val dispatcher = CommonKeyActionListener()
        val scope = DynamicScope()
        scope += service.wrapToUniqueComponent()
        scope += dispatcher
        val longPress = SpaceKey().behaviors.filterIsInstance<KeyDef.Behavior.LongPress>().single().action
        val picker = Shadow.extract<PickerShadow>(appContext.inputMethodManager)
        dispatcher.listener.onKeyAction(longPress, KeyActionListener.Source.Keyboard)
        assertEquals(0, picker.requests)

        val selected = options.getValue(appContext.getString(R.string.space_behavior_input_method_picker))
        preference.sharedPreferences.edit().putString(preference.key, selected.toString()).apply()
        dispatcher.listener.onKeyAction(longPress, KeyActionListener.Source.Keyboard)
        assertEquals(1, picker.requests)
        dispatcher.listener.onKeyAction(KeyAction.VoiceInputHoldEnd, KeyActionListener.Source.Keyboard)
        assertEquals(1, picker.requests)
    }

    /**
     * 新增的「语言切换」必须就是编辑器「应用动作 → 语言切换」那一项，而不是另写的实现：
     * 标签复用它的文案，长按派发它的 id。id 本身是既有布局／宏里持久化的值，不能改。
     *
     * 真正把 ascii_mode 翻过来的那一步要引擎，只能设备验证；这里守住的是接线正确、
     * 以及选中后不会误落进别的分支（例如系统选择器）。
     */
    @Test fun languageSwitchReusesTheEditorAppAction() {
        val keyboard = AppPrefs.getInstance().keyboard
        val preference = keyboard.spaceKeyLongPressBehavior
        val list = keyboard.managedPreferencesUi.single { it.key == preference.key }
            .createUi(appContext) as ListPreference
        val options = list.entries.zip(list.entryValues).toMap()
        val label = appContext.getString(R.string.language_switch)
        try {
            assertEquals("LanguageSwitch", options[label])
            assertEquals(R.string.language_switch, SpaceLongPressBehavior.LanguageSwitch.stringRes)
            assertEquals("language_switch", LanguageSwitchAction.id)
            assertSame(LanguageSwitchAction, ButtonAction.fromId(LanguageSwitchAction.id))

            preference.sharedPreferences.edit()
                .putString(preference.key, SpaceLongPressBehavior.LanguageSwitch.toString()).apply()
            assertEquals(SpaceLongPressBehavior.LanguageSwitch, preference.getValue())

            val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
            val dispatcher = CommonKeyActionListener()
            val scope = DynamicScope()
            scope += service.wrapToUniqueComponent()
            scope += dispatcher
            val longPress =
                SpaceKey().behaviors.filterIsInstance<KeyDef.Behavior.LongPress>().single().action
            val picker = Shadow.extract<PickerShadow>(appContext.inputMethodManager)
            // 测试里没有 InputView，分支内的 executeButtonAction 会安全跳过；关键是不抛异常、
            // 也不会被当成系统输入法选择器。
            dispatcher.listener.onKeyAction(longPress, KeyActionListener.Source.Keyboard)
            assertEquals(0, picker.requests)
        } finally {
            preference.sharedPreferences.edit().remove(preference.key).apply()
        }
    }
}
