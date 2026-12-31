/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.voice.js.JsVoiceSecretCrypto
import org.fcitx.fcitx5.android.input.voice.js.JsVoiceSettingsStore
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.util.Base64

/** A deterministic test cipher only; storage/namespace/authorization use the production code. */
@Implements(value = JsVoiceSecretCrypto::class, isInAndroidSdk = false)
class AssistantSecretCryptoShadow {
    @Implementation fun encrypt(plaintext: String): String? {
        beforeEncrypt?.invoke()
        return if (failEncryption) null else "fixture:" + Base64.getEncoder().encodeToString(plaintext.toByteArray())
    }
    @Implementation fun decrypt(payload: String): String? = runCatching {
        require(payload.startsWith("fixture:"))
        String(Base64.getDecoder().decode(payload.removePrefix("fixture:")))
    }.getOrNull()
    companion object {
        var failEncryption = false
        var beforeEncrypt: (() -> Unit)? = null
        fun reset() { failEncryption = false; beforeEncrypt = null }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class, AssistantSecretCryptoShadow::class])
class AssistantConfigStoreTest {
    private val owner = "configuration-assistants"
    private val legacy = "js:llm-assistant"
    private fun connection(model: String = "fixture-model") = AssistantConnection("https://model.example/v1", model)

    @Before fun reset() {
        AssistantSecretCryptoShadow.reset()
        assertTrue(appContext.getSharedPreferences("js_voice_plugins", 0).edit().clear().commit())
        assertTrue(appContext.getSharedPreferences("configuration_assistant_history", 0).edit().clear().commit())
    }

    @Test fun sharedNativeConnectionNeverLoadsOrChangesLegacyJsNamespace() {
        JsVoiceSettingsStore.setValue(legacy, "endpoint", "https://legacy.example/v1")
        JsVoiceSettingsStore.setValue(legacy, "model", "legacy-model")
        assertTrue(JsVoiceSettingsStore.setSecret(legacy, "apiKey", "legacy-fixture-key"))
        assertEquals("", AssistantConfigStore.load().endpoint)
        assertFalse(AssistantConfigStore.hasKey())
        assertTrue(AssistantConfigStore.save(connection(), "native-fixture-key"))
        assertEquals("native-fixture-key", AssistantConfigStore.secret())
        assertEquals("legacy-fixture-key", JsVoiceSettingsStore.secret(legacy, "apiKey"))
        assertEquals("https://legacy.example/v1", JsVoiceSettingsStore.value(legacy, "endpoint"))
        assertEquals("legacy-model", JsVoiceSettingsStore.value(legacy, "model"))
        assertFalse(JsVoiceSettingsStore.values(owner).containsKey("apiKey"))
        val stored = appContext.getSharedPreferences("js_voice_plugins", 0)
            .getString(JsVoiceSettingsStore.secretKey(owner, "apiKey"), null)
        assertNotNull(stored)
        assertFalse(stored!!.contains("native-fixture-key"))
    }

