/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import java.io.File
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.IconThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemeFilesManager
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.font.FontSets
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [30, 35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class]
)
class BundledPresetsUpgradeTest {
    @get:Rule val temp = TemporaryFolder()
    private val asset = "bundled/icon_themes/谷歌.json"
    // Use the actual packaged source; Windows Robolectric cannot open its non-ASCII ZIP path.
    private val current get() = File("src/main/assets/$asset").readBytes()
    private val handled get() = ReflectionHelpers.callInstanceMethod<MutableSet<String>>(BundledPresets, "getHandled")
    private fun previous() = javaClass.classLoader!!.getResourceAsStream(
        "bundled/google-icon-theme-before-20261117.json"
    )!!.use { it.readBytes() }
    private fun install(assetPath: String, file: File, bytes: ByteArray) = ReflectionHelpers.callInstanceMethod<Int>(
        BundledPresets, "installAsset", ClassParameter.from(String::class.java, assetPath),
        ClassParameter.from(File::class.java, file), ClassParameter.from(ByteArray::class.java, bytes)
    )
    private fun install(file: File) = install(asset, file, current)

    @Before fun clearHandledVersions() {
        handled.clear()
        // The installer's lazy preferences can outlive a test in the same Robolectric sandbox.
        ReflectionHelpers.callInstanceMethod<android.content.SharedPreferences>(BundledPresets, "getPrefs")
            .edit().clear().commit()
    }

    private fun oldSkin(fixture: String): String = requireNotNull(
        javaClass.getResourceAsStream("/bundled/themes-before-skin-bundles/$fixture.json")
    ).bufferedReader().use { it.readText().replace("\r\n", "\n") }

    // Verbatim git show 6c2b47cf: assets; ZIP entries retain their logical install paths.
    private fun upstreamAsset(path: String): ByteArray = java.util.zip.ZipFile(
        File("src/test/resources/bundled/themes-before-skin-bundles/prussian-upstream-presets-6c2b47cf.zip")
    ).use { zip -> zip.getInputStream(requireNotNull(zip.getEntry(path))).use { it.readBytes() } }

    private fun assertFingerprint(bytes: ByteArray, size: Int, sha256: String) {
        assertEquals(size, bytes.size)
        assertEquals(sha256, java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexString())
    }

    @Test fun caramelUpgradeKeepsOriginalsEditsAndSelections() {
        val themes = File(appContext.getExternalFilesDir(null), "theme").apply { mkdirs() }
        val dawn = File(themes, "Caramel Dawn.json").apply { writeText(oldSkin("dawn")) }
        val ember = File(themes, "Caramel Ember.json")
        val edited = oldSkin("ember").replaceFirst("-14213860", "-14213861")
        ember.writeText(edited)
        val prefs = ThemeManager.prefs
        fun rescan() = ThemeManager.refreshThemes(ThemeFilesManager.listThemes())
        rescan()
        prefs.normalModeTheme.setValue(ThemeFilesManager.decodeDefinition(dawn.readText()).first)
        prefs.lightModeTheme.setValue(prefs.normalModeTheme.getValue())
        prefs.darkModeTheme.setValue(ThemeFilesManager.decodeDefinition(edited).first)
        ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
        rescan()
        assertEquals(oldSkin("dawn"), dawn.readText())
        assertEquals(edited, ember.readText().replace("\r\n", "\n"))
        assertEquals("Caramel Dawn", prefs.normalModeTheme.storedName())
        assertEquals("Caramel Dawn", prefs.lightModeTheme.storedName())
        assertEquals("Caramel Ember", prefs.darkModeTheme.storedName())
        assertTrue(ThemeManager.getAllThemeFamilies().any { it.containsName("Caramel Dawn") })
        assertTrue(ThemeManager.getAllThemeFamilies().any { it.containsName("Caramel Ember") })

        ember.writeText(oldSkin("ember").replace("\n", "\r\n"))
        val preservedBytes = ember.readBytes()
        ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
        rescan()
        assertArrayEquals(preservedBytes, ember.readBytes())
        assertEquals("Caramel Ember", prefs.darkModeTheme.storedName())
    }

    @Test fun caramelUpgradePreservesOriginalFilesWhenReplacementDefinitionsAreInvalid() {
        val themes = File(appContext.getExternalFilesDir(null), "theme").apply { mkdirs() }
        val dawn = File(themes, "Caramel Dawn.json").apply { writeText(oldSkin("dawn")) }
        val ember = File(themes, "Caramel Ember.json").apply { writeText(oldSkin("ember")) }
        val dark = File(themes, "焦糖·深色.json").apply { writeText("{broken") }
        ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
        assertEquals(oldSkin("dawn"), dawn.readText())
        assertEquals(oldSkin("ember"), ember.readText())
        assertEquals("{broken", dark.readText())

        ThemeFilesManager.saveThemeFiles(ThemePreset.PixelDark.deriveCustomNoBackground("焦糖·深色"))
        ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
        assertEquals(oldSkin("dawn"), dawn.readText())
        assertEquals(oldSkin("ember"), ember.readText())
        ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
        assertEquals(oldSkin("dawn"), dawn.readText())
        assertEquals(oldSkin("ember"), ember.readText())
    }

