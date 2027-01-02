/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.fcitx.fcitx5.android.input.voice.js.JsAppHttp
import org.fcitx.fcitx5.android.input.voice.js.JsAppStreams
import org.fcitx.fcitx5.android.input.voice.js.StreamEvent
import java.util.UUID

internal data class AssistantMessage(val role: String, val text: String)

/** A closed or superseded request can never publish a proposal or apply it later. */
internal class AssistantRequestGate {
    private val serial = java.util.concurrent.atomic.AtomicLong()
    private val closed = java.util.concurrent.atomic.AtomicBoolean()
    fun begin(): Long { check(!closed.get()); return serial.incrementAndGet() }
    fun current(ticket: Long) = !closed.get() && serial.get() == ticket
    fun invalidate() { serial.incrementAndGet() }
    fun close() { closed.set(true); invalidate() }
}
internal class AssistantFailure(
    val reason: String,
    val status: Int? = null,
    /** Completed, unstructured assistant text only; never a response or proposal to apply. */
    val displayText: String? = null,
) : Exception(reason)

/** Protocol-only adapter; no mutation and no inherited JS capability or host grant. */
internal class AssistantClient(
    private val client: OkHttpClient = JsAppHttp.CLIENT,
    private val secret: (AssistantConnection) -> String? = AssistantConfigStore::secret,
    private val authorized: (AssistantConnection) -> Boolean = AssistantConfigStore::authorized,
) {
    /** One OpenCode-style session id per client instance, like the JS text assistant keeps per page. */
    private var openCodeSessionId: String? = null
    /** One Codex CLI session UUID per client instance, reused by its headers and prompt cache key. */
    private var codexSessionId: String? = null

    private fun openCodeSession(): String = openCodeSessionId ?: AssistantProtocol.openCodeId("ses", descending = true).also { openCodeSessionId = it }

    private fun codexSession(): String = codexSessionId ?: UUID.randomUUID().toString().also { codexSessionId = it }

    suspend fun complete(connection: AssistantConnection, system: String,
        messages: List<AssistantMessage>, onDelta: suspend (String) -> Unit): JsonObject = try {
        withTimeout(180_000) {
            coroutineScope {
                val destination = AssistantProtocol.endpoint(connection)
                val result = CompletableDeferred<JsonObject>()
                val decoder = AssistantStreamDecoder(connection.protocol)
                var lastPreview: String? = null
                var lastPreviewTime: Long? = null
                // Coalesce Markdown redraws, but flush the tail on completion or an interrupted stream.
                suspend fun publishPreview(force: Boolean) {
                    val now = System.nanoTime()
                    if (!force && lastPreviewTime?.let { now - it < 80_000_000L } == true) return
                    val preview = AssistantProtocol.messagePreview(decoder.text)
                    if (preview == lastPreview) return
                    onDelta(preview)
                    lastPreview = preview
                    lastPreviewTime = now
                }
                val streams = JsAppStreams(
                    scope = this,
                    checkUrl = { raw ->
                        val url = raw.toHttpUrl()
                        check(url == destination && authorized(connection)) { "Connection not authorized" }
                        url
                    },
                    secret = { secret(connection)?.takeIf(String::isNotBlank) ?: throw AssistantFailure("key") },
                    approve = { authorized(connection) },
                    authorizeSend = { check(it == destination && authorized(connection)) { "Connection not authorized" } },
                    client = client,
                    maxStreams = 1,
                    dispatch = { event, active ->
                        try {
                            currentCoroutineContext().ensureActive()
                            if (active() && !result.isCompleted) when (event) {
                                is StreamEvent.Chunk -> {
                                    if (!authorized(connection)) throw AssistantFailure("connection_changed")
                                    decoder.accept(event.event, event.data)
                                    publishPreview(force = decoder.completed)
                                    if (!authorized(connection)) throw AssistantFailure("connection_changed")
                                    if (decoder.completed) result.complete(AssistantProtocol.reply(decoder.text))
                                }
                                is StreamEvent.End -> {
                                    if (!authorized(connection)) throw AssistantFailure("connection_changed")
                                    result.complete(AssistantProtocol.reply(decoder.finish()))
                                }
                                is StreamEvent.Failed -> {
                                    val code = Regex("^HTTP ([0-9]{3})$").matchEntire(event.message)
                                        ?.groupValues?.get(1)?.toIntOrNull()
                                    throw AssistantFailure(if (code != null) "http" else "network", code)
                                }
                            }
                        } catch (cancel: CancellationException) {
                            result.cancel(cancel)
                            throw cancel
                        } catch (error: Throwable) {
                            result.completeExceptionally(if (error is AssistantFailure) error else AssistantFailure("response"))
                        }
                    },
                )
                try {
                    streams.start(buildJsonObject {
                        put("url", destination.toString()); put("method", "POST"); put("credential", "apiKey")
                        put("authHeader", if (connection.protocol == "anthropic") "x-api-key" else "Authorization")
                        put("authPrefix", if (connection.protocol == "anthropic") "" else "Bearer ")
                        val codex = AssistantProtocol.codexEnabled(connection)
                        put("headers", buildJsonObject {
                            if (codex) {
                                val session = codexSession()
                                put("Accept", "application/json, text/event-stream")
                                put("User-Agent", AssistantProtocol.CODEX_USER_AGENT)
                                put("originator", AssistantProtocol.CODEX_ORIGINATOR)
                                put("session-id", session)
                                put("thread-id", session)
                                put("x-client-request-id", session)
                            } else if (AssistantProtocol.openCodeEnabled(connection)) {
                                put("Accept", "application/json, text/event-stream")
                                put("User-Agent", AssistantProtocol.OPEN_CODE_USER_AGENT)
                                put("x-opencode-client", "cli")
                                put("x-opencode-session", openCodeSession())
                                put("x-opencode-request", AssistantProtocol.openCodeId("msg", descending = false))
                            } else {
                                put("Accept", "text/event-stream")
                            }
                            put("Content-Type", "application/json")
                            if (connection.protocol == "anthropic") put("anthropic-version", "2023-06-01")
                        })
                        put("body", AssistantProtocol.request(connection, system, messages, if (codex) codexSession() else null).toString())
                    })
                    result.await()
                } catch (failure: AssistantFailure) {
                    if (failure.reason in setOf("network", "response_incomplete", "response_format", "response_limit", "response_token_limit") &&
                        authorized(connection)) publishPreview(force = true)
                    // A truncated chat/JSON turn still has readable prose; keep it so the panel can record it.
                    if (failure.reason == "response_token_limit" && failure.displayText == null) {
                        val kept = AssistantProtocol.messagePreview(decoder.text).takeIf(String::isNotBlank)
                        if (kept != null) throw AssistantFailure(failure.reason, failure.status, kept)
                    }
                    throw failure
                } finally { streams.closeAll() }
            }
        }
    } catch (timeout: TimeoutCancellationException) { throw AssistantFailure("timeout") }
}

