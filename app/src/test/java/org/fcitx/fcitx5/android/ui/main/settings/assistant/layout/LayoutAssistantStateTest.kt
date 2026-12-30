/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.layout

import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDocument
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutEditTarget
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorKeyPosition
import org.junit.Assert.*
import org.junit.Test

class LayoutAssistantStateTest {
    private val rows = listOf(listOf(mapOf<String, Any?>("type" to "SpaceKey")))
    private val document = LayoutDocument(mapOf("rime" to rows, "other" to rows), emptyMap(), emptyMap(), emptyMap(), emptyMap())
    private fun state() = LayoutAssistantState("profile", "rime", LayoutEditTarget("rime", "schema", false),
        EditorKeyPosition(0, 0), "portrait", false, document)

    @Test fun fullDocumentAndAllEditingContextParticipateInTheSourceAndFingerprint() {
        val source = state()
        listOf(source.copy(profile = "other"), source.copy(entryKey = "other"),
            source.copy(target = source.target.copy(subMode = "layer")), source.copy(target = source.target.copy(split = true)),
            source.copy(selectedKey = null), source.copy(orientation = "landscape"), source.copy(composing = true),
            source.copy(textEditing = true), source.copy(document = document.copy(heights = mapOf("other" to 20))),
            source.copy(document = document.copy(entries = document.entries + ("other" to listOf(listOf(mapOf("type" to "CapsKey"))))))
        ).forEach { assertFalse(source.sameSource(it)); assertNotEquals(source.fingerprint(), it.fingerprint()) }
        assertTrue(source.sameSource(state()))
        assertEquals(64, source.fingerprint().length)
    }

    @Test fun noneAuxiliaryConfigIsDisabledAndAllExtensionsParticipateInTheFingerprint() {
        val none = Json.parseToJsonElement("""{"position":"none","vendor":{"value":9007199254740993}}""").jsonObject
        val config = org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig(
            org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition.Top, 0f, disabledJson = none)
        val source = state().copy(document = document.copy(auxConfigs = mapOf("rime" to config)))
        val meta = source.context().getValue("metadata").jsonObject
        assertTrue(meta.getValue("auxBarDisabled").jsonPrimitive.boolean)
        assertEquals(JsonNull, meta["auxConfig"])
        val changed = source.copy(document = source.document.copy(auxConfigs = mapOf("rime" to config.copy(
            disabledJson = Json.parseToJsonElement("""{"position":"none","vendor":{"value":9007199254740994}}""").jsonObject))))
        assertNotEquals(source.fingerprint(), changed.fingerprint())
    }

    @Test fun contextContainsActualEntrySelectionOrientationAndSavedHeightOwner() {
        val entry = "rime:__layer__:number:__variant__:split"
        val source = state().copy(entryKey = entry, target = LayoutEditTarget("rime", "__layer__:number", true),
            document = document.copy(entries = document.entries + (entry to rows), heights = mapOf("rime:__layer__:number" to 32)))
        val context = source.context()
        assertEquals(entry, context.getValue("entryKey").jsonPrimitive.content)
        assertEquals("split", context.getValue("variant").jsonPrimitive.content)
        assertEquals(0, context.getValue("selectedKey").jsonObject.getValue("column").jsonPrimitive.int)
        assertEquals("rime:__layer__:number", context.getValue("metadata").jsonObject.getValue("heightOwner").jsonPrimitive.content)
        assertEquals(32, context.getValue("metadata").jsonObject.getValue("height").jsonPrimitive.int)
    }
}
