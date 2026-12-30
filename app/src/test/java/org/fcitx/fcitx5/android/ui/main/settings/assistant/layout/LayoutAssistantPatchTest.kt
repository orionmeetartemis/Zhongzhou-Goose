/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.layout

import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.MacroStep
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDocument
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import org.junit.Assert.*
import org.junit.Test

class LayoutAssistantPatchTest {
    @Test fun menuBindingsRequireExactExistingTargetsAndCannotChangeTheMenu() {
        val targets = LayoutMenuTargets(setOf("tools"), setOf("toolbar_folder:common"))
        val base = document(rows = listOf(listOf(mapOf("type" to "ReturnKey"))))
        fun change(field: String, value: String) = LayoutAssistantPatch.apply(base, "rime", operations(
            """[{"type":"update_key","row":0,"column":0,"set":{"$field":$value}}]"""
        ), menus = { targets }).document.entries.getValue("rime").single().single()
        val popup = """{"popupKey":"tools"}"""
        assertEquals(mapOf("popupKey" to "tools"), change("longPress", popup)["longPress"])
        val folder = """{"macro":[{"type":"app","id":"toolbar_folder:common"}]}"""
        assertNotNull(change("swipeUp", folder)["swipeUp"])
        assertTrue(runCatching { change("longPress", """{"popupKey":"missing"}""") }.isFailure)
        assertTrue(runCatching { change("tap", popup) }.isFailure)
        assertTrue(runCatching { change("longPress", """{"popupKey":"tools","macro":[]}""") }.isFailure)
        assertTrue(runCatching { change("swipeUp", folder.replace("common", "missing")) }.isFailure)
    }

    private fun key(vararg fields: Pair<String, Any?>) = mapOf<String, Any?>("type" to "SpaceKey") + fields
    private fun document(rows: List<List<Map<String, Any?>>> = listOf(listOf(key())), entry: String = "rime") =
        LayoutDocument(
            entries = mapOf(entry to rows, "other" to listOf(listOf(key("displayText" to "keep")))),
            heights = mapOf("other" to 40), landscapeHeights = mapOf("other" to 30),
            auxConfigs = emptyMap(), auxKeys = emptyMap())
    private fun operations(text: String) = Json.parseToJsonElement(text).jsonArray
    private fun apply(base: LayoutDocument, text: String, entry: String = "rime") = LayoutAssistantPatch.apply(base, entry, operations(text)).document
    private fun rejected(base: LayoutDocument, text: String) = assertTrue(runCatching { apply(base, text) }.isFailure)
    private fun documentWithLayer(rows: List<List<Map<String, Any?>>> = listOf(listOf(key()))): LayoutDocument =
        document(rows).let { base -> base.copy(entries = base.entries + ("rime:__layer__:数字" to listOf(listOf(key())))) }
    private fun layerMacro(target: String): Map<String, Any?> = mapOf(
        "type" to "MacroKey", "label" to "layer",
        "tap" to mapOf("macro" to listOf(mapOf("type" to "layer", "mode" to "to", "target" to target)))
    )

    @Test fun failedBatchIsAtomicAndUnrelatedEntriesAndExtensionsSurvive() {
        val base = document(listOf(listOf(key("futureField" to null, "displayText" to "old"))))
        rejected(base, """[{"type":"update_key","row":0,"column":0,"set":{"displayText":"new"}},{"type":"delete_key","row":99,"column":0}]""")
        assertEquals("old", base.entries["rime"]!![0][0]["displayText"])
        val next = apply(base, """[{"type":"update_key","row":0,"column":0,"set":{"displayText":"new"}}]""")
        assertTrue(next.entries["rime"]!![0][0].containsKey("futureField"))
        assertEquals(base.entries["other"], next.entries["other"])
        assertEquals(base.heights, next.heights)
        rejected(base, """[{"type":"update_key","row":0,"column":0,"set":{"futureField":"injected"}}]""")
    }

