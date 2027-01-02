/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.layout

import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutLoader
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDocument
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class LayoutAssistantTextEditingPatchTest {
    private fun key(column: Int): Map<String, Any?> = mapOf(
        "type" to "MacroKey", "label" to "copy", "column" to column,
        "tap" to mapOf("macro" to listOf(mapOf("type" to "edit", "action" to "copy")))
    )
    private fun document() = LayoutDocument(
        entries = mapOf("custom" to listOf(listOf(key(0), key(1)))),
        heights = emptyMap(), landscapeHeights = emptyMap(), auxConfigs = emptyMap(), auxKeys = emptyMap()
    )
    private fun gridKey(column: Int) = key(column) + mapOf(
        "row" to 0, "gridColumns" to 2, "gridRows" to 2,
        "gridRowHeights" to listOf(1.0, 2.0), "rowSpan" to 2
    )
    private fun withRows(vararg rows: List<Map<String, Any?>>) =
        document().copy(entries = mapOf("custom" to rows.toList()))

    private fun foxyRow(): List<Map<String, Any?>> = LayoutJsonUtils.parseLayoutRows(
        JsonArray(listOf(Json.parseToJsonElement(
            """{"width":0.9,"height":1.25,"totalWeight":14,"keys":[{"type":"SpaceKey"},{"type":"ReturnKey"}]}"""
        )))
    ).single()

    private fun patch(base: LayoutDocument, source: String) = LayoutAssistantPatch.apply(
        base, "custom", Json.parseToJsonElement(source).jsonArray
    ).document

    private fun rejected(base: LayoutDocument, operation: String, reason: String) {
        val failure = runCatching { patch(base, operation) }.exceptionOrNull()
        assertNotNull(operation, failure)
        assertTrue(operation + " -> " + failure, failure!!.message.orEmpty().contains(reason))
    }

    private fun apply(base: LayoutDocument, source: String) = LayoutAssistantPatch.apply(
        base, "custom", Json.parseToJsonElement(source).jsonArray, isTextEditingLayout = true
    ).document

    @Test fun explicitlySelectedEditingEntriesProduceACompleteRuntimeGridAndSupportSelectionActions() {
        val base = document()
        val result = apply(base, """[{"type":"update_key","row":0,"column":0,"set":{"label":"select","tap":{"macro":[{"type":"edit","action":"toggleSelection"}]}}}]""")
        val rows = result.entries.getValue("custom")
        val rendered = TextEditingLayoutLoader.fromRows(rows)
        assertNotNull(rendered)
        assertEquals(2, rendered!!.rows.single().size)
        assertEquals("select", rows[0][0]["label"])
        assertEquals("copy", base.entries.getValue("custom")[0][0]["label"])
    }

    @Test fun invalidGridAndUnsupportedKeysAreRejectedForTheirActualSchemaReasons() {
        val base = document()
        val cases = listOf(
            """[{"type":"update_key","row":0,"column":0,"set":{"column":1}}]""" to "overlapping/out-of-bounds",
            """[{"type":"update_key","row":0,"column":0,"set":{"column":0.5}}]""" to "must be an integer",
            """[{"type":"update_key","row":0,"column":0,"set":{"rowSpan":2}}]""" to "overlapping/out-of-bounds",
            """[{"type":"insert_key","row":0,"column":2,"key":{"type":"StickyModifierKey","modifier":"ctrl"}}]""" to "Unsupported text-editing key type",
            """[{"type":"insert_key","row":0,"column":2,"key":{"type":"PlaceholderKey"}}]""" to "Unsupported text-editing key type"
        )
        cases.forEach { (operation, reason) ->
            val failure = runCatching { apply(base, operation) }.exceptionOrNull()
            assertNotNull(operation, failure)
            assertTrue(operation + " -> " + failure, failure!!.message.orEmpty().contains(reason))
            assertEquals(2, base.entries.getValue("custom").single().size)
        }
    }

    @Test fun legacyGeometryStillSelectsTextEditingValidation() {
        val base = document()
        val selected = patch(base, """[{"type":"update_key","row":0,"column":0,"set":{"column":2,"tap":{"macro":[{"type":"edit","action":"toggleSelection"}]}}}]""")
        assertEquals(2, selected.entries.getValue("custom").single().first()["column"])
        rejected(base, """[{"type":"update_key","row":0,"column":0,"set":{"column":128}}]""", "outside its range")
        rejected(base, """[{"type":"update_key","row":0,"column":0,"set":{"composeOverride":{"column":0}}}]""", "composeOverride")
    }

    @Test fun explicitGridKeepsGeometryReadOnlyWhileAllowingKeyEdits() {
        val base = withRows(listOf(gridKey(0), gridKey(1)), listOf(mapOf("type" to "PlaceholderKey")))
        val result = patch(base, """[{"type":"update_key","row":0,"column":0,"set":{"label":"select"}}]""")
        val grid = result.entries.getValue("custom").first()
        assertEquals(gridKey(0) + ("label" to "select"), grid.first())
        assertEquals("grid", LayoutJsonUtils.layoutRowToJson(grid).jsonObject.getValue("type").jsonPrimitive.content)

        val replaced = patch(base, """[{"type":"replace_row","row":0,"keys":[{"type":"SpaceKey"},{"type":"StickyModifierKey","modifier":"ctrl"}]}]""")
        val replacement = replaced.entries.getValue("custom").first().first()
        assertEquals(gridKey(0) - "label" - "tap" + ("type" to "SpaceKey"), replacement)
        rejected(base, """[{"type":"insert_key","row":0,"column":2,"key":{"type":"SpaceKey"}}]""", "explicit grid section")
        rejected(base, """[{"type":"replace_row","row":0,"keys":[{"type":"SpaceKey"},{"type":"ReturnKey"},{"type":"BackspaceKey"}]}]""", "preserving its geometry")
        rejected(base, """[{"type":"replace_rows","rows":[[{"type":"SpaceKey"},{"type":"ReturnKey"},{"type":"BackspaceKey"}],[{"type":"PlaceholderKey"}]]}]""", "preserving its geometry")
        rejected(base, """[{"type":"update_key","row":0,"column":0,"set":{"tap":{"macro":[{"type":"edit","action":"toggleSelection"}]}}}]""", "Unknown edit action")
        rejected(base, """[{"type":"update_key","row":0,"column":0,"set":{"column":1}}]""", "Unknown key field")
        rejected(base, """[{"type":"update_key","row":0,"column":0,"set":{},"remove":["gridRowHeights"]}]""", "Invalid remove")
        rejected(base, """[{"type":"replace_row","row":0,"keys":[{"type":"SpaceKey","rowSpan":1}]}]""", "Unknown key field")
    }

    @Test fun ordinaryRowsAndOverridesCannotAddGeometry() {
        val ordinary = withRows(listOf(mapOf("type" to "SpaceKey")))
        rejected(ordinary, """[{"type":"update_key","row":0,"column":0,"set":{"column":0}}]""", "Unknown key field")
        rejected(ordinary, """[{"type":"update_key","row":0,"column":0,"set":{},"remove":["rowSpan"]}]""", "Invalid remove")
        rejected(ordinary, """[{"type":"insert_key","row":0,"column":1,"key":{"type":"SpaceKey","row":0}}]""", "Unknown key field")
        rejected(ordinary, """[{"type":"update_key","row":0,"column":0,"set":{"composeOverride":{"gridRows":2}}}]""", "composeOverride")
    }

    @Test fun assistantKeyAndRowReplacementsPreserveFoxyRowSizingMetadata() {
        val base = withRows(foxyRow())
        val originalMetadata = requireNotNull(LayoutJsonUtils.rowMetadata(base.entries.getValue("custom").single()))
        val operations = listOf(
            """[{"type":"insert_key","row":0,"column":0,"key":{"type":"CommaKey"}}]""",
            """[{"type":"replace_row","row":0,"keys":[{"type":"SpaceKey"},{"type":"ReturnKey"}]}]""",
            """[{"type":"replace_rows","rows":[[{"type":"SpaceKey"},{"type":"ReturnKey"}]]}]"""
        )

        operations.forEach { operation ->
            val result = patch(base, operation)
            val row = result.entries.getValue("custom").single()
            assertEquals(operation, originalMetadata, LayoutJsonUtils.rowMetadata(row))
            val saved = LayoutJsonUtils.layoutRowToJson(row).jsonObject
            assertEquals(0.9f, saved["width"]!!.jsonPrimitive.float)
            assertEquals(1.25f, saved["height"]!!.jsonPrimitive.float)
            assertEquals(14f, saved["totalWeight"]!!.jsonPrimitive.float)
            assertEquals(row, LayoutJsonUtils.parseLayoutRows(JsonArray(listOf(saved))).single())
        }
        assertEquals(originalMetadata, LayoutJsonUtils.rowMetadata(base.entries.getValue("custom").single()))
    }

    @Test fun objectRowWeightsAreCheckedTogetherAfterTheLastOperation() {
        val base = withRows(foxyRow(), listOf(mapOf("type" to "SpaceKey")))
        val result = patch(base, """[
            {"type":"update_key","row":0,"column":1,"set":{"weight":"auto"}},
            {"type":"insert_key","row":0,"column":0,"key":{"type":"CommaKey","weight":13}},
            {"type":"update_key","row":0,"column":0,"set":{"weight":2}}
        ]""")
        val row = result.entries.getValue("custom").first()
        assertEquals(listOf(2f / 14, 1f / 14, 11f / 14), LayoutJsonUtils.foxyRowWidths(row))
        rejected(result, """[{"type":"update_key","row":0,"column":1,"set":{"weight":0}}]""", "positive")
        rejected(result, """[{"type":"insert_key","row":0,"column":0,"key":{"type":"ReturnKey","weight":11}}]""", "totalWeight")
        for (column in listOf(0, 2)) {
            rejected(result, """[{"type":"move_key","fromRow":0,"fromColumn":$column,"toRow":1,"toColumn":0}]""", "0..1")
        }
        assertEquals(foxyRow(), base.entries.getValue("custom").first())
    }

    @Test fun gridsCannotExchangeKeysEvenWhenCoordinatesWouldFit() {
        val base = withRows(listOf(gridKey(0), gridKey(1)), listOf(gridKey(1)))
        rejected(base, """[{"type":"move_key","fromRow":0,"fromColumn":0,"toRow":1,"toColumn":0}]""", "across grid sections")
        val reordered = patch(base, """[{"type":"move_key","fromRow":0,"fromColumn":0,"toRow":0,"toColumn":1}]""")
        assertEquals(listOf(gridKey(1), gridKey(0)), reordered.entries.getValue("custom").first())
        assertEquals(listOf(gridKey(0), gridKey(1)), base.entries.getValue("custom").first())
    }

    @Test fun malformedGridCannotPassAsAnOrdinaryRow() {
        val base = withRows(listOf(gridKey(0), gridKey(1) - "gridRows"))
        rejected(base, """[{"type":"set_height","orientation":"portrait","value":40}]""", "inconsistent grid metadata")
    }
}
