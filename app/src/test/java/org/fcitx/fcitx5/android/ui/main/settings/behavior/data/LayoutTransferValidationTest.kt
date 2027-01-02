/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.content.ContextWrapper
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.ui.main.settings.behavior.share.LayoutQrTransferCodec as Qr
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils as Layout
import org.junit.Assert.*
import org.junit.Test

class LayoutTransferValidationTest {
    private fun doc(key: String) = """{"rime":[[$key]]}"""
    private fun validate(json: String) = LayoutTransferValidation.validate(Json.parseToJsonElement(json))

    private val grid = """{"type":"grid","columns":2,"rows":2,"rowHeights":[1,1.5],"keys":[
        {"type":"ReturnKey","column":1,"row":0,"rowSpan":2},
        {"type":"SpaceKey","column":0,"row":1}]}"""

    @Test fun sectionsPreserveOwnerMetadataAndSplitAndNestedChildrenAcrossSaveAndReload() {
        val json = """{"rime":{
            "__meta__":{"keyboard_height_percent":42},
            "sections":[{"type":"rows","rows":[{"keys":[{"type":"SpaceKey"}]}]},$grid],
            "__variant__:split":{"sections":[$grid]},
            "child":{"__meta__":{"keyboard_height_percent":38},"sections":[$grid],
                     "__variant__:split":[$grid,[{"type":"ReturnKey"}]]},
            "nested":{"default":{"sections":[$grid]}}
        }}"""
        val manager = LayoutDataManager(ContextWrapper(null))
        assertTrue(manager.loadSharedLayout(json))
        assertTrue(manager.validateEntries().isEmpty())
        assertEquals(setOf("rime", "rime:__variant__:split", "rime:child", "rime:child:__variant__:split", "rime:nested"),
            manager.entries.keys)
        assertEquals(2, manager.entries.getValue("rime").size)
        assertTrue(Layout.isGridRow(manager.entries.getValue("rime")[1]))
        assertEquals(2, manager.entries.getValue("rime:child:__variant__:split").size)
        val saved = manager.exportCurrentJsonCompact()
        val owner = Json.parseToJsonElement(saved).jsonObject.getValue("rime").jsonObject
        assertFalse("sections" in owner)
        assertEquals("grid", owner.getValue("default").jsonArray[1].jsonObject.getValue("type").jsonPrimitive.content)
        val restored = LayoutDataManager(ContextWrapper(null))
        assertTrue(restored.loadSharedLayout(saved))
        assertEquals(manager.entries, restored.entries)
        assertEquals(42, restored.getLayoutHeightPercentOverride("rime"))
        assertEquals(38, restored.getLayoutHeightPercentOverride("rime:child"))
    }

    @Test fun gridOnlyChildNamedSectionsRetainsItsIdentityAcrossSaveAndReload() {
        val manager = LayoutDataManager(ContextWrapper(null))
        assertTrue(manager.loadSharedLayout("""{
            "rime":{"default":[[{"type":"SpaceKey"}]],"sections":{"default":[$grid]}},
            "standalone":{"sections":{"default":[$grid,$grid]}},
            "legacy":{"sections":[{"type":"rows","rows":[[{"type":"ReturnKey"}]]}]}
        }"""))
        val saved = manager.exportCurrentJsonCompact()
        val root = Json.parseToJsonElement(saved).jsonObject
        for (base in listOf("rime", "standalone")) {
            val child = root.getValue(base).jsonObject.getValue("sections").jsonObject
            assertTrue(child.getValue("default").jsonArray.all { it.jsonObject["type"] == JsonPrimitive("grid") })
        }
        assertTrue(root.getValue("legacy") is JsonArray)
        assertEquals("ReturnKey", root.getValue("legacy").jsonArray.single().jsonArray.single().jsonObject.getValue("type").jsonPrimitive.content)
        val restored = LayoutDataManager(ContextWrapper(null))
        assertTrue(restored.loadSharedLayout(saved))
        assertEquals(setOf("rime", "rime:sections", "standalone:sections", "legacy"), restored.entries.keys)
        assertEquals(manager.entries, restored.entries)
    }

    @Test fun sectionsDoNotHideInvalidSiblingsOrConflictingDefaultRows() {
        for (sibling in listOf(
            """"__meta__":{"keyboard_height_percent":99}""",
            """"__variant__:split":[[{"ref":"rime.other"}]]""",
            """"child":{"sections":[{"type":"invalid"}]}""",
            """"default":[[{"type":"SpaceKey"}]]"""
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                validate("""{"rime":{"sections":[$grid],$sibling}}""")
            }
        }
        assertThrows(IllegalArgumentException::class.java) { validate("""{"rime":$grid}""") }
        assertThrows(IllegalArgumentException::class.java) {
            validate(doc("""{"type":"SpaceKey","column":0,"row":0,"gridColumns":1,"gridRows":1}"""))
        }
    }