    @Test fun rowMarkerCanBeChangedAndInsertionDoesNotMoveItToASecondKey() {
        val base = document(listOf(listOf(key("splitRowDisabled" to true), key())))
        val inserted = apply(base, """[{"type":"insert_key","row":0,"column":0,"key":{"type":"SpaceKey"}}]""")
        assertEquals(true, inserted.entries["rime"]!![0][0]["splitRowDisabled"])
        assertFalse(inserted.entries["rime"]!![0][1].containsKey("splitRowDisabled"))
        val enabled = apply(document(), """[{"type":"update_key","row":0,"column":0,"set":{"splitRowDisabled":true}}]""")
        assertEquals(true, enabled.entries["rime"]!![0][0]["splitRowDisabled"])
        val disabled = apply(enabled, """[{"type":"update_key","row":0,"column":0,"set":{"splitRowDisabled":false}}]""")
        assertNotEquals(true, disabled.entries["rime"]!![0][0]["splitRowDisabled"])
        val removed = apply(enabled, """[{"type":"update_key","row":0,"column":0,"set":{},"remove":["splitRowDisabled"]}]""")
        assertNotEquals(true, removed.entries["rime"]!![0][0]["splitRowDisabled"])
    }

    @Test fun composeExtensionsArePreservedWhenUpdatingAnOrdinaryField() {
        val compose = mapOf("type" to "SpaceKey", "displayText" to "compose", "futureFlag" to null)
        val base = document(listOf(listOf(key("composeOverride" to compose))))
        val next = apply(base, """[{"type":"update_key","row":0,"column":0,"set":{"weight":0.4}}]""")
        assertEquals(compose, next.entries["rime"]!![0][0]["composeOverride"])
        rejected(base, """[{"type":"update_key","row":0,"column":0,"set":{"composeOverride":{"type":"SpaceKey","futureFlag":1}}}]""")
    }

    @Test fun realSplitAndShadowFieldsAreAcceptedButInventedFieldsAndMalformedActionsAreRejected() {
        val next = apply(document(), """[{"type":"update_key","row":0,"column":0,"set":{"splitAfter":true,"shadowColor":"#123","shadowColorMonet":"theme:keyShadowColor"}}]""")
        assertEquals(true, next.entries["rime"]!![0][0]["splitAfter"])
        listOf(
            """[{"type":"update_key","row":0,"column":0,"set":{"splitMergeNext":true}}]""",
            """[{"type":"update_key","row":0,"column":0,"set":{"weight":"0.3"}}]""",
            """[{"type":"insert_key","row":0,"column":1,"key":{"type":"AlphabetKey","main":" ","alt":"a"}}]""",
            """[{"type":"insert_key","row":0,"column":1,"key":{"type":"MacroKey","label":"back","tap":{"macro":[{"type":"layer","mode":"back","target":{}}]}}}]""",
            """[{"type":"insert_key","row":0,"column":1,"key":{"type":"MacroKey","label":"bad","tap":{"macro":[{"type":"not_a_step"}]}}}]""",
            """[{"type":"update_key","row":"0","column":0,"set":{"displayText":"bad"}}]""",
            """[{"type":"update_key","row":0.5,"column":0,"set":{"displayText":"bad"}}]""",
            """[{"type":"update_key","row":0,"column":0,"set":{"type":"UnknownKey"}}]"""
        ).forEach { rejected(document(), it) }
    }

    @Test fun layerTargetsResolveBareReservedAndFullNamesAndRejectUnknownLayers() {
        val base = documentWithLayer()
        listOf("数字", "__layer__:数字", "rime:__layer__:数字").forEach { target ->
            val next = apply(base, """[{"type":"insert_key","row":0,"column":1,"key":{"type":"MacroKey","label":"layer","tap":{"macro":[{"type":"layer","mode":"to","target":"$target"}]}}}]""")
            assertEquals("MacroKey", next.entries["rime"]!![0][1]["type"])
        }
        rejected(base, """[{"type":"insert_key","row":0,"column":1,"key":{"type":"MacroKey","label":"layer","tap":{"macro":[{"type":"layer","mode":"to","target":"不存在"}]}}}]""")
    }

    @Test fun appearanceOnlyUpdateKeepsExistingMacroWithBareLayerTarget() {
        val base = documentWithLayer(listOf(listOf(layerMacro("数字"))))
        val next = apply(base, """[{"type":"update_key","row":0,"column":0,"set":{"textColor":"#123456","weight":0.4}}]""")
        val updated = next.entries["rime"]!![0][0]
        assertEquals("#123456", updated["textColor"])
        assertEquals(0.4, updated["weight"] as Double, 0.0)
        assertEquals(layerMacro("数字")["tap"], updated["tap"])
    }

