/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.content.ContextWrapper
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.GridDropZone
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridOperations
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridSettings
import org.junit.Assert.*
import org.junit.Test

class LayoutEditHistoryTest {
    private val base = LayoutEditTarget("rime", null, false)
    private val split = LayoutEditTarget("rime", "cangjie", true)
    private fun manager() = LayoutDataManager(ContextWrapper(null))
    private fun key(label: String) = mutableMapOf<String, Any?>("type" to "MacroKey", "label" to label)
    private fun document(label: String): LayoutDocument = manager().let {
        it.entries["rime"] = mutableListOf(mutableListOf(key(label)))
        LayoutDocument.capture(it)
    }

    private fun gridDocument(): LayoutDocument = manager().let { manager ->
        val settings = KeyboardGridSettings(3, 2)
        val row = mutableListOf(settings.keyAt(0, 0))
        repeat(3) { column -> row.add(settings.keyAt(column, 1)) }
        row.forEachIndexed { index, cell -> cell.putAll(key(index.toString())) }
        manager.entries["rime"] = mutableListOf(row)
        LayoutDocument.capture(manager)
    }

    private fun overflow(document: LayoutDocument, column: Int): Pair<Int, KeyboardGridOperations.Grid> {
        val row = document.entries.getValue("rime").single()
        val grid = requireNotNull(KeyboardGridOperations.grid(row))
        val moved = requireNotNull(grid.moved(0, column, 1, GridDropZone.LEFT))
        assertTrue(moved.overflow)
        return 0 to moved
    }

    @Test fun undoAndRedoRestoreTheWholeDocumentIncludingSplitMetadata() {
        val manager = manager()
        manager.entries["rime"] = mutableListOf(mutableListOf(key("a")))
        val before = LayoutDocument.capture(manager)
        val history = LayoutEditHistory()
        history.reset(before, base)
        manager.entries["rime:cangjie:__variant__:split"] = mutableListOf(mutableListOf(key("b")))
        manager.layoutHeightPercentOverrides["rime:cangjie"] = 30
        manager.layoutHeightPercentOverridesLandscape["rime:cangjie"] = 40
        manager.layoutAuxBarConfigs["rime:cangjie"] = AuxBarConfig(AuxBarPosition.Left, 12f)
        manager.layoutAuxBarKeys["rime:cangjie"] = mutableListOf(key("copy"))
        val after = LayoutDocument.capture(manager)
        history.record(after, split)
        history.undo()!!.document.restore(manager)
        assertEquals(before, LayoutDocument.capture(manager))
        assertTrue(manager.layoutAuxBarKeys.isEmpty())
        assertEquals(base, history.current!!.target)
        history.redo()!!.document.restore(manager)
        assertEquals(after, LayoutDocument.capture(manager))
        assertEquals(split, history.current!!.target)
    }

    @Test fun snapshotsDoNotAliasNestedMacrosComposeOverridesOrAuxiliaryKeys() {
        val manager = manager()
        val steps = mutableListOf<Any>(mutableMapOf("type" to "text", "text" to "original"))
        val source = key("a").apply {
            put("tap", mutableMapOf("macro" to steps))
            put("composeOverride", mutableMapOf("displayText" to mutableMapOf("schema" to "old")))
        }
        manager.entries["rime"] = mutableListOf(mutableListOf(source))
        manager.layoutAuxBarKeys["rime"] = mutableListOf(source)
        val snapshot = LayoutDocument.capture(manager)
        steps.clear()
        (source["composeOverride"] as MutableMap<*, *>).clear()
        source["label"] = "changed"
        snapshot.restore(manager)
        val restored = manager.entries["rime"]!![0][0]
        assertEquals("a", restored["label"])
        assertEquals(1, ((restored["tap"] as Map<*, *>)["macro"] as List<*>).size)
        assertEquals(mapOf("displayText" to mapOf("schema" to "old")), restored["composeOverride"])
        (restored["tap"] as MutableMap<*, *>).clear()
        manager.layoutAuxBarKeys["rime"]!![0]["label"] = "aux changed"
        snapshot.restore(manager)
        assertEquals(1, ((manager.entries["rime"]!![0][0]["tap"] as Map<*, *>)["macro"] as List<*>).size)
        assertEquals("a", manager.layoutAuxBarKeys["rime"]!![0]["label"])
    }