    @Test fun malformedOrMisplacedGridCannotBeFlattenedIntoAnObjectRow() {
        val typo = grid.replace("grid", "gird")
        for (arrangement in listOf(
            "[$typo]",
            """{"sections":[{"type":"rows","rows":[$grid]}]}""",
            """{"sections":[{"type":"rows","rows":[$typo]}]}"""
        )) {
            assertThrows(arrangement, IllegalArgumentException::class.java) {
                validate("""{"rime":$arrangement}""")
            }
        }
    }

    @Test fun legacyReturnRefWithoutTypePassesStrictTransferAndTheRealParser() {
        for (key in listOf("""{"ref":"rime.KP_Enter"}""",
            """{"ref":"rime.KP_Enter","override":{"displayText":"回车","iconSlot":"keys.return"}}""",
            """{"ref":"rime.KP_Enter","composeOverride":{"ref":"rime.KP_Enter","override":{"displayText":"确认"}}}""")) {
            val json = doc(key)
            validate(json)
            assertEquals(Json.parseToJsonElement(json), Json.parseToJsonElement(Qr.normalizeLayoutJson(json)))
            val m = LayoutDataManager(ContextWrapper(null))
            assertTrue(m.loadSharedLayout(json))
            assertEquals("ReturnKey", m.entries.getValue("rime").single().single()["type"])
            assertEquals("ReturnKey", Layout.parseKeyJson(Json.parseToJsonElement(key).jsonObject)!!.type)
        }
    }

    @Test fun arbitraryMissingTypesAndInvalidPresentTypesAreStillRejected() {
        for (key in listOf("{}", """{"ref":"rime.other"}""", """{"ref":null}""",
            """{"ref":" rime.KP_Enter "}""", """{"ref":"rime.KP_Enter","type":null}""",
            """{"ref":"rime.KP_Enter","type":""}""", """{"ref":"rime.KP_Enter","type":7}""")) {
            assertThrows(key, IllegalArgumentException::class.java) { validate(doc(key)) }
        }
    }

    @Test fun foxyObjectRowAutoWeightIsValidatedOnTransfer() {
        val valid = """
            {"rime":{"sections":[{"type":"rows","rows":[
              {"totalWeight":10,"keys":[
                {"type":"ReturnKey"},
                {"type":"SpaceKey","weight":2},
                {"type":"BackspaceKey","weight":"auto"}
              ]}
            ]}]}}
        """.trimIndent()
        validate(valid)

        val missingTotal = valid.replace("\"totalWeight\":10,", "")
        assertThrows(IllegalArgumentException::class.java) { validate(missingTotal) }
        val tooSmall = valid.replace("\"totalWeight\":10", "\"totalWeight\":2")
        assertThrows(IllegalArgumentException::class.java) { validate(tooSmall) }
        val badWeight = valid.replace("\"weight\":2", "\"weight\":0")
        assertThrows(IllegalArgumentException::class.java) { validate(badWeight) }
    }

    @Test fun legacyOverrideIsValidatedAfterTheSameMergeAsTheParser() {
        for (override in listOf("""{"displayText":{"bad":[]}}""", """{"iconSlot":42}""",
            """{"composeOverride":{"tap":{"macro":"bad"}}}""")) {
            assertThrows(IllegalArgumentException::class.java) {
                validate(doc("""{"ref":"rime.KP_Enter","override":$override}"""))
            }
        }
        // A top-level value wins over the legacy override, exactly as normalizeGestureKey does.
        validate(doc("""{"ref":"rime.KP_Enter","displayText":"ok","override":{"displayText":[]}}"""))
    }

    @Test fun legacyRefExceptionAppliesToOrdinarySplitAuxT9AndComposeKeysOnly() {
        val ref = """{"ref":"rime.KP_Enter"}"""
        val json = """{"rime":{"default":[[$ref]],"__variant__:split":[[$ref]],
            "child":{"__meta__":{"aux_bar":{"position":"left","size_percent":15,
            "keys":[$ref],"t9":{"keys":[$ref]}}},
            "default":[[{"type":"ReturnKey","composeOverride":$ref}]]}}}"""
        validate(json)
        val m = LayoutDataManager(ContextWrapper(null))
        assertTrue(m.loadSharedLayout(json))
        assertEquals("ReturnKey", m.getLayoutAuxBarKeys("rime:child").single()["type"])
        assertEquals("ReturnKey", m.getLayoutAuxBarT9Config("rime:child").keys.single()["type"])
    }

    @Test fun heightProtocolStillRejectsZeroAndOutOfRangeAndAllowsBoundaries() {
        for (height in listOf(0, 9, 91, -1)) {
            assertThrows(IllegalArgumentException::class.java) {
                validate("""{"rime":{"__meta__":{"keyboard_height_percent":$height}}}""")
            }
        }
        for (height in listOf(10, 90)) validate(
            """{"rime":{"child":{"__meta__":{"keyboard_height_percent":$height,"keyboard_height_percent_landscape":$height}}}}""")
    }
}