    @Test fun freshInstallAddsTheVerbatimZLayoutAndOmitsDiscontinuedItems() {
        val layoutAssets = ReflectionHelpers.getStaticField<MutableList<String>>(BundledPresets::class.java, "layoutAssets")
        val themeAssets = ReflectionHelpers.getStaticField<MutableList<String>>(BundledPresets::class.java, "themeAssets")
        val iconThemeAssets = ReflectionHelpers.getStaticField<MutableList<String>>(BundledPresets::class.java, "iconThemeAssets")
        val retiredNames = listOf(
            "九键布局", "行之-26键", "行之-万象九键v2"
        )
        retiredNames.forEach { name -> assertFalse(layoutAssets.contains("TextKeyboardLayout.$name.json")) }
        assertTrue(layoutAssets.contains("TextKeyboardLayout.Z-新万象9键+26键.json"))
        assertFalse(iconThemeAssets.contains("无题.json"))
        assertFalse(themeAssets.contains("braun-minimal-light.json"))
        assertFalse(themeAssets.contains("braun-minimal-dark.json"))
        assertFalse(themeAssets.contains("wechat-light.json"))
        assertFalse(themeAssets.contains("WeChat Dark.json"))

        val zName = "Z-新万象9键+26键"
        val assetPath = "bundled/keyboard_layouts/TextKeyboardLayout.$zName.json"
        val source = File("src/main/assets/$assetPath").readBytes()
        assertEquals(
            "84521a941e3e8a33c278f61d6d11486fe5c01d1f1c2a6ecd31b1c772a6784088",
            java.security.MessageDigest.getInstance("SHA-256").digest(source)
                .joinToString("") { "%02x".format(it) }
        )
        val destination = File(requireNotNull(appContext.getExternalFilesDir(null)), "config/TextKeyboardLayout.$zName.json")
        assertEquals(1, install(assetPath, destination, source))
        assertArrayEquals(source, destination.readBytes())

        val bundles = ReflectionHelpers.getStaticField<MutableMap<String, Map<String, String>>>(
            BundledPresets::class.java, "skinBundles"
        )
        assertEquals(
            mapOf("theme/theme.json" to "theme/braun-minimal-light.json", "theme_dark/theme.json" to "theme/braun-minimal-dark.json"),
            bundles["braun-minimal.tgskin"]
        )
        assertEquals(
            mapOf("theme/theme.json" to "theme/wechat-light.json", "theme_dark/theme.json" to "theme/WeChat Dark.json"),
            bundles["wechat.tgskin"]
        )

        listOf("braun-minimal.tgskin", "wechat.tgskin", "caramel.tgskin").forEach { name ->
            appContext.assets.open("bundled/skins/$name").use { assertTrue(it.readBytes().isNotEmpty()) }
        }
    }

    @Test fun ccGridIsInstalledAsAnOptionAndSameNameEditsSurviveReinstall() {
        val name = "cc_grid_4"
        val preset = requireNotNull(UserConfigFiles.textKeyboardLayoutJson(name))
        val bundled = File("src/main/assets/bundled/keyboard_layouts", preset.name).readBytes()
        val selection = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        val previous = selection.getValue()
        try {
            selection.setValue(UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE)
            assertFalse(preset.exists())
            ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
            assertArrayEquals(bundled, preset.readBytes())
            assertTrue(name in UserConfigFiles.listTextKeyboardLayoutProfiles())
            assertEquals(UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE, selection.getValue())

            val edited = bundled.decodeToString().replaceFirst("ㄅ", "測").encodeToByteArray()
            assertFalse(bundled.contentEquals(edited))
            assertEquals(bundled.size, edited.size)
            preset.writeBytes(edited)
            selection.setValue(name)
            ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
            assertArrayEquals(edited, preset.readBytes())
            assertEquals(name, selection.getValue())
        } finally {
            selection.setValue(previous)
        }
    }

