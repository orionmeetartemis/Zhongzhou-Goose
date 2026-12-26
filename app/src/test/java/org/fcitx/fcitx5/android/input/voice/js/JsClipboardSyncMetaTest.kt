/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsClipboardSyncMetaTest {
    private val settings = setOf("profile1_enabled", "profile1_backend", "profile1_endpoint")
    private val valid = """
        {
          "id":"default",
          "label":"Clipboard sync",
          "permissions":["clipboard.read","clipboard.write","network.request","network.lan","media.read"],
          "endpointSettings":[{
            "key":"profile1_endpoint",
            "activeWhen":{"all":[
              {"key":"profile1_enabled","value":"true"},
              {"key":"profile1_backend","value":"syncclipboard"}
            ]}
          }],
          "callbacks":{"onStart":true,"onLocalEntry":true,"onTick":true,"onRemoteDeleted":true,"onStop":true}
        }
    """.trimIndent()

    @Test
    fun parsesBoundedDeclarationAndReferences() {
        val parsed = JsClipboardSyncMeta.parse(valid, settings)
        assertNotNull(parsed)
        assertEquals("default", parsed!!.id)
        assertEquals(setOf("clipboard.read", "clipboard.write", "network.request", "network.lan", "media.read", "background.task"), parsed.permissions)
        assertEquals(setOf("background.task"), parsed.inferredPermissions)
        assertEquals("profile1_endpoint", parsed.endpointSettings.single().key)
        assertEquals(setOf("onStart", "onLocalEntry", "onTick", "onRemoteDeleted", "onStop"), parsed.callbacks)
    }

    @Test
    fun rejectsUnknownOrDuplicatePermissions() {
        val unknown = valid.replace("media.read", "clipboard.snoop")
        assertNull(JsClipboardSyncMeta.parse(unknown, settings))
        val duplicate = valid.replace("\"network.lan\",\"media.read\"", "\"network.lan\",\"network.lan\"")
        assertNull(JsClipboardSyncMeta.parse(duplicate, settings))
    }

    @Test
    fun inferredTimerRequestIsNotSerializedAsAnExplicitScriptPermission() {
        val parsed = requireNotNull(JsClipboardSyncMeta.parse(valid, settings))
        val permissions = parsed.toJsonObject()["permissions"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
        assertFalse("background.task" in permissions)
        val explicit = requireNotNull(JsClipboardSyncMeta.parse(
            valid.replace("\"media.read\"", "\"media.read\",\"background.task\""), settings,
        ))
        assertTrue(explicit.inferredPermissions.isEmpty())
    }

    @Test
    fun stringAndKeyOnlyEndpointsAllowOnlyExplicitDeclaredSettings() {
        val root = Json.parseToJsonElement(valid).jsonObject
        val endpoints = Json.parseToJsonElement("""["profile1_endpoint", {"key":"profile1_enabled"}]""")
        val value = JsonObject(root + ("endpointSettings" to endpoints)).toString()
        val meta = requireNotNull(JsClipboardSyncMeta.parse(value, settings))
        val policy = JsClipboardSyncEndpointPolicy(meta, mapOf(
            "profile1_endpoint" to "https://sync.example/path", "profile1_backend" to "https://other.example/",
        ))
        assertEquals(setOf("sync.example"), policy.hosts)
        assertEquals(meta, JsClipboardSyncMeta.parse(meta.toJsonObject().toString(), settings))
        assertNull(JsClipboardSyncMeta.parse(value.replace("profile1_endpoint", "missing"), settings))
    }

    @Test
    fun rejectsUndeclaredSettingReferencesAndDuplicateKeys() {
        val undeclaredCondition = valid.replace("profile1_enabled", "missing_enabled")
        assertNull(JsClipboardSyncMeta.parse(undeclaredCondition, settings))
        val undeclaredEndpoint = valid.replace("profile1_endpoint", "missing_endpoint")
        assertNull(JsClipboardSyncMeta.parse(undeclaredEndpoint, settings))
        val root = Json.parseToJsonElement(valid).jsonObject
        val endpoint = root.getValue("endpointSettings").jsonArray.single()
        val duplicate = JsonObject(root + ("endpointSettings" to JsonArray(listOf(endpoint, endpoint)))).toString()
        assertNull(JsClipboardSyncMeta.parse(duplicate, settings))
    }

    @Test
    fun requiresEntryOrManagedLifecycleAndValidConditionTrees() {
        assertNotNull(JsClipboardSyncMeta.parse(valid.replace(",\"onStop\":true", ""), settings))
        val noEntry = valid.replace(",\"onLocalEntry\":true", "")
        assertNull(JsClipboardSyncMeta.parse(noEntry.replace(",\"onStop\":true", ""), settings))
        val malformed = valid.replace("\"profile1_backend\",\"value\":\"syncclipboard\"", "\"missing\",\"value\":\"syncclipboard\"")
        assertNull(JsClipboardSyncMeta.parse(malformed, settings))
        val nonString = valid.replace("\"value\":\"true\"", "\"value\":true")
        assertNull(JsClipboardSyncMeta.parse(nonString, settings))
    }

    @Test
    fun rejectsMoreThanBoundedEndpointSettings() {
        val root = Json.parseToJsonElement(valid).toString()
        val repeated = (1..129).joinToString(",") {
            "{\"key\":\"profile1_endpoint\",\"activeWhen\":{\"key\":\"profile1_enabled\",\"value\":\"true\"}}"
        }
        val oversized = root.replace(Regex("\\[.*]"), "[$repeated]")
        assertNull(JsClipboardSyncMeta.parse(oversized, settings))
    }
}