    @Test fun appearanceOnlyUpdateKeepsExistingMacroWithCrossBaseLayerTarget() {
        val target = "other:__layer__:数字"
        val base = document(listOf(listOf(layerMacro(target)))).let {
            it.copy(entries = it.entries + (target to listOf(listOf(key("displayText" to "layer")))))
        }
        val next = apply(base, """[{"type":"update_key","row":0,"column":0,"set":{"textColor":"#123456","weight":0.4}}]""")
        val updated = next.entries.getValue("rime")[0][0]
        assertEquals("#123456", updated["textColor"])
        assertEquals(0.4, updated["weight"] as Double, 0.0)
        assertEquals(layerMacro(target)["tap"], updated["tap"])
        assertEquals(base.entries.getValue(target), next.entries.getValue(target))
        assertEquals(base.entries.getValue("other"), next.entries.getValue("other"))
    }

    @Test fun explicitEmptyToMatchesTheProductionLayerResetWhileOslStillNeedsARealTarget() {
        val base = documentWithLayer()
        val next = apply(base, """[{"type":"insert_key","row":0,"column":1,"key":{"type":"MacroKey","label":"reset","tap":{"macro":[{"type":"layer","mode":"to","target":""}]}}}]""")
        val action = LayoutAssistantPatch.toJson(next.entries.getValue("rime")[0][1]["tap"]).jsonObject
        assertEquals(MacroStep.LayerSwitch(KeyAction.LayerSwitchMode.TO, ""), LayoutJsonUtils.parseMacroAction(action).steps.single())
        listOf(
            """{"mode":"to"}""",
            """{"mode":"to","target":" "}""",
            """{"mode":"osl","target":""}""",
            """{"mode":"osl","target":" "}""",
            """{"mode":"osl","target":"Symbol"}""",
            """{"mode":"osl","target":"missing"}""",
            """{"mode":"to","target":"rime:__variant__:split"}""",
        ).forEach { fields ->
            val step = JsonObject(Json.parseToJsonElement(fields).jsonObject + ("type" to JsonPrimitive("layer")))
            val key = mapOf("type" to "MacroKey", "label" to "invalid", "tap" to mapOf("macro" to listOf(step)))
            rejected(base, """[{"type":"insert_key","row":0,"column":1,"key":${LayoutAssistantPatch.toJson(key)}}]""")
        }
        val osl = apply(base, """[{"type":"insert_key","row":0,"column":1,"key":{"type":"MacroKey","label":"once","tap":{"macro":[{"type":"layer","mode":"osl","target":"数字"}]}}}]""")
        val once = LayoutAssistantPatch.toJson(osl.entries.getValue("rime")[0][1]["tap"]).jsonObject
        assertEquals(MacroStep.LayerSwitch(KeyAction.LayerSwitchMode.OSL, "数字"), LayoutJsonUtils.parseMacroAction(once).steps.single())
    }

    @Test fun newDynamicAppActionsNeedTheCurrentExactCanonicalPluginAndAppPair() {
        val id = "js_app:js:formatter/format"
        fun insert(candidate: String) = operations("""[{"type":"insert_key","row":0,"column":1,"key":{"type":"MacroKey","label":"app","tap":{"macro":[{"type":"app","id":"$candidate"}]}}}]""")
        val next = LayoutAssistantPatch.apply(document(), "rime", insert(id), jsAppActionIds = setOf(id)).document
        val action = LayoutAssistantPatch.toJson(next.entries.getValue("rime")[0][1]["tap"]).jsonObject
        assertEquals(MacroStep.AppAction(id), LayoutJsonUtils.parseMacroAction(action).steps.single())
        assertTrue(runCatching { LayoutAssistantPatch.apply(document(), "rime", insert(id)) }.isFailure)
        listOf("js_app:js:voice-only/format", "js_app:js:formatter/missing", "js_app:js:other/format", "format").forEach {
            assertTrue(runCatching { LayoutAssistantPatch.apply(document(), "rime", insert(it), jsAppActionIds = setOf(id)) }.isFailure)
        }
        listOf("js_app:formatter/format", "js_app:js:formatter/format/extra", "js_app:js:formatter/bad app").forEach {
            assertTrue(runCatching { LayoutAssistantPatch.apply(document(), "rime", insert(it), jsAppActionIds = setOf(it)) }.isFailure)
        }
        for (actionId in listOf("settings_about", "emoji")) {
            val result = LayoutAssistantPatch.apply(document(), "rime", insert(actionId))
            assertEquals(2, result.document.entries.getValue("rime")[0].size)
        }
    }