    @Test fun openCodeCompatRoundTripsPerProfileAndOldProfilesDefaultOff() {
        val plain = AssistantConnection("https://model.example/v1", "fixture-model", "chat")
        assertFalse(plain.openCodeCompat)
        assertTrue(AssistantConfigStore.save(plain, "fixture-key"))
        val first = AssistantConfigStore.load()
        assertFalse(first.openCodeCompat)
        assertTrue(AssistantConfigStore.save(first.copy(openCodeCompat = true), null, provider = "Relay"))
        val enabled = AssistantConfigStore.load()
        assertTrue(enabled.openCodeCompat)
        assertTrue(AssistantConfigStore.profiles().first().openCodeCompat)
        AssistantConfigStore.approve(enabled)
        assertTrue(AssistantConfigStore.authorized(enabled))
        assertFalse(AssistantConfigStore.authorized(first))
        // Anthropic never keeps the flag; chat and responses preserve it across selection.
        assertTrue(AssistantConfigStore.save(enabled.copy(protocol = "anthropic", openCodeCompat = true), null))
        assertFalse(AssistantConfigStore.load().openCodeCompat)
        assertTrue(AssistantConfigStore.save(AssistantConnection("https://model.example/v1", "fixture-model", "responses", openCodeCompat = true), "second", provider = "Responses", create = true))
        val responses = AssistantConfigStore.load()
        assertTrue(responses.openCodeCompat)
        val selectedId = AssistantConfigStore.profiles().first().id
        val anthropicId = AssistantConfigStore.profiles().last().id
        AssistantConfigStore.select(anthropicId)
        assertFalse(AssistantConfigStore.load().openCodeCompat)
        AssistantConfigStore.select(selectedId)
        val restored = AssistantConfigStore.load()
        assertEquals(responses.copy(revision = restored.revision), restored)
        assertTrue(restored.openCodeCompat)
        // A legacy profiles entry without the field decodes as disabled rather than dropping the connection.
        JsVoiceSettingsStore.setValue(owner, "profiles", "[{\"id\":\"default\",\"provider\":\"Old\",\"endpoint\":\"https://model.example/v1\",\"model\":\"fixture-model\",\"protocol\":\"chat\"}]")
        val legacy = AssistantConfigStore.profiles().single()
        assertFalse(legacy.openCodeCompat)
        assertFalse(AssistantConfigStore.load().openCodeCompat)
        assertTrue(AssistantConfigStore.save(AssistantConnection("https://model.example/v1", "fixture-model", "responses", openCodeCompat = true), "third", provider = "Legacy", create = true))
        val upgraded = AssistantConfigStore.load()
        val storedJson = Json.parseToJsonElement(JsVoiceSettingsStore.value(owner, "profiles")!!).jsonArray
        assertTrue(storedJson.any { it.jsonObject.getValue("openCodeCompat").jsonPrimitive.boolean })
        val upgradedId = AssistantConfigStore.profiles().first().id
        AssistantConfigStore.select(AssistantConfigStore.profiles().last().id)
        assertFalse(AssistantConfigStore.load().openCodeCompat)
        AssistantConfigStore.select(upgradedId)
        val reloaded = AssistantConfigStore.load()
        assertEquals(upgraded.copy(revision = reloaded.revision), reloaded)
        assertTrue(reloaded.openCodeCompat)
        assertEquals("third", AssistantConfigStore.secret(reloaded))
    }

    @Test fun codexCompatRoundTripsPerProfileAndConflictsWithOpenCode() {
        val plain = AssistantConnection("https://model.example/v1", "fixture-model", "chat")
        assertFalse(plain.codexCompat)
        assertTrue(AssistantConfigStore.save(plain, "fixture-key"))
        val first = AssistantConfigStore.load()
        assertFalse(first.codexCompat)
        assertTrue(AssistantConfigStore.save(first.copy(codexCompat = true), null, provider = "Codex"))
        val enabled = AssistantConfigStore.load()
        assertTrue(enabled.codexCompat)
        assertFalse(enabled.openCodeCompat)
        assertTrue(AssistantConfigStore.profiles().first().codexCompat)
        assertFalse(AssistantConfigStore.profiles().first().openCodeCompat)
        AssistantConfigStore.approve(enabled)
        assertTrue(AssistantConfigStore.authorized(enabled))
        assertFalse(AssistantConfigStore.authorized(first))
        // A legacy profiles entry without codexCompat keeps OpenCode only; missing flags default off.
        JsVoiceSettingsStore.setValue(owner, "profiles", "[{\"id\":\"default\",\"provider\":\"Old\",\"endpoint\":\"https://model.example/v1\",\"model\":\"fixture-model\",\"protocol\":\"chat\",\"openCodeCompat\":true}]")
        val legacy = AssistantConfigStore.profiles().single()
        assertFalse(legacy.codexCompat)
        assertTrue(legacy.openCodeCompat)
        val legacyConnection = AssistantConfigStore.load()
        assertTrue(legacyConnection.openCodeCompat)
        assertFalse(legacyConnection.codexCompat)
        // A new Codex profile keeps its own flag while the older OpenCode profile is selected separately.
        assertTrue(AssistantConfigStore.save(AssistantConnection("https://model.example/v1", "fixture-model", "responses", codexCompat = true), "second", provider = "Codex", create = true))
        val storedJson = Json.parseToJsonElement(JsVoiceSettingsStore.value(owner, "profiles")!!).jsonArray
        assertTrue(storedJson[0].jsonObject.getValue("codexCompat").jsonPrimitive.boolean)
        assertFalse(storedJson[0].jsonObject["openCodeCompat"]?.jsonPrimitive?.boolean ?: false)
        assertFalse(storedJson[1].jsonObject["codexCompat"]?.jsonPrimitive?.boolean ?: false)
        assertTrue(storedJson[1].jsonObject.getValue("openCodeCompat").jsonPrimitive.boolean)
        val upgraded = AssistantConfigStore.load()
        assertTrue(upgraded.codexCompat)
        assertFalse(upgraded.openCodeCompat)
        val upgradedId = AssistantConfigStore.profiles().first().id
        AssistantConfigStore.select(AssistantConfigStore.profiles().last().id)
        val fallback = AssistantConfigStore.load()
        assertTrue(fallback.openCodeCompat)
        assertFalse(fallback.codexCompat)
        AssistantConfigStore.select(upgradedId)
        val reloaded = AssistantConfigStore.load()
        assertEquals(upgraded.copy(revision = reloaded.revision), reloaded)
        assertTrue(reloaded.codexCompat)
        assertEquals("second", AssistantConfigStore.secret(reloaded))
        // Both flags on one saved connection normalize to Codex only; Anthropic never keeps either.
        assertTrue(AssistantConfigStore.save(reloaded.copy(openCodeCompat = true, codexCompat = true), null))
        val codexOnly = AssistantConfigStore.load()
        assertTrue(codexOnly.codexCompat)
        assertFalse(codexOnly.openCodeCompat)
        assertTrue(AssistantConfigStore.save(codexOnly.copy(protocol = "anthropic"), null))
        val anthropic = AssistantConfigStore.load()
        assertEquals("anthropic", anthropic.protocol)
        assertFalse(anthropic.codexCompat)
        assertFalse(anthropic.openCodeCompat)
    }

