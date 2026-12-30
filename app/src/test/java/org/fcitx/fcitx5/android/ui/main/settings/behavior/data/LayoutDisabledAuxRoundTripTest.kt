/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.content.ContextWrapper
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils as Layout
import org.junit.Assert.*
import org.junit.Test

class LayoutDisabledAuxRoundTripTest {
    private fun manager() = LayoutDataManager(ContextWrapper(null))
    private val none = """{"position":"none","size_percent":17,"vendor":{"future":[1,null,"x"],"large":9007199254740993,"type":9223372036854775807},
        "keys":[{"type":"ReturnKey","vendorKey":true}],
        "t9":{"enabledFuture":true,"keys":[{"type":"ReturnKey"}]}}"""
    private fun sample(bar: String) = """{"rime":{"default":[[{"type":"ReturnKey"}]],
        "__meta__":{"aux_bar":{"position":"left","size_percent":15}},
        "child":{"__meta__":{"aux_bar":$bar}},
        "missing":{"__meta__":{"keyboard_height_percent":40}}}}"""
    private fun aux(json: String, child: String? = "child"): JsonElement? {
        val base = Json.parseToJsonElement(json).jsonObject.getValue("rime").jsonObject
        val owner = if (child == null) base else base.getValue(child).jsonObject
        return owner["__meta__"]?.jsonObject?.get("aux_bar")
    }

    @Test fun noneNullAndMissingStayDistinctThroughImportExportSnapshotAndHistory() {
        for (bar in listOf(none, "null")) {
            val m = manager().apply { assertTrue(loadSharedLayout(sample(bar))) }
            assertTrue("rime:child" in m.layoutAuxBarConfigs)
            assertNull(m.getLayoutAuxBarConfig("rime:child"))
            assertNotNull(m.getLayoutAuxBarConfig("rime"))
            assertFalse("rime:missing" in m.layoutAuxBarConfigs)
            val expected = Json.parseToJsonElement(bar)
            assertEquals(expected, aux(m.exportCurrentJsonCompact()))
            assertNull(aux(m.exportCurrentJsonCompact(), "missing"))
            val before = LayoutDocument.capture(m)
            val snapshot = m.captureSaveSnapshot()
            assertEquals(expected, aux(snapshot.exportCurrentJsonCompact()))
            m.setLayoutCandidateFilterMode("rime:child", CandidateFilterMode.STROKE)
            assertEquals(expected, aux(m.exportCurrentJsonCompact()))
            val after = LayoutDocument.capture(m)
            val history = LayoutEditHistory()
            val target = LayoutEditTarget("rime", "child", false)
            history.reset(before, target); history.record(after, target)
            history.undo()!!.document.restore(m)
            assertEquals(before, LayoutDocument.capture(m))
            history.redo()!!.document.restore(m)
            assertEquals(after, LayoutDocument.capture(m))
            val imported = manager().apply { assertTrue(loadSharedLayout(m.exportCurrentJsonCompact())) }
            assertEquals(expected, aux(imported.exportCurrentJsonCompact()))
            assertNull(imported.getLayoutAuxBarConfig("rime:child"))
        }
    }

    @Test fun noneObjectSurvivesRenameAndBothClipboardAndOrdinaryCopiesWithoutDroppingExtensions() {
        val source = manager().apply { assertTrue(loadSharedLayout(sample(none))) }
        assertTrue(source.renameSubLayout("rime", "child", "renamed"))
        val expected = Json.parseToJsonElement(none)
        assertEquals(expected, aux(source.exportCurrentJsonCompact(), "renamed"))
        source.copyLayoutOwnerMetadata("rime:renamed", "rime:ordinary")
        assertEquals(expected, aux(source.exportCurrentJsonCompact(), "ordinary"))
        val original = LayoutDocument.capture(source)
        val dest = LayoutDocument.capture(manager().apply { assertTrue(loadSharedLayout(sample("null"))) })
        val pasted = LayoutClipboard.capture("source", original, "rime:renamed").paste(dest, "rime", "copy", false)
        val writer = manager(); pasted.restore(writer)
        assertNull(writer.getLayoutAuxBarConfig("rime:copy"))
        assertEquals(expected, aux(writer.exportCurrentJsonCompact(), "copy"))
        assertEquals(original, LayoutDocument.capture(source))
        assertNull(AuxBarConfig.fromJson(expected.jsonObject))
    }

    @Test fun noneOnlyOwnersSurviveAndUnknownMalformedPositionStillDoesNotDisable() {
        val m = manager()
        assertTrue(m.loadSharedLayout("""{"rime":{"__meta__":{"aux_bar":$none}}}"""))
        assertTrue(m.entries.isEmpty())
        assertEquals(setOf("rime"), m.ownerKeys())
        assertEquals(Json.parseToJsonElement(none), aux(m.exportCurrentJsonCompact(), null))
        val invalid = manager().apply { assertTrue(loadSharedLayout(sample("""{"position":"future"}"""))) }
        assertFalse("rime:child" in invalid.layoutAuxBarConfigs)
    }

    @Test fun disabledAuxMacrosAlsoRejectAmbiguousRenameWithoutChangingExtensions() {
        val bar = """{"position":"none","vendor":{"keep":true},"t9":{"keys":[{"type":"ReturnKey",
            "tap":{"macro":[{"type":"layer","mode":"to","target":"src:__layer__:old"}]}}]}}"""
        val json = """{"src":{"__layer__:old":[[{"type":"ReturnKey"}]]},
            "host":{"__meta__":{"aux_bar":$bar},"__layer__:new":[[{"type":"ReturnKey"}]]}}"""
        val m = manager().apply { assertTrue(loadSharedLayout(json)) }
        val before = LayoutDocument.capture(m)
        assertFalse(m.renameSubLayout("src", "__layer__:old", "new"))
        assertEquals(before, LayoutDocument.capture(m))
    }
}
