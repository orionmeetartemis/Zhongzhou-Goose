/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class JsClipboardSyncBindingsTest {
    @Test fun cryptoUsesSecretFieldAndDoesNotReturnSecret() {
        val value = JsClipboardSyncCrypto.hmacSha256Base64("token", "payload") { field ->
            assertEquals("token", field)
            "secret"
        }
        assertEquals("uC/LeRrOxXhZuYm0MKgmSIzi5Hn9+SMmvQoug3WkK6Q=", value)
        assertFalse(value.contains("secret"))
    }

    @Test fun missingSecretReportsOnlyTheField() {
        try {
            JsClipboardSyncCrypto.hmacSha1("token", "payload") { null }
            throw AssertionError("expected missing secret")
        } catch (error: JsClipboardSyncSecretMissingException) {
            assertEquals("token", error.field)
            assertFalse(error.message.orEmpty().contains("payload"))
        }
    }

    @Test fun lanRequiresExplicitAdapterDecision() {
        assertEquals("printer.local", JsClipboardSyncLan.requireAllowed("printer.local") { it == "printer.local" })
        try {
            JsClipboardSyncLan.requireAllowed("printer.local") { false }
            throw AssertionError("expected LAN denial")
        } catch (error: IllegalStateException) {
            assertTrue(error.message.orEmpty().contains("LAN access denied"))
        }
    }

    @Test fun lanRejectsUrlAndPathInput() {
        for (host in listOf("https://printer.local", "printer.local/path", "printer.local@evil")) {
            try {
                JsClipboardSyncLan.requireHost(host)
                throw AssertionError("expected invalid host")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test fun resourceLimitsRemainBounded() {
        assertEquals(20 * 1024 * 1024, JsClipboardSyncBindings.MEDIA_BYTES)
        assertEquals(4, JsClipboardSyncBindings.MAX_SOCKETS)
        assertTrue(JsClipboardSyncBindings.WEBSOCKET_BYTES < JsClipboardSyncBindings.MEDIA_BYTES)
    }

    @Test fun backgroundOperationsRequireTheirOwnGrantButTimingDoesNot() = runBlocking {
        val js = JsVoiceRuntime.create()
        val permissions = mutableListOf<String>()
        var slept = false
        try {
            JsVoiceStubNatives.install(js, "en", JsHostSession.CLIPBOARD_SYNC)
            JsVoiceRuntime.initialize(js, JsVoicePrelude.SOURCE)
            JsVoiceRuntime.prepareAppCallbacks(js)
            val bindings = installJsClipboardSyncBindings(js, JsClipboardSyncBindingAccess(
                ensureCurrent = {},
                requirePermission = { permissions += it; error("permission denied") },
                background = object : JsClipboardSyncBackgroundAdapter {
                    override suspend fun sleep(milliseconds: Long) { slept = true }
                },
            ))
            try {
                for (call in listOf("every(1000)", "cancel('id')", "wake()", "sleep(0)")) {
                    runCatching { JsVoiceRuntime.withAppExecution(js) { js.evaluate<Any?>("foxy.background." + call) } }
                }
                assertEquals(List(4) { "background.task" }, permissions)
                assertFalse(slept)
                JsVoiceRuntime.withAppExecution(js) { js.evaluate<Any?>("foxy.timing.sleep(0)") }
                assertTrue(slept)
            } finally { bindings.close() }
        } finally { js.close() }
    }

    @Test fun backgroundIntervalIsClampedIntoTheReferenceRange() = runBlocking {
        val js = JsVoiceRuntime.create()
        val intervals = mutableListOf<Long>()
        try {
            JsVoiceStubNatives.install(js, "en", JsHostSession.CLIPBOARD_SYNC)
            JsVoiceRuntime.initialize(js, JsVoicePrelude.SOURCE)
            JsVoiceRuntime.prepareAppCallbacks(js)
            val bindings = installJsClipboardSyncBindings(js, JsClipboardSyncBindingAccess(
                ensureCurrent = {},
                requirePermission = {},
                background = object : JsClipboardSyncBackgroundAdapter {
                    override suspend fun sleep(milliseconds: Long) {}
                    override fun every(milliseconds: Long): String {
                        intervals += milliseconds
                        return "timer-" + intervals.size
                    }
                },
            ))
            try {
                // The reference host clamps instead of rejecting, so both a too-fast and a
                // too-slow interval still schedule, at the nearest supported boundary.
                JsVoiceRuntime.withAppExecution(js) { js.evaluate<Any?>("foxy.background.every(5)") }
                JsVoiceRuntime.withAppExecution(js) { js.evaluate<Any?>("foxy.background.every(99999999999)") }
                JsVoiceRuntime.withAppExecution(js) { js.evaluate<Any?>("foxy.background.every(60000)") }
                assertEquals(listOf(1_000L, 86_400_000L, 60_000L), intervals)
            } finally { bindings.close() }
        } finally { js.close() }
    }
    @Test fun quickJsFacadeLoadsAndStorageRoundTrips() = runBlocking {
        val js = JsVoiceRuntime.create()
        var stored: String? = null
        try {
            JsVoiceStubNatives.install(js, "en", JsHostSession.CLIPBOARD_SYNC)
            JsVoiceRuntime.initialize(js, JsVoicePrelude.SOURCE)
            js.hostFunction("__n_storageGet") { args -> if (args.getOrNull(0).toString() == "k") stored else null }
            js.hostFunction("__n_storageSet") { args -> stored = args.getOrNull(1)?.toString(); null }
            js.hostFunction("__n_storageRemove") { stored = null; true }
            JsVoiceRuntime.prepareAppCallbacks(js)
            val bindings = installJsClipboardSyncBindings(js, JsClipboardSyncBindingAccess(ensureCurrent = {}, requirePermission = {}))
            val value = JsVoiceRuntime.withAppExecution(js) {
                js.evaluate<String>("""
                    (function(){
                      foxy.storage.set("k", {v:7});
                      return JSON.stringify({
                        v:foxy.storage.get("k").v, write:typeof foxy.clipboard.publishText,
                        readMedia:typeof foxy.clipboard.readMedia, every:typeof foxy.background.every,
                        lan:typeof foxy.lan.startTls, crypto:typeof foxy.crypto.sha3_512Secret,
                        sha3:foxy.crypto.sha3_512("abc"), wsArity:foxy.websocket.connect.length,
                        http:foxy.capabilities.http.request, listen:foxy.capabilities.lan.listen,
                        drain:typeof foxy.media.drain, lanDrain:typeof foxy.lan.drain
                      });
                    })()
                """)
            }
            val root = kotlinx.serialization.json.Json.parseToJsonElement(value).jsonObject
            assertEquals("7", root["v"].toString())
            listOf("write", "readMedia", "every", "lan", "crypto", "drain", "lanDrain").forEach {
                assertEquals("function", root[it]?.jsonPrimitive?.content)
            }
            assertEquals("true", root["http"].toString())
            assertEquals("true", root["listen"].toString())
            assertEquals(JsClipboardSyncCrypto.sha3_512Hex("abc"), root["sha3"]?.jsonPrimitive?.content)
            assertEquals("6", root["wsArity"].toString())
            bindings.close()
        } finally { js.close() }
    }
}
