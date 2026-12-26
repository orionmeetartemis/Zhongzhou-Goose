/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class, PluginStoreCommitFailureShadow::class])
class JsPluginStorageTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @After fun cleanup() {
        listOf("js:foo", "js:foo:bar", "js:storage-limit", "js:storage-aggregate", "js:storage-count", "js:storage-test")
            .forEach { JsPluginStorage.delete(it, context) }
        PluginStoreCommitFailureShadow.failNextCommit = false
        PluginStoreCommitFailureShadow.failNextStorageCommit = false
    }

    @Test fun ownerNamespacesDoNotCollideAndDeleteOnlyItsOwnEntries() {
        JsPluginStorage.set("js:foo", "bar:x", JsonPrimitive("parent").toString(), context)
        JsPluginStorage.set("js:foo:bar", "x", JsonPrimitive("child").toString(), context)
        assertEquals(JsonPrimitive("parent").toString(), JsPluginStorage.get("js:foo", "bar:x", context))
        assertEquals(JsonPrimitive("child").toString(), JsPluginStorage.get("js:foo:bar", "x", context))

        assertTrue(JsPluginStorage.delete("js:foo", context))
        assertNull(JsPluginStorage.get("js:foo", "bar:x", context))
        assertEquals(JsonPrimitive("child").toString(), JsPluginStorage.get("js:foo:bar", "x", context))
    }

    @Test fun keyValueAndAggregateLimitsCountUtf8AndAllowExactLimitOverwrite() {
        assertThrows(IllegalArgumentException::class.java) {
            JsPluginStorage.set("js:storage-limit", "k".repeat(JsPluginStorage.MAX_KEY_LENGTH + 1), "null", context)
        }
        val atValueLimit = buildString {
            append(34.toChar()); append("x".repeat(JsPluginStorage.MAX_VALUE_LENGTH - 2)); append(34.toChar())
        }
        assertEquals(JsPluginStorage.MAX_VALUE_LENGTH, atValueLimit.length)
        JsPluginStorage.set("js:storage-limit", "at-limit", atValueLimit, context)
        // The value limit measures string content now, so the oversized case has to exceed
        // the limit in UTF-16 content units rather than in encoded JSON length.
        val tooLongJson = buildString { append(34.toChar()); append("界".repeat(JsPluginStorage.MAX_VALUE_LENGTH + 1)); append(34.toChar()) }
        assertThrows(IllegalArgumentException::class.java) {
            JsPluginStorage.set("js:storage-limit", "too-large", tooLongJson, context)
        }

        val owner = "js:storage-aggregate"
        fun aggregateKey(index: Int) = index.toString().padStart(2, '0') + "k".repeat(62)
        for (index in 0 until 63) JsPluginStorage.set(owner, aggregateKey(index), atValueLimit, context)
        val lastKey = aggregateKey(63)
        val lastValue = buildString { append(34.toChar()); append("y".repeat(12_286)); append(34.toChar()) }
        assertEquals(12_288, lastValue.toByteArray(Charsets.UTF_8).size)
        JsPluginStorage.set(owner, lastKey, lastValue, context)
        assertEquals(JsPluginStorage.MAX_PLUGIN_BYTES,
            (0 until 64).sumOf { index ->
                aggregateKey(index).toByteArray(Charsets.UTF_8).size +
                    requireNotNull(JsPluginStorage.get(owner, aggregateKey(index), context)).toByteArray(Charsets.UTF_8).size
            })

        // Replacing the value at the exact quota must subtract its key and old value once.
        val replacement = buildString { append(34.toChar()); append("z".repeat(12_286)); append(34.toChar()) }
        JsPluginStorage.set(owner, lastKey, replacement, context)
        assertThrows(IllegalArgumentException::class.java) {
            JsPluginStorage.set(owner, aggregateKey(64), "null", context)
        }
    }

    @Test fun singleValueLimitMeasuresStringContentLikeTheReferenceHost() {
        val owner = "js:storage-limit"
        // foxy measures the raw string a plugin hands over, so the quotes and escapes the host
        // adds around that string are framing rather than payload: exactly 16,384 UTF-16 units
        // of content fit even though the stored JSON text is two characters longer.
        val exactAscii = JsonPrimitive("a".repeat(JsPluginStorage.MAX_VALUE_LENGTH)).toString()
        assertEquals(16_386, exactAscii.length)
        JsPluginStorage.set(owner, "ascii-limit", exactAscii, context)
        assertEquals(exactAscii, JsPluginStorage.get(owner, "ascii-limit", context))

        val tooLongAscii = JsonPrimitive("a".repeat(JsPluginStorage.MAX_VALUE_LENGTH + 1)).toString()
        assertThrows(IllegalArgumentException::class.java) {
            JsPluginStorage.set(owner, "ascii-too-long", tooLongAscii, context)
        }

        // The bound counts UTF-16 units of content, never bytes: BMP text passes even when its
        // UTF-8 encoding is beyond the limit, because that is what the reference host accepts.
        val bmpJson = JsonPrimitive("界".repeat(6_000)).toString()
        assertTrue(bmpJson.toByteArray(Charsets.UTF_8).size > JsPluginStorage.MAX_VALUE_LENGTH)
        JsPluginStorage.set(owner, "bmp", bmpJson, context)
        assertEquals(bmpJson, JsPluginStorage.get(owner, "bmp", context))

        // Surrogate pairs count as the two UTF-16 units they are made of.
        val emojiAtLimit = JsonPrimitive("😀".repeat(JsPluginStorage.MAX_VALUE_LENGTH / 2)).toString()
        JsPluginStorage.set(owner, "emoji-limit", emojiAtLimit, context)
        assertEquals(emojiAtLimit, JsPluginStorage.get(owner, "emoji-limit", context))

        val tooLongEmoji = JsonPrimitive("😀".repeat(JsPluginStorage.MAX_VALUE_LENGTH / 2) + "x").toString()
        assertThrows(IllegalArgumentException::class.java) {
            JsPluginStorage.set(owner, "emoji-too-long", tooLongEmoji, context)
        }

        // Escapes inside the JSON encoding are framing as well: a string of backslashes is
        // measured by the characters the plugin wrote, not by the doubling JSON applies.
        val escaped = JsonPrimitive("\\".repeat(JsPluginStorage.MAX_VALUE_LENGTH)).toString()
        assertEquals(JsPluginStorage.MAX_VALUE_LENGTH * 2 + 2, escaped.length)
        JsPluginStorage.set(owner, "escaped-limit", escaped, context)
        assertEquals(escaped, JsPluginStorage.get(owner, "escaped-limit", context))

        // Structured values have no content form the plugin could have written directly, so
        // they are still measured by their encoded JSON length.
        val objectAtLimit = "{\"k\":\"" + "x".repeat(JsPluginStorage.MAX_VALUE_LENGTH - 8) + "\"}"
        assertEquals(16_384, objectAtLimit.length)
        JsPluginStorage.set(owner, "object-limit", objectAtLimit, context)
        val objectTooLong = "{\"k\":\"" + "x".repeat(JsPluginStorage.MAX_VALUE_LENGTH - 7) + "\"}"
        assertEquals(16_385, objectTooLong.length)
        assertThrows(IllegalArgumentException::class.java) {
            JsPluginStorage.set(owner, "object-too-long", objectTooLong, context)
        }
    }

    @Test fun pluginKeyCountIsBounded() {
        val owner = "js:storage-count"
        for (index in 0 until JsPluginStorage.MAX_PLUGIN_KEYS) {
            JsPluginStorage.set(owner, "key-$index", "null", context)
        }
        assertThrows(IllegalArgumentException::class.java) {
            JsPluginStorage.set(owner, "overflow", "null", context)
        }
    }

    @Test fun failedValueCommitRestoresThePreviousJsonValue() {
        val owner = "js:storage-test"
        val before = JsonPrimitive("before").toString()
        JsPluginStorage.set(owner, "key", before, context)
        PluginStoreCommitFailureShadow.failNextStorageCommit = true
        assertThrows(IllegalStateException::class.java) {
            JsPluginStorage.set(owner, "key", JsonPrimitive("after").toString(), context)
        }
        assertEquals(before, JsPluginStorage.get(owner, "key", context))
    }

    @Test fun appSynchronousApiRoundTripsJsonAndNonAppContextsDoNotExposeStorage() = runBlocking {
        val owner = "js:storage-test"
        val appEngine = JsVoiceRuntime.create()
        try {
            JsVoiceStubNatives.install(appEngine, "en", JsHostSession.APP)
            JsPluginStorage.install(appEngine, owner)
            JsVoiceRuntime.initialize(appEngine, JsVoicePrelude.SOURCE + "\n" + """
                foxy.app.register({
                  id: "storage_test",
                  onOpen: async function () {
                    foxy.storage.set("payload", {answer: 42});
                    var saved = foxy.storage.get("payload");
                    var sync = saved !== null && typeof saved.then === "undefined" && saved.answer === 42;
                    var missing = foxy.storage.get("missing");
                    var removed = foxy.storage.remove("payload");
                    var awaited = await foxy.storage.get("payload");
                    return {saved: saved, missing: missing, removed: removed, after: awaited, sync: sync};
                  }
                });
            """.trimIndent())
            JsVoiceRuntime.prepareAppCallbacks(appEngine)
            val contextJson = buildJsonObject {
                put("appId", "storage_test")
                put("event", "open")
                put("values", buildJsonObject {})
            }.toString()
            val outcome = JsVoiceInvoker.call(
                evaluate = { code -> JsVoiceRuntime.withAppExecution(appEngine) { appEngine.evaluate<String>(code) } },
                name = "app", argJson = contextJson, timeoutMs = 5_000,
            )
            assertNull(outcome.error)
            val result = requireNotNull(outcome.result).jsonObject
            assertEquals("""{"answer":42}""", result.getValue("saved").toString())
            assertEquals(JsonNull, result.getValue("missing"))
            assertEquals(JsonPrimitive(true), result.getValue("removed"))
            assertEquals(JsonNull, result.getValue("after"))
            assertEquals(JsonPrimitive(true), result.getValue("sync"))
            assertNull(JsPluginStorage.get(owner, "payload"))
        } finally {
            appEngine.close()
            JsPluginStorage.delete(owner, context)
        }

        val serviceEngine = JsVoiceRuntime.create()
        try {
            JsVoiceStubNatives.install(serviceEngine, "en", JsHostSession.SERVICE)
            JsVoiceRuntime.initialize(serviceEngine, JsVoicePrelude.SOURCE)
            assertEquals("undefined", serviceEngine.evaluate<String>("typeof foxy.storage"))
        } finally { serviceEngine.close() }
    }
}
