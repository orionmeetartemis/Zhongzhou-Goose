/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.font

import android.graphics.Typeface
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.data.theme.ThemeResource
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class FontSetIntegrationTest {
    @Test fun namedThemeBindingOverridesGlobalAndClearingItRestoresGlobal() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val global = FontSets.createFontSet(context, "Global", FontSet(sizes = mapOf("key_main_font" to 18f)))
        val bound = FontSets.createFontSet(context, "Bound", FontSet(sizes = mapOf("key_main_font" to 30f)))
        FontSets.selectGlobalFontSet(context, global)
        ConfigProviders.setThemeFontsetName(bound)
        FontSets.syncThemeBinding(context, boundFontSet = bound)
        assertEquals(FontSets.configFile(context, bound), ConfigProviders.fontsetFile())
        assertEquals(listOf("30.0"), ConfigProviders.readFontsetPathMapSnapshot().getOrThrow()!!.value["key_main_font_size"])
        assertEquals(30f, FontSets.snapshot.config.sizes["key_main_font"])

        ConfigProviders.setThemeFontsetName(null)
        FontSets.syncThemeBinding(context, boundFontSet = null)
        assertEquals(FontSets.configFile(context, global), ConfigProviders.fontsetFile())
        assertEquals(listOf("18.0"), ConfigProviders.readFontsetPathMapSnapshot().getOrThrow()!!.value["key_main_font_size"])
    }

    @Test fun missingBindingAndUnlinkFollowTheLatestGlobalWithoutReplacingAnActiveBinding() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val first = FontSets.createFontSet(context, "First", FontSet(sizes = mapOf("font" to 14f)))
        val second = FontSets.createFontSet(context, "Second", FontSet(sizes = mapOf("font" to 24f)))
        FontSets.selectGlobalFontSet(context, first)
        FontSets.syncThemeBinding(context, boundFontSet = first)
        ConfigProviders.setThemeFontsetName(first)
        val active = FontSets.snapshot
        FontSets.selectGlobalFontSet(context, second)
        FontSets.saveFontSet(context, second, FontSet(sizes = mapOf("font" to 28f)))
        assertSame(active, FontSets.snapshot)
        assertEquals(FontSets.configFile(context, first), ConfigProviders.fontsetFile())
        for (name in listOf("Unavailable", null)) {
            FontSets.syncThemeBinding(context, boundFontSet = name)
            ConfigProviders.setThemeFontsetName(name)
            assertEquals(second, FontSets.activeEffectiveSetName(context))
            assertEquals(28f, FontSets.snapshot.config.sizes["font"])
            assertEquals(FontSets.configFile(context, second), ConfigProviders.fontsetFile())
        }
    }

    @Test fun explicitEmptyDefaultClearsLoadedTypefacesAndSizesWithoutOverwritingGlobal() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val shared = File(FontSets.directory(context).apply { mkdirs() }, "main.otf")
        // Robolectric may not decode non-ASCII filenames in an aapt ZIP. Use the same OTF bytes.
        File("src/main/assets/bundled/fonts/字体图标.otf").copyTo(shared, overwrite = true)
        val config = FontSet(fonts = mapOf("font" to listOf(shared.name)), sizes = mapOf("font" to 29f))
        val global = FontSets.createFontSet(context, "Global", config)
        FontSets.selectGlobalFontSet(context, global)
        val provider = DefaultFontProvider()
        fun load() {
            val ready = CountDownLatch(1)
            provider.clearCache()
            provider.preloadFontsAsync { ready.countDown() }
            assertTrue(ready.await(5, TimeUnit.SECONDS))
        }
        load()
        val previousFace = requireNotNull(provider.fontTypefaceMap["font"])
        assertEquals(29f, provider.fontSizeMap["font_size"])
        val before = provider.fontDataVersion
        val default = FontSets.DEFAULT_SET_NAME
        assertFalse(FontSets.configFile(context, default).exists())
        FontSets.syncThemeBinding(context, boundFontSet = default)
        ConfigProviders.setThemeFontsetName(default)
        assertEquals(default, FontSets.activeEffectiveSetName(context))
        assertEquals(FontSet(), FontSets.snapshot.config)
        assertEquals(FontSets.configFile(context), ConfigProviders.fontsetFile())
        assertNull(ConfigProviders.readFontsetPathMapSnapshot().getOrThrow())
        load()
        assertTrue(provider.fontDataVersion > before)
        assertTrue(provider.fontTypefaceMap.isEmpty())
        assertTrue(provider.fontSizeMap.isEmpty())
        assertSame(Typeface.DEFAULT, provider.resolveTypeface("font"))
        assertSame(Typeface.DEFAULT, provider.resolveTypeface("key_main_font", previousFace))
        assertSame(Typeface.MONOSPACE, provider.resolveTypeface("key_main_font", Typeface.MONOSPACE))
        ConfigProviders.writeFontsetPathMap(mapOf("font_size" to listOf("16"))).getOrThrow()
        assertEquals(16f, FontSets.readFontSetBlocking(context).sizes["font"])
        assertEquals(config, FontSets.readFontSetBlocking(context, global))
        FontSets.syncThemeBinding(context, boundFontSet = null)
        ConfigProviders.setThemeFontsetName(null)
        load()
        assertEquals(29f, provider.fontSizeMap["font_size"])
        assertNotNull(provider.fontTypefaceMap["font"])
    }

    @Test fun renameUpdatesReferencesBeforeReturningAndDeletionRequiresEveryThemeToUnlink() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val old = FontSets.createFontSet(context, "Original", FontSet(sizes = mapOf("font" to 29f)))
        FontSets.selectGlobalFontSet(context, old)
        val shared = File(FontSets.directory(context), "水彩专用字体.otf").apply { writeBytes(byteArrayOf(1)) }
        val first = ThemePreset.PixelLight.deriveCustomNoBackground("甲").copy(boundFontSet = old)
        val second = first.copy(name = "乙")
        ThemeManager.saveTheme(first)
        ThemeManager.saveTheme(second)
        ThemeManager.setNormalModeTheme(first)
        val renamed = FontSets.renameFontSet(context, old, "Renamed")
        assertTrue(ThemeManager.themesBindingFontSet(old).isEmpty())
        assertEquals(setOf("甲", "乙"), ThemeManager.themesBindingFontSet(renamed).map { it.name }.toSet())
        assertEquals(renamed, FontSets.activeGlobalSetName(context))
        assertEquals(renamed, FontSets.boundFontSetNameOrNull())
        assertEquals(FontSets.configFile(context, renamed), ConfigProviders.fontsetFile())
        val error = runCatching { FontSets.deleteFontSet(context, renamed) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        for (part in listOf("甲", "乙", "主题管理", "绑定字体集", "跟随全局")) {
            assertTrue(part in error?.message.orEmpty())
        }
        for (theme in listOf(first, second)) {
            val family = ThemeManager.getAllThemeFamilies().single { it.contains(theme) }
            ThemeManager.setBinding(family, ThemeResource.FONTS, null)
            if (theme == first) assertTrue(runCatching { FontSets.deleteFontSet(context, renamed) }.isFailure)
        }
        assertNull(FontSets.deletionBlockReason(renamed))
        FontSets.deleteFontSet(context, renamed)
        assertFalse(FontSets.fontSetExists(context, renamed))
        assertEquals(FontSets.DEFAULT_SET_NAME, FontSets.activeGlobalSetName(context))
        assertEquals(FontSets.configFile(context), ConfigProviders.fontsetFile())
        assertEquals(FontSet(), FontSets.snapshot.config)
        assertTrue(shared.isFile)
    }

    @Test fun sharedWatercolorFontIsSelectableOnceInEveryProfile() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val profile = requireNotNull(UserConfigFiles.themeFontsetJson("水彩"))
        profile.parentFile!!.mkdirs()
        profile.writeText(FontSet().encode())
        val font = "水彩专用字体.otf"
        val shared = File(FontSets.directory(context), font).apply { writeBytes(byteArrayOf(1)) }
        val local = File(profile.parentFile, font).apply { writeBytes(byteArrayOf(2)) }
        FontSets.createFontSet(context, "Custom")
        for (name in FontSets.listFontSets(context)) {
            assertEquals(1, FontSets.availableFontFilesBlocking(context, name).count { it == font })
            assertEquals(if (name == "水彩") local else shared, FontSets.fontFile(context, font, name))
        }
        // Model an unbound, private profile in the current sandbox, not the last app's themes.
        ThemeManager.refreshThemes(emptyList())
        assertNull(FontSets.deletionBlockReason("水彩"))
        FontSets.deleteFontSet(context, "水彩")
        assertTrue(shared.isFile)
    }

    @Test fun exportingImportedSkinFontsUsesItsPrivateFilesAndSharedImports() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val profile = UserConfigFiles.themeFontsetJson("Bundled")!!
        profile.parentFile!!.mkdirs()
        val config = FontSet(fonts = mapOf("key_main_font" to listOf("private.ttf", "shared.otf")))
        profile.writeText(config.encode())
        val localBytes = byteArrayOf(1, 2, 3)
        val sharedBytes = byteArrayOf(4, 5, 6)
        File(profile.parentFile, "private.ttf").writeBytes(localBytes)
        File(FontSets.directory(context), "private.ttf").writeBytes(byteArrayOf(9))
        File(FontSets.directory(context), "shared.otf").writeBytes(sharedBytes)
        val output = ByteArrayOutputStream()
        val result = FontSetArchive.exportToZip(context, "Bundled", config, output).getOrThrow()
        assertTrue(result.missingFonts.isEmpty())
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(output.toByteArray().inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
            }
        }
        assertArrayEquals(localBytes, entries["fonts/private.ttf"])
        assertArrayEquals(sharedBytes, entries["fonts/shared.otf"])

        val copy = FontSets.duplicateFontSet(context, "Bundled", "Copy")
        val renamed = FontSets.renameFontSet(context, copy, "Renamed")
        assertArrayEquals(localBytes, FontSets.fontFile(context, "private.ttf", renamed).readBytes())
        assertArrayEquals(sharedBytes, FontSets.fontFile(context, "shared.otf", renamed).readBytes())
    }
}
