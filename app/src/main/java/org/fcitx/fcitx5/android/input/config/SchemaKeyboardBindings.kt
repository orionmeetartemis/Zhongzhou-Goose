/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.config

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.DirectRimeInputMethodEntryCache
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import java.util.Collections

/** Optional overrides keyed by Rime schema ID. A missing entry follows the global profile. */
internal object SchemaKeyboardBindings {
    private data class Snapshot(val raw: String, val entries: Map<String, String>) {
        val profiles: Set<String> = Collections.unmodifiableSet(entries.values.toSet())
    }

    private val preference get() = AppPrefs.getInstance().keyboard.schemaKeyboardBindings
    private val empty = Snapshot("", emptyMap())
    @Volatile private var cached = empty

    fun profile(schemaId: String): String? = snapshot().entries[schemaId]

    fun profiles(): Set<String> = snapshot().profiles

    /** A detached view for the explicit layout-only export; never expose the mutable cache. */
    fun bindings(): Map<String, String> = snapshot().entries.toMap()

    fun usingProfile(profile: String): List<String> = snapshot().entries.filterValues { it == profile }.keys.sorted()

    /** The ASCII submode has no schema in its icon, but still belongs to the same Rime schema. */
    fun boundProfile(entry: InputMethodEntry?, passwordDefaultLayout: Boolean): String? {
        if (passwordDefaultLayout || entry?.uniqueName != DirectRimeInputMethodEntryCache.IME_ID ||
            ConfigProviders.provider !== DefaultConfigProvider || FcitxApplication.getInstance().isDirectBootMode
        ) return null
        val schema = entry.schemaId.ifEmpty {
            val icon = entry.subMode.icon
            if (icon.startsWith("fcitx-rime:")) icon.removePrefix("fcitx-rime:") else ""
        }
        return if (schema.isEmpty()) null else profile(schema)
    }

    @Synchronized
    fun bind(schemaId: String, profile: String?) {
        require(validSchemaId(schemaId))
        require(profile == null || validProfile(profile))
        val current = snapshot().entries
        if (current[schemaId] == profile) return
        val next = current.toMutableMap()
        if (profile == null) next.remove(schemaId) else next[schemaId] = profile
        save(next)
    }

    /** Called only after the editor successfully renames or removes the profile on disk. */
    @Synchronized
    fun replaceProfile(previous: String, replacement: String?) {
        require(replacement == null || validProfile(replacement))
        val current = snapshot()
        if (previous == replacement || previous !in current.profiles) return
        val next = if (replacement == null) current.entries.filterValues { it != previous }
        else current.entries.mapValues { (_, value) -> if (value == previous) replacement else value }
        save(next)
    }

    private fun save(entries: Map<String, String>) {
        preference.setValue(if (entries.isEmpty()) "" else Json.encodeToString<Map<String, String>>(entries.toSortedMap()))
    }

    private fun snapshot(): Snapshot {
        if (!AppPrefs.isInitialized()) return empty
        // Also notice preference restores performed outside this object. Never repair on read.
        val raw = preference.getValue()
        cached.let { if (it.raw == raw) return it }
        return Snapshot(raw, decode(raw)).also { cached = it }
    }

    private fun decode(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val root = try {
            Json.parseToJsonElement(raw) as? JsonObject ?: return emptyMap()
        } catch (_: SerializationException) {
            return emptyMap()
        }
        return buildMap {
            for ((id, value) in root) {
                if (value is JsonPrimitive && value.isString && validSchemaId(id) && validProfile(value.content)) {
                    put(id, value.content)
                }
            }
        }
    }

    private fun validSchemaId(id: String) = id.isNotBlank() && id.none { it.isISOControl() }
    private fun validProfile(name: String) = UserConfigFiles.normalizeTextKeyboardLayoutProfile(name) == name
}
