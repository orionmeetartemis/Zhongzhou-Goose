/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutLoader
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.behavior.share.LayoutQrTransferCodec as Qr
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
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
class LayoutTransportTest {
    @get:Rule val temp = TemporaryFolder()
    private val context get() = FcitxApplication.getInstance()
    private fun manager() = LayoutDataManager(context)
    private val key = """{"type":"AlphabetKey","main":"Q","alt":"1","iconSlot":"keys.letter.lowercase.q",
        "displayText":{"九键":"q","default":"Q","":" "},"composeOverride":{"displayText":{"九键":"q"},
        "swipeUp":{"macro":[{"type":"layer","mode":"to","target":"__layer__:数字"}]}}}"""
    private val rows = "[[$key]]"
    private val sample = """{"rime":{"default":$rows,"九键":{"__meta__":{"candidate_filter_mode":"stroke"},
        "default":$rows,"__variant__:split":$rows},"__layer__:数字":[[{"type":"ReturnKey"}]]}}"""

    @Test fun renamedDisplayMapsSurviveRealSaveQrAndDiskReopen() {
        val source = manager()
        assertTrue(source.loadSharedLayout(sample))
        assertTrue(source.renameSubLayout("rime", "九键", "fx_t9"))
        assertTrue(source.renameSubLayout("rime", "fx_t9", "wanxiang_t9"))
        val snapshot = source.captureSaveSnapshot()
        val disk = temp.root.resolve("suite.json")
        assertTrue(snapshot.saveToFile(disk))
        val bundle = Qr.encodeJsonToChunks(disk.readText(), Qr.TRANSFER_TYPE_LAYOUT, "独立套装")
        val received = manager()
        assertEquals("独立套装", Qr.extractProfileFromTransferId(bundle.transferId))
        assertTrue(received.loadSharedLayout(Qr.decodeChunksToJson(bundle.chunks.reversed().map { it.encode() })))
        val dest = temp.root.resolve("copy.json")
        assertTrue(received.saveToFile(dest))
        assertTrue(disk.delete())
        val reloaded = manager().apply { loadFromFile(dest) }
        for (m in listOf(source, snapshot, received, reloaded)) {
            for (id in listOf("rime", "rime:wanxiang_t9", "rime:wanxiang_t9:__variant__:split")) {
                val k = m.entries.getValue(id).single().single()
                assertEquals("keys.letter.lowercase.q", k["iconSlot"])
                assertEquals(mapOf("wanxiang_t9" to "q", "default" to "Q", "" to " "), k["displayText"])
                assertEquals(mapOf("wanxiang_t9" to "q"), (k["composeOverride"] as Map<*, *>)["displayText"])
            }
        }
        assertFalse(reloaded.hasChanges())
    }

    @Test fun inheritedAndSplitOnlyOwnersKeepIndependentHeightsAndDisabledBars() {
        val doc = """{"rime":{"default":$rows,"__meta__":{"keyboard_height_percent":39},
            "高度":{"__meta__":{"keyboard_height_percent":52}},
            "辅助":{"__meta__":{"aux_bar":null}},
            "分体":{"__meta__":{"keyboard_height_percent_landscape":48},"__variant__:split":$rows}}}"""
        val before = manager().apply { assertTrue(loadSharedLayout(doc)) }
        assertEquals(setOf("rime", "rime:高度", "rime:辅助", "rime:分体"), before.ownerKeys())
        assertTrue(before.renameSubLayout("rime", "高度", "fx"))
        val file = temp.root.resolve("inheriting.json")
        assertTrue(before.captureSaveSnapshot().saveToFile(file))
        val reloaded = manager().apply { loadFromFile(file) }
        assertTrue("rime:辅助" in reloaded.layoutAuxBarConfigs)
        assertNull(reloaded.layoutAuxBarConfigs["rime:辅助"])
        assertEquals(52, reloaded.layoutHeightPercentOverrides["rime:fx"])
        assertEquals(48, reloaded.layoutHeightPercentOverridesLandscape["rime:分体"])
        assertFalse("rime:fx" in reloaded.entries)
        assertTrue(reloaded.addSubModeLayout("rime", "fx"))
        assertEquals(52, reloaded.layoutHeightPercentOverrides["rime:fx"])
        reloaded.deleteSubModeLayout("rime", "fx")
        assertFalse("rime:fx" in reloaded.ownerKeys())
        val solo = manager().apply { assertTrue(loadSharedLayout("""{"rime":{"__meta__":{"keyboard_height_percent":51}}}""")) }
        assertTrue(solo.entries.isEmpty())
        assertEquals(listOf("rime"), solo.layoutNames())
        assertTrue(manager().loadSharedLayout(solo.exportCurrentJsonCompact()))
    }

    @Test fun invalidNestedObjectsAreRejectedWithoutPartiallyReplacingTheDocument() {
        val m = manager().apply { assertTrue(loadSharedLayout(sample)) }
        val before = LayoutDocument.capture(m)
        val malformed = listOf("""{"type":"MacroKey","iconSlot":4}""", """{"type":"MacroKey","displayText":{"a":[]}}""",
            """{"type":"MacroKey","composeOverride":{"tap":{"macro":"bad"}}}""", "null").map {
            """{"rime":$rows,"second":{"__layer__:x":{"__variant__:split":[[$it]]}}}"""
        } + listOf("""{"rime":$rows,"second":{"__variant__:split":[1]}}""",
            """{"rime":$rows,"second":{"bad:id":$rows}}""", """{"__meta__":$rows}""",
            """{"default":$rows,"rime":{"__layer__:":$rows}}""")
        for (json in malformed) {
            assertThrows(IllegalArgumentException::class.java) { Qr.normalizeLayoutJson(json) }
            assertFalse(m.loadSharedLayout(json))
            assertEquals(before, LayoutDocument.capture(m))
        }
    }

