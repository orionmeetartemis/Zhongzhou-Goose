/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.content.Context
import android.content.SharedPreferences
import com.dokar.quickjs.QuickJs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.fcitx.fcitx5.android.utils.appContext

/** Persistent JSON values owned by one stable plugin ID, with per-key and per-plugin limits. */
internal object JsPluginStorage {
    private const val PREFS_NAME = "js_plugin_storage"
    private const val PREFIX = "p:"
    const val MAX_KEY_LENGTH = 64
    const val MAX_VALUE_LENGTH = 16_384
    const val MAX_PLUGIN_BYTES = 1024 * 1024
    const val MAX_PLUGIN_KEYS = 256
    private val lock = Any()

    private fun prefs(context: Context = appContext): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun prefix(pluginId: String): String {
        require(pluginId.isNotBlank() && pluginId.length <= 128) { "Invalid plugin storage owner" }
        return PREFIX + pluginId.length + ":" + pluginId + ":"
    }

    private fun checkedKey(pluginId: String, key: String): String {
        val ownerPrefix = prefix(pluginId)
        require(key.length <= MAX_KEY_LENGTH) { "Plugin storage key exceeds its limit" }
        return ownerPrefix + key
    }

    fun get(pluginId: String, key: String, context: Context = appContext): String? =
        synchronized(lock) { prefs(context).getString(checkedKey(pluginId, key), null) }

    /** [json] must be a complete JSON value, exactly as produced by JSON.stringify. */
    fun set(pluginId: String, key: String, json: String, context: Context = appContext) {
        val ownerPrefix = prefix(pluginId)
        val fullKey = checkedKey(pluginId, key)
        val valueBytes = json.toByteArray(Charsets.UTF_8).size
        val element = Json.parseToJsonElement(json)
        // foxy measures the raw string a plugin hands over, so the per-value limit applies to
        // the plugin-visible value: a string is measured by its own UTF-16 length, not by the
        // quotes and escapes JSON.stringify adds around it. A plugin string of exactly 16,384
        // units fits, matching the reference host; other JSON values use their encoded length.
        val measured = (element as? JsonPrimitive)?.takeIf { it.isString }?.content?.length ?: json.length
        require(measured <= MAX_VALUE_LENGTH) { "Plugin storage value exceeds its limit" }
        synchronized(lock) {
            val preferences = prefs(context)
            val entries = preferences.all.entries.filter { it.key.startsWith(ownerPrefix) && it.value is String }
            val old = preferences.getString(fullKey, null)
            val countAfterWrite = entries.size + if (old == null) 1 else 0
            require(countAfterWrite <= MAX_PLUGIN_KEYS) { "Plugin storage has too many keys" }
            val currentBytes = entries.sumOf { (storedKey, storedValue) ->
                storedKey.removePrefix(ownerPrefix).toByteArray(Charsets.UTF_8).size +
                    (storedValue as String).toByteArray(Charsets.UTF_8).size
            }
            val keyBytes = key.toByteArray(Charsets.UTF_8).size
            val oldBytes = if (old == null) 0 else keyBytes + old.toByteArray(Charsets.UTF_8).size
            val newBytes = keyBytes + valueBytes
            require(currentBytes - oldBytes + newBytes <= MAX_PLUGIN_BYTES) {
                "Plugin storage exceeds its limit"
            }
            commitString(preferences, fullKey, json)
        }
    }

    fun remove(pluginId: String, key: String, context: Context = appContext): Boolean = synchronized(lock) {
        val preferences = prefs(context)
        val fullKey = checkedKey(pluginId, key)
        if (!preferences.contains(fullKey)) return@synchronized false
        commitString(preferences, fullKey, null)
        true
    }

    /** Remove all runtime values when the owning plugin is uninstalled. */
    fun delete(pluginId: String, context: Context = appContext): Boolean = synchronized(lock) {
        val ownerPrefix = prefix(pluginId)
        val preferences = prefs(context)
        val entries = preferences.all.filterKeys { it.startsWith(ownerPrefix) }
        if (entries.isEmpty()) return@synchronized true
        val editor = preferences.edit()
        entries.keys.forEach(editor::remove)
        if (runCatching { editor.commit() }.getOrDefault(false)) return@synchronized true
        val rollback = preferences.edit()
        entries.forEach { (key, value) -> restoreEntry(rollback, key, value) }
        check(runCatching { rollback.commit() }.getOrDefault(false)) { "Plugin storage rollback failed" }
        false
    }

    private fun commitString(preferences: SharedPreferences, key: String, value: String?) {
        val previous = preferences.getString(key, null)
        val editor = preferences.edit()
        if (value == null) editor.remove(key) else editor.putString(key, value)
        if (runCatching { editor.commit() }.getOrDefault(false)) return
        val rollback = preferences.edit()
        if (previous == null) rollback.remove(key) else rollback.putString(key, previous)
        check(runCatching { rollback.commit() }.getOrDefault(false)) { "Plugin storage rollback failed" }
        error("Plugin storage write failed")
    }

    private fun restoreEntry(editor: SharedPreferences.Editor, key: String, value: Any?) {
        when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            else -> error("Unsupported plugin storage value")
        }
    }

    private inline fun <T> withCurrent(currentLock: Any?, ensureCurrent: () -> Unit, operation: () -> T): T {
        if (currentLock == null) {
            ensureCurrent()
            return operation()
        }
        return synchronized(currentLock) {
            ensureCurrent()
            operation()
        }
    }

    /** Install persistent storage for the foreground App that owns this stable plugin ID. */
    fun install(engine: QuickJs, pluginId: String, ensureCurrent: () -> Unit = {}, currentLock: Any? = null) {
        engine.hostFunction("__n_storageGet") { args ->
            val key = args.getOrNull(0)?.toString().orEmpty()
            withCurrent(currentLock, ensureCurrent) { get(pluginId, key) }
        }
        engine.hostFunction("__n_storageSet") { args ->
            val key = args.getOrNull(0)?.toString().orEmpty()
            val value = args.getOrNull(1)?.toString() ?: error("Missing plugin storage value")
            withCurrent(currentLock, ensureCurrent) { set(pluginId, key, value) }
            null
        }
        engine.hostFunction("__n_storageRemove") { args ->
            val key = args.getOrNull(0)?.toString().orEmpty()
            withCurrent(currentLock, ensureCurrent) { remove(pluginId, key) }
        }
    }
}