    @Test fun unchangedUnknownActionsSurviveAppearanceChangesInTheirOriginalFieldsAndComposeOverride() {
        val unknown = mapOf("macro" to listOf(mapOf("type" to "future_action", "payload" to "keep")))
        val missingApp = mapOf("macro" to listOf(mapOf("type" to "app", "id" to "js_app:js:removed/tool")))
        val original = mapOf("type" to "MacroKey", "label" to "legacy", "tap" to unknown, "swipeUp" to missingApp,
            "composeOverride" to mapOf("label" to "composing", "tap" to missingApp, "futureField" to null))
        val base = document(listOf(listOf(original)))
        val next = apply(base, """[{"type":"update_key","row":0,"column":0,"set":{"label":"renamed","backgroundColor":"#123456","composeOverride":{"label":"composing renamed","tap":{"macro":[{"type":"app","id":"js_app:js:removed/tool"}]}}}}]""")
        val updated = next.entries.getValue("rime")[0][0]
        assertEquals(unknown, updated["tap"])
        assertEquals(missingApp, updated["swipeUp"])
        val compose = updated["composeOverride"] as Map<*, *>
        assertEquals(missingApp, compose["tap"])
        assertTrue(compose.containsKey("futureField"))
        val replacement = LayoutAssistantPatch.toJson(original + ("label" to "row renamed"))
        val replaced = apply(base, """[{"type":"replace_row","row":0,"keys":[$replacement]}]""")
        assertEquals(unknown, replaced.entries.getValue("rime")[0][0]["tap"])
        assertEquals("legacy", base.entries.getValue("rime")[0][0]["label"])
    }

    @Test fun unknownOldActionsCannotBeCopiedSwappedOrChangedUnderTheAppearanceException() {
        fun legacy(value: String) = mapOf("type" to "MacroKey", "label" to value,
            "tap" to mapOf("macro" to listOf(mapOf("type" to "future_action", "payload" to value))))
        val first = legacy("first"); val second = legacy("second")
        val base = document(listOf(listOf(first, second)))
        val firstJson = LayoutAssistantPatch.toJson(first); val secondJson = LayoutAssistantPatch.toJson(second)
        val tap = LayoutAssistantPatch.toJson(first["tap"])
        listOf(
            """[{"type":"insert_key","row":0,"column":2,"key":$firstJson}]""",
            """[{"type":"insert_row","row":1,"keys":[$firstJson]}]""",
            """[{"type":"replace_row","row":0,"keys":[$secondJson,$firstJson]}]""",
            """[{"type":"replace_rows","rows":[[$secondJson,$firstJson]]}]""",
            """[{"type":"update_key","row":0,"column":1,"set":{"tap":$tap}}]""",
            """[{"type":"update_key","row":0,"column":0,"set":{"swipeUp":$tap}}]""",
            """[{"type":"update_key","row":0,"column":0,"set":{"composeOverride":{"label":"copy","tap":$tap}}}]""",
        ).forEach { rejected(base, it) }
        val valid = apply(base, """[{"type":"update_key","row":0,"column":0,"set":{"tap":{"macro":[{"type":"app","id":"settings_about"}]}}}]""")
        assertNotEquals(first["tap"], valid.entries.getValue("rime")[0][0]["tap"])
        val moved = apply(base, """[{"type":"move_key","fromRow":0,"fromColumn":0,"toRow":0,"toColumn":1},{"type":"update_key","row":0,"column":1,"set":{"label":"moved legacy"}}]""")
        assertEquals(first["tap"], moved.entries.getValue("rime")[0][1]["tap"])
        assertEquals(listOf(first, second), base.entries.getValue("rime")[0])
    }

    @Test fun everyOperationMustLeaveNonemptyRowsAndMoveUsesThePostRemovalIndex() {
        rejected(document(), """[{"type":"delete_key","row":0,"column":0},{"type":"insert_key","row":0,"column":0,"key":{"type":"SpaceKey"}}]""")
        rejected(document(), """[{"type":"delete_row","row":0},{"type":"insert_row","row":0,"keys":[{"type":"SpaceKey"}]}]""")
        val base = document(listOf(listOf(key("displayText" to "a"), key("displayText" to "b"), key("displayText" to "c"))))
        val next = apply(base, """[{"type":"move_key","fromRow":0,"fromColumn":0,"toRow":0,"toColumn":2}]""")
        assertEquals(listOf("b", "c", "a"), next.entries["rime"]!![0].map { it["displayText"] })
        assertEquals("a", base.entries["rime"]!![0][0]["displayText"])
    }