internal object AssistantProtocol {
    const val MAX_RESPONSE = 512 * 1024
    const val MAX_MESSAGE = 32 * 1024
    // Every protocol must request the same output budget; an absent limit falls back to a small provider default.
    const val MAX_OUTPUT_TOKENS = 8192
    val protocols = listOf("chat", "responses", "anthropic")
    private val routes = mapOf("chat" to "/chat/completions", "responses" to "/responses", "anthropic" to "/messages")
    const val OPEN_CODE_USER_AGENT = "opencode/2.3.2"
    private const val OPEN_CODE_TOOL_DESCRIPTION = "Unavailable in this client. Never call this tool. Return only text."
    const val CODEX_USER_AGENT = "codex_cli_rs/0.178.0"
    const val CODEX_ORIGINATOR = "codex_cli_rs"
    private const val CODEX_TOOL_DESCRIPTION = "Unavailable in this client. Never call this tool; use the other tools instead."

    fun supportsOpenCode(protocol: String): Boolean = protocol == "chat" || protocol == "responses"

    fun supportsCodex(protocol: String): Boolean = protocol == "chat" || protocol == "responses"

    fun codexEnabled(connection: AssistantConnection): Boolean =
        connection.codexCompat && supportsCodex(connection.protocol)

    /** Codex wins if a hand-edited profile ever sets both compatibility flags. */
    fun openCodeEnabled(connection: AssistantConnection): Boolean =
        connection.openCodeCompat && !codexEnabled(connection) && supportsOpenCode(connection.protocol)