    @Test fun savingANewModelChangesRevisionAndRequiresNewHostApprovalWhileKeepingTheKey() {
        assertTrue(AssistantConfigStore.save(connection(), "fixture-key"))
        val first = AssistantConfigStore.load()
        assertTrue(first.revision.isNotBlank())
        AssistantConfigStore.approve(first)
        assertTrue(AssistantConfigStore.authorized(first))
        assertTrue(AssistantConfigStore.save(first.copy(model = "other-model"), null))
        val second = AssistantConfigStore.load()
        assertNotEquals(first.revision, second.revision)
        assertFalse(AssistantConfigStore.authorized(first))
        assertFalse(AssistantConfigStore.authorized(second))
        assertEquals("fixture-key", AssistantConfigStore.secret())
        AssistantConfigStore.approve(second)
        assertTrue(AssistantConfigStore.authorized(second))
        assertTrue(runCatching { AssistantConfigStore.approve(first) }.isFailure)
    }

    @Test fun blankReplacementKeepsKeysOnlyWithinTheOriginalOrigin() {
        assertTrue(AssistantConfigStore.save(connection(), "fixture-key"))
        val current = AssistantConfigStore.load()
        for (endpoint in listOf("https://model.example:8080/v1", "https://different.example/v1")) {
            val error = runCatching { AssistantConfigStore.save(current.copy(endpoint = endpoint), "") }.exceptionOrNull()
            assertEquals("changed_origin", (error as AssistantFailure).reason)
            assertEquals(current, AssistantConfigStore.load())
        }
        assertTrue(AssistantConfigStore.save(current.copy(endpoint = "https://model.example:443/v2"), null))
        assertEquals("fixture-key", AssistantConfigStore.secret())
    }

    @Test fun corruptProfileListCannotAttachTheOldDefaultKeyToANewModel() {
        assertTrue(AssistantConfigStore.save(connection(), "first-key"))
        JsVoiceSettingsStore.setValue(owner, "profiles", "[")
        assertTrue(AssistantConfigStore.profiles().isEmpty())
        assertTrue(AssistantConfigStore.save(connection("new"), null, create = true))
        assertFalse(AssistantConfigStore.hasKey())
    }

    @Test fun migratedAndNewProfilesKeepIndependentSecretsAndRejectStaleRequests() {
        JsVoiceSettingsStore.setValue(owner, "endpoint", "https://old.example/v1")
        JsVoiceSettingsStore.setValue(owner, "model", "legacy")
        JsVoiceSettingsStore.setValue(owner, "revision", "old")
        JsVoiceSettingsStore.setValue(owner, "approved", "old|https://old.example")
        assertTrue(JsVoiceSettingsStore.setSecret(owner, "apiKey", "first-key"))
        val legacy = AssistantConfigStore.load()
        assertTrue(AssistantConfigStore.authorized(legacy))
        val id = AssistantConfigStore.profiles().single().id
        assertTrue(AssistantConfigStore.save(connection(), "second-key", "Other", create = true))
        val second = AssistantConfigStore.load()
        assertFalse(AssistantConfigStore.authorized(legacy))
        assertNull(AssistantConfigStore.secret(legacy))
        assertEquals("second-key", AssistantConfigStore.secret(second))
        assertEquals("Other", AssistantConfigStore.profiles().first().provider)
        AssistantConfigStore.select(id)
        assertFalse(AssistantConfigStore.authorized(legacy))
        assertTrue(runCatching { AssistantConfigStore.deleteCurrent(second) }.isFailure)
        assertEquals("first-key", AssistantConfigStore.secret())
        AssistantConfigStore.deleteCurrent(AssistantConfigStore.load())
        assertEquals("second-key", AssistantConfigStore.secret())
        assertFalse(JsVoiceSettingsStore.hasSecret(owner, "apiKey"))
        AssistantConfigStore.deleteCurrent(AssistantConfigStore.load())
        assertTrue(AssistantConfigStore.profiles().isEmpty())
        assertFalse(AssistantConfigStore.hasKey())
    }

