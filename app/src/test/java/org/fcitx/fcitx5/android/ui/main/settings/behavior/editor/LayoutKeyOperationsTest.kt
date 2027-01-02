/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.input.keyboard.MacroKey
import org.fcitx.fcitx5.android.input.keyboard.MacroStep
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import org.junit.Assert.*
import org.junit.Test

class LayoutKeyOperationsTest {
    private fun row(vararg labels: String) = labels.map {
        mutableMapOf<String, Any?>("type" to "MacroKey", "label" to it)
    }.toMutableList()

    private fun textMacro(text: String) = mapOf("macro" to listOf(mapOf("type" to "text", "text" to text)))

    private fun parsedMacro(key: Map<String, Any?>, legacyUp: Boolean): MacroKey {
        val json = LayoutJsonUtils.convertToJsonProperty(key).jsonObject
        return LayoutJsonUtils.createKeyDef(requireNotNull(LayoutJsonUtils.parseKeyJson(json)), legacyTargetIsUp = legacyUp) as MacroKey
    }

    @Test fun swappingBothDirectionsPreservesWholePayloadsAndRoundTrips() {
        val up = textMacro("up") + ("customMacroMetadata" to mapOf("source" to "external"))
        val down = textMacro("down")
        val key = mutableMapOf<String, Any?>("type" to "MacroKey", "tap" to textMacro("tap"),
            "swipeUp" to up, "swipeDown" to down, "swipeUpLabel" to " 上 ", "swipeDownLabel" to " 下 ",
            "longPress" to textMacro("hold"), "repeat" to mapOf("custom" to listOf(1, 2)), "splitAfter" to true)
        val original = key.toMap()
        assertTrue(LayoutKeyOperations.canSwapSwipeDirections(key, false))
        assertEquals(original, key)
        assertTrue(LayoutKeyOperations.swapSwipeDirections(key, false))
        assertSame(down, key["swipeUp"])
        assertSame(up, key["swipeDown"])
        val runtime = parsedMacro(key, false)
        assertEquals(MacroStep.Text("down"), runtime.swipeUp!!.steps.single())
        assertEquals(MacroStep.Text("up"), runtime.swipeDown!!.steps.single())
        assertEquals(" 下 ", runtime.swipeUpLabel)
        assertEquals(" 上 ", runtime.swipeDownLabel)
        assertTrue(LayoutKeyOperations.swapSwipeDirections(key, true))
        assertEquals(original, key)
    }

    @Test fun everySupportedKeyKeepsItsMissingSideMissing() {
        for (type in listOf("MacroKey", "SymbolKey", "BackspaceKey", "CapsKey", "LayoutSwitchKey", "ReturnKey", "StickyModifierKey")) {
            val action = textMacro(type)
            val key = mutableMapOf<String, Any?>("type" to type, "swipeUp" to action, "swipeDownLabel" to "other side")
            assertTrue(type, LayoutKeyOperations.swapSwipeDirections(key, false))
            assertEquals(mapOf("type" to type, "swipeDown" to action, "swipeUpLabel" to "other side"), key)
        }
    }

    @Test fun activeLegacyMacroAndLabelMoveTogetherAgainstTheirResolvedDirection() {
        val action = textMacro("legacy")
        for (legacyUp in listOf(true, false)) {
            for ((type, labelField) in listOf("MacroKey" to "altLabel", "ReturnKey" to "swipeLabel")) {
                val key = mutableMapOf<String, Any?>("type" to type, "tap" to textMacro("tap"),
                    "swipe" to action, labelField to "Legacy")
                val target = if (legacyUp) "swipeDown" else "swipeUp"
                assertTrue(LayoutKeyOperations.swapSwipeDirections(key, legacyUp))
                assertSame(action, key[target])
                assertEquals("Legacy", key["${target}Label"])
                assertFalse(key.containsKey("swipe"))
                assertFalse(key.containsKey(labelField))
                if (type == "MacroKey") {
                    val runtime = parsedMacro(key, !legacyUp)
                    assertEquals(MacroStep.Text("legacy"), (if (legacyUp) runtime.swipeDown else runtime.swipeUp)!!.steps.single())
                    assertNull(if (legacyUp) runtime.swipeUp else runtime.swipeDown)
                }
            }
        }
    }

