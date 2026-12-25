/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input

import android.content.res.Configuration
import android.content.res.Resources
import android.view.View
import androidx.core.os.ConfigurationCompat
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.picker.SymbolCatalogType
import org.fcitx.fcitx5.android.input.picker.SymbolCatalogs
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.Locales
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [30, 35],
    qualifiers = "en-rUS-w393dp-h851dp-xhdpi",
    application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class]
)
class ImeUiLocaleTest {
    @Test fun imeToolLabelsUseSimplifiedChineseAfterWindowInitialization() {
        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        val baseContext = service.baseContext
        withSystemLocale(service.resources, Locale.US) { windowConfig ->
            assertEquals("en-US", ConfigurationCompat.getLocales(service.resources.configuration).toLanguageTags())
            assertEquals("输入法设置", service.getString(R.string.input_method_options))

            service.onInitializeInterface()

            assertSame(baseContext, service.baseContext)
            val resourcesConfig = service.resources.configuration
            assertEquals("zh-CN", ConfigurationCompat.getLocales(resourcesConfig).toLanguageTags())
            assertEquals(windowConfig.screenWidthDp, resourcesConfig.screenWidthDp)
            assertEquals(windowConfig.orientation, resourcesConfig.orientation)
            assertEquals(windowConfig.densityDpi, resourcesConfig.densityDpi)
            val labels = listOf(
                R.string.theme to "主题",
                R.string.icon_theme to "图标主题",
                R.string.reload_config to "重载配置",
                R.string.virtual_keyboard to "虚拟键盘",
                R.string.one_handed_keyboard to "单手键盘",
                R.string.input_method_options to "输入法设置"
            )
            labels.forEach { (id, name) -> assertEquals(name, service.getString(id)) }
        }
    }

    @Test fun imeRestoresLocaleAfterFrameworkAppliesSystemConfiguration() {
        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        ReflectionHelpers.setField(service, "lastKnownConfig", Locales.uiConfiguration(service.resources.configuration))
        val systemLocale = Locale.forLanguageTag("ar-EG")
        withSystemLocale(service.resources, systemLocale) { systemConfig ->
            // No input connection is initialized. A locale-only change must complete without resetting it.
            service.onConfigurationChanged(systemConfig)

            assertEquals(View.LAYOUT_DIRECTION_LTR, service.resources.configuration.layoutDirection)
            assertEquals("图标主题", service.getString(R.string.icon_theme))
            assertEquals("ar-EG", ConfigurationCompat.getLocales(systemConfig).toLanguageTags())
        }
    }

    @Test fun applicationRestoresLocaleWhenIncomingAndInstalledConfigurationsHaveSameLanguage() {
        val application = RuntimeEnvironment.getApplication() as FcitxApplication
        withSystemLocale(application.resources, Locale.US) { systemConfig ->
            assertEquals("en-US", ConfigurationCompat.getLocales(application.resources.configuration).toLanguageTags())
            assertEquals("主题", application.getString(R.string.theme))

            application.onConfigurationChanged(systemConfig)

            assertEquals("zh-CN", ConfigurationCompat.getLocales(application.resources.configuration).toLanguageTags())
            assertEquals("en-US", ConfigurationCompat.getLocales(systemConfig).toLanguageTags())
        }
    }

    @Test fun bundledEmojiGroupNamesUseSimplifiedChineseWithEnglishResources() {
        val application = RuntimeEnvironment.getApplication()
        withSystemLocale(application.resources, Locale.US) {
            SymbolCatalogs.invalidate()
            try {
                val emoji = SymbolCatalogs.get(SymbolCatalogType.Emoji)
                assertEquals(
                    listOf("笑脸和情感", "人物和身体", "肤色和发型", "动物和自然", "食物和饮料",
                        "旅行和地点", "活动", "物品", "符号", "旗帜"),
                    emoji.groups.map { it.name }
                )
            } finally {
                SymbolCatalogs.invalidate()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun withSystemLocale(resources: Resources, locale: Locale, test: (Configuration) -> Unit) {
        val original = Configuration(resources.configuration)
        val systemConfig = Configuration(original).apply { setLocale(locale) }
        resources.updateConfiguration(systemConfig, null)
        try {
            test(systemConfig)
        } finally {
            resources.updateConfiguration(original, null)
        }
    }
}