    @Test fun splitHeightUsesItsSavedMetadataOwnerAndTextEditorRejectsUnsupportedKeyTypes() {
        val entry = "rime:__layer__:number:__variant__:split"
        val base = document(entry = entry)
        val next = apply(base, """[{"type":"set_height","orientation":"landscape","value":35}]""", entry)
        assertEquals(35, next.landscapeHeights["rime:__layer__:number"])
        assertFalse(next.landscapeHeights.containsKey(entry))
        val invalid = operations("""[{"type":"insert_key","row":0,"column":1,"key":{"type":"StickyModifierKey","modifier":"ctrl"}}]""")
        assertTrue(runCatching { LayoutAssistantPatch.apply(document(), "rime", invalid, isTextEditingLayout = true) }.isFailure)
    }

    @Test fun candidateOverridesUseOneOwnerAndCanRestoreInheritanceWithoutABar() {
        val owner = "rime:九键"
        val entry = "$owner:__variant__:split"
        val base = document(entry = entry).copy(filterModes = mapOf("rime" to CandidateFilterMode.STROKE))
        fun set(doc: LayoutDocument, value: String) = apply(doc,
            """[{"type":"set_candidate_filter_mode","value":$value}]""", entry)
        val explicit = set(base, "\"pinyin\"")
        assertEquals(CandidateFilterMode.PINYIN, explicit.filterModes[owner])
        assertFalse(entry in explicit.filterModes)
        assertTrue(explicit.auxConfigs.isEmpty())
        assertEquals(base, set(explicit, "null"))
        val bar = apply(explicit, """[{"type":"set_aux_bar","position":"left"}]""", entry)
        assertEquals(CandidateFilterMode.STROKE, set(bar, "null").auxConfigs.getValue(owner)!!.filterMode)
        for (value in listOf("\"unknown\"", "\"STROKE\"", "false", "1")) {
            assertTrue(runCatching { set(base, value) }.isFailure)
        }
        rejected(document(), """[{"type":"set_candidate_filter_mode"}]""")
        rejected(document(), """[{"type":"set_candidate_filter_mode","value":"pinyin","owner":"other"}]""")
    }

    @Test fun letterOverridesAreCaseSensitiveAndSharedMembersUseTheRuntimeContract() {
        fun insert(key: String) = """[{"type":"insert_key","row":0,"column":1,"key":$key}]"""
        for (letter in 'a'..'z') {
            val slot = "keys.letter.lowercase.$letter"
            val op = insert("""{"type":"AlphabetKey","main":"$letter","iconSlot":"$slot","composeOverride":{"main":"$letter","iconSlot":"keys.letter.$letter"}}""")
            val key = apply(document(), op).entries.getValue("rime")[0][1]
            val parsed = LayoutJsonUtils.parseKeyJson(LayoutAssistantPatch.toJson(key).jsonObject)!!
            assertEquals(slot, parsed.iconSlot)
            assertEquals("keys.letter.$letter", parsed.composeOverride!!.iconSlot)
        }
        listOf("keys.letter.lowercase.A", "keys.letter.lowercase.aa", "keys.letter.A").forEach {
            rejected(document(), insert("""{"type":"AlphabetKey","main":"a","iconSlot":"$it"}"""))
        }
        val shared = """{"type":"MacroKey","sharedLetters":["A","b"]}"""
        assertEquals(listOf("A", "b"), apply(document(), insert(shared)).entries.getValue("rime")[0][1]["sharedLetters"])
        rejected(document(), insert(shared.replace("\"b\"", "\"a\"")))
        rejected(document(), insert(shared.replace("MacroKey", "SpaceKey")))
    }

    @Test fun reservedNamesAreNotSchemaAliasesButFallbackAndLegacyLabelsSurvive() {
        fun edit(labels: String) = """[{"type":"update_key","row":0,"column":0,"set":{"displayText":$labels}}]"""
        val labels = """{"default":"A","":"a","九键":"横","wanxiang_t9":"一"}"""
        val key = apply(document(), edit(labels)).entries.getValue("rime")[0][0]
        val map = LayoutAssistantPatch.toJson(key["displayText"])
        assertEquals("一", LayoutJsonUtils.resolveDisplayText(map, "wanxiang_t9", "九键", "", "?"))
        assertEquals("横", LayoutJsonUtils.resolveDisplayText(map, "", "九键", "", "?"))
        for (name in listOf("__meta__", "__variant__:split", "__proto__", "constructor", "@builtin", "bad/name")) {
            rejected(document(), edit("""{"$name":"bad"}"""))
        }
        val old = key("displayText" to mapOf("__legacy" to "old"), "iconSlot" to "keys.letter.custom")
        val updated = apply(document(listOf(listOf(old))), """[{"type":"update_key","row":0,"column":0,"set":{"weight":0.4}}]""")
        assertEquals(old + ("weight" to 0.4), updated.entries.getValue("rime")[0][0])
    }