    @Test fun mixedLegacyAndDirectionalSlotsFollowTheirActualSideWithoutDroppingShadowedData() {
        val action = textMacro("active")
        val shadowed = textMacro("shadowed") + ("future" to listOf("keep"))
        val key = mutableMapOf<String, Any?>("type" to "MacroKey", "swipeUp" to action,
            "swipe" to shadowed, "altLabel" to "follow action")
        assertTrue(LayoutKeyOperations.swapSwipeDirections(key, false))
        assertSame(action, key["swipeDown"])
        assertEquals("follow action", key["swipeDownLabel"])
        assertSame(shadowed, key["swipe"])
        val labels = mutableMapOf<String, Any?>("type" to "SymbolKey", "swipeUpLabel" to "up",
            "swipeDownLabel" to "down", "swipeLabel" to "shadowed", "swipe" to action)
        assertTrue(LayoutKeyOperations.swapSwipeDirections(labels, true))
        assertSame(action, labels["swipeUp"])
        assertFalse(labels.containsKey("swipe"))
        assertEquals("down", labels["swipeUpLabel"])
        assertEquals("up", labels["swipeDownLabel"])
        assertEquals("shadowed", labels["swipeLabel"])
    }

    @Test fun rowSwapsAllEligibleKeysAndOnlyTheRealComposeOverride() {
        val action = textMacro("nested")
        val opaque = mapOf("type" to "MacroKey", "swipeUp" to textMacro("not an active nested override"))
        val inherited = mapOf("swipeDown" to action, "independentColor" to true, "composeOverride" to opaque)
        val first = mutableMapOf<String, Any?>("type" to "MacroKey", "splitRowDisabled" to true,
            "swipeUpLabel" to "base", "composeOverride" to inherited)
        val unsupported = mutableMapOf<String, Any?>("type" to "SpaceKey", "swipe" to action, "splitAfter" to true)
        val explicit = mapOf("type" to "MacroKey", "swipeUpLabel" to "override", "extension" to opaque)
        val last = mutableMapOf<String, Any?>("type" to "AlphabetKey", "alt" to "!", "composeOverride" to explicit)
        val row = listOf(first, unsupported, last)
        val original = row.map { it.toMap() }
        assertTrue(LayoutKeyOperations.canSwapSwipeDirections(first, true))
        assertTrue(LayoutKeyOperations.canSwapSwipeDirections(last, true))
        assertSame(inherited, first["composeOverride"])
        assertSame(explicit, last["composeOverride"])
        assertTrue(LayoutKeyOperations.swapRowSwipeDirections(row, true))
        assertEquals("base", first["swipeDownLabel"])
        val firstOverride = first["composeOverride"] as Map<*, *>
        assertFalse(firstOverride.containsKey("type"))
        assertSame(action, firstOverride["swipeUp"])
        assertSame(opaque, firstOverride["composeOverride"])
        assertEquals(true, first["splitRowDisabled"])
        assertEquals(original[1], unsupported)
        assertEquals("override", (last["composeOverride"] as Map<*, *>)["swipeDownLabel"])
        assertEquals("!", last["alt"])
        assertTrue(LayoutKeyOperations.swapRowSwipeDirections(row, false))
        assertEquals(original, row)
    }

    @Test fun emptyEqualAndUnsupportedKeysDoNotCreateOrRewriteBindings() {
        val same = textMacro("same")
        val keys: List<MutableMap<String, Any?>> = listOf(
            mutableMapOf<String, Any?>("type" to "BackspaceKey"),
            mutableMapOf("type" to "MacroKey", "swipeUpLabel" to " ", "swipeDown" to mapOf("macro" to emptyList<Any>())),
            mutableMapOf("type" to "CapsKey", "swipeUp" to same, "swipeDown" to same),
            mutableMapOf("type" to "ReturnKey", "swipeUpLabel" to "same", "swipeDownLabel" to "same",
                "swipeUp" to mapOf("macro" to emptyList<Any>())),
            mutableMapOf("type" to "SpaceKey", "swipe" to same, "swipeLabel" to "cursor"),
            mutableMapOf("type" to "AlphabetKey", "alt" to "1", "swipeUp" to same),
            mutableMapOf("type" to "FutureKey", "swipeUp" to same)
        )
        val original = keys.map { it.toMap() }
        assertFalse(LayoutKeyOperations.swapRowSwipeDirections(emptyList(), true))
        keys.forEach { assertFalse(LayoutKeyOperations.canSwapSwipeDirections(it, false)) }
        assertFalse(LayoutKeyOperations.swapRowSwipeDirections(keys, true))
        assertEquals(original, keys)
    }

