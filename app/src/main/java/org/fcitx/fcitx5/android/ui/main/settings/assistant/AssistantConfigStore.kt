/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.input.voice.js.JsVoiceSettingsStore
import java.util.UUID

/** A request/pending proposal binds to one revision, never to a mutable list position. */
internal data class AssistantConnection(
    val endpoint: String,
    val model: String,
    val protocol: String = "chat",
    val revision: String = "",
    val openCodeCompat: Boolean = false,
    val codexCompat: Boolean = false,
)

@Serializable
internal data class AssistantProfile(
    val id: String,
    val provider: String,
    val endpoint: String,
    val model: String,
    val protocol: String,
    val openCodeCompat: Boolean = false,
    val codexCompat: Boolean = false,
) {
    val secretField get() = if (id == "default") "apiKey" else "apiKey.$id"
    fun connection(revision: String): AssistantConnection {
        val stored = AssistantConnection(endpoint, model, protocol, revision, openCodeCompat, codexCompat)
        // Compatibility flags are mutually exclusive and never apply to Anthropic.
        return stored.copy(
            openCodeCompat = AssistantProtocol.openCodeEnabled(stored),
            codexCompat = AssistantProtocol.codexEnabled(stored),
        )
    }
}

internal object AssistantConfigStore {
    private const val OWNER = "configuration-assistants"
    private const val PROFILES = "profiles"
    private fun value(name: String) = JsVoiceSettingsStore.value(OWNER, name).orEmpty()
    private var cachedProfiles: Pair<String, List<AssistantProfile>>? = null

    /** Most recent first. Legacy installs keep their original key and approval until an edit. */
    @Synchronized fun profiles(): List<AssistantProfile> {
        FcitxDaemon.requireUserDataAvailable()
        JsVoiceSettingsStore.value(OWNER, PROFILES)?.let { raw ->
            // Streaming rechecks authorization for every event. Cache metadata only, keyed by the
            // actual preference so a restore or another editor's write immediately replaces it.
            cachedProfiles?.let { if (it.first == raw) return it.second }
            val decoded = runCatching {
                val entries = Json.decodeFromString<List<AssistantProfile>>(raw)
                require(entries.distinctBy { it.id }.size == entries.size)
                entries.forEach {
                    require(it.id == "default" || UUID.fromString(it.id).toString() == it.id)
                    require(it.provider.length <= 96 && it.model.isNotBlank() && it.model.length <= 256)
                    AssistantProtocol.endpoint(it.connection(""))
                }
                entries
            }.getOrDefault(emptyList())
            cachedProfiles = raw to decoded
            return decoded
        }
        val legacy = AssistantProfile("default", "", value("endpoint"), value("model"), value("protocol").ifBlank { "chat" })
        return if (legacy.endpoint.isBlank() && legacy.model.isBlank()) emptyList() else listOf(legacy)
    }

    @Synchronized fun load(): AssistantConnection {
        val profile = profiles().firstOrNull()
        val revision = value("revision")
        return profile?.connection(revision) ?: AssistantConnection("", "", revision = revision)
    }

    private fun revisionChange() = mapOf("revision" to UUID.randomUUID().toString(), "approved" to null)

    private fun publish(profiles: List<AssistantProfile>, secretField: String? = null, replacement: String? = null): Boolean {
        val changes = revisionChange() + mapOf(PROFILES to Json.encodeToString(profiles),
            "endpoint" to null, "protocol" to null, "model" to null)
        return JsVoiceSettingsStore.update(OWNER, changes, secretField, replacement)
    }

    /** An empty replacement keeps only this profile's own encrypted key. */
    @Synchronized fun save(connection: AssistantConnection, replacement: String?,
        provider: String? = null, create: Boolean = false, expected: AssistantConnection = load()): Boolean {
        check(load() == expected) { "Connection changed" }
        val destination = AssistantProtocol.endpoint(connection)
        require(connection.model.isNotBlank() && connection.model.length <= 256)
        require(replacement == null || replacement.length <= 4096)
        require(provider == null || provider.length <= 96)
        val existing = profiles()
        val previous = existing.firstOrNull()?.takeUnless { create }
        val id = previous?.id ?: if (existing.isEmpty() && JsVoiceSettingsStore.value(OWNER, PROFILES) == null)
            "default" else UUID.randomUUID().toString()
        val profile = AssistantProfile(id, provider?.trim() ?: previous?.provider.orEmpty(),
            connection.endpoint.trim(), connection.model.trim(), connection.protocol,
            AssistantProtocol.openCodeEnabled(connection), AssistantProtocol.codexEnabled(connection))
        // Revoke before encryption, including when the keystore ultimately rejects this write.
        val newKey = replacement?.takeIf { it.isNotBlank() }
        if (previous != null && newKey == null &&
            runCatching { origin(AssistantProtocol.endpoint(expected)) }.getOrNull() != origin(destination) &&
            JsVoiceSettingsStore.secretState(OWNER, previous.secretField) != JsVoiceSettingsStore.SecretState.MISSING) {
            throw AssistantFailure("changed_origin")
        }
        if (newKey != null) JsVoiceSettingsStore.update(OWNER, revisionChange())
        return publish(listOf(profile) + existing.filterNot { it.id == id }, newKey?.let { profile.secretField }, newKey)
    }

    @Synchronized fun select(id: String) {
        val existing = profiles()
        val selected = existing.single { it.id == id }
        if (existing.first() != selected) publish(listOf(selected) + existing.filterNot { it.id == id })
    }

    @Synchronized fun deleteCurrent(expected: AssistantConnection) {
        check(load() == expected) { "Connection changed" }
        val profiles = profiles()
        publish(profiles.drop(1), profiles.first().secretField)
    }

    @Synchronized fun clearKey(expected: AssistantConnection = load()) {
        check(load() == expected) { "Connection changed" }
        val profiles = profiles()
        publish(profiles, profiles.first().secretField)
    }

    @Synchronized fun hasKey(): Boolean = profiles().firstOrNull()?.let {
        JsVoiceSettingsStore.hasSecret(OWNER, it.secretField)
    } == true

    @Synchronized fun secret(expected: AssistantConnection = load()): String? {
        if (load() != expected) return null
        return profiles().firstOrNull()?.let { JsVoiceSettingsStore.secret(OWNER, it.secretField) }
    }

    private fun approval(connection: AssistantConnection): String =
        connection.revision + "|" + origin(AssistantProtocol.endpoint(connection))

    fun origin(url: HttpUrl) = "https://" + (if (':' in url.host) "[" + url.host + "]" else url.host) +
        (if (url.port == 443) "" else ":" + url.port)

    @Synchronized fun approve(connection: AssistantConnection) {
        check(load() == connection) { "Connection changed" }
        JsVoiceSettingsStore.setValue(OWNER, "approved", approval(connection))
    }

    @Synchronized fun authorized(connection: AssistantConnection): Boolean =
        load() == connection && value("approved") == approval(connection)
}