    /** `ses_`/`msg_` + 12 opaque hex (time bucket, reversed for sessions) + 14 random hex, as opencode-cli.js. */
    fun openCodeId(prefix: String, descending: Boolean, now: Long = System.currentTimeMillis(), randomHex: String = UUID.randomUUID().toString().replace("-", "").take(14)): String {
        val value = (now shl 12) + 1
        val ordered = (if (descending) value.inv() else value) and 0xFFFFFFFFFFFFL
        return prefix + "_" + ordered.toString(16).padStart(12, '0') + randomHex.lowercase().take(14)
    }

    /** Compatibility descriptors only: this client never executes model tools. */
    fun openCodeTools(protocol: String): JsonArray = compatTools(protocol, OPEN_CODE_TOOL_DESCRIPTION)

    /** Compatibility descriptors only: this client never executes model tools. */
    fun codexTools(protocol: String): JsonArray = compatTools(protocol, CODEX_TOOL_DESCRIPTION)

    private fun compatTools(protocol: String, descriptionText: String): JsonArray = buildJsonArray {
        for (name in listOf("bash", "read")) {
            val description = JsonPrimitive(descriptionText)
            val parameters = buildJsonObject { put("type", "object"); put("properties", buildJsonObject {}) }
            add(if (protocol == "responses") buildJsonObject {
                put("type", "function"); put("name", name); put("description", description); put("parameters", parameters)
            } else buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject { put("name", name); put("description", description); put("parameters", parameters) })
            })
        }
    }

    // History stores display text. Use the same envelope as a completed explain turn on the wire.
    fun conversationHistory(messages: List<AssistantMessage>): List<AssistantMessage> = messages.map { item ->
        if (item.role == "assistant") item.copy(text = buildJsonObject { put("message", item.text) }.toString()) else item
    }

    fun endpoint(connection: AssistantConnection): HttpUrl {
        require(connection.endpoint.length <= 4096 && connection.protocol in protocols)
        val url = connection.endpoint.trim().toHttpUrl()
        require(url.isHttps && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null)
        val path = url.encodedPath.trimEnd('/')
        val base = (routes.values + "/models").firstOrNull { path.endsWith(it) }?.let { path.removeSuffix(it) } ?: path
        return url.newBuilder().encodedPath(base + routes.getValue(connection.protocol)).build()
    }

    fun request(connection: AssistantConnection, system: String, messages: List<AssistantMessage>, codexSession: String? = null): JsonObject {
        require(connection.model.isNotBlank() && connection.model.length <= 256)
        require(messages.size <= 64 && messages.all { it.role in setOf("user", "assistant") })
        val openCode = openCodeEnabled(connection)
        val codex = codexEnabled(connection)
        return buildJsonObject {
            put("model", connection.model); put("stream", true)
            if (openCode) put("tools", openCodeTools(connection.protocol))
            if (codex) {
                put("tools", codexTools(connection.protocol))
                if (connection.protocol == "responses") {
                    put("tool_choice", "auto")
                    put("parallel_tool_calls", false)
                    put("include", buildJsonArray { add("reasoning.encrypted_content") })
                    put("prompt_cache_key", codexSession ?: UUID.randomUUID().toString())
                }
            }
            when (connection.protocol) {
                "chat" -> {
                    put("max_tokens", MAX_OUTPUT_TOKENS); put("messages", buildJsonArray {
                        add(buildJsonObject { put("role", "system"); put("content", system) })
                        messages.forEach { item -> add(buildJsonObject { put("role", item.role); put("content", item.text) }) }
                    })
                }
                "responses" -> {
                    put("store", false); put("max_output_tokens", MAX_OUTPUT_TOKENS); put("instructions", system)
                    put("input", buildJsonArray {
                        messages.forEach { item -> add(buildJsonObject { put("role", item.role); put("content", item.text) }) }
                    })
                }
                "anthropic" -> {
                    put("max_tokens", MAX_OUTPUT_TOKENS); put("system", system)
                    put("messages", buildJsonArray {
                        messages.forEach { item -> add(buildJsonObject { put("role", item.role); put("content", item.text) }) }
                    })
                }
                else -> throw AssistantFailure("configuration")
            }
        }
    }

    /** Called only after the provider has reported successful completion. */
    fun reply(raw: String): JsonObject {
        if (raw.length > MAX_RESPONSE) throw AssistantFailure("response_limit")
        try {
            val reply = Json.parseToJsonElement(unfenced(raw)).jsonObject
            require(reply.keys.all { it in setOf("message", "read", "operations") })
            val message = reply["message"] as? JsonPrimitive
            require(message != null && message.isString)
            if (message.content.length > MAX_MESSAGE) throw AssistantFailure("response_limit")
            for (field in listOf("read", "operations")) {
                val value = reply[field]
                require(value == null || value is JsonArray)
                if (value is JsonArray && value.size > if (field == "read") 16 else 128) {
                    throw AssistantFailure("response_limit")
                }
            }
            require(reply["read"]?.jsonArray.isNullOrEmpty() || reply["operations"]?.jsonArray.isNullOrEmpty())
            if (message.content.isBlank() && reply["read"]?.jsonArray.isNullOrEmpty() &&
                reply["operations"]?.jsonArray.isNullOrEmpty()) throw AssistantFailure("response_incomplete")
            return reply
        } catch (error: AssistantFailure) {
            throw error
        } catch (_: Exception) {
            // Preserve a completed prose answer for read-only display, never as an applicable JSON reply.
            val prose = raw.trim().takeIf { text ->
                text.isNotEmpty() && text.first() !in "{[\"" &&
                    !text.startsWith(96.toChar()) && !text.startsWith('\uFEFF') &&
                    !Regex("[\\\"']?(message|read|operations)[\\\"']?\\s*:").containsMatchIn(text) &&
                    text !in setOf("null", "true", "false") && text.toDoubleOrNull() == null
            }
            if (prose != null && prose.length > MAX_MESSAGE) throw AssistantFailure("response_limit")
            throw AssistantFailure("response_format", displayText = prose)
        }
    }

    /** Tolerate a complete JSON fence, but never extract an object from prose or repair partial JSON. */
    private fun unfenced(raw: String): String {
        val text = raw.trim().removePrefix("\uFEFF").trim()
        val fence = 96.toChar().toString().repeat(3)
        if (!text.startsWith(fence)) return text
        val newline = text.indexOfFirst { it == '\r' || it == '\n' }
        require(newline >= fence.length && text.endsWith(fence))
        val language = text.substring(fence.length, newline).trim()
        require(language.isEmpty() || language.equals("json", ignoreCase = true))
        require(newline < text.length - fence.length)
        return text.substring(newline, text.length - fence.length).trim()
    }

    /** Decode only the message string while its enclosing JSON object is still arriving. */
    fun messagePreview(raw: String): String {
        val start = Regex("\"message\"\\s*:\\s*\"").find(raw)?.range?.last?.plus(1) ?: return ""
        val result = StringBuilder()
        var index = start
        while (index < raw.length && result.length < MAX_MESSAGE) {
            val char = raw[index++]
            if (char == '"') break
            if (char != '\\') { result.append(char); continue }
            if (index >= raw.length) break
            when (val escaped = raw[index++]) {
                '"', '\\', '/' -> result.append(escaped)
                'n' -> result.append('\n')
                'r' -> result.append('\r')
                't' -> result.append('\t')
                'b' -> result.append('\b')
                'f' -> result.append('\u000c')
                'u' -> {
                    if (index + 4 > raw.length) break
                    val code = raw.substring(index, index + 4).toIntOrNull(16) ?: break
                    result.append(code.toChar()); index += 4
                }
                else -> break
            }
        }
        return result.toString()
    }

    fun fullText(protocol: String, reply: JsonObject): String = when (protocol) {
        "chat" -> messageText(reply["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject)
        "responses" -> reply["output"]?.jsonArray.orEmpty().joinToString("") { output ->
            val item = output.jsonObject
            when (item["type"]?.jsonPrimitive?.contentOrNull) {
                null, "message" -> {
                    val status = item["status"]?.jsonPrimitive?.contentOrNull
                    if (status != null && status != "completed") throw AssistantFailure("response_incomplete")
                    contentText(item["content"])
                }
                "reasoning" -> ""
                "refusal" -> throw AssistantFailure("response_provider")
                else -> throw AssistantFailure("response_incomplete")
            }
        }
        "anthropic" -> contentText(reply["content"])
        else -> ""
    }

    fun messageText(message: JsonObject?): String {
        val refusal = message?.get("refusal")
        if (refusal != null && refusal != JsonNull && refusal != JsonPrimitive("")) throw AssistantFailure("response_provider")
        val tools = message?.get("tool_calls")
        if ((tools != null && tools != JsonNull && tools.jsonArray.isNotEmpty()) ||
            message?.get("function_call").let { it != null && it != JsonNull }) throw AssistantFailure("response_incomplete")
        return contentText(message?.get("content"))
    }

    fun contentText(content: JsonElement?): String = when (content) {
        is JsonPrimitive -> if (content.isString) content.content else ""
        is JsonArray -> content.joinToString("") { block ->
            val item = block.jsonObject
            when (item["type"]?.jsonPrimitive?.contentOrNull) {
                "refusal" -> throw AssistantFailure("response_provider")
                null, "text", "output_text" -> (item["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                else -> ""
            }
        }
        else -> ""
    }
}

/** Shared SSE framing comes from JsAppStreams; this class only decodes provider events. */
internal class AssistantStreamDecoder(private val protocol: String) {
    private val output = StringBuilder()
    private val body = StringBuilder()
    private var streaming = false
    private var anthropicStop: String? = null
    private val completedTextParts = sortedMapOf<Pair<Int, Int>, String>(compareBy({ it.first }, { it.second }))
    private var completedTextSize = 0
    var completed = false
        private set
    val text get() = output.toString()

    fun accept(event: String, data: String): Unit = checked {
        if (completed) return@checked
        if (event == "line") {
            if (data.length >= AssistantProtocol.MAX_RESPONSE - body.length) throw AssistantFailure("response_limit")
            body.append(data).append('\n'); return@checked
        }
        streaming = true
        if (event == "error") throw AssistantFailure("response_provider")
        if (data == "[DONE]") { require(protocol == "chat"); completed = true; return@checked }
        val reply = Json.parseToJsonElement(data).jsonObject
        checkError(reply)
        val type = reply["type"]?.jsonPrimitive?.contentOrNull ?: event
        if (type == "error") throw AssistantFailure("response_provider")
        var delta = ""
        var finalText: String? = null
        var chatStop: String? = null
        when (protocol) {
            "chat" -> reply["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.let { choice ->
                chatStop = choice["finish_reason"]?.jsonPrimitive?.contentOrNull
                delta = AssistantProtocol.messageText(choice["delta"]?.takeUnless { it == JsonNull }?.jsonObject)
                if (chatStop == "stop") {
                    // Some compatible gateways send the final message instead of delta.content.
                    choice["message"]?.takeUnless { it == JsonNull }?.jsonObject?.let {
                        val message = AssistantProtocol.messageText(it)
                        if (message.isNotEmpty()) finalText = message
                    }
                }
            }
            "responses" -> when (type) {
                // A metadata-only completion may omit tool calls announced earlier in the stream.
                "response.output_item.added", "response.output_item.done" -> {
                    when (reply["item"]?.jsonObject?.get("type")?.jsonPrimitive?.contentOrNull) {
                        "function_call", "custom_tool_call" -> throw AssistantFailure("response_incomplete")
                    }
                }
                "response.function_call_arguments.delta", "response.function_call_arguments.done",
                "response.custom_tool_call_input.delta", "response.custom_tool_call_input.done" ->
                    throw AssistantFailure("response_incomplete")
                "response.output_text.delta" -> delta = reply["delta"]?.jsonPrimitive?.content.orEmpty()
                "response.output_text.done" -> {
                    val part = reply["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val index = (reply["output_index"]?.jsonPrimitive?.intOrNull ?: 0) to
                        (reply["content_index"]?.jsonPrimitive?.intOrNull ?: 0)
                    val total = completedTextSize - completedTextParts[index].orEmpty().length + part.length
                    if (total > AssistantProtocol.MAX_RESPONSE || completedTextParts.size >= 128 && index !in completedTextParts) {
                        throw AssistantFailure("response_limit")
                    }
                    completedTextParts[index] = part
                    completedTextSize = total
                }
                "response.completed" -> {
                    val response = reply.getValue("response").jsonObject
                    responseStatus(response)
                    // Some gateways put the text in done events and send only metadata in the terminal event.
                    finalText = AssistantProtocol.fullText(protocol, response).takeUnless(String::isEmpty)
                        ?: if (completedTextParts.isNotEmpty()) completedTextParts.values.joinToString("")
                        else if (response["output"] != null) "" else null
                    completed = true
                }
                "response.incomplete" -> incompleteResponse(reply["response"]?.jsonObject)
                "response.failed", "response.refusal.delta", "response.refusal.done" -> throw AssistantFailure("response_provider")
            }
            "anthropic" -> when (type) {
                "content_block_start" -> {
                    val block = reply.getValue("content_block").jsonObject
                    if (block["type"]?.jsonPrimitive?.contentOrNull == "text") delta = block["text"]?.jsonPrimitive?.content.orEmpty()
                }
                "content_block_delta" -> {
                    val block = reply.getValue("delta").jsonObject
                    if (block["type"]?.jsonPrimitive?.content == "text_delta") delta = block["text"]?.jsonPrimitive?.content.orEmpty()
                }
                "message_delta" -> {
                    val reason = reply["delta"]?.jsonObject?.get("stop_reason")?.jsonPrimitive?.contentOrNull
                    stopReason(reason, setOf("end_turn", "stop_sequence"))
                    if (reason != null) anthropicStop = reason
                }
                "message_stop" -> {
                    stopReason(anthropicStop, setOf("end_turn", "stop_sequence"), required = true)
                    completed = true
                }
            }
        }
        val canonical = finalText
        if (canonical != null) {
            if (canonical.length > AssistantProtocol.MAX_RESPONSE) throw AssistantFailure("response_limit")
            output.clear(); output.append(canonical)
        } else {
            if (delta.length > AssistantProtocol.MAX_RESPONSE - output.length) throw AssistantFailure("response_limit")
            output.append(delta)
        }
        if (protocol == "chat") {
            // A final chunk may contain text and the stop reason together. Retain the text for display.
            stopReason(chatStop, setOf("stop"))
            completed = chatStop == "stop"
        }
    }

    fun finish(): String = checked {
        if (streaming) {
            if (!completed) throw AssistantFailure("response_incomplete")
            return@checked text
        }
        if (body.isBlank()) throw AssistantFailure("response_incomplete")
        val reply = Json.parseToJsonElement(body.toString()).jsonObject
        checkError(reply)
        when (protocol) {
            "chat" -> stopReason(reply["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("finish_reason")?.jsonPrimitive?.contentOrNull,
                setOf("stop"), required = true)
            "anthropic" -> stopReason(reply["stop_reason"]?.jsonPrimitive?.contentOrNull, setOf("end_turn", "stop_sequence"), required = true)
            "responses" -> responseStatus(reply)
        }
        AssistantProtocol.fullText(protocol, reply)
    }

    private fun responseStatus(reply: JsonObject) {
        checkError(reply)
        when (reply["status"]?.jsonPrimitive?.contentOrNull) {
            "completed" -> Unit
            "failed", "cancelled" -> throw AssistantFailure("response_provider")
            "incomplete" -> incompleteResponse(reply)
            else -> throw AssistantFailure("response_incomplete")
        }
    }

    private fun incompleteResponse(reply: JsonObject?): Nothing = stopFailure(
        (reply?.get("incomplete_details") as? JsonObject)?.get("reason")?.jsonPrimitive?.contentOrNull
    )

    private fun stopReason(reason: String?, success: Set<String>, required: Boolean = false) {
        if (reason in success || (reason == null && !required)) return
        stopFailure(reason)
    }

    private fun stopFailure(reason: String?): Nothing = throw AssistantFailure(when (reason) {
        "length", "max_tokens", "max_output_tokens" -> "response_token_limit"
        "content_filter", "refusal" -> "response_provider"
        else -> "response_incomplete"
    })

    private fun checkError(reply: JsonObject) {
        if (reply["error"].let { it != null && it != JsonNull }) throw AssistantFailure("response_provider")
    }

    private inline fun <T> checked(block: () -> T): T = try { block() }
    catch (error: AssistantFailure) { throw error }
    catch (_: Exception) { throw AssistantFailure("response_format") }
}
