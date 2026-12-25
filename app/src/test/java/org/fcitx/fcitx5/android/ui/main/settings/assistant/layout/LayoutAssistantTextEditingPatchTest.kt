/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.layout

import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutLoader
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDocument
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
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
}
