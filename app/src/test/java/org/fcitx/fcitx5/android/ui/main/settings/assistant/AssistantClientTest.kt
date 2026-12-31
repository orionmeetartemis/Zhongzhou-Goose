/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AssistantClientTest {
    private fun server(): Pair<MockWebServer, OkHttpClient> {
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val server = MockWebServer()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        return server to OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
    }

    private fun sse(protocol: String, text: String, finish: Boolean = true): String {
        val event = when (protocol) {
            "chat" -> buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject {
                put("delta", buildJsonObject { put("content", text) })
            }) }) }
            "responses" -> buildJsonObject { put("type", "response.output_text.delta"); put("delta", text) }
            else -> buildJsonObject { put("type", "content_block_delta"); put("delta", buildJsonObject {
                put("type", "text_delta"); put("text", text)
            }) }
        }
        val end = when (protocol) {
            "chat" -> "[DONE]"
            "responses" -> "{\"type\":\"response.completed\",\"response\":{\"status\":\"completed\"}}"
            else -> "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\ndata: {\"type\":\"message_stop\"}"
        }
        return "data: " + event + "\n\n" + if (finish) "data: " + end + "\n\n" else ""
    }

    @Test fun threeProtocolsStreamAndInjectOnlyTheNativeCredential() = runBlocking {
        val (server, transport) = server()
        try {
            for (protocol in AssistantProtocol.protocols) {
                server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                    sse(protocol, "{\"message\":\"hello\",\"operations\":[]}")))
                val partial = mutableListOf<String>()
                val response = withTimeout(10_000) { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                    AssistantConnection(server.url("/v1").toString(), "fixture-model", protocol), "contract",
                    listOf(AssistantMessage("user", "request"))) { partial += it }
                }
                assertEquals("hello", response.getValue("message").jsonPrimitive.content)
                assertTrue(partial.contains("hello"))
                val request = server.takeRequest(5, TimeUnit.SECONDS)!!
                assertEquals(when (protocol) { "chat" -> "/v1/chat/completions"; "responses" -> "/v1/responses"; else -> "/v1/messages" }, request.path)
                assertEquals(if (protocol == "anthropic") "fixture-secret" else "Bearer fixture-secret",
                    request.getHeader(if (protocol == "anthropic") "x-api-key" else "Authorization"))
                if (protocol == "anthropic") assertEquals("2023-06-01", request.getHeader("anthropic-version"))
                val body = request.body.readUtf8()
                assertFalse(body.contains("fixture-secret"))
                assertTrue(Json.parseToJsonElement(body).jsonObject.getValue("stream").jsonPrimitive.boolean)
            }
        } finally { server.shutdown() }
    }

    @Test fun openCodeCompatibilitySendsReferenceHeadersAndReusesOneSessionId() = runBlocking {
        val (server, transport) = server()
        try {
            val client = AssistantClient(transport, { "fixture-secret" }, { true })
            val sessions = mutableListOf<String>()
            val requestIds = mutableListOf<String>()
            for (protocol in AssistantProtocol.protocols) {
                server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                    sse(protocol, "{\"message\":\"hello\",\"operations\":[]}")))
                val response = withTimeout(10_000) { client.complete(
                    AssistantConnection(server.url("/v1").toString(), "fixture-model", protocol, openCodeCompat = true), "contract",
                    listOf(AssistantMessage("user", "request"))) { }
                }
                assertEquals("hello", response.getValue("message").jsonPrimitive.content)
                val request = server.takeRequest(5, TimeUnit.SECONDS)!!
                if (protocol == "anthropic") {
                    assertNull(request.getHeader("x-opencode-client"))
                    assertNull(request.getHeader("x-opencode-session"))
                    assertEquals("text/event-stream", request.getHeader("Accept"))
                } else {
                    assertEquals("opencode/2.3.2", request.getHeader("User-Agent"))
                    assertEquals("cli", request.getHeader("x-opencode-client"))
                    val session = request.getHeader("x-opencode-session")!!
                    val requestId = request.getHeader("x-opencode-request")!!
                    assertTrue(Regex("^ses_[0-9a-f]{12}[0-9a-f]{14}$").matches(session))
                    assertTrue(Regex("^msg_[0-9a-f]{12}[0-9a-f]{14}$").matches(requestId))
                    sessions += session; requestIds += requestId
                    assertEquals("application/json, text/event-stream", request.getHeader("Accept"))
                    assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
                }
            }
            // The session stays stable across chat and responses, while every request gets its own message id.
            assertEquals(2, sessions.size)
            assertEquals(setOf(sessions.first()), sessions.toSet())
            assertEquals(2, requestIds.size)
            assertEquals(2, requestIds.toSet().size)
        } finally { server.shutdown() }
    }

    @Test fun openCodeResponsesCannotReuseTextAfterAToolCallAndMetadataOnlyCompletion() = runBlocking {
        val (server, transport) = server()
        try {
            val text = buildJsonObject {
                put("type", "response.output_text.done")
                put("text", """{"message":"review","read":[{"type":"context"}]}""")
            }
            val stream = """
                data: $text

                data: {"type":"response.output_item.added","item":{"type":"function_call","name":"read"}}

                data: {"type":"response.completed","response":{"status":"completed"}}
            """.trimIndent()
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(stream))
            val client = AssistantClient(transport, { "fixture-secret" }, { true })
            val connection = AssistantConnection(server.url("/v1").toString(), "model", "responses", openCodeCompat = true)
            val error = runCatching {
                withTimeout(5_000) { client.complete(connection, "contract", listOf(AssistantMessage("user", "request"))) {} }
            }.exceptionOrNull()
            assertTrue(error is AssistantFailure)
            assertEquals("response_incomplete", (error as AssistantFailure).reason)
            assertNull(error.displayText)
        } finally { server.shutdown() }
    }

    @Test fun openCodeCompatibilityOffKeepsPlainRequestHeaders() = runBlocking {
        val (server, transport) = server()
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sse("chat", "{\"message\":\"hello\",\"operations\":[]}")))
            withTimeout(10_000) { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                AssistantConnection(server.url("/v1").toString(), "fixture-model", "chat"), "contract",
                listOf(AssistantMessage("user", "request"))) { }
            }
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("text/event-stream", request.getHeader("Accept"))
            assertNull(request.getHeader("x-opencode-client"))
            assertNull(request.getHeader("x-opencode-session"))
            assertNull(request.getHeader("x-opencode-request"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertNull(body["tools"])
        } finally { server.shutdown() }
    }

    @Test fun codexCompatibilitySendsReferenceHeadersAndReusesOneSessionId() = runBlocking {
        val (server, transport) = server()
        try {
            val client = AssistantClient(transport, { "fixture-secret" }, { true })
            val sessions = mutableListOf<String>()
            for (protocol in AssistantProtocol.protocols) {
                server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                    sse(protocol, "{\"message\":\"hello\",\"operations\":[]}")))
                val response = withTimeout(10_000) { client.complete(
                    AssistantConnection(server.url("/v1").toString(), "fixture-model", protocol, codexCompat = true), "contract",
                    listOf(AssistantMessage("user", "request"))) { }
                }
                assertEquals("hello", response.getValue("message").jsonPrimitive.content)
                val request = server.takeRequest(5, TimeUnit.SECONDS)!!
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                if (protocol == "anthropic") {
                    assertNull(request.getHeader("session-id"))
                    assertNull(request.getHeader("thread-id"))
                    assertNull(request.getHeader("x-client-request-id"))
                    assertNull(request.getHeader("originator"))
                    assertEquals("text/event-stream", request.getHeader("Accept"))
                    assertNull(body["prompt_cache_key"])
                } else {
                    assertEquals("codex_cli_rs/0.178.0", request.getHeader("User-Agent"))
                    assertEquals("codex_cli_rs", request.getHeader("originator"))
                    val session = request.getHeader("session-id")!!
                    assertEquals(UUID.fromString(session).toString(), session)
                    assertEquals(session, request.getHeader("thread-id"))
                    assertEquals(session, request.getHeader("x-client-request-id"))
                    assertNull("Codex never sends OpenCode headers", request.getHeader("x-opencode-client"))
                    assertNull(request.getHeader("x-opencode-session"))
                    assertNull(request.getHeader("x-opencode-request"))
                    sessions += session
                    assertEquals("application/json, text/event-stream", request.getHeader("Accept"))
                    assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
                    assertEquals(listOf("bash", "read"), body.getValue("tools").jsonArray.map {
                        val tool = it.jsonObject
                        if (protocol == "responses") tool.getValue("name").jsonPrimitive.content
                        else tool.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
                    })
                    if (protocol == "responses") {
                        assertEquals(session, body.getValue("prompt_cache_key").jsonPrimitive.content)
                        assertEquals("auto", body.getValue("tool_choice").jsonPrimitive.content)
                        assertFalse(body.getValue("parallel_tool_calls").jsonPrimitive.boolean)
                        assertEquals(listOf("reasoning.encrypted_content"), body.getValue("include").jsonArray.map { it.jsonPrimitive.content })
                    } else {
                        assertNull(body["prompt_cache_key"])
                        assertNull(body["tool_choice"])
                        assertNull(body["parallel_tool_calls"])
                        assertNull(body["include"])
                    }
                }
            }
            // One stable session for every request from this client; all three Codex headers carry it.
            assertEquals(2, sessions.size)
            assertEquals(setOf(sessions.first()), sessions.toSet())
        } finally { server.shutdown() }
    }

    @Test fun codexWinsOverOpenCodeWhenBothFlagsAreSet() = runBlocking {
        val (server, transport) = server()
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sse("responses", "{\"message\":\"hello\",\"operations\":[]}")))
            withTimeout(10_000) { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                AssistantConnection(server.url("/v1").toString(), "fixture-model", "responses", openCodeCompat = true, codexCompat = true), "contract",
                listOf(AssistantMessage("user", "request"))) { }
            }
            val request = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("codex_cli_rs/0.178.0", request.getHeader("User-Agent"))
            assertNull(request.getHeader("x-opencode-client"))
            assertNull(request.getHeader("x-opencode-session"))
            assertNull(request.getHeader("x-opencode-request"))
            assertNotNull(request.getHeader("session-id"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("Unavailable in this client. Never call this tool; use the other tools instead.",
                body.getValue("tools").jsonArray.first().jsonObject.getValue("description").jsonPrimitive.content)
        } finally { server.shutdown() }
    }

    @Test fun cancellationClosesTheRequestAndSuppressesDelayedReply() = runBlocking {
        val (server, transport) = server()
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody(sse("chat", "{\"message\":\"late\"}")).setBodyDelay(1, TimeUnit.SECONDS))
            val updates = AtomicInteger()
            val request = async { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                AssistantConnection(server.url("/v1").toString(), "model"), "contract",
                listOf(AssistantMessage("user", "request"))) { updates.incrementAndGet() }
            }
            assertNotNull(withContext(Dispatchers.IO) { server.takeRequest(5, TimeUnit.SECONDS) })
            withTimeout(5_000) { request.cancelAndJoin() }
            assertTrue(request.isCancelled)
            assertEquals(0, updates.get())
        } finally { server.shutdown() }
    }

    @Test fun permissionRevokedWhileLoadingKeyPreventsEveryNetworkSend() = runBlocking {
        val (server, transport) = server()
        try {
            val authorized = AtomicBoolean(true)
            val keyReads = AtomicInteger()
            val error = runCatching { withTimeout(5_000) {
                AssistantClient(transport, { keyReads.incrementAndGet(); authorized.set(false); "fixture-secret" }, { authorized.get() }).complete(
                    AssistantConnection(server.url("/v1").toString(), "model"), "contract",
                    listOf(AssistantMessage("user", "request"))) { }
            } }.exceptionOrNull()
            assertNotNull(error)
            assertEquals(1, keyReads.get())
            assertEquals(0, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun completeLookingJsonInInterruptedStreamIsNeverAccepted() = runBlocking {
        val (server, transport) = server()
        try {
            for (protocol in AssistantProtocol.protocols) {
                val previews = mutableListOf<String>()
                server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                    .setBody(sse(protocol, "{\"message\":\"not ", finish = false) +
                        sse(protocol, "complete\",\"operations\":[]}", finish = false)))
                val error = runCatching { withTimeout(5_000) { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                    AssistantConnection(server.url("/v1").toString(), "model", protocol), "contract",
                    listOf(AssistantMessage("user", "request"))) { previews.add(it) }
                } }.exceptionOrNull()
                assertEquals("not complete", previews.last())
                assertTrue(error is AssistantFailure)
                assertEquals("response_incomplete", (error as AssistantFailure).reason)
                assertNull(error.displayText)
            }
        } finally { server.shutdown() }
    }

    @Test fun authoritativeCompletionsSurviveCrLfMultilineDataAndFinalEof() = runBlocking {
        val (server, transport) = server()
        try {
            for (protocol in listOf("chat", "responses")) {
                val text = "{\"message\":\"complete\",\"operations\":[]}"
                val terminal = when (protocol) {
                    "chat" -> buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject {
                        put("finish_reason", "stop")
                        put("message", buildJsonObject { put("content", text) })
                    }) }) }
                    else -> buildJsonObject {
                        put("type", "response.completed")
                        put("response", buildJsonObject {
                            put("status", "completed")
                            put("output", buildJsonArray { add(buildJsonObject {
                                put("type", "message"); put("content", buildJsonArray { add(buildJsonObject {
                                    put("type", "output_text"); put("text", text)
                                }) })
                            }) })
                        })
                    }
                }.toString()
                val split = terminal.indexOf(',')
                val wire = "\uFEFF: keepalive\r\n\r\n" + sse(protocol, "{\"message\":", finish = false).replace("\n", "\r\n") +
                    "event: " + (if (protocol == "responses") "response.completed" else "message") + "\r\n" +
                    "data: " + terminal.substring(0, split + 1) + "\r\ndata: " + terminal.substring(split + 1)
                server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(wire))
                val reply = withTimeout(5_000) { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                    AssistantConnection(server.url("/v1").toString(), "model", protocol), "contract",
                    listOf(AssistantMessage("user", "request"))) { }
                }
                assertEquals("complete", reply.getValue("message").jsonPrimitive.content)
                assertTrue(reply.getValue("operations").jsonArray.isEmpty())
            }
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun completedPureProseIsReadOnlyAndDamagedJsonRemainsUnusable() = runBlocking {
        val (server, transport) = server()
        try {
            for (protocol in AssistantProtocol.protocols) {
                for (text in listOf("Please read the current schema first.", "{\"message\":\"cut")) {
                    server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse(protocol, text)))
                    val error = runCatching { withTimeout(5_000) { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                        AssistantConnection(server.url("/v1").toString(), "model", protocol), "contract",
                        listOf(AssistantMessage("user", "request"))) { }
                    } }.exceptionOrNull()
                    assertTrue(error is AssistantFailure)
                    assertEquals("response_format", (error as AssistantFailure).reason)
                    assertEquals(if (text.startsWith("{")) null else text, error.displayText)
                }
            }
            assertEquals(6, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun revocationDuringPreviewSuppressesCompletedJsonAndReadOnlyProse() = runBlocking {
        val (server, transport) = server()
        try {
            for (text in listOf("{\"message\":\"complete\"}", "A completed explanation.")) {
                val authorized = AtomicBoolean(true)
                server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse("chat", text)))
                val error = runCatching { withTimeout(5_000) { AssistantClient(transport, { "fixture-secret" }, { authorized.get() }).complete(
                    AssistantConnection(server.url("/v1").toString(), "model"), "contract",
                    listOf(AssistantMessage("user", "request"))) { authorized.set(false) }
                } }.exceptionOrNull()
                assertTrue(error is AssistantFailure)
                assertEquals("connection_changed", (error as AssistantFailure).reason)
                assertNull(error.displayText)
            }
        } finally { server.shutdown() }
    }

    @Test fun truncatedChatStreamKeepsItsReadableFragmentOnTokenLimit() = runBlocking {
        val (server, transport) = server()
        try {
            // The model was cut off mid-JSON, but the message it had already produced is still readable.
            val fragment = "{\"message\":\"已完成一半的说明"
            val event = { delta: JsonObject, stop: String? ->
                buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject {
                    put("delta", delta)
                    if (stop != null) put("finish_reason", stop)
                }) }) }.toString()
            }
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: " + event(buildJsonObject { put("content", fragment) }, null) + "\n\n" +
                    "data: " + event(buildJsonObject { }, "length") + "\n\n"))
            val previews = mutableListOf<String>()
            val error = runCatching { withTimeout(5_000) { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                AssistantConnection(server.url("/v1").toString(), "model"), "contract",
                listOf(AssistantMessage("user", "request"))) { previews += it }
            } }.exceptionOrNull()
            assertTrue(error is AssistantFailure)
            assertEquals("response_token_limit", (error as AssistantFailure).reason)
            assertEquals("已完成一半的说明", error.displayText)
            assertEquals("已完成一半的说明", previews.last())
            val body = server.takeRequest(5, TimeUnit.SECONDS)!!.body.readUtf8()
            assertEquals(AssistantProtocol.MAX_OUTPUT_TOKENS,
                Json.parseToJsonElement(body).jsonObject.getValue("max_tokens").jsonPrimitive.int)
        } finally { server.shutdown() }
    }

    @Test fun truncatedChatStreamWithoutMessageJsonHasNoDisplayText() = runBlocking {
        val (server, transport) = server()
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                sse("chat", "{\"operations\":", finish = false) +
                    "data: {\"choices\":[{\"delta\":{\"content\":\"[{\\\"path\\\":\\\"a\\\"}\"},\"finish_reason\":\"length\"}]}\n\n"))
            val error = runCatching { withTimeout(5_000) { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                AssistantConnection(server.url("/v1").toString(), "model"), "contract",
                listOf(AssistantMessage("user", "request"))) { }
            } }.exceptionOrNull()
            assertTrue(error is AssistantFailure)
            assertEquals("response_token_limit", (error as AssistantFailure).reason)
            assertNull(error.displayText)
        } finally { server.shutdown() }
    }

    @Test fun errorsNeverIncludeAnEchoedCredentialOrRemoteBody() = runBlocking {
        val (server, transport) = server()
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("fixture-secret: untrusted remote error"))
            val error = runCatching { withTimeout(5_000) { AssistantClient(transport, { "fixture-secret" }, { true }).complete(
                AssistantConnection(server.url("/v1").toString(), "model"), "contract",
                listOf(AssistantMessage("user", "request"))) { }
            } }.exceptionOrNull()
            assertTrue(error is AssistantFailure)
            assertEquals(401, (error as AssistantFailure).status)
            assertFalse(error.toString().contains("fixture-secret"))
            assertFalse(error.toString().contains("remote error"))
        } finally { server.shutdown() }
    }
}