    @Test fun addingAnEmptyKeyNeverInheritsTheSelectedProfileKey() {
        assertTrue(AssistantConfigStore.save(connection(), "first-key"))
        assertTrue(AssistantConfigStore.save(connection("new"), "", create = true))
        assertFalse(AssistantConfigStore.hasKey())
        assertFalse(JsVoiceSettingsStore.values(owner).toString().contains("first-key"))
    }

    @Test fun replacementRevokesOldApprovalBeforeEncryptionAndFailurePreservesTheOldKey() {
        assertTrue(AssistantConfigStore.save(connection(), "old-fixture-key"))
        val previous = AssistantConfigStore.load()
        AssistantConfigStore.approve(previous)
        var reachedEncryption = false
        AssistantSecretCryptoShadow.beforeEncrypt = {
            reachedEncryption = true
            assertFalse("The new key must never be visible to an approved old connection", AssistantConfigStore.authorized(previous))
        }
        AssistantSecretCryptoShadow.failEncryption = true
        assertFalse(AssistantConfigStore.save(previous.copy(endpoint = "https://new.example/v1"), "replacement-fixture-key"))
        assertTrue(reachedEncryption)
        assertEquals("old-fixture-key", AssistantConfigStore.secret())
        assertEquals(previous.endpoint, AssistantConfigStore.load().endpoint)
        assertNotEquals(previous.revision, AssistantConfigStore.load().revision)
        assertFalse(AssistantConfigStore.authorized(previous))
        assertFalse(AssistantConfigStore.authorized(AssistantConfigStore.load()))
    }

    @Test fun clearKeyRevokesBothOldAndCurrentApprovalWithoutDeletingTheJsKey() {
        assertTrue(JsVoiceSettingsStore.setSecret(legacy, "apiKey", "legacy-fixture-key"))
        assertTrue(AssistantConfigStore.save(connection(), "native-fixture-key"))
        val previous = AssistantConfigStore.load()
        AssistantConfigStore.approve(previous)
        AssistantConfigStore.clearKey()
        val current = AssistantConfigStore.load()
        assertNotEquals(previous.revision, current.revision)
        assertFalse(AssistantConfigStore.hasKey())
        assertNull(AssistantConfigStore.secret())
        assertFalse(AssistantConfigStore.authorized(previous))
        assertFalse(AssistantConfigStore.authorized(current))
        assertEquals("legacy-fixture-key", JsVoiceSettingsStore.secret(legacy, "apiKey"))
    }

    @Test fun historyPersistsSeparatelyAcrossNewInstancesAndClearingOneKeepsTheOther() {
        AssistantHistory(appContext, "layout").append("layout request", "layout explanation")
        AssistantHistory(appContext, "rime").append("rime request", "rime explanation")
        val layout = AssistantHistory(appContext, "layout")
        val rime = AssistantHistory(appContext, "rime")
        assertEquals(listOf("layout request", "layout explanation"), layout.read().map { it.text })
        assertEquals(listOf("rime request", "rime explanation"), rime.read().map { it.text })
        val preferences = appContext.getSharedPreferences("configuration_assistant_history", 0)
        assertEquals(setOf("history:layout", "history:rime"), preferences.all.keys)
        layout.clear()
        assertTrue(AssistantHistory(appContext, "layout").read().isEmpty())
        assertEquals(listOf("rime request", "rime explanation"), AssistantHistory(appContext, "rime").read().map { it.text })
        repeat(40) { rime.append("user ".repeat(2000), "reply ".repeat(2000)) }
        val restored = AssistantHistory(appContext, "rime").read()
        assertTrue(restored.size <= AssistantHistoryCodec.MAX_MESSAGES)
        assertTrue(restored.sumOf { it.text.length } <= AssistantHistoryCodec.MAX_CHARS)
    }
}
