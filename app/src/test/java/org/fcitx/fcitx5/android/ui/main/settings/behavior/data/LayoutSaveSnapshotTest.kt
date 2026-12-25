/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class LayoutSaveSnapshotTest {
    @get:Rule val temp = TemporaryFolder()
    private fun manager() = LayoutDataManager(appContext).apply {
        entries["default"] = mutableListOf(mutableListOf(mutableMapOf("type" to "AlphabetKey", "main" to "a", "alt" to "!")))
    }
    @Test fun editsAfterCaptureStayDirtyAndNeverEnterTheSavedBaseline() {
        val manager = manager()
        val file = temp.newFile()
        val snapshot = manager.captureSaveSnapshot()
        manager.entries.getValue("default")[0][0]["main"] = "b"
        assertTrue(snapshot.saveToFile(file))
        manager.acceptSavedSnapshot(snapshot)
        assertTrue(file.readText().contains("\"a\""))
        assertFalse(file.readText().contains("\"b\""))
        assertTrue(manager.hasChanges())
    }
    @Test fun nestedMacrosAreDeepCopiedRatherThanShared() {
        val manager = manager()
        val steps = mutableListOf<Any>("a")
        val macro = mutableMapOf<String, Any?>("type" to "MacroKey", "tap" to mutableMapOf("macro" to steps))
        manager.entries.getValue("default")[0][0] = macro
        val snapshot = manager.captureSaveSnapshot()
        steps[0] = "b"
        val captured = snapshot.entries.getValue("default")[0][0]["tap"] as Map<*, *>
        assertEquals(listOf("a"), captured["macro"])
    }

    @Test fun alphabetKeysAllowAnAbsentOrEmptyAltButRejectInvalidValues() {
        val manager = manager()
        val key = manager.entries.getValue("default").single().single()
        key.remove("alt")
        assertTrue(manager.validateEntries().isEmpty())
        for (alt in listOf(null, "", "!")) {
            key["alt"] = alt
            assertTrue("alt=$alt", manager.validateEntries().isEmpty())
        }
        for (alt in listOf("ab", 123)) {
            key["alt"] = alt
            assertTrue("alt=$alt", manager.validateEntries().single().contains("alt"))
        }
        key.remove("alt")
        key.remove("main")
        assertTrue(manager.validateEntries().single().contains("main"))
    }

    @Test fun everyBundledLayoutCanBeCopiedAndSavedWithoutEditingItsKeys() {
        val layouts = File("src/main/assets/bundled/keyboard_layouts").listFiles().orEmpty()
            .filter { it.name.startsWith("TextKeyboardLayout.") && it.name.endsWith(".json") }.sortedBy { it.name }
        assertTrue(layouts.isNotEmpty())
        for (layout in layouts) {
            val manager = LayoutDataManager(appContext)
            val copy = temp.newFile()
            layout.copyTo(copy, overwrite = true)
            assertTrue(layout.name, manager.loadFromFile(copy))
            assertNull(layout.name, manager.lastLoadWarning)
            val errors = manager.validateEntries()
            assertTrue("${layout.name}: $errors", errors.isEmpty())
            val expected = manager.captureSaveSnapshot().exportCurrentJsonString()
            assertTrue(layout.name, manager.captureSaveSnapshot().saveToFile(copy))
            assertTrue(layout.name, manager.loadFromFile(copy))
            assertEquals(layout.name, expected, manager.captureSaveSnapshot().exportCurrentJsonString())
        }
    }

    @Test fun eighteenKeyEditingShortcutsSurviveCopyAndReload() {
        val manager = LayoutDataManager(appContext)
        val file = temp.newFile()
        val letters = listOf("z", "x", "v", "b", "m")
        val steps = listOf("selectAll", "copy", "paste", "cut").map { action ->
            """{"type":"edit","action":"$action"}"""
        } + """{"type":"tap","keys":[{"fcitx":"Home"}]}"""
        val keys = letters.zip(steps).joinToString(",") { (letter, step) ->
            """{"type":"AlphabetKey","main":"$letter","swipeDown":{"macro":[$step]}}"""
        }
        file.writeText("""{"rime":{"wanxiang_18key":{"default":[[$keys]]}}}""")
        assertTrue(manager.loadFromFile(file))
        assertTrue(manager.validateEntries().isEmpty())
        assertTrue(manager.captureSaveSnapshot().saveToFile(file))
        assertTrue(manager.loadFromFile(file))
        val row = manager.entries.getValue("rime:wanxiang_18key").single()
        assertEquals(letters, row.map { it["main"] })
        assertTrue(row.all { it["alt"] == null })
        val saved = Json.parseToJsonElement(file.readText()).jsonObject.getValue("rime").jsonObject
            .getValue("wanxiang_18key").let { if (it is JsonObject) it.getValue("default") else it }
        val actions = saved.jsonArray.single().jsonArray.map {
            it.jsonObject.getValue("swipeDown").jsonObject.getValue("macro").jsonArray.single()
        }
        assertEquals(steps.map(Json::parseToJsonElement), actions)
    }

    @Test fun anExistingEmptyFileIsMarkedAsCorrupt() {
        val manager = manager()
        manager.loadFromFile(temp.newFile())
        assertTrue(manager.loadedFromCorruptFile)
    }

    @Test fun alphabetKeysWithOnlyAMainLetterSurviveSavingAndReloading() {
        val manager = manager()
        val key = manager.entries.getValue("default")[0][0]
        key.remove("alt")
        assertEquals(emptyList<String>(), manager.validateEntries())
        val file = temp.newFile()
        assertTrue(manager.captureSaveSnapshot().saveToFile(file))
        manager.loadFromFile(file)
        assertEquals("a", manager.entries.getValue("default")[0][0]["main"])
        val reloaded = manager.entries.getValue("default")[0][0]
        reloaded["alt"] = ""
        assertEquals(emptyList<String>(), manager.validateEntries())
        reloaded["alt"] = "ab"
        assertTrue(manager.validateEntries().isNotEmpty())
    }

    @Test fun sharedMembersSupplyTheTapActionWhenSavingALayout() {
        val manager = manager()
        val key = mutableMapOf<String, Any?>("type" to "MacroKey", "sharedLetters" to listOf("n", "l"))
        manager.entries.getValue("default")[0][0] = key
        assertEquals(emptyList<String>(), manager.validateEntries())
        val file = temp.newFile()
        assertTrue(manager.captureSaveSnapshot().saveToFile(file))
        manager.loadFromFile(file)
        val reloaded = manager.entries.getValue("default")[0][0]
        assertEquals(listOf("n", "l"), reloaded["sharedLetters"])
        reloaded["sharedLetters"] = listOf("N", "n")
        assertTrue(manager.validateEntries().isNotEmpty())
    }

    @Test fun bundledNineAndFourteenKeyLayoutCanBeEditedAndSaved() {
        val file = temp.newFile()
        File("src/main/assets/bundled/keyboard_layouts/TextKeyboardLayout.万象EVO九键与14键.json").copyTo(file, overwrite = true)
        val manager = LayoutDataManager(appContext)
        manager.loadFromFile(file)
        assertEquals(emptyList<String>(), manager.validateEntries())
        assertTrue(manager.captureSaveSnapshot().saveToFile(file))
        manager.loadFromFile(file)
        val subLayouts = manager.entries.keys
        assertTrue(subLayouts.containsAll(listOf("rime:wanxiang_9key", "rime:wanxiang_14key", "数字")))
        val digits = manager.entries.getValue("rime:wanxiang_9key").flatten()
        val separator = digits.single { it["displayText"] == "分词" }
        assertEquals("1", separator["label"])
        assertEquals("1", separator["swipeDownLabel"])
        val saved = Json.parseToJsonElement(file.readText()).jsonObject.getValue("rime").jsonObject
            .getValue("wanxiang_9key").jsonObject.getValue("default").jsonArray.first().jsonArray.first().jsonObject
        val tap = saved.getValue("tap").jsonObject.getValue("macro").jsonArray.single().jsonObject
        assertEquals(Json.parseToJsonElement("""[{"fcitx":"1"}]"""), tap["keys"])
        assertEquals(Json.parseToJsonElement("""[{"type":"text","text":"1"}]"""),
            saved.getValue("swipeDown").jsonObject["macro"])
        val groups = listOf("abc", "def", "ghi", "jkl", "mno", "pqrs", "tuv", "wxyz")
        for ((index, letters) in groups.withIndex()) {
            assertEquals(letters.map(Char::toString), digits.single { it["label"] == (index + 2).toString() }["sharedLetters"])
        }
        val column = requireNotNull(manager.getLayoutAuxBarConfig("数字"))
        assertEquals(4f, column.tabVisibleCount, 0f)
        assertEquals(true, column.codeChoiceFullWidthBottomRow)
        assertEquals("% + - / * = × ÷ ( ) ^ √ ± < > ≈ ,".split(" "), column.fixedSymbols)
        assertEquals(listOf(4, 4, 4, 5), manager.entries.getValue("数字").map { it.size })
        assertTrue(manager.entries.getValue("rime:wanxiang_14key").flatten().any { it["sharedLetters"] == listOf("q", "w") })
    }
}
