/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class AssistantProtocolTest {
    @Test fun mapsBaseAndFullEndpointsAndRejectsCredentialBearingUrls() {
        assertEquals("https://model.example/v1/chat/completions", AssistantProtocol.endpoint(
            AssistantConnection("https://model.example/v1", "model")).toString())
        assertEquals("https://model.example/v1/responses", AssistantProtocol.endpoint(
            AssistantConnection("https://model.example/v1/chat/completions", "model", "responses")).toString())
        assertEquals("https://model.example/v1/messages", AssistantProtocol.endpoint(
            AssistantConnection("https://model.example/v1/messages/", "model", "anthropic")).toString())
        for (url in listOf("http://model.example/v1", "https://key@model.example/v1", "https://model.example/v1?key=x", "https://model.example/v1#key")) {
            assertTrue(url, runCatching { AssistantProtocol.endpoint(AssistantConnection(url, "model")) }.isFailure)
        }
    }

    @Test fun allProtocolsKeepHistoryAsTextAndHaveOnlyOneSystemInstruction() {
        val messages = listOf(AssistantMessage("user", "previous request"), AssistantMessage("assistant", "reference only"), AssistantMessage("user", "current context"))
        for (protocol in AssistantProtocol.protocols) {
            val body = AssistantProtocol.request(AssistantConnection("https://model.example/v1", "chosen", protocol), "contract", messages)
            assertTrue(body.getValue("stream").jsonPrimitive.boolean)
            assertEquals("chosen", body.getValue("model").jsonPrimitive.content)
            when (protocol) {
                "chat" -> {
                    val entries = body.getValue("messages").jsonArray
                    assertEquals(4, entries.size)
                    assertEquals("system", entries.first().jsonObject.getValue("role").jsonPrimitive.content)
                    // Without an explicit budget most compatible gateways cut long replies far too early.
                    assertEquals(AssistantProtocol.MAX_OUTPUT_TOKENS, body.getValue("max_tokens").jsonPrimitive.int)
                }
                "responses" -> {
                    assertFalse(body.getValue("store").jsonPrimitive.boolean)
                    assertEquals("contract", body.getValue("instructions").jsonPrimitive.content)
                    assertEquals(3, body.getValue("input").jsonArray.size)
                    assertEquals(AssistantProtocol.MAX_OUTPUT_TOKENS, body.getValue("max_output_tokens").jsonPrimitive.int)
                }
                "anthropic" -> {
                    assertEquals("contract", body.getValue("system").jsonPrimitive.content)
                    assertEquals(8192, body.getValue("max_tokens").jsonPrimitive.int)
                    assertEquals(AssistantProtocol.MAX_OUTPUT_TOKENS, body.getValue("max_tokens").jsonPrimitive.int)
                    assertEquals(3, body.getValue("messages").jsonArray.size)
                }
            }
        }
    }

    @Test fun openCodeCompatibilityAddsToolsOnlyForChatAndResponses() {
        val messages = listOf(AssistantMessage("user", "request"))
        for (protocol in AssistantProtocol.protocols) {
            val plain = AssistantProtocol.request(AssistantConnection("https://model.example/v1", "chosen", protocol), "contract", messages)
            assertNull("$protocol must not send tools unless enabled", plain["tools"])
            val enabled = AssistantProtocol.request(AssistantConnection("https://model.example/v1", "chosen", protocol, openCodeCompat = true), "contract", messages)
            assertTrue(enabled.getValue("stream").jsonPrimitive.boolean)
            if (protocol == "anthropic") {
                assertNull("anthropic never uses the OpenCode shape", enabled["tools"])
                continue
            }
            assertEquals(AssistantProtocol.MAX_OUTPUT_TOKENS, enabled.getValue(if (protocol == "chat") "max_tokens" else "max_output_tokens").jsonPrimitive.int)
            val tools = enabled.getValue("tools").jsonArray
            assertEquals(listOf("bash", "read"), tools.map {
                val tool = it.jsonObject
                if (protocol == "responses") tool.getValue("name").jsonPrimitive.content
                else tool.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
            })
            tools.forEach {
                val tool = it.jsonObject
                val descriptor = if (protocol == "responses") tool else tool.getValue("function").jsonObject
                assertEquals("function", tool.getValue("type").jsonPrimitive.content)
                if (protocol == "responses") assertFalse("responses flattens the function", tool.containsKey("function"))
                assertTrue(descriptor.getValue("description").jsonPrimitive.content.isNotBlank())
                val parameters = descriptor.getValue("parameters").jsonObject
                assertEquals("object", parameters.getValue("type").jsonPrimitive.content)
                assertTrue(parameters.getValue("properties").jsonObject.isEmpty())
            }
        }
    }

    @Test fun openCodeIdsMatchTheReferenceBitLayout() {
        val session = AssistantProtocol.openCodeId("ses", descending = true, now = 0x1234567890L, randomHex = "abcdef01234567")
        val message = AssistantProtocol.openCodeId("msg", descending = false, now = 0x1234567890L, randomHex = "ABCDEF0123456789")
        val value = (0x1234567890L shl 12) + 1
        assertEquals("ses_" + (value.inv() and 0xFFFFFFFFFFFFL).toString(16).padStart(12, '0') + "abcdef01234567", session)
        assertEquals("msg_" + (value and 0xFFFFFFFFFFFFL).toString(16).padStart(12, '0') + "abcdef01234567", message)
        assertEquals(30, session.length)
        assertEquals(30, message.length)
        val generated = AssistantProtocol.openCodeId("msg", descending = false)
        assertTrue(Regex("^msg_[0-9a-f]{12}[0-9a-f]{14}$").matches(generated))
        assertFalse(AssistantProtocol.openCodeEnabled(AssistantConnection("https://model.example/v1", "m", "anthropic", openCodeCompat = true)))
        assertTrue(AssistantProtocol.openCodeEnabled(AssistantConnection("https://model.example/v1", "m", "chat", openCodeCompat = true)))
    }

    @Test fun codexCompatibilityMatchesTheReferenceRequestShape() {
        val messages = listOf(AssistantMessage("user", "request"))
        for (protocol in AssistantProtocol.protocols) {
            val plain = AssistantProtocol.request(AssistantConnection("https://model.example/v1", "chosen", protocol), "contract", messages)
            assertNull("$protocol must not send tools unless enabled", plain["tools"])
            val enabled = AssistantProtocol.request(
                AssistantConnection("https://model.example/v1", "chosen", protocol, codexCompat = true), "contract", messages, codexSession = "fixture-session")
            assertTrue(enabled.getValue("stream").jsonPrimitive.boolean)
            if (protocol == "anthropic") {
                assertNull("anthropic never uses the Codex shape", enabled["tools"])
                assertNull(enabled["prompt_cache_key"])
                continue
            }
            val tools = enabled.getValue("tools").jsonArray
            assertEquals(listOf("bash", "read"), tools.map {
                val tool = it.jsonObject
                if (protocol == "responses") tool.getValue("name").jsonPrimitive.content
                else tool.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
            })
            tools.forEach {
                val tool = it.jsonObject
                val descriptor = if (protocol == "responses") tool else tool.getValue("function").jsonObject
                assertEquals("function", tool.getValue("type").jsonPrimitive.content)
                if (protocol == "responses") assertFalse("responses flattens the function", tool.containsKey("function"))
                assertEquals("Unavailable in this client. Never call this tool; use the other tools instead.",
                    descriptor.getValue("description").jsonPrimitive.content)
                val parameters = descriptor.getValue("parameters").jsonObject
                assertEquals("object", parameters.getValue("type").jsonPrimitive.content)
                assertTrue(parameters.getValue("properties").jsonObject.isEmpty())
            }
            if (protocol == "responses") {
                assertEquals("auto", enabled.getValue("tool_choice").jsonPrimitive.content)
                assertFalse(enabled.getValue("parallel_tool_calls").jsonPrimitive.boolean)
                assertEquals(listOf("reasoning.encrypted_content"), enabled.getValue("include").jsonArray.map { it.jsonPrimitive.content })
                assertEquals("fixture-session", enabled.getValue("prompt_cache_key").jsonPrimitive.content)
            } else {
                assertNull("chat only adds tools", enabled["tool_choice"])
                assertNull(enabled["parallel_tool_calls"])
                assertNull(enabled["include"])
                assertNull(enabled["prompt_cache_key"])
            }
        }
        // Codex wins when a hand-edited profile sets both flags; Anthropic enables neither.
        val both = AssistantConnection("https://model.example/v1", "m", "chat", openCodeCompat = true, codexCompat = true)
        assertTrue(AssistantProtocol.codexEnabled(both))
        assertFalse(AssistantProtocol.openCodeEnabled(both))
        val bothBody = AssistantProtocol.request(both, "contract", messages)
        assertEquals("Unavailable in this client. Never call this tool; use the other tools instead.",
            bothBody.getValue("tools").jsonArray.first().jsonObject.getValue("function").jsonObject.getValue("description").jsonPrimitive.content)
        assertFalse(AssistantProtocol.codexEnabled(AssistantConnection("https://model.example/v1", "m", "anthropic", codexCompat = true)))
        assertTrue(AssistantProtocol.codexEnabled(AssistantConnection("https://model.example/v1", "m", "responses", codexCompat = true)))
        val generated = AssistantProtocol.request(AssistantConnection("https://model.example/v1", "m", "responses", codexCompat = true), "contract", messages)
        val cacheKey = generated.getValue("prompt_cache_key").jsonPrimitive.content
        assertEquals(cacheKey, UUID.fromString(cacheKey).toString())
    }

    @Test fun unstructuredMixedOrOversizedRepliesCannotProduceAProposal() {
        val valid = "{\"message\":\"review\",\"operations\":[]}"
        assertEquals("review", AssistantProtocol.reply(valid).getValue("message").jsonPrimitive.content)
        for (invalid in listOf("plain reply", "{\"message\":5}", "{\"message\":\"x\",\"execute\":true}",
            "{\"message\":\"x\",\"operations\":[{}],\"read\":[{}]}", "{\"message\":\"x\",\"operations\":\"run\"}",
            buildJsonObject { put("message", "x".repeat(32 * 1024 + 1)) }.toString())) {
            assertTrue(invalid.take(100), runCatching { AssistantProtocol.reply(invalid) }.isFailure)
        }
        val preview = AssistantProtocol.messagePreview("{\"message\":\"first\\nsecond\\u4e2d")
        assertEquals("first\nsecond中", preview)
    }

    @Test fun completeLookingJsonWithoutStreamCompletionIsRejected() {
        val reply = "{\"message\":\"ok\"}"
        val decoder = AssistantStreamDecoder("chat")
        decoder.accept("message", buildJsonObject {
            put("choices", buildJsonArray { add(buildJsonObject { put("delta", buildJsonObject { put("content", reply) }) }) })
        }.toString())
        assertEquals(reply, decoder.text)
        assertFalse(decoder.completed)
        assertTrue(runCatching { decoder.finish() }.isFailure)
        decoder.accept("message", "[DONE]")
        assertEquals(reply, decoder.finish())
    }

    @Test fun completionMarkersAreSpecificToTheSelectedProtocol() {
        for (protocol in listOf("responses", "anthropic")) {
            assertTrue(runCatching { AssistantStreamDecoder(protocol).accept("message", "[DONE]") }.isFailure)
        }
        val responses = AssistantStreamDecoder("responses")
        assertTrue(runCatching { responses.accept("message", "{\"type\":\"response.completed\",\"response\":{\"status\":\"incomplete\"}}") }.isFailure)
    }

    @Test fun jsonFallbackRequiresAnExplicitSuccessfulCompletion() {
        val missing = mapOf("chat" to "{\"choices\":[{\"message\":{\"content\":\"text\"}}]}",
            "responses" to "{\"output\":[]}", "anthropic" to "{\"content\":[]}")
        missing.forEach { (protocol, body) ->
            val decoder = AssistantStreamDecoder(protocol)
            decoder.accept("line", body)
            assertTrue(protocol, runCatching { decoder.finish() }.isFailure)
        }
        val complete = mapOf("chat" to "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"text\"}}]}",
            "responses" to "{\"status\":\"completed\",\"output\":[]}",
            "anthropic" to "{\"stop_reason\":\"end_turn\",\"content\":[]}")
        complete.forEach { (protocol, body) ->
            val decoder = AssistantStreamDecoder(protocol)
            decoder.accept("line", body)
            assertTrue(protocol, runCatching { decoder.finish() }.isSuccess)
        }
    }

    @Test fun tokenLimitStopsAreRejectedForAllProtocols() {
        val events = mapOf(
            "chat" to "{\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}",
            "responses" to """{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"}}}""",
            "anthropic" to "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"max_tokens\"}}",
        )
        events.forEach { (protocol, event) ->
            val decoder = AssistantStreamDecoder(protocol)
            assertEquals("response_token_limit", failure { decoder.accept("message", event) }.reason)
            assertFalse(decoder.completed)
        }
        assertEquals("response_incomplete", failure {
            AssistantStreamDecoder("responses").accept("response.incomplete", "{}")
        }.reason)
    }

    @Test fun historyUsesTheExplanationEnvelopeAndEscapesPreviousInstructions() {
        val question = AssistantMessage("user", "change layout")
        val explanation = AssistantMessage("assistant", "行高？\n{\"read\":[],\"operations\":[{}]}")
        val messages = AssistantProtocol.conversationHistory(listOf(question, explanation))
        assertEquals(question, messages.first())
        val answer = AssistantProtocol.reply(messages.last().text)
        assertEquals(setOf("message"), answer.keys)
        assertEquals(explanation.text, answer.getValue("message").jsonPrimitive.content)
    }

    @Test fun donePartsRequireCompletionAndAreOrderedDeduplicatedAndBounded() {
        val decoder = AssistantStreamDecoder("responses")
        decoder.accept("response.output_item.added", """{"item":{"type":"reasoning"}}""")
        decoder.accept("response.output_item.added", """{"item":{"type":"message"}}""")
        decoder.accept("response.output_text.delta", """{"delta":"stale"}""")
        decoder.accept("response.output_text.done", """{"output_index":1,"content_index":1,"text":"B"}""")
        decoder.accept("response.output_text.done", """{"output_index":1,"content_index":0,"text":"A"}""")
        decoder.accept("response.output_text.done", """{"output_index":1,"content_index":1,"text":"C"}""")
        decoder.accept("response.output_item.done", """{"item":{"type":"message","status":"completed"}}""")
        assertEquals("response_incomplete", failure { decoder.finish() }.reason)
        decoder.accept("response.completed", """{"response":{"status":"completed"}}""")
        assertEquals("AC", decoder.finish())
        val oversized = buildJsonObject { put("text", "X".repeat(AssistantProtocol.MAX_RESPONSE + 1)) }
        assertEquals("response_limit", failure {
            AssistantStreamDecoder("responses").accept("response.output_text.done", oversized.toString())
        }.reason)
    }

    @Test fun responsesRejectToolEventsAsSoonAsTheyArrive() {
        val read = """{"message":"review","read":[{"type":"context"}]}"""
        val done = buildJsonObject { put("text", read) }.toString()
        for ((event, data) in listOf(
            "response.output_item.added" to """{"item":{"type":"function_call","name":"read"}}""",
            "message" to """{"type":"response.output_item.done","item":{"type":"custom_tool_call"}}""",
            "response.function_call_arguments.delta" to """{"delta":"{"}""",
            "message" to """{"type":"response.function_call_arguments.done","arguments":"{}"}""",
            "response.custom_tool_call_input.delta" to """{"delta":"a"}""",
            "message" to """{"type":"response.custom_tool_call_input.done","input":"abc"}""",
        )) {
            val decoder = AssistantStreamDecoder("responses")
            decoder.accept("response.output_text.done", done)
            val error = failure { decoder.accept(event, data) }
            assertEquals("$event $data", "response_incomplete", error.reason)
            assertFalse(decoder.completed)
            assertNull(error.displayText)
        }
    }

    @Test fun doneTextCannotOverrideAuthoritativeTextOrAnUnfinishedOutputItem() {
        val decoder = AssistantStreamDecoder("responses")
        decoder.accept("response.output_text.done", """{"text":"old"}""")
        decoder.accept("response.completed", completedResponse("new"))
        assertEquals("new", decoder.finish())
        for (item in listOf("""{"type":"function_call"}""", """{"type":"message","status":"incomplete"}""")) {
            val incomplete = AssistantStreamDecoder("responses")
            incomplete.accept("response.output_text.done", """{"text":"old"}""")
            assertEquals("response_incomplete", failure {
                incomplete.accept("response.completed", """{"response":{"status":"completed","output":[$item]}}""")
            }.reason)
        }
    }

    @Test fun completeJsonFencesAcceptCrLfCaseAndBomWithoutRepairingTheBody() {
        val json = "{\"message\":\"review\",\"operations\":[]}"
        val fence = 96.toChar().toString().repeat(3)
        for (raw in listOf(json, "\uFEFF" + json, "\uFEFF" + fence + "JSON\r\n" + json + "\r\n" + fence,
            fence + "\r" + json + "\r" + fence)) {
            assertEquals(AssistantProtocol.reply(json), AssistantProtocol.reply(raw))
        }
        for (raw in listOf(fence + "json\n" + json, fence + "json\n{\"message\":\"cut" + fence,
            fence + "json\n" + json + "\n" + fence + " trailing text", "Here is the result: " + json)) {
            val error = failure { AssistantProtocol.reply(raw) }
            assertEquals("response_format", error.reason)
            assertNull(error.displayText)
        }
    }

    @Test fun onlyCompletedBoundedPureProseIsAvailableForReadOnlyDisplay() {
        val prose = "请先读取当前方案，再决定是否修改。"
        val error = failure { AssistantProtocol.reply(prose) }
        assertEquals("response_format", error.reason)
        assertEquals(prose, error.displayText)
        for (raw in listOf("", "null", "true", "123", "\"text\"", "[]", "{\"message\":\"cut",
            "\"operations\":[{}]", "message: unfinished", "{\"message\":\"x\",\"execute\":true}",
            "{\"message\":\"x\",\"read\":[{}],\"operations\":[{}]}")) {
            assertNull(raw, failure { AssistantProtocol.reply(raw) }.displayText)
        }
        assertEquals("response_limit", failure { AssistantProtocol.reply("x".repeat(AssistantProtocol.MAX_MESSAGE + 1)) }.reason)
        assertEquals("response_limit", failure { AssistantProtocol.reply("x".repeat(AssistantProtocol.MAX_RESPONSE + 1)) }.reason)
        for ((key, size) in listOf("read" to 17, "operations" to 129)) {
            val oversized = buildJsonObject {
                put("message", "review")
                put(key, buildJsonArray { repeat(size) { add(buildJsonObject {}) } })
            }
            val oversizedError = failure { AssistantProtocol.reply(oversized.toString()) }
            assertEquals("response_limit", oversizedError.reason)
            assertNull(oversizedError.displayText)
        }
    }

    @Test fun completedResponsesOutputReplacesPartialOrStaleDeltas() {
        val finalText = "{\"message\":\"fresh\",\"operations\":[]}"
        for (partial in listOf("{\"message\":", "{\"message\":\"stale\",\"operations\":[]}")) {
            val decoder = AssistantStreamDecoder("responses")
            decoder.accept("response.output_text.delta", buildJsonObject { put("delta", partial) }.toString())
            decoder.accept("response.completed", completedResponse(finalText))
            assertTrue(decoder.completed)
            assertEquals(finalText, decoder.finish())
            assertEquals("fresh", AssistantProtocol.reply(decoder.text).getValue("message").jsonPrimitive.content)
        }
    }

    @Test fun chatCompletionCanContainAnAuthoritativeMessageInsteadOfADelta() {
        val finalText = "{\"message\":\"final\",\"operations\":[]}"
        val decoder = AssistantStreamDecoder("chat")
        decoder.accept("message", buildJsonObject {
            put("choices", buildJsonArray { add(buildJsonObject {
                put("delta", buildJsonObject { put("content", "{\"message\":") })
            }) })
        }.toString())
        decoder.accept("message", buildJsonObject {
            put("choices", buildJsonArray { add(buildJsonObject {
                put("finish_reason", "stop")
                put("message", buildJsonObject { put("content", finalText) })
            }) })
        }.toString())
        assertTrue(decoder.completed)
        assertEquals(finalText, decoder.finish())
    }

    @Test fun nullFieldsInChatStopFramesPreserveContentAndNeverMaskAnUnsuccessfulStop() {
        val decoder = AssistantStreamDecoder("chat")
        decoder.accept("message", """{"choices":[{"delta":{"content":"answer"}}]}""")
        decoder.accept("message", """{"choices":[{"delta":null,"message":null,"finish_reason":"stop"}]}""")
        assertEquals("answer", decoder.finish())
        val truncated = AssistantStreamDecoder("chat")
        assertEquals("response_token_limit", failure {
            truncated.accept("message", """{"choices":[{"delta":{"content":"final fragment"},"message":null,"finish_reason":"length"}]}""")
        }.reason)
        assertEquals("final fragment", truncated.text)
        assertEquals("response_incomplete", failure { AssistantProtocol.reply("""{"message":" "}""") }.reason)
    }

    @Test fun finalTranscriptPreservesTheEntireAcceptedMessageAcrossTheFormerUtf16Boundary() {
        val text = "中".repeat(16383) + "🧮" + "文".repeat(16383)
        val reply = AssistantProtocol.reply(buildJsonObject { put("message", text) }.toString())
        val message = AssistantMessage("assistant", reply.getValue("message").jsonPrimitive.content)
        val stored = AssistantHistoryCodec.encode(listOf(message))
        assertEquals(text, AssistantHistoryCodec.decode(stored).single().text)
    }

    @Test fun anthropicRequiresASuccessfulStopReasonBeforeMessageStop() {
        val missing = AssistantStreamDecoder("anthropic")
        assertEquals("response_incomplete", failure { missing.accept("message_stop", "{\"type\":\"message_stop\"}") }.reason)
        assertFalse(missing.completed)
        for (reason in listOf("end_turn", "stop_sequence")) {
            val decoder = AssistantStreamDecoder("anthropic")
            decoder.accept("message_delta", buildJsonObject {
                put("delta", buildJsonObject { put("stop_reason", reason) })
            }.toString())
            assertFalse(decoder.completed)
            decoder.accept("message_stop", "{\"type\":\"message_stop\"}")
            assertTrue(decoder.completed)
        }
    }

    @Test fun malformedEventsProviderRejectionsAndInterruptedRepliesHaveDistinctFailures() {
        assertEquals("response_format", failure { AssistantStreamDecoder("chat").accept("message", "{broken") }.reason)
        for ((protocol, event) in listOf(
            "chat" to "{\"choices\":[{\"finish_reason\":\"content_filter\",\"delta\":{}}]}",
            "chat" to "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"refusal\":\"no\"}}]}",
            "responses" to "{\"type\":\"response.refusal.delta\",\"delta\":\"no\"}",
            "responses" to "{\"type\":\"response.failed\"}",
            "anthropic" to "{\"type\":\"error\",\"error\":{\"message\":\"remote secret\"}}")) {
            val error = failure { AssistantStreamDecoder(protocol).accept("message", event) }
            assertEquals("response_provider", error.reason)
            assertNull(error.displayText)
            assertFalse(error.toString().contains("remote secret"))
        }
        val interrupted = AssistantStreamDecoder("chat")
        interrupted.accept("message", "{\"choices\":[{\"delta\":{\"content\":\"plain but interrupted\"}}]}")
        val error = failure { interrupted.finish() }
        assertEquals("response_incomplete", error.reason)
        assertNull(error.displayText)
    }

    @Test fun structuredReasoningBlocksAndRefusalsCannotBecomeReplyText() {
        assertEquals("text", AssistantProtocol.messageText(Json.parseToJsonElement(
            "{\"content\":\"text\",\"refusal\":null,\"tool_calls\":null,\"function_call\":null}").jsonObject))
        assertEquals("response_incomplete", failure { AssistantProtocol.messageText(Json.parseToJsonElement(
            "{\"content\":\"text\",\"tool_calls\":[{}]}").jsonObject) }.reason)
        val response = Json.parseToJsonElement(completedResponse("{\"message\":\"ok\"}")).jsonObject.getValue("response").jsonObject
        assertEquals("{\"message\":\"ok\"}", AssistantProtocol.fullText("responses", response))
        assertEquals("response_provider", failure { AssistantProtocol.contentText(buildJsonArray {
            add(buildJsonObject { put("type", "refusal"); put("refusal", "not an answer") })
        }) }.reason)
        assertEquals("", AssistantProtocol.contentText(buildJsonArray {
            add(buildJsonObject { put("type", "thinking"); put("text", "private reasoning") })
        }))
    }

    @Test fun incrementalFinalAndJsonFallbackBodiesKeepTheResponseBudget() {
        val tooLong = "x".repeat(AssistantProtocol.MAX_RESPONSE + 1)
        val delta = AssistantStreamDecoder("responses")
        assertEquals("response_limit", failure { delta.accept("response.output_text.delta", buildJsonObject { put("delta", tooLong) }.toString()) }.reason)
        val final = AssistantStreamDecoder("responses")
        assertEquals("response_limit", failure { final.accept("response.completed", completedResponse(tooLong)) }.reason)
        assertEquals("response_limit", failure { AssistantStreamDecoder("chat").accept("line", tooLong) }.reason)
    }

    private fun completedResponse(text: String): String = buildJsonObject {
        put("type", "response.completed")
        put("response", buildJsonObject {
            put("status", "completed")
            put("output", buildJsonArray {
                add(buildJsonObject { put("type", "reasoning"); put("content", buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", "not assistant output") })
                }) })
                add(buildJsonObject { put("type", "message"); put("content", buildJsonArray {
                    add(buildJsonObject { put("type", "output_text"); put("text", text) })
                }) })
            })
        })
    }.toString()

    private fun failure(block: () -> Any?): AssistantFailure {
        val error = runCatching(block).exceptionOrNull()
        assertTrue("Expected AssistantFailure, got " + error, error is AssistantFailure)
        return error as AssistantFailure
    }

    @Test fun historyIsBoundedAndCannotLoadSystemContextOrOperations() {
        assertNotEquals(AssistantHistoryCodec.key("layout"), AssistantHistoryCodec.key("rime"))
        val encoded = AssistantHistoryCodec.encode((0..50).map { AssistantMessage(if (it % 2 == 0) "user" else "assistant", "x".repeat(20000)) } +
            AssistantMessage("system", "secret system context"))
        val decoded = AssistantHistoryCodec.decode(encoded)
        assertTrue(decoded.size <= AssistantHistoryCodec.MAX_MESSAGES)
        assertTrue(decoded.sumOf { it.text.length } <= AssistantHistoryCodec.MAX_CHARS)
        assertFalse(encoded.contains("secret system context"))
        assertTrue(AssistantHistoryCodec.decode("[{\"role\":\"assistant\",\"text\":\"old\",\"operations\":[{}]}]").isEmpty())
        assertTrue(AssistantHistoryCodec.decode("[{\"role\":\"system\",\"text\":\"context\"}]").isEmpty())
    }

    @Test fun cancelledSupersededAndClosedRequestsCannotPublishOrApplyLate() = runBlocking {
        val gate = AssistantRequestGate()
        val old = gate.begin()
        val release = CompletableDeferred<Unit>()
        val late = async { release.await(); gate.current(old) }
        gate.invalidate()
        val current = gate.begin()
        release.complete(Unit)
        assertFalse(late.await())
        assertTrue(gate.current(current))
        gate.close()
        assertFalse(gate.current(current))
        assertTrue(runCatching { gate.begin() }.isFailure)
    }
}