    @Test fun movingRightUsesInsertionSlotBeforeRemoval() {
        val rows = mutableListOf(row("a", "b", "c"))
        val result = LayoutKeyOperations.move(rows, EditorKeyPosition(0, 0), EditorKeyPosition(0, 3))
        assertEquals(listOf("b", "c", "a"), rows[0].map { it["label"] })
        assertEquals(EditorKeyPosition(0, 2), result)
    }

    @Test fun movingLeftAndDroppingBesideItselfDoNotDuplicateKeys() {
        val rows = mutableListOf(row("a", "b", "c"))
        LayoutKeyOperations.move(rows, EditorKeyPosition(0, 2), EditorKeyPosition(0, 0))
        assertEquals(listOf("c", "a", "b"), rows[0].map { it["label"] })
        LayoutKeyOperations.move(rows, EditorKeyPosition(0, 1), EditorKeyPosition(0, 2))
        assertEquals(listOf("c", "a", "b"), rows[0].map { it["label"] })
    }

    @Test fun movingAcrossRowsPreservesAllKeyPropertiesAndSupportsAnEmptyRow() {
        val rows = mutableListOf(row("a", "b"), row())
        val key = rows[0][0].apply { put("tap", mapOf("macro" to listOf(mapOf("type" to "text", "text" to "test")))) }
        val result = LayoutKeyOperations.move(rows, EditorKeyPosition(0, 0), EditorKeyPosition(1, 0))
        assertEquals(EditorKeyPosition(1, 0), result)
        assertSame(key, rows[1][0])
        assertEquals(listOf("b"), rows[0].map { it["label"] })
        assertEquals(2, rows.sumOf { it.size })
    }

    @Test fun invalidDropNeverRemovesTheSourceKey() {
        val rows = mutableListOf(row("a"))
        assertNull(LayoutKeyOperations.move(rows, EditorKeyPosition(0, 0), EditorKeyPosition(2, 0)))
        assertNull(LayoutKeyOperations.move(rows, EditorKeyPosition(0, 0), EditorKeyPosition(0, 2)))
        assertNull(LayoutKeyOperations.move(rows, EditorKeyPosition(0, 2), EditorKeyPosition(0, 0)))
        assertEquals("a", rows[0].single()["label"])
    }

    @Test fun deletionKeepsGridHeightWhenOnlyTheRemovedKeySpecifiedIt() {
        val settings = KeyboardGridSettings(3, 1)
        val grid = MutableList(3) { settings.keyAt(it, 0) }
        grid[1]["rowHeightPercent"] = 36f
        LayoutKeyOperations.removeKey(grid, 2)
        assertFalse("rowHeightPercent" in grid.first())
        LayoutKeyOperations.removeKey(grid, 1)
        assertEquals(36f, KeyboardGridSettings.fromRow(grid)?.heightPercent)
        assertEquals(listOf(0, -1, -1), KeyboardGridOperations.owners(grid)?.toList())
    }

    @Test fun crossRowDragRejectsIncompatibleWeightUnitsBeforeChangingEitherRow() {
        val foxy = row("a", "b").apply {
            LayoutJsonUtils.setRowMetadata(this, mapOf("objectForm" to true, "totalWeight" to 3f))
            this[0]["weight"] = "auto"
            this[1]["weight"] = 2f
        }
        val legacy = row("c", "d").apply { this[0]["weight"] = 0f }
        val rows = listOf(foxy, legacy)
        val before = rows.map { keys -> keys.map { it.toMap() } }
        var conflicts = 0
        for (source in rows.indices) {
            for (index in rows[source].indices) {
                // auto and 2 cannot fit an array row. In the other direction, zero is not
                // a relative weight and a missing weight counts as 1, exhausting auto.
                val start = EditorKeyPosition(source, index)
                val end = EditorKeyPosition(1 - source, 0)
                assertNull(LayoutKeyOperations.move(rows, start, end) { conflicts++ })
                assertEquals(before, rows)
            }
        }
        assertEquals(4, conflicts)
        legacy[0]["weight"] = 0.5f
        val destination = EditorKeyPosition(0, 0)
        assertEquals(destination, LayoutKeyOperations.move(rows, EditorKeyPosition(1, 0), destination))
        assertEquals(listOf("c", "a", "b"), foxy.map { it["label"] })
        assertEquals(listOf(0.5f, "auto", 2f), foxy.map { it["weight"] })
        assertEquals(listOf(1f / 6, 1f / 6, 2f / 3), LayoutJsonUtils.foxyRowWidths(foxy))
    }