    private fun barred() = document().copy(auxConfigs = mapOf("rime" to AuxBarConfig(AuxBarPosition.Top, 15f)))

    @Test fun auxBarKeysNeedAConfiguredBarAndStayOneDimensional() {
        val base = barred()
        val next = apply(base, """[{"type":"set_aux_keys","keys":[{"type":"SpaceKey","displayText":"a"},{"type":"ReturnKey"}]}]""")
        assertEquals(2, next.auxKeys.getValue("rime").size)
        assertEquals("a", next.auxKeys.getValue("rime")[0]["displayText"])
        assertTrue(base.auxKeys.isEmpty())
        val inserted = apply(base.copy(auxKeys = next.auxKeys), """[{"type":"insert_aux_key","index":1,"key":{"type":"CommaKey"}}]""")
        assertEquals(listOf("SpaceKey", "CommaKey", "ReturnKey"), inserted.auxKeys.getValue("rime").map { it["type"] })
        val deleted = apply(inserted, """[{"type":"delete_aux_key","index":1}]""")
        assertEquals(listOf("SpaceKey", "ReturnKey"), deleted.auxKeys.getValue("rime").map { it["type"] })
        rejected(document(), """[{"type":"set_aux_keys","keys":[{"type":"SpaceKey"}]}]""")
        rejected(document(), """[{"type":"insert_aux_key","index":0,"key":{"type":"SpaceKey"}}]""")
        rejected(base.copy(auxKeys = mapOf("rime" to listOf(key()))), """[{"type":"delete_aux_key","index":0}]""")
        rejected(base, """[{"type":"set_aux_keys","keys":[]}]""")
        rejected(base, """[{"type":"set_aux_keys","keys":[{"type":"SpaceKey","unknown":"x"}]}]""")
        rejected(base, """[{"type":"insert_aux_key","index":99,"key":{"type":"SpaceKey"}}]""")
        rejected(base, """[{"type":"set_aux_keys","row":0,"keys":[{"type":"SpaceKey"}]}]""")
    }

    @Test fun auxBarConfigurationCreatesUpdatesAndClearsTheSavedOwner() {
        val created = apply(document(), """[{"type":"set_aux_bar","position":"bottom","sizePercent":22,"tabVisibleCount":4.5}]""")
        assertEquals(AuxBarPosition.Bottom, created.auxConfigs.getValue("rime")!!.position)
        assertEquals(22f, created.auxConfigs.getValue("rime")!!.sizePercent)
        assertEquals(4.5f, created.auxConfigs.getValue("rime")!!.tabVisibleCount)
        val kept = apply(created, """[{"type":"set_aux_bar","position":"right"}]""")
        assertEquals(AuxBarPosition.Right, kept.auxConfigs.getValue("rime")!!.position)
        assertEquals(22f, kept.auxConfigs.getValue("rime")!!.sizePercent)
        rejected(created, """[{"type":"set_aux_bar","position":"top","pinLastKey":true}]""")
        assertNull(apply(created, """[{"type":"set_aux_bar","clear":true}]""").auxConfigs["rime"])
        rejected(created, """[{"type":"set_aux_bar"}]""")
        rejected(created, """[{"type":"set_aux_bar","clear":true,"position":"top"}]""")
    }

    @Test fun auxBarClearKeepsTheInheritanceMarkerForSublayouts() {
        val entry = "rime:__layer__:number:__variant__:split"
        val owner = "rime:__layer__:number"
        val base = document(entry = entry).copy(
            auxConfigs = mapOf(owner to AuxBarConfig(AuxBarPosition.Left, 15f)),
            auxKeys = mapOf(owner to listOf(key())))
        val cleared = apply(base, """[{"type":"set_aux_bar","clear":true}]""", entry)
        assertTrue(cleared.auxConfigs.containsKey(owner))
        assertNull(cleared.auxConfigs[owner])
        assertFalse(cleared.auxKeys.containsKey(owner))
        assertEquals(AuxBarPosition.Left, base.auxConfigs.getValue(owner)!!.position)
    }
}
