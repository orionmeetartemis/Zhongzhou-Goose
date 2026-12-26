/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Strict, inert description of a Foxy persistent clipboard-sync registration. */
internal data class JsClipboardSyncMeta(
    val id: String,
    val label: String,
    val permissions: Set<String>,
    val endpointSettings: List<JsClipboardSyncEndpointSetting>,
    val callbacks: Set<String>,
    /** Host-inferred requests, not grants; preserved separately for declaration provenance. */
    val inferredPermissions: Set<String> = emptySet(),
) {
    companion object {
        private val ID_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
        private val KEY_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
        private const val MAX_PERMISSIONS = 16
        private const val MAX_REGISTRATIONS = 8
        const val MAX_DECLARED_SETTINGS = 512
        private const val MAX_ENDPOINT_SETTINGS = 128
        private const val MAX_CONDITION_DEPTH = 8
        private const val MAX_CONDITION_NODES = 128
        private val PERMISSIONS = setOf(
            "clipboard.read", "clipboard.write", "network.request", "network.lan",
            "media.read", "background.task",
        )
        private val CALLBACKS = setOf("onStart", "onLocalEntry", "onTick", "onRemoteDeleted", "onStop")

        /**
         * Parse only metadata emitted by the host prelude. Every setting reference must resolve to
         * a declared configure() field so a typo cannot silently bypass the settings UI.
         */
        fun parse(json: String, declaredSettings: Set<String>): JsClipboardSyncMeta? =
            runCatching { parseUnchecked(json, declaredSettings) }.getOrNull()

        fun parseList(json: String, declaredSettings: Set<String>): List<JsClipboardSyncMeta>? = runCatching {
            val array = Json.parseToJsonElement(json).jsonArray
            require(array.size <= MAX_REGISTRATIONS)
            val values = array.map { element ->
                parse(element.toString(), declaredSettings) ?: error("Invalid sync registration")
            }
            require(values.map(JsClipboardSyncMeta::id).distinct().size == values.size)
            values
        }.getOrNull()
        private fun parseUnchecked(json: String, declaredSettings: Set<String>): JsClipboardSyncMeta {
            require(declaredSettings.size <= MAX_DECLARED_SETTINGS)
            val root = Json.parseToJsonElement(json).jsonObject
            require(root.keys == setOf("id", "label", "permissions", "endpointSettings", "callbacks"))
            val id = root["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(ID_PATTERN.matches(id))
            val label = root["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            require(label.isNotEmpty() && label.length <= 256)

            val permissionArray = root["permissions"] as? JsonArray ?: error("Missing permissions")
            require(permissionArray.size <= MAX_PERMISSIONS)
            val permissions = permissionArray.map {
                (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.contentOrNull
                    ?: error("Invalid permission")
            }
            require(permissions.distinct().size == permissions.size)
            require(permissions.all(PERMISSIONS::contains))

            val endpointArray = root["endpointSettings"] as? JsonArray ?: error("Missing endpoint settings")
            require(endpointArray.size <= MAX_ENDPOINT_SETTINGS)
            val settings = endpointArray.map { element ->
                val item = when (element) {
                    is JsonPrimitive -> JsonObject(mapOf("key" to element))
                    is JsonObject -> element
                    else -> error("Invalid endpoint setting")
                }
                require(item.keys.all { it == "key" || it == "activeWhen" })
                val key = item.getValue("key").jsonPrimitive.also { require(it.isString) }.content
                require(KEY_PATTERN.matches(key) && key in declaredSettings)
                val activeWhen = item["activeWhen"]?.jsonObject
                if (activeWhen != null) require(validCondition(activeWhen, declaredSettings))
                JsClipboardSyncEndpointSetting(key, activeWhen)
            }
            require(settings.map(JsClipboardSyncEndpointSetting::key).distinct().size == settings.size)

            val callbackObject = root["callbacks"] as? JsonObject ?: error("Missing callbacks")
            require(callbackObject.keys.all(CALLBACKS::contains))
            val callbacks = callbackObject.mapNotNull { (name, value) ->
                val enabled = (value as? JsonPrimitive)?.takeUnless(JsonPrimitive::isString)?.booleanOrNull
                    ?: error("Invalid callback declaration")
                name.takeIf { enabled }
            }.toSet()
            // Also accept existing providers with a managed start/stop pair and no local input.
            require("onLocalEntry" in callbacks || ("onStart" in callbacks && "onStop" in callbacks))

            // Foxy 947's clipboard-sync.js registers onTick and starts background.every in
            // onStart, but omits background.task. Treat declaring onTick as a request for
            // host-scheduled work. This is intentionally a callback-based policy, not source
            // regex matching or a plugin-ID exemption. The existing permission screen displays
            // this effective set, and Store still requires fresh source-bound user approval.
            val inferred = if ("onTick" in callbacks && "background.task" !in permissions)
                setOf("background.task") else emptySet()
            return JsClipboardSyncMeta(id, label, permissions.toSet() + inferred, settings, callbacks, inferred)
        }

        private fun validCondition(root: JsonObject, declaredSettings: Set<String>): Boolean {
            var nodes = 0
            fun visit(condition: JsonObject, depth: Int): Boolean {
                nodes++
                if (depth > MAX_CONDITION_DEPTH || nodes > MAX_CONDITION_NODES) return false
                val keyElement = condition["key"]
                if (keyElement != null) {
                    if (condition.keys != setOf("key", "value")) return false
                    val key = (keyElement as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.contentOrNull ?: return false
                    val value = (condition["value"] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString) ?: return false
                    return key in declaredSettings && value.content.length <= 512
                }
                if (condition.keys.any { it != "all" && it != "any" } || condition.isEmpty()) return false
                return listOf("all", "any").all { operator ->
                    val raw = condition[operator] ?: return@all true
                    val children = raw as? JsonArray ?: return@all false
                    children.isNotEmpty() && children.size <= 64 && children.all { child ->
                        (child as? JsonObject)?.let { visit(it, depth + 1) } == true
                    }
                }
            }
            return visit(root, 0)
        }
    }
}

internal fun JsClipboardSyncMeta.toJsonObject(): JsonObject = buildJsonObject {
    put("id", id)
    put("label", label)
    // Persist the original declaration, not a claim that the script explicitly requested the
    // inferred permission. Parsing recomputes the same effective requests from callbacks.
    put("permissions", buildJsonArray { (permissions - inferredPermissions).sorted().forEach { add(JsonPrimitive(it)) } })
    put("endpointSettings", buildJsonArray {
        endpointSettings.forEach { setting ->
            add(buildJsonObject {
                put("key", setting.key)
                setting.activeWhen?.let { put("activeWhen", it) }
            })
        }
    })
    put("callbacks", buildJsonObject {
        listOf("onStart", "onLocalEntry", "onTick", "onRemoteDeleted", "onStop").forEach { name ->
            put(name, name in callbacks)
        }
    })
}

internal data class JsClipboardSyncEndpointSetting(
    val key: String,
    val activeWhen: JsonObject?,
)