    @Test fun manualBoundaryIsUniqueAndAutomaticClearsAllMarkers() {
        val row = row("a", "b", "c")
        row.forEach { it["splitAfter"] = true }
        LayoutKeyOperations.setSplitBoundary(row, 1)
        assertEquals(listOf(null, true, null), row.map { it["splitAfter"] })
        LayoutKeyOperations.setSplitBoundary(row, null)
        assertTrue(row.none { it.containsKey("splitAfter") })
        LayoutKeyOperations.setSplitBoundary(row, 2)
        assertTrue(row.none { it.containsKey("splitAfter") })
    }

    @Test fun splitRowSettingMovesWithTheRowAndSurvivesFirstKeyEdits() {
        val rows = mutableListOf(row("a", "b", "c"), row("x", "y"))
        LayoutKeyOperations.setSplitRowDisabled(rows[0], true)
        LayoutKeyOperations.setSplitRowDisabled(rows[1], false)

        LayoutKeyOperations.move(rows, EditorKeyPosition(0, 0), EditorKeyPosition(1, 0))
        assertTrue(LayoutKeyOperations.isSplitRowDisabled(rows[0]))
        assertFalse(LayoutKeyOperations.isSplitRowDisabled(rows[1]))
        assertEquals(listOf(true, null), rows[0].map { it["splitRowDisabled"] })
        assertTrue(rows[1].all { !it.containsKey("splitRowDisabled") })

        LayoutKeyOperations.replaceKey(rows[0], 0, row("replacement").single())
        assertTrue(LayoutKeyOperations.isSplitRowDisabled(rows[0]))
        assertEquals(listOf(true, null), rows[0].map { it["splitRowDisabled"] })
        LayoutKeyOperations.removeKey(rows[0], 0)
        assertTrue(LayoutKeyOperations.isSplitRowDisabled(rows[0]))
        assertEquals(true, rows[0].single()["splitRowDisabled"])
    }

    @Test fun reorderingTheFirstKeyKeepsTheSettingOnTheRow() {
        val rows = mutableListOf(row("a", "b", "c"))
        LayoutKeyOperations.setSplitRowDisabled(rows.single(), true)

        LayoutKeyOperations.move(rows, EditorKeyPosition(0, 0), EditorKeyPosition(0, 3))

        assertEquals(listOf("b", "c", "a"), rows.single().map { it["label"] })
        assertEquals(true, rows.single().first()["splitRowDisabled"])
        assertTrue(rows.single().drop(1).all { !it.containsKey("splitRowDisabled") })
    }

    @Test fun foxyRowMetadataStaysWithItsRowWhenKeysChange() {
        val rows = mutableListOf(
            row("a", "b", "c").also { LayoutJsonUtils.setRowMetadata(it, mapOf("objectForm" to true, "width" to 0.9f)) },
            row("x")
        )
        LayoutKeyOperations.replaceKey(rows[0], 0, row("replacement").single())
        assertEquals(0.9f, LayoutJsonUtils.rowMetadata(rows[0])!!["width"])
        LayoutKeyOperations.move(rows, EditorKeyPosition(0, 0), EditorKeyPosition(1, 1))
        assertEquals(0.9f, LayoutJsonUtils.rowMetadata(rows[0])!!["width"])
        assertNull(LayoutJsonUtils.rowMetadata(rows[1]))
        LayoutKeyOperations.removeKey(rows[0], 0)
        assertEquals(0.9f, LayoutJsonUtils.rowMetadata(rows[0])!!["width"])
    }
}