    @Test fun selectionChangesDoNotConsumeHistoryOrDestroyRedo() {
        val history = LayoutEditHistory()
        history.reset(document("a"), base)
        history.record(document("b"), base)
        history.undo()
        history.record(document("a"), split)
        assertFalse(history.canUndo)
        assertTrue(history.canRedo)
        assertEquals(split, history.current!!.target)
        assertEquals(document("b"), history.redo()!!.document)
    }

    @Test fun editingAfterUndoDropsOnlyTheRedoBranch() {
        val history = LayoutEditHistory()
        history.reset(document("a"), base)
        history.record(document("b"), base)
        history.record(document("c"), split)
        history.undo()
        history.record(document("d"), base)
        assertFalse(history.canRedo)
        assertEquals(document("b"), history.undo()!!.document)
        assertEquals(document("a"), history.undo()!!.document)
    }

    @Test fun historyLimitRetainsAValidCurrentStateAndUndoBoundary() {
        val history = LayoutEditHistory(3)
        history.reset(document("a"), base)
        listOf("b", "c", "d").forEach { history.record(document(it), base) }
        assertEquals(document("c"), history.undo()!!.document)
        assertEquals(document("b"), history.undo()!!.document)
        assertNull(history.undo())
        assertEquals(document("c"), history.redo()!!.document)
        assertEquals(document("d"), history.redo()!!.document)
    }

    @Test fun memoryBudgetDropsOldSnapshotsButKeepsOneUndoStep() {
        val history = LayoutEditHistory(limit = 30, byteLimit = 1)
        history.reset(document("a"), base)
        history.record(document("b"), base)
        history.record(document("c"), base)
        assertEquals(document("b"), history.undo()!!.document)
        assertNull(history.undo())
        assertEquals(document("c"), history.redo()!!.document)
    }

    @Test fun overflowDraftsShareTheDocumentBudgetAndRetainRedoAfterRebinding() {
        val valid = gridDocument()
        val history = LayoutEditHistory(byteLimit = valid.estimatedBytes * 2)
        val first = overflow(valid, 0)
        val second = overflow(valid, 1)
        history.reset(valid, base)
        history.record(valid.copy(), base, first)
        history.record(valid.copy(), base, second)
        assertSame(valid, history.current!!.document)
        assertEquals(first, history.undo()!!.pendingGrid)
        history.record(valid.copy(), base, first)
        assertTrue(history.canRedo)
        assertNull(history.undo()!!.pendingGrid)
        assertEquals(first, history.redo()!!.pendingGrid)
        assertEquals(second, history.redo()!!.pendingGrid)
    }

    @Test fun stepLimitKeepsTheLastValidGridAndTheMostRecentDrags() {
        val valid = gridDocument()
        val history = LayoutEditHistory(limit = 3)
        history.reset(document("earlier"), split)
        history.record(valid, base)
        val drags = List(3) { overflow(valid, it) }
        drags.forEach { history.record(valid, base, it) }
        assertEquals(drags[1], history.undo()!!.pendingGrid)
        assertEquals(LayoutEditHistory.Entry(valid, base), history.undo())
        assertFalse(history.canUndo)
        assertEquals(drags[1], history.redo()!!.pendingGrid)
        assertEquals(drags[2], history.redo()!!.pendingGrid)
    }

    @Test fun oversizedGridKeepsAnUndoToTheValidDocumentWithoutDuplicatingAReturnToOrigin() {
        val valid = gridDocument()
        val history = LayoutEditHistory(byteLimit = valid.estimatedBytes)
        val latest = overflow(valid, 1)
        history.reset(valid, base)
        history.record(valid, base, overflow(valid, 0))
        history.record(valid, base, latest)
        assertEquals(LayoutEditHistory.Entry(valid, base), history.undo())
        assertEquals(latest, history.redo()!!.pendingGrid)
        history.record(valid, base)
        assertFalse(history.canUndo)
        assertNull(history.current!!.pendingGrid)
    }

    @Test fun switchingProfilesResetsHistoryAndCannotRestoreAnotherFile() {
        val history = LayoutEditHistory()
        history.reset(document("profile one"), base)
        history.record(document("edited one"), base)
        history.reset(document("profile two"), split)
        assertFalse(history.canUndo)
        assertFalse(history.canRedo)
        assertEquals(document("profile two"), history.current!!.document)
    }
}
