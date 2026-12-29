/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.BundledPresets
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.font.FontSet
import org.fcitx.fcitx5.android.input.font.FontSets
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class ThemeResourceBindingTest {
    private val icons = ThemeResource.ICONS
    private val fonts = ThemeResource.FONTS
    private val originalLayout = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.getValue()
    private fun card(name: String) = ThemeManager.getAllThemeFamilies().single { it.containsName(name) }

    // The singleton preferences can outlive individual Robolectric application directories.
    // Reset only between tests; repeated installs in the same test must retain user decisions.
    @org.junit.Before fun resetUserChoices() {
        val storage = ThemeManager.prefs.normalModeTheme.sharedPreferences
        val editor = storage.edit()
        for (name in listOf("水彩", "普蓝", "普蓝·深色", ThemePreset.PixelLight.name, ThemePreset.PixelDark.name)) {
            ThemeResource.entries.forEach { editor.remove(it.key(name)) }
        }
        editor.commit()
        ReflectionHelpers.callInstanceMethod<android.content.SharedPreferences>(BundledPresets, "getPrefs")
            .edit().clear().commit()
        ReflectionHelpers.callInstanceMethod<MutableSet<String>>(BundledPresets, "getHandled").clear()
    }

    @org.junit.After fun releaseUserChoices() {
        resetUserChoices()
        ThemeManager.refreshThemes(emptyList())
        ThemeManager.selectThemeFamily(card(ThemePreset.PixelLight.name), preferDark = false)
        IconThemeManager.selectTheme(IconThemeManager.iconThemes.first())
        runBlocking { FontSets.selectGlobalFontSet(appContext, FontSets.DEFAULT_SET_NAME) }
        AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.setValue(originalLayout)
    }

    private fun install() {
        ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
        ThemeManager.refreshThemes(ThemeFilesManager.listThemes())
        runBlocking { IconThemeManager.reconcileScans() }
    }

    private fun checkEffective(icon: String, font: String) {
        assertEquals(icon, IconThemeManager.activeTheme.name)
        assertEquals(font, FontSets.activeEffectiveSetName(appContext))
        assertEquals(FontSets.configFile(appContext, font), ConfigProviders.fontsetFile())
    }

    @Test fun blueKeepsNativeFeedbackAndSwitchesIconsWithoutSwitchingLayout() {
        install()
        val pair = card("普蓝")
        assertTrue(pair.isDualMode)
        assertEquals("普蓝·深色", pair.dark?.name)
        val layout = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.getValue()
        val global = IconThemeManager.globalTheme.name
        for (dark in listOf(false, true, false)) {
            ThemeManager.selectThemeFamily(pair, preferDark = dark)
            val selected = ThemeManager.activeTheme as Theme.Custom
            assertEquals(dark, selected.isDark)
            checkEffective("普蓝", "普蓝")
            assertEquals(if (dark) 0xff4d5258.toInt() else -1, selected.keyBackgroundColor)
            if (dark) {
                assertEquals(setOf(ThemeSurface.CANDIDATE_HIGHLIGHT, ThemeSurface.SYMBOL_HIGHLIGHT),
                    selected.surfaceImages.keys)
                assertTrue(selected.surfaceImages.values.all { File(it).isFile })
                assertEquals(0xff031af5.toInt(), selected.waterRippleColor)
                assertEquals(0xff01ff00.toInt(), selected.candidateLabelColor)
                assertEquals(0xff555555.toInt(), selected.barColor)
                assertEquals(0xff979ca7.toInt(), selected.keyAltTextColor)
                assertEquals(0xff0232ba.toInt(), selected.accentKeyBackgroundColor)
                assertEquals(0xff191d20.toInt(), selected.keyPressHighlightColor)
                assertEquals(0x1fffffff.toInt(), selected.dividerColor)
                assertEquals(0xff3c4046.toInt(), selected.genericActiveBackgroundColor)
                assertEquals(0xff8ab4f8.toInt(), selected.genericActiveForegroundColor)
            } else {
                assertTrue(selected.surfaceImages.isEmpty())
            }
            assertEquals(if (dark) 0xff2d2d2d.toInt() else 0xfffafafa.toInt(), selected.keyboardColor)
            if (!dark) {
                assertEquals(0xffeeeeee.toInt(), selected.barColor)
                assertEquals(0xff073b97.toInt(), selected.accentKeyBackgroundColor)
                assertEquals(0xff898a8d.toInt(), selected.keyShadowColor)
                assertEquals(0x1f000000, selected.keyPressHighlightColor)
            }
            val art = IconThemeManager.activeTheme
            assertEquals(71, art.icons.size)
            for (slot in listOf("keys.language", "keys.language_ascii", "toolbar.language_switch",
                "toolbar.language_switch_ascii", "keys.numpad", "keys.numpad.layout",
                "keys.capslock.once", "keys.capslock.lock", "keys.space", "text_editor.layout",
                "toolbar.rime_schema_menu", "system.toolbar_toggle")) {
                val base = art.icons.getValue(slot)
                val overrideSvg = art.darkIcons.getValue(slot)
                assertNotEquals(base, overrideSvg)
                assertEquals(if (dark) overrideSvg else base, IconThemeManager.resolveIcon(slot))
            }
            assertEquals(art.icons.getValue("keys.backspace"), IconThemeManager.resolveIcon("keys.backspace"))
            val svg = requireNotNull(IconThemeManager.resolveIcon("keys.language"))
            assertTrue(svg.contains(if (dark) "#D2D8E6" else "#4d5051", ignoreCase = true))
            assertEquals(layout, AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.getValue())
            assertEquals(global, IconThemeManager.globalTheme.name)
        }
    }

    @Test fun manifestDefaultsAreIndependentOfNamesAndExplicitChoicesWin() {
        val theme = ThemePreset.PixelLight.deriveCustomNoBackground("独立配色")
        val storage = ThemeManager.prefs.normalModeTheme.sharedPreferences
        val names = listOf(theme.name)
        try {
            ThemeResource.installDefaults(names, "线条", null)
            assertEquals("线条", ThemeManager.binding(theme, icons))
            assertNull(ThemeManager.binding(theme, fonts))
            ThemeResource.installDefaults(names, null, "印刷体")
            assertNull(ThemeManager.binding(theme, icons))
            assertEquals("印刷体", ThemeManager.binding(theme, fonts))
            storage.edit().putString(icons.key(theme.name), "自选").putString(fonts.key(theme.name), "").commit()
            ThemeResource.installDefaults(names, "线条", "印刷体")
            assertEquals("自选", ThemeManager.binding(theme, icons))
            assertNull(ThemeManager.binding(theme, fonts))
        } finally {
            storage.edit().also { ThemeResource.forget(it, theme.name) }.commit()
        }
    }

    @Test fun switchingEachItemIndependentlyUsesTheLatestGlobalWithoutChangingLayout() {
        install()
        val layout = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        layout.setValue("万象IME")
        val shape = ThemeManager.prefs.specialKeyOvalShape.getValue()
        val watercolor = card("水彩")
        val pair = card(ThemePreset.PixelLight.name)
        val plain = card(ThemePreset.NordDark.name)
        val original = IconThemeManager.iconThemes.first()
        IconThemeManager.selectTheme(original)
        val global = runBlocking {
            FontSets.createFontSet(appContext, "共享选择", FontSet(sizes = mapOf("key_main_font" to 31f)))
        }
        ThemeManager.selectThemeFamily(plain, preferDark = true)
        ThemeManager.setBinding(pair, icons, original.name)
        checkEffective(original.name, FontSets.DEFAULT_SET_NAME)
        ThemeManager.selectThemeFamily(watercolor)
        checkEffective("水彩", "水彩")
        IconThemeManager.selectTheme(IconThemeManager.iconThemes.single { it.name == "普蓝" })
        runBlocking { FontSets.selectGlobalFontSet(appContext, global) }
        checkEffective("水彩", "水彩")
        ThemeManager.selectThemeFamily(pair, preferDark = false)
        checkEffective(original.name, global)
        assertEquals(31f, FontSets.snapshot.config.sizes["key_main_font"])
        ThemeManager.setFixedAppearanceDark(true)
        checkEffective(original.name, global)
        ThemeManager.selectThemeFamily(plain)
        checkEffective("普蓝", global)
        assertEquals("普蓝", IconThemeManager.globalTheme.name)
        assertEquals(global, FontSets.activeGlobalSetName(appContext))
        assertEquals("万象IME", layout.getValue())
        assertEquals(shape, ThemeManager.prefs.specialKeyOvalShape.getValue())
    }

    @Test fun unlinkKitSurvivesRefreshAndUpgradeThenAllowsDeletionButKeepsSharedFonts() {
        install()
        val kit = card("水彩")
        val globalIcon = IconThemeManager.globalTheme.name
        ThemeManager.selectThemeFamily(kit, preferDark = false)
        checkEffective("水彩", "水彩")
        assertTrue(ThemeManager.themesBindingFontSet("水彩").any { it.name == "水彩" })
        assertThrows(IllegalArgumentException::class.java) { runBlocking { FontSets.deleteFontSet(appContext, "水彩") } }
        ThemeManager.setBinding(kit, fonts, null)
        checkEffective("水彩", FontSets.DEFAULT_SET_NAME)
        ThemeManager.setBinding(kit, icons, null)
        checkEffective(globalIcon, FontSets.DEFAULT_SET_NAME)
        install()
        checkEffective(globalIcon, FontSets.DEFAULT_SET_NAME)
        assertTrue(ThemeManager.themesBindingFontSet("水彩").isEmpty())
        val sharedName = "水彩专用字体.otf"
        val other = runBlocking {
            val created = FontSets.createFontSet(appContext, "另一套", FontSet(fonts = mapOf("key_main_font" to listOf(sharedName))))
            FontSets.deleteFontSet(appContext, "水彩")
            created
        }
        install()
        assertFalse(FontSets.fontSetExists(appContext, "水彩"))
        assertTrue(FontSets.fontSetExists(appContext, "普蓝"))
        assertArrayEquals(File("src/main/assets/bundled/fonts", sharedName).readBytes(),
            FontSets.fontFile(appContext, sharedName, other).readBytes())
        assertEquals(1, runBlocking { FontSets.available(appContext) }.count { it == sharedName })
    }

    @Test fun missingResourcesFallBackWithoutOverwritingChoicesAndEditsApplyToBothVariants() {
        val target = card(ThemePreset.PixelDark.name)
        val local = runBlocking { FontSets.createFontSet(appContext, "局部") }
        val icon = IconTheme("局部", icons = mapOf("keys.space" to "空"))
        IconThemeManager.saveTheme(icon)
        ThemeManager.selectThemeFamily(target, preferDark = true)
        ThemeManager.setBinding(target, fonts, local)
        ThemeManager.setBinding(target, icons, icon.name)
        checkEffective(icon.name, local)
        val file = FontSets.configFile(appContext, local)
        val original = file.readBytes()
        assertTrue(file.delete())
        IconThemeManager.deleteTheme(icon.name)
        ThemeManager.selectThemeFamily(card(ThemePreset.Monokai.name))
        ThemeManager.selectThemeFamily(target, preferDark = false)
        checkEffective(IconThemeManager.globalTheme.name, FontSets.DEFAULT_SET_NAME)
        file.writeBytes(original)
        IconThemeManager.saveTheme(icon)
        ThemeManager.refreshThemes(ThemeFilesManager.listThemes())
        checkEffective(icon.name, local)
        val renamed = runBlocking { FontSets.renameFontSet(appContext, local, "新名字") }
        assertEquals(setOf(target.light!!.name, target.dark!!.name),
            ThemeManager.themesBindingFontSet(renamed).map { it.name }.toSet())
        checkEffective(icon.name, renamed)
        ThemeManager.setBinding(target, fonts, null)
        ThemeManager.setBinding(target, icons, null)
        assertTrue(ThemeManager.themesBindingFontSet(renamed).isEmpty())
        checkEffective(IconThemeManager.globalTheme.name, FontSets.DEFAULT_SET_NAME)
    }

    @Test fun chosenSharedFontRoundTripsAndAnUnlinkedBundleDoesNotExportTheOriginal() {
        install()
        val kit = card("水彩")
        val source = kit.primaryTheme as Theme.Custom
        val filename = "水彩专用字体.otf"
        val custom = runBlocking {
            FontSets.createFontSet(appContext, "同名字体集", FontSet(fonts = mapOf("key_main_font" to listOf(filename))))
        }
        ThemeManager.setBinding(kit, fonts, custom)
        fun roundTrip(): ThemeBundleArchive.ImportResult {
            val bytes = ByteArrayOutputStream()
            ThemeBundleArchive.exportBundle(listOf(source), bytes).getOrThrow()
            return ThemeBundleArchive.importBundle(bytes.toByteArray()).getOrThrow()
        }
        val result = roundTrip()
        assertEquals("水彩 (imported)", result.themes.single().name)
        assertEquals("同名字体集 (imported)", result.fontSetName)
        val restored = requireNotNull(result.fontSetName)
        assertEquals(listOf(filename), FontSets.readFontSetBlocking(appContext, restored).fonts["key_main_font"])
        assertArrayEquals(File(FontSets.directory(appContext), filename).readBytes(),
            File(FontSets.configFile(appContext, restored).parentFile, filename).readBytes())
        ThemeManager.setBinding(kit, fonts, null)
        assertNull(roundTrip().fontSetName)
    }
}