    @Test fun discontinuedLayoutOriginalsAndUserEditsSurviveTwoInstalls() {
        val configDir = requireNotNull(UserConfigFiles.configDir())
        val profile = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        val previousProfile = profile.getValue()
        try {
            for (name in listOf("九键布局", "行之-26键", "行之-万象九键v2")) {
                val original = retiredLayoutFixture(name)
                for (bytes in listOf(original, original + byteArrayOf(' '.code.toByte()))) {
                    configDir.listFiles()?.filter { it.name.startsWith("TextKeyboardLayout.") }
                        ?.forEach { it.delete() }
                    val destination = UserConfigFiles.textKeyboardLayoutJson(name)!!
                    destination.parentFile!!.mkdirs()
                    destination.writeBytes(bytes)
                    profile.setValue(name)

                    repeat(2) { ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install") }

                    assertArrayEquals("$name", bytes, destination.readBytes())
                    assertEquals(name, profile.getValue())
                }
            }

            val iconFile = File(
                requireNotNull(appContext.getExternalFilesDir(null)),
                "icon_themes/无题.json"
            ).apply { parentFile!!.mkdirs() }
            val originalIcon = retiredUntitledIconFixture()
            val currentLayout = UserConfigFiles.textKeyboardLayoutJson("水彩")!!
            currentLayout.parentFile!!.mkdirs()
            currentLayout.writeText("{\"userLayout\":true}")
            profile.setValue("水彩")
            for (bytes in listOf(originalIcon, originalIcon + byteArrayOf(' '.code.toByte()))) {
                iconFile.writeBytes(bytes)
                repeat(2) { ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install") }
                assertArrayEquals("无题 icon theme", bytes, iconFile.readBytes())
                assertEquals("水彩", profile.getValue())
            }
        } finally {
            profile.setValue(previousProfile)
        }
    }

    @Test fun explicitDefaultSurvivesWhenOnlyADiscontinuedLayoutExists() {
        val configDir = requireNotNull(UserConfigFiles.configDir())
        configDir.listFiles()?.filter { it.name.startsWith("TextKeyboardLayout.") }?.forEach { it.delete() }
        val oldLayout = UserConfigFiles.textKeyboardLayoutJson("九键布局")!!
        val original = retiredLayoutFixture("九键布局")
        oldLayout.parentFile!!.mkdirs()
        oldLayout.writeBytes(original)
        val profile = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        val previousProfile = profile.getValue()
        profile.setValue(UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE)
        try {
            repeat(2) { ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install") }
            assertArrayEquals(original, oldLayout.readBytes())
            assertEquals(UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE, profile.getValue())
        } finally {
            profile.setValue(previousProfile)
        }
    }

    private fun retiredLayoutFixture(name: String): ByteArray = requireNotNull(
        javaClass.getResourceAsStream("/bundled/retired-layouts/${retiredLayoutResource(name)}")
    ).use { java.util.zip.GZIPInputStream(it).readBytes() }

    private fun retiredLayoutResource(name: String): String = when (name) {
        "九键布局" -> "retired-nine-key-layout.json.gz"
        "行之-26键" -> "retired-zhixing-26-key-layout.json.gz"
        "行之-万象九键v2" -> "retired-zhixing-wanxiang-nine-key-v2.json.gz"
        else -> error("Unknown retired layout $name")
    }

    private fun retiredUntitledIconFixture(): ByteArray = requireNotNull(
        javaClass.getResourceAsStream("/bundled/retired-layouts/retired-untitled-icon-theme.json.gz")
    ).use { java.util.zip.GZIPInputStream(it).readBytes() }

    private val mainFont get() = File(FontSets.directory(appContext), "水彩专用字体.otf")
    private fun installPresets() = ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")

    @Test fun installedKitsUseBothResourcesWithoutChangingGlobalIcons() {
        val previousIcons = IconThemeManager.globalTheme.name
        val ext = requireNotNull(appContext.getExternalFilesDir(null))
        val themeDir = File(ext, "theme").apply { mkdirs() }
        File(themeDir, "水彩.json").writeText(oldSkin("watercolor").replace("\n", "\r\n"))
        File(themeDir, "普蓝.json").writeText(oldSkin("prussian"))
        repeat(2) { ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install") }
        ThemeManager.refreshThemes(ThemeFilesManager.listThemes())
        runBlocking { IconThemeManager.reconcileScans() }
        for (name in listOf("水彩", "普蓝")) {
            val kit = ThemeManager.getAllThemeFamilies().single { it.displayName == name }
            ThemeManager.selectThemeFamily(kit)
            assertEquals(name, IconThemeManager.activeTheme.name)
            assertEquals(previousIcons, IconThemeManager.globalTheme.name)
            assertTrue(IconThemeManager.iconThemes.single { it.name == name }.icons.isNotEmpty())
            assertFalse(File(themeDir, "$name.json").readText().contains("boundIconTheme"))
            val config = requireNotNull(UserConfigFiles.themeFontsetJson(name))
            assertEquals(config, ConfigProviders.fontsetFile())
            val fonts = ConfigProviders.readFontsetPathMapSnapshot().getOrThrow()!!.value
            assertEquals(listOf("字体图标.otf"), fonts["key_alt_font"])
            assertArrayEquals(File("src/main/assets/bundled/fonts/字体图标.otf").readBytes(), File(config.parentFile, "字体图标.otf").readBytes())
            assertFalse(File(config.parentFile, mainFont.name).exists())
            assertEquals(mainFont, FontSets.fontFile(appContext, mainFont.name, name))
            if (name == "水彩") {
                assertEquals(listOf(mainFont.name), fonts["key_main_font"])
            } else {
                assertNull(fonts["key_main_font"])
            }
        }
    }

    @Test fun sharedMainFontIsAvailableButNotEnabledInDefaultExistingOrNewSets() = runBlocking {
        val existing = FontSets.createFontSet(appContext, "原有")
        val existingFile = FontSets.configFile(appContext, existing)
        val before = existingFile.readBytes()
        installPresets()
        val added = FontSets.createFontSet(appContext, "新建")
        installPresets()
        assertArrayEquals(File("src/main/assets/bundled/fonts/${mainFont.name}").readBytes(), mainFont.readBytes())
        assertEquals(1, FontSets.available(appContext).count { it == mainFont.name })
        assertArrayEquals(before, existingFile.readBytes())
        for (name in listOf(FontSets.DEFAULT_SET_NAME, existing, added, "普蓝")) {
            assertEquals(name, mainFont, FontSets.fontFile(appContext, mainFont.name, name))
            assertNull(name, FontSets.readFontSetBlocking(appContext, name).fonts["key_main_font"])
        }
    }

    @Test fun conflictingSharedFontUsesPrivateFallbackAndNeverOverwritesExistingCopies() {
        val shipped = File("src/main/assets/bundled/fonts/${mainFont.name}").readBytes()
        val custom = shipped.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        mainFont.parentFile!!.mkdirs()
        mainFont.writeBytes(custom)
        repeat(2) { installPresets() }
        val local = File(UserConfigFiles.themeFontsetJson("水彩")!!.parentFile, mainFont.name)
        assertArrayEquals(custom, mainFont.readBytes())
        assertArrayEquals(shipped, local.readBytes())
        assertEquals(local, FontSets.fontFile(appContext, mainFont.name, "水彩"))
        assertEquals(mainFont, FontSets.fontFile(appContext, mainFont.name, "普蓝"))

        // An existing private copy remains authoritative even after the shared file is repaired.
        assertTrue(mainFont.delete())
        local.writeBytes(custom)
        installPresets()
        assertArrayEquals(shipped, mainFont.readBytes())
        assertArrayEquals(custom, local.readBytes())
        assertEquals(local, FontSets.fontFile(appContext, mainFont.name, "水彩"))
        assertEquals(1, runBlocking { FontSets.available(appContext) }.count { it == mainFont.name })
    }

    @Test fun missingKitIsRepairedButDeletingOrRenamingItSuppressesOnlyItsPrivateResources() = runBlocking {
        val ext = requireNotNull(appContext.getExternalFilesDir(null))
        val water = requireNotNull(UserConfigFiles.themeFontsetJson("水彩"))
        val blue = requireNotNull(UserConfigFiles.themeFontsetJson("普蓝"))
        installPresets()
        val originalWater = water.readBytes()
        val originalBlue = blue.readBytes()
        assertTrue(water.parentFile!!.deleteRecursively())
        installPresets()
        assertArrayEquals(originalWater, water.readBytes())
        assertTrue(File(water.parentFile, "字体图标.otf").isFile)

        // Simulate the unbound state required by deleteFontSet, even in a reused sandbox.
        ThemeManager.refreshThemes(emptyList())
        FontSets.deleteFontSet(appContext, "水彩")
        val renamed = FontSets.renameFontSet(appContext, "普蓝", "我的蓝色")
        water.parentFile!!.deleteRecursively()
        assertTrue(mainFont.delete())
        assertTrue(File(ext, "theme/水彩.json").delete())
        assertTrue(File(ext, "icon_themes/普蓝.json").delete())
        handled.clear() // A new asset version must not undo the user's choice.
        repeat(2) { installPresets() }
        assertFalse(water.parentFile!!.exists())
        assertFalse(blue.parentFile!!.exists())
        assertFalse(FontSets.fontSetExists(appContext, "水彩"))
        assertFalse(FontSets.fontSetExists(appContext, "普蓝"))
        assertArrayEquals(originalBlue, FontSets.configFile(appContext, renamed).readBytes())
        assertTrue(mainFont.isFile)
        assertTrue(File(ext, "theme/水彩.json").isFile)
        assertTrue(File(ext, "icon_themes/普蓝.json").isFile)
    }

    @Test fun neverShadowExistingNamedSetOrUpgradeAUserRecreatedPrivateSet() = runBlocking {
        val name = FontSets.createFontSet(appContext, "水彩")
        val custom = FontSets.configFile(appContext, name)
        val contents = custom.readBytes()
        val profile = requireNotNull(UserConfigFiles.themeFontsetJson(name))
        installPresets()
        assertArrayEquals(contents, custom.readBytes())
        assertEquals(custom, FontSets.configFile(appContext, name))
        assertFalse(profile.parentFile!!.exists())

        // Even a later private import matching an upgradable old preset belongs to the user.
        assertTrue(custom.delete())
        BundledPresets.markFontSetRemoved(name)
        profile.parentFile!!.mkdirs()
        val old = "{\n  \"key_alt_font\": \"字体图标.otf\"\n}\n"
        profile.writeText(old)
        repeat(2) { installPresets() }
        assertEquals(old, profile.readText())
        assertFalse(File(profile.parentFile, "字体图标.otf").exists())
        assertTrue(UserConfigFiles.themeFontsetJson("普蓝")!!.isFile)
    }

    @Test fun watercolorUpgradesOnlyTheUnmodifiedAltOnlyFontSet() {
        val config = requireNotNull(UserConfigFiles.themeFontsetJson("水彩"))
        config.parentFile!!.mkdirs()
        val originalBytes = upstreamAsset("bundled/fonts/theme-fontsets/水彩/fontset.json")
        assertFingerprint(originalBytes, 41, "bda74e6bb0249b3ea6e6ad947ca7de0dddfaa04b501ad23afca94e09a0fc76a3")
        val original = originalBytes.decodeToString()
        val edited = original.replace("字体图标", "我的图标") // Same byte length as the shipped profile.
        assertNotEquals(original, edited)
        assertEquals(originalBytes.size, edited.encodeToByteArray().size)

        config.writeText(edited)
        installPresets()
        assertTrue(mainFont.isFile)
        assertFalse(File(config.parentFile, mainFont.name).exists())
        assertEquals(edited, config.readText())

        config.writeText(original)
        installPresets()
        val fonts = FontSets.readFontSetBlocking(appContext, "水彩").fonts
        assertEquals(mapOf("key_main_font" to listOf(mainFont.name), "key_alt_font" to listOf("字体图标.otf")), fonts)

        // Deselecting the new main font later must not trigger the migration a second time.
        config.writeText(original)
        installPresets()
        assertEquals(original, config.readText())
    }

    @Test fun upstreamPresetsUpdateRequiresOriginalBytesEvenForSameLengthEdits() {
        fun verify(path: String, previous: String, edited: String, current: ByteArray) {
            val released = previous.encodeToByteArray()
            val custom = edited.encodeToByteArray()
            assertNotEquals(previous, edited)
            assertEquals(released.size, custom.size)
            val file = temp.newFile().apply { writeBytes(custom) }
            handled.add("$path#${current.size}")
            assertEquals(path, 0, install(path, file, current))
            assertArrayEquals(custom, file.readBytes())
            file.writeBytes(released)
            assertEquals(path, 1, install(path, file, current))
            assertArrayEquals(current, file.readBytes())
            assertEquals(path, 0, install(path, file, current))
        }
        for ((path, size, sha256) in listOf(
            Triple("bundled/keyboard_layouts/TextKeyboardLayout.QM-朝花.json", 75292,
                "f96ba52f485c50d94344256020d47d65acc4986a6ea83d603384707ba4e0f6c8"),
            Triple("bundled/keyboard_layouts/TextKeyboardLayout.普蓝.json", 13406,
                "fb6ebe556c8c2af1cc4e3dfa89f4d572fe8ccbb2e4e9bd9d7aa2fd815f206865"),
        )) {
            val previous = upstreamAsset(path)
            assertFingerprint(previous, size, sha256)
            val current = File("src/main/assets/$path").readBytes()
            val old = previous.decodeToString()
            val (before, after) = if (path.contains("QM-朝花")) "计算模式" to "计算功能" else "全选" to "全择"
            for (text in listOf(old, old.replace("\n", "\r\n")).distinct()) {
                verify(path, text, text.replaceFirst(before, after), current)
            }
        }
        for ((archive, name, size, sha256) in listOf(
            listOf("watercolor", "水彩", "876", "361bcb54342239fce2f1f54e96bd8f96cd6ee739f4afb720db4eb13c209962bc"),
            listOf("prussian-blue", "普蓝", "865", "bddf62b161294dc396158ff4be10553ad2863ea40511e3ca8e98194462cf1a77"),
        )) {
            val path = "bundled/themes/$name.json"
            val previous = upstreamAsset(path)
            assertFingerprint(previous, size.toInt(), sha256)
            val bytes = java.util.zip.ZipFile(File("src/main/assets/bundled/skins/$archive.tgskin")).use { zip ->
                zip.getInputStream(zip.getEntry("theme/theme.json")).use { it.readBytes() }
            }
            val old = previous.decodeToString()
            // Preserve every upstream light-theme byte except the removed inline icon binding.
            assertArrayEquals(old.replace("  \"boundIconTheme\": \"$name\",\n", "").encodeToByteArray(), bytes)
            val originals = if (name == "普蓝") listOf(old, old.replace("\n", "\r\n")) else listOf(old)
            for (text in originals) {
                verify(path, text, text.replaceFirst("-1118482", "-1118483"), bytes)
            }
        }
    }

    @Test fun upgradingTheActualPreviousThemeInstallsTheNewBundledIcons() {
        val old = previous()
        assertEquals(68073, old.size)
        val destination = temp.newFile().apply { writeBytes(old) }
        install(destination)
        assertArrayEquals(current, destination.readBytes())
    }

    @Test fun forestPresetsFillMissingFilesAndPreserveSameLengthCustomizationsOnUpgrade() {
        val directory = temp.newFolder()
        val reads = mutableListOf<String>()
        fun installIcons() = BundledPresets.installIconThemes(directory) { path ->
            reads += path
            File("src/main/assets/$path").readBytes()
        }
        val forestNames = listOf("松影线稿", "林间手札", "苔色漫游", "秋林拾色").flatMap {
            listOf("$it.json", "${it}·文楷版.json")
        }
        val google = File(directory, "谷歌.json").apply { writeBytes(previous()) }
        val custom = File(directory, "松影线稿.json")
        val original = File("src/main/assets/bundled/icon_themes/${custom.name}").readText()
        val edited = original.replaceFirst("万象", "自绘")
        assertNotEquals(original, edited)
        assertEquals(original.encodeToByteArray().size, edited.encodeToByteArray().size)
        custom.writeText(edited)

        installIcons()
        assertArrayEquals(current, google.readBytes())
        assertEquals(edited, custom.readText())
        for (name in forestNames - custom.name) {
            assertArrayEquals(name, File("src/main/assets/bundled/icon_themes/$name").readBytes(),
                File(directory, name).readBytes())
        }

        reads.clear()
        assertEquals(0, installIcons())
        assertTrue(reads.none { it.substringAfterLast('/') in forestNames })
        val missing = File(directory, "秋林拾色·文楷版.json")
        assertTrue(missing.delete())
        assertEquals(1, installIcons())
        assertArrayEquals(File("src/main/assets/bundled/icon_themes/${missing.name}").readBytes(), missing.readBytes())
        assertEquals(edited, custom.readText())
    }

    @Test fun anOldSkipMarkerDoesNotPreventTheCorrectedUpgrade() {
        val destination = temp.newFile().apply { writeBytes(previous()) }
        handled.add("$asset#${current.size}")
        install(destination)
        assertArrayEquals(current, destination.readBytes())
        assertTrue(destination.setLastModified(1000))
        assertEquals(0, install(destination))
        assertEquals(1000L, destination.lastModified())
    }

    @Test fun aUserEditedThemeSurvivesTheCorrectedRegistration() {
        val edited = previous() + "\n ".toByteArray()
        val destination = temp.newFile().apply { writeBytes(edited) }
        handled.add("$asset#${current.size}")
        install(destination)
        assertArrayEquals(edited, destination.readBytes())
    }

    @Test fun aSameLengthValidJsonEditOfTheActualPreviousThemeIsPreserved() {
        val original = previous()
        val edited = original.decodeToString().replaceFirst("\"version\": 193", "\"version\": 194").encodeToByteArray()
        assertEquals(original.size, edited.size)
        assertFalse(original.contentEquals(edited))
        val destination = temp.newFile().apply { writeBytes(edited) }
        handled.add("$asset#${current.size}")
        assertEquals(0, install(destination))
        assertArrayEquals(edited, destination.readBytes())
    }

    @Test fun aDeletedHandledThemeIsRecreated() {
        handled.add("$asset#${current.size}")
        val destination = File(temp.root, "deleted-theme.json")
        assertEquals(1, install(destination))
        assertArrayEquals(current, destination.readBytes())
    }

    @Test fun upstreamIconThemesUpgradeOriginalsButKeepCustomArtwork() {
        for ((name, size, sha256) in listOf(
            Triple("水彩", 293003, "6ac2d39ef8315a320a3183c2f05126ba7e72a29a93cf89abc805de2152669c6a"),
            Triple("普蓝", 102311, "6415c4fa8ba382600508b23f34c0a147c411e3f1a9235dab3298487f5c4c3ecf"),
        )) {
            val assetPath = "bundled/icon_themes/$name.json"
            val previous = upstreamAsset(assetPath)
            assertFingerprint(previous, size, sha256)
            val original = previous.decodeToString()
            val current = File("src/main/assets/$assetPath").readText().replace("\r\n", "\n").encodeToByteArray()
            val file = File(appContext.getExternalFilesDir(null), "icon_themes/$name.json")
            file.parentFile!!.mkdirs()
            for (released in listOf(original, original.replace("\n", "\r\n"))) {
                val edited = if (name == "水彩") released.replaceFirst("#cecece", "#c0ffee")
                    else released.replaceFirst("\"$name\"", "\"自绘\"")
                assertNotEquals(released, edited)
                assertEquals(released.encodeToByteArray().size, edited.encodeToByteArray().size)
                handled.add("$assetPath#${current.size}")
                file.writeText(edited)
                installPresets()
                assertEquals(edited, file.readText())
                file.writeText(released)
                installPresets()
                assertArrayEquals(current, file.readBytes())
                assertEquals(0, install(assetPath, file, current))
            }
        }
    }

    @Test fun watercolorKitUpgradesThePreviousShiftSetAndKeepsUserChanges() {
        val old = requireNotNull(javaClass.getResourceAsStream("/bundled/watercolor-icons-before-shift-restore.json.gz"))
            .use { stream -> java.util.zip.GZIPInputStream(stream).bufferedReader(Charsets.UTF_8).use { it.readText() } }
        val expected = File("src/main/assets/bundled/icon_themes/水彩.json").readText().replace("\r\n", "\n").encodeToByteArray()
        val file = File(appContext.getExternalFilesDir(null), "icon_themes/水彩.json")
        file.parentFile!!.mkdirs()
        for (released in listOf(old, old.replace("\n", "\r\n"))) {
            file.writeText(released)
            ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
            assertArrayEquals(expected, file.readBytes())
        }
        val edited = old.replaceFirst("\"水彩\"", "\"自绘\"").encodeToByteArray()
        assertEquals(old.encodeToByteArray().size, edited.size)
        assertFalse(old.encodeToByteArray().contentEquals(edited))
        file.writeBytes(edited)
        ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
        assertArrayEquals(edited, file.readBytes())
    }

    @Test fun watercolorLookupUpgradeRecognizesBothPreviousLineEndingsAndPreservesSameLengthEdits() {
        val assetPath = "bundled/icon_themes/水彩.json"
        val old = requireNotNull(javaClass.getResourceAsStream(
            "/bundled/watercolor-icons-before-lookup-icons.json.gz"
        )).use { java.util.zip.GZIPInputStream(it).use { stream -> stream.readBytes() } }
        assertEquals(272705, old.size)
        assertEquals("ee97107157face6e5defc8ca4219d856c9cf1fca2f4abf0cc47e573795b950ca",
            java.security.MessageDigest.getInstance("SHA-256").digest(old).toHexString())
        val expected = File("src/main/assets/$assetPath").readText().replace("\r\n", "\n").encodeToByteArray()
        for ((size, released) in listOf(
            272705 to old,
            272839 to old.decodeToString().replace("\n", "\r\n").encodeToByteArray(),
        )) {
            assertEquals(size, released.size)
            val destination = temp.newFile().apply { writeBytes(released) }
            handled.add("$assetPath#${expected.size}")
            assertEquals(1, install(assetPath, destination, expected))
            assertArrayEquals(expected, destination.readBytes())
            assertEquals(0, install(assetPath, destination, expected))
            val edited = released.decodeToString().replaceFirst("\"水彩\"", "\"自绘\"").encodeToByteArray()
            assertEquals(released.size, edited.size)
            assertFalse(released.contentEquals(edited))
            destination.writeBytes(edited)
            assertEquals(0, install(assetPath, destination, expected))
            assertArrayEquals(edited, destination.readBytes())
        }
    }

    @Test fun watercolorTodayUpgradeReplacesTheOriginalBundleAndKeepsSameLengthEdits() {
        val assetPath = "bundled/icon_themes/水彩.json"
        val previous = requireNotNull(javaClass.getResourceAsStream(
            "/bundled/watercolor-icons-before-today.json.gz"
        )).use { java.util.zip.GZIPInputStream(it).use { stream -> stream.readBytes() } }
        assertEquals(289976, previous.size)
        val current = File("src/main/assets/$assetPath").readText().replace("\r\n", "\n").encodeToByteArray()
        for (released in listOf(previous, previous.decodeToString().replace("\n", "\r\n").encodeToByteArray())) {
            val destination = temp.newFile().apply { writeBytes(released) }
            handled.add("$assetPath#${current.size}")
            assertEquals(1, install(assetPath, destination, current))
            assertArrayEquals(current, destination.readBytes())
            assertEquals(0, install(assetPath, destination, current))
            val edited = released.decodeToString().replaceFirst("\"水彩\"", "\"自绘\"").encodeToByteArray()
            assertEquals(released.size, edited.size)
            destination.writeBytes(edited)
            assertEquals(0, install(assetPath, destination, current))
            assertArrayEquals(edited, destination.readBytes())
        }
    }

    @Test fun lengthAloneNeverAuthorizesReplacingReleasedAssets() {
        val released = mapOf(
            "bundled/icon_themes/水彩.json" to listOf(183743, 188289, 262232, 264678, 269247, 266801, 272667, 272801, 273016, 272705, 272839, 289976, 290112, 293003, 293140),
            "bundled/icon_themes/普蓝.json" to listOf(62181, 83553, 105328, 102311, 102390),
            "bundled/keyboard_layouts/TextKeyboardLayout.水彩.json" to listOf(30782, 29432, 34547, 35444),
            "bundled/keyboard_layouts/TextKeyboardLayout.普蓝.json" to listOf(9436, 9902, 13424, 13406),
            "bundled/fonts/字体图标.otf" to listOf(9020)
        )
        val updated = byteArrayOf(1, 2, 3, 4)
        for ((path, sizes) in released) {
            for (size in sizes) {
                val destination = temp.newFile().apply { writeBytes(ByteArray(size) { 0x5a.toByte() }) }
                assertEquals(0, install(path, destination, updated))
                assertArrayEquals(ByteArray(size) { 0x5a.toByte() }, destination.readBytes())
            }
        }
    }

    @Test fun unknownReleasedAssetSizePreservesUserEdits() {
        for ((path, size) in listOf(
            "bundled/icon_themes/水彩.json" to 264679,
            "bundled/icon_themes/水彩.json" to 188389,
            "bundled/keyboard_layouts/TextKeyboardLayout.水彩.json" to 30784
        )) {
            val edited = ByteArray(size) { 0x5a.toByte() }
            val destination = temp.newFile().apply { writeBytes(edited) }
            install(path, destination, byteArrayOf(1, 2, 3, 4))
            assertArrayEquals(edited, destination.readBytes())
        }
    }

    @Test fun freshInstallKeepsDefaultAndLaterHonorsManualDatongSelection() {
        val profile = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        val prefs = profile.sharedPreferences
        val previous = prefs.getString(profile.key, null)
        val datong = "大同-9+18+26keys"
        val preset = requireNotNull(UserConfigFiles.textKeyboardLayoutJson(datong))
        val defaultFile = requireNotNull(UserConfigFiles.textKeyboardLayoutJson())
        try {
            prefs.edit().remove(profile.key).commit()
            assertFalse(defaultFile.exists())
            assertFalse(preset.exists())
            ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
            // Some host asset managers cannot open non-ASCII names. Exercise the selection
            // check with the real preset present even on those hosts.
            val path = "bundled/keyboard_layouts/${preset.name}"
            if (!preset.isFile) install(path, preset, File("src/main/assets/$path").readBytes())
            assertTrue(datong in UserConfigFiles.listTextKeyboardLayoutProfiles())
            BundledPresets.ensureLayoutProfile()
            assertEquals(UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE, profile.getValue())
            assertEquals(defaultFile, ConfigProviders.provider.textKeyboardLayoutFile())
            assertFalse(prefs.contains(profile.key))
            assertFalse(defaultFile.exists())

            profile.setValue(datong)
            ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
            assertEquals(datong, profile.getValue())
            assertEquals(preset, ConfigProviders.provider.textKeyboardLayoutFile())
        } finally {
            prefs.edit().putString(profile.key, previous).commit()
        }
    }

    @Test fun explicitDefaultLayoutProfileSurvivesPresetInstallation() {
        val profile = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        profile.setValue(UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE)
        BundledPresets.ensureLayoutProfile()
        assertEquals(
            UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE,
            profile.getValue()
        )
    }

    /**
     * 蓝狐狸改名为普蓝时，只有原版旧布局被退役（删除）才迁移选择。
     * 用户改过的旧布局会被安装器保留，此时必须继续用用户那一份，不能悄悄换成普蓝。
     */
    @Test fun userEditedLegacyLayoutProfileSurvivesTheRename() {
        val profile = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        profile.setValue("蓝狐狸")
        UserConfigFiles.textKeyboardLayoutJson("蓝狐狸")!!.apply {
            parentFile?.mkdirs()
            writeText("{\"user\":true}")
        }
        UserConfigFiles.textKeyboardLayoutJson("普蓝")!!.apply {
            parentFile?.mkdirs()
            writeText("{\"bundled\":true}")
        }
        BundledPresets.ensureLayoutProfile()
        assertEquals("蓝狐狸", profile.getValue())
    }

    /** 同长度占位内容不是已证原版，完整安装也必须保留文件及当前选择。 */
    @Test fun fullInstallPreservesUnprovenSameLengthLegacyFilesAndProfile() {
        val ext = requireNotNull(appContext.getExternalFilesDir(null))
        fun seed(relative: String, size: Int): File =
            File(ext, relative).apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(size) { 'x'.code.toByte() })
            }
        val legacyLayout = seed("config/TextKeyboardLayout.蓝狐狸.json", 19729)
        val legacyIcons = seed("icon_themes/蓝狐狸.json", 56240)
        val legacyTheme = seed("theme/蓝狐狸.json", 709)
        // Windows Robolectric 打不开非 ASCII 的 APK asset 名，先放一份目标布局，
        // 让「旧文件不在 + 新文件在」这一迁移条件成立。
        val renamedLayout = seed("config/TextKeyboardLayout.普蓝.json", 0)
        val profile = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        val previousProfile = profile.getValue()
        profile.setValue("蓝狐狸")
        try {
            ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")

            assertArrayEquals(ByteArray(19729) { 'x'.code.toByte() }, legacyLayout.readBytes())
            assertArrayEquals(ByteArray(56240) { 'x'.code.toByte() }, legacyIcons.readBytes())
            assertArrayEquals(ByteArray(709) { 'x'.code.toByte() }, legacyTheme.readBytes())
            assertTrue(renamedLayout.exists())
            assertEquals("蓝狐狸", profile.getValue())
        } finally {
            profile.setValue(previousProfile)
            listOf(legacyLayout, legacyIcons, legacyTheme, renamedLayout).forEach { it.delete() }
        }
    }

    @Test fun retiredLegacyLayoutProfileMigratesToTheRenamedKit() {
        val profile = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        profile.setValue("蓝狐狸")
        UserConfigFiles.textKeyboardLayoutJson("蓝狐狸")?.delete()
        UserConfigFiles.textKeyboardLayoutJson("普蓝")!!.apply {
            parentFile?.mkdirs()
            writeText("{\"bundled\":true}")
        }
        BundledPresets.ensureLayoutProfile()
        assertEquals("普蓝", profile.getValue())
    }
}