    @Test fun bundledSuitesRoundTripAllEntriesThroughQrAndTwoIndependentSaves() {
        val files = File("src/main/assets/bundled/keyboard_layouts").listFiles().orEmpty()
            .filter { it.name.startsWith("TextKeyboardLayout.") && it.extension == "json" }
        assertTrue(files.size >= 7)
        for (source in files) {
            val name = source.nameWithoutExtension.substringAfter('.')
            val raw = source.readText()
            val normalized = Qr.normalizeLayoutJson(raw)
            assertEquals(name, Json.parseToJsonElement(raw), Json.parseToJsonElement(normalized))
            val bundle = Qr.encodeJsonToChunks(normalized, Qr.TRANSFER_TYPE_LAYOUT, name)
            val decoded = Qr.decodeChunksToJson(bundle.chunks.reversed().map { it.encode() })
            assertEquals(name, Json.parseToJsonElement(raw), Json.parseToJsonElement(decoded))
            val writer = manager()
            assertTrue(name, writer.loadSharedLayout(decoded))
            val expectedKeys = writer.entries.keys.toSet()
            val first = temp.root.resolve(source.name)
            assertTrue(name, writer.saveToFile(first))
            val reader = manager()
            assertTrue(name, reader.loadSharedLayout(first.readText()))
            assertEquals(name, expectedKeys, reader.entries.keys)
            val second = temp.root.resolve("again-${source.name}")
            assertTrue(name, reader.saveToFile(second))
            val firstJson = Json.parseToJsonElement(first.readText()).jsonObject
            val secondJson = Json.parseToJsonElement(second.readText()).jsonObject
            assertEquals(name, firstJson.keys, secondJson.keys)
            firstJson.forEach { (base, value) ->
                assertTrue("$name: $base", value == secondJson[base])
            }
        }
    }

    @Test fun templatesProtectSubmodeSplitAndMetadataOnlyOwnersAndUnreadableFiles() {
        val source = temp.root.resolve("taken.json").apply {
            writeText("""{"数字":{"__variant__:split":$rows},"editor":{"child":$rows},
                "text_editor":{"__meta__":{"keyboard_height_percent":42}}}""")
        }
        val m = manager().apply { loadFromFile(source) }
        val original = LayoutDocument.capture(m)
        assertEquals(setOf("数字", "editor", "text_editor"), LayoutPurposeTemplates.purposes.keys)
        for (purpose in LayoutPurposeTemplates.purposes.keys) {
            assertFalse(LayoutPurposeTemplates.prepare(m, purpose, LayoutPurposeTemplates.rows(context, purpose)))
            assertEquals(original, LayoutDocument.capture(m))
            assertFalse(m.hasChanges())
        }
        source.writeText("{")
        m.loadFromFile(source)
        assertThrows(IllegalArgumentException::class.java) {
            LayoutPurposeTemplates.prepare(m, "editor", LayoutPurposeTemplates.rows(context, "editor"))
        }
        assertFalse(m.hasChanges())
        assertEquals("{", source.readText())
    }

    @Test fun missingPurposeTemplatesAreUnsavedAndDoNotOverwriteAnotherEntry() {
        val base = temp.root.resolve("start.json").apply { writeText("""{"rime":$rows}""") }
        val original = base.readText()
        for (purpose in listOf("数字", "editor", "text_editor")) {
            val m = manager().apply { loadFromFile(base) }
            val initial = m.copyLayout(m.entries.getValue("rime"))
            val draft = LayoutPurposeTemplates.rows(context, purpose)
            assertTrue(LayoutPurposeTemplates.prepare(m, purpose, draft))
            assertFalse(LayoutPurposeTemplates.prepare(m, purpose, initial))
            assertEquals(initial, m.entries["rime"])
            assertTrue(m.hasChanges())
            assertEquals(original, base.readText())
            assertTrue(m.validateEntries().toString(), m.validateEntries().isEmpty())
            val copy = manager().apply { assertTrue(loadSharedLayout(m.exportCurrentJsonCompact())) }
            val template = copy.entries.getValue(purpose)
            assertEquals(if (purpose == "text_editor") 1 else 4, template.size)
            if (purpose != "数字") assertNotNull(TextEditingLayoutLoader.fromRows(template))
            else assertTrue(template.flatten().any { it["label"] == "1" && LayoutJsonUtils.resolveKeysym(it["sym"].toString()) == 0xffb1 })
            assertThrows(IllegalArgumentException::class.java) { LayoutPurposeTemplates.rows(context, "missing") }
            // Saving a non-active suite changes only its own file, not any usage preferences.
            val prefs = org.fcitx.fcitx5.android.data.prefs.AppPrefs.getInstance()
            val beforePrefs = prefs.keyboard.numericLayoutOverride.sharedPreferences.all.toMap()
            val target = temp.root.resolve("$purpose.json").apply { writeText(original) }
            assertTrue(m.captureSaveSnapshot().saveToFile(target))
            assertEquals(original, base.readText())
            assertEquals(beforePrefs, prefs.keyboard.numericLayoutOverride.sharedPreferences.all)
            val reloaded = manager().apply { loadFromFile(target) }
            assertEquals(template, reloaded.entries[purpose])
            assertFalse(reloaded.hasChanges())
        }
    }
}
