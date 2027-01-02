/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.theme.IconTheme
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutLoader
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.input.keyboard.NumericLayoutResolver
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDataManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDocument
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutObjects
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridOperations
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class BundledLayoutSuiteTest {
    private val layouts = File("src/main/assets/bundled/keyboard_layouts")
    private val numberKeys = mapOf(
        "大同-9+18+26keys" to "rime:数字",
        "万象IME" to "数字",
        "QM-朝花" to "数字键盘",
        "Sandy-数字行26+万象九键" to "数字",
        "Z-新万象9键+26键" to "数字",
        "水彩" to "rime:__layer__:数字",
        "普蓝" to "rime:__layer__:数字",
        "cc_grid_4" to "numpad",
    )
    private fun read(name: String) = layouts.resolve("TextKeyboardLayout.$name.json").readText()
    private fun load(text: String) = LayoutDataManager(appContext).apply { assertTrue(loadSharedLayout(text)) }
    private fun upstreamAsset(path: String): ByteArray = java.util.zip.ZipFile(File(
        "src/test/resources/bundled/themes-before-skin-bundles/prussian-upstream-presets-6c2b47cf.zip"
    )).use { zip -> zip.getInputStream(requireNotNull(zip.getEntry(path))).use { it.readBytes() } }

    @Test fun sharedWatercolorFontMatchesTheCompleteDistributableSkin() {
        val name = "水彩专用字体.otf"
        val bytes = File("src/main/assets/bundled/fonts/$name").readBytes()
        assertEquals("77794b01e6619b8ab7c03dab053a61a3b36c6472b1119e1d212d1297f2a24d27",
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexString())
        java.util.zip.ZipFile(File("src/main/assets/bundled/skins/watercolor.tgskin")).use { zip ->
            assertArrayEquals(bytes, zip.getInputStream(zip.getEntry("fonts/files/$name")).use { it.readBytes() })
        }
    }

    @Test fun purposesAndAuthoredKeysSurviveTheFirstEditorExport() {
        assertEquals(numberKeys.keys, layouts.list().orEmpty().mapNotNull(BundledPresets::layoutProfileOf).toSet())
        val bases = listOf("rime", "default")
        val explicitSlots = mapOf("万象IME" to 31, "水彩" to 45, "普蓝" to 42)
        for ((name, numeric) in numberKeys) {
            val original = read(name)
            val source = load(original)
            val before = LayoutDocument.capture(source)
            val exported = source.exportCurrentJsonCompact()
            val restored = load(exported)
            // Include nested macro steps, labels, icon overrides, split rows and all owner metadata.
            assertTrue("$name: editor round trip", before == LayoutDocument.capture(restored))
            assertTrue(name, restored.entries.getValue("rime").isNotEmpty())
            assertTrue(name, restored.entries.getValue(numeric).isNotEmpty())
            for (text in listOf(original, exported)) {
                val root = Json.parseToJsonElement(text).jsonObject
                assertEquals(name, numeric, NumericLayoutResolver.resolve(root, "", bases))
                val editor = if (name == "普蓝" || name == "水彩") "editor" else null
                assertEquals(name, editor, TextEditingLayoutLoader.resolveKey(root, "", bases))
                val hasBar = editor != null || name in setOf("万象IME", "Sandy-数字行26+万象九键", "cc_grid_4")
                assertEquals(name, hasBar, "text_editor" in root)
                if (hasBar) assertEquals(name, 1, TextEditingLayoutLoader.fromJson(root, "text_editor", bases)?.rows?.size)
            }
            val modes = if (name == "Z-新万象9键+26键") mapOf(
                "rime:abc" to CandidateFilterMode.PINYIN,
                "rime:wanxiang" to CandidateFilterMode.STROKE,
                "rime:wanxiang_english" to CandidateFilterMode.PINYIN,
                "rime:wanxiang_t9" to CandidateFilterMode.PINYIN,
                "数字" to CandidateFilterMode.PINYIN,
            ) else emptyMap()
            assertEquals(name, modes, before.filterModes)
            val slots = before.entries.values.flatten().flatten().mapNotNull { it["iconSlot"] as? String }
            if (name == "万象IME") {
                for (id in listOf("wanxiang_17key", "wanxiang_17key_ordered")) {
                    val icons = before.entries.getValue("rime:$id").flatten().mapNotNull { it["iconSlot"] }
                    assertEquals(id, listOf("keys.comma"), icons)
                }
            }
            assertEquals(name, explicitSlots[name] ?: 0, slots.size)
            assertTrue(name, slots.all { it in IconTheme.ALL_SLOTS && !it.startsWith("keys.letter.") })
        }
    }

    @Test fun ccGridHasTwoCompleteKeyboardsAndASpanningNumpadReturn() {
        val manager = load(read("cc_grid_4"))
        assertEquals(emptyList<String>(), manager.validateEntries())
        for (entry in listOf("rime", "rime:abc")) {
            val keys = manager.entries.getValue(entry).single()
            val grid = requireNotNull(KeyboardGridOperations.grid(keys))
            assertEquals(48, grid.settings.columns)
            assertEquals(15, grid.settings.rows)
            assertEquals(194, keys.size)
            assertTrue(grid.owners.all { it in keys.indices })
            val smallKeys = grid.cells.indices.filter { grid.cells[it].columnSpan == 1 }
            assertEquals(141, smallKeys.size)
            assertTrue(smallKeys.all { keys[it]["tap"] != null })
        }
        val numbers = manager.entries.getValue("numpad").single()
        val pad = requireNotNull(KeyboardGridOperations.grid(numbers))
        assertEquals(5, pad.settings.columns)
        assertEquals(4, pad.settings.rows)
        assertEquals(19, numbers.size)
        assertEquals(pad.owner(4, 2), pad.owner(4, 3))
        assertEquals("ReturnKey", numbers[pad.owner(4, 2)]["type"])
        assertEquals(7, manager.entries.getValue("text_editor").single().size)
    }

    @Test fun upstreamWanxiangProfileUpgradePreservesEditedFilesAndSelection() {
        val dir = java.nio.file.Files.createTempDirectory("upstream-previous-wanxiang").toFile()
        val oldName = "万象EVO九键与14键"
        val previous = File(dir, "TextKeyboardLayout.$oldName.json")
        val replacement = File(dir, "TextKeyboardLayout.万象IME.json")
        val prefs = org.fcitx.fcitx5.android.data.prefs.AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        val selected = prefs.getValue()
        val bindings = org.fcitx.fcitx5.android.input.config.SchemaKeyboardBindings
        val bound = bindings.profile("wx_test_14")
        // Host-side asset managers can fail on non-ASCII ZIP names. Use the bundled
        // file bytes here and check APK entries separately, as for other presets.
        fun update() = BundledPresets.migrateWanxiangPreset(dir) { path ->
            File("src/main/assets", path).readBytes()
        }
        // Verbatim git show 6c2b47cf: bytes from the upstream 9/14-key preset.
        val shipped = upstreamAsset("bundled/keyboard_layouts/TextKeyboardLayout.$oldName.json")
        assertEquals(55012, shipped.size)
        assertEquals("3fbad713a7251fabcb87a357ab4388d840cf01aa2df0d452810fc49eb69cb668",
            java.security.MessageDigest.getInstance("SHA-256").digest(shipped).toHexString())
        try {
            prefs.setValue(oldName)
            bindings.bind("wx_test_14", oldName)
            val customized = shipped.decodeToString().replaceFirst("分词", "断词").encodeToByteArray()
            assertFalse(shipped.contentEquals(customized))
            assertEquals(shipped.size, customized.size)
            previous.writeBytes(customized)
            replacement.writeText(read("万象IME"))
            update()
            assertEquals(oldName, bindings.profile("wx_test_14"))
            assertEquals(oldName, prefs.getValue())
            assertTrue(previous.isFile)
            assertArrayEquals(customized, previous.readBytes())
            previous.writeBytes(shipped)
            replacement.writeText("custom name collision")
            update()
            assertEquals(oldName, prefs.getValue())
            assertEquals(oldName, bindings.profile("wx_test_14"))
            replacement.writeText(read("万象IME"))
            assertArrayEquals(shipped, previous.readBytes())
            update()
            assertFalse(previous.exists())
            assertEquals("万象IME", prefs.getValue())
            assertEquals("万象IME", bindings.profile("wx_test_14"))
            update()
            assertFalse(previous.exists())
            assertArrayEquals(read("万象IME").encodeToByteArray(), replacement.readBytes())
            assertEquals("万象IME", prefs.getValue())
            assertEquals("万象IME", bindings.profile("wx_test_14"))
        } finally {
            prefs.setValue(selected)
            bindings.bind("wx_test_14", bound)
            dir.deleteRecursively()
        }
    }

    @Test fun chaohuaUpstreamLayoutRenameKeepsAllSevenLinksAndTheSameNumberPad() {
        val current = read("QM-朝花")
        val oldName = "[公共] 数字键盘"
        val original = upstreamAsset("bundled/keyboard_layouts/TextKeyboardLayout.QM-朝花.json")
        assertEquals(75292, original.size)
        assertEquals("f96ba52f485c50d94344256020d47d65acc4986a6ea83d603384707ba4e0f6c8",
            java.security.MessageDigest.getInstance("SHA-256").digest(original).toHexString())
        val old = load(original.decodeToString())
        assertEquals(7, Regex("\"target\"\\s*:\\s*\"数字键盘\"").findAll(current).count())
        val expected = setOf("default", "rime", "rime:wanxiang_english", "rime:wanxiang_pro", "rime:wanxiang_t9",
            "rime:yujoy_fluency", "rime:yujoy_sc")
        assertEquals(expected, LayoutObjects.referring(LayoutDocument.capture(old), oldName))
        assertTrue(old.renameLayout(oldName, "数字键盘"))
        val renamed = LayoutDocument.capture(old)
        assertEquals(expected, LayoutObjects.referring(renamed, "数字键盘"))
        assertTrue(renamed == LayoutDocument.capture(load(current)))
        assertEquals("数字键盘", NumericLayoutResolver.resolve(
            Json.parseToJsonElement(current).jsonObject, oldName, listOf("rime")
        ))
    }
}
