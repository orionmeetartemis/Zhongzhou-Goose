/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.BundledPresets
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class LegacyThemeFilenameTest {
    private val root: File get() = ReflectionHelpers.callInstanceMethod(ThemeFilesManager, "themeDir")
    private fun write(name: String, theme: Theme.Custom) = File(root, name).apply {
        writeText(Json.encodeToString(CustomThemeSerializer, theme))
    }
    private fun theme() = appContext.assets.open("bundled/themes/sage-journey.json").bufferedReader().use {
        Json.decodeFromString(CustomThemeSerializer, it.readText())
    }
    @Before fun clean() { root.mkdirs(); root.listFiles()?.forEach { it.deleteRecursively() } }

    @Test fun allActualBundledThemesAreLoadedAndTheirNamesBecomeCanonical() {
        // Robolectric cannot open UTF-8 APK asset names whose ZIP flag aapt leaves unset.
        // Use the exact checked-in payloads to test the production filesystem reader.
        val fixtures = File("src/main/assets/bundled/themes").takeIf { it.isDirectory }
            ?: File("app/src/main/assets/bundled/themes")
        val files = requireNotNull(fixtures.listFiles()).filter { it.extension == "json" }
        val standaloneThemes = files.map { file ->
            val bytes = file.readBytes()
            File(root, file.name).writeBytes(bytes)
            Json.decodeFromString(CustomThemeSerializer, bytes.decodeToString())
        }
        val bundles = requireNotNull(File(fixtures.parentFile, "skins").listFiles())
            .filter { it.extension == "tgskin" }
        val bundledThemes = bundles.flatMap { bundle ->
            ZipFile(bundle).use { zip ->
                listOf("theme/theme.json", "theme_dark/theme.json").mapNotNull { path ->
                    zip.getEntry(path)?.let { entry ->
                        zip.getInputStream(entry).bufferedReader().use {
                            Json.decodeFromString(CustomThemeSerializer, it.readText())
                        }
                    }
                }
            }
        }
        val definitions = standaloneThemes + bundledThemes
        val expected = definitions.map { it.name }.toSet()
        ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
        val loaded = ThemeFilesManager.listThemes()
        // Count definitions, not cards: 普蓝 and 普蓝·深色 share one card.
        assertEquals(15, definitions.size)
        assertEquals(definitions.size, expected.size)
        assertEquals(expected.size, loaded.size)
        assertEquals(expected, loaded.map { it.name }.toSet())
        // Check every file, including nested artwork; a surface directory is not a theme alias.
        val jsonFiles = expected.map { "$it.json" }.toSet()
        val surfaces = definitions.flatMap { it.surfacePaths() }.toSet()
        val installed = root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toSet()
        assertEquals(jsonFiles + surfaces, installed)
        assertEquals(expected, ThemeFilesManager.listThemes().map { it.name }.toSet())
    }

    @Test fun anExistingCanonicalThemeIsNotOverwrittenByAnOlderAlias() {
        val theme = theme()
        val existing = write("${theme.name}.json", theme)
        val original = existing.readText()
        val alias = write("legacy.json", theme.copy(isDark = !theme.isDark))
        val aliasContents = alias.readText()
        val loaded = ThemeFilesManager.listThemes()
        assertEquals(1, loaded.size); assertEquals(theme.isDark, loaded.single().isDark)
        assertEquals(original, existing.readText()); assertEquals(aliasContents, alias.readText())
    }

    @Test fun migratedThemeCanBeDeletedWithoutReappearingFromItsAlias() {
        val theme = theme()
        val alias = write("legacy.json", theme)
        val loaded = ThemeFilesManager.listThemes().single()
        assertFalse(alias.exists())
        ThemeFilesManager.deleteThemeFiles(loaded)
        assertTrue(ThemeFilesManager.listThemes().isEmpty())
    }

    @Test fun hostileNamesDoNotEscapeTheDirectoryDuringMigration() {
        val outside = File(root.parentFile, "private-config.json").apply { writeText("keep") }
        val alias = write("legacy.json", theme().copy(name = "../private-config"))
        assertTrue(ThemeFilesManager.listThemes().isEmpty())
        assertTrue(alias.isFile); assertEquals("keep", outside.readText())
    }
}
