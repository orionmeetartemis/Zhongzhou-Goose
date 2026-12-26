/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import com.dokar.quickjs.QuickJs
import android.util.Base64
import java.net.URI
import java.util.Locale
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl

internal const val JS_CLIPBOARD_SYNC_CLIPBOARD_READ_PERMISSION = "clipboard.read"
internal const val JS_CLIPBOARD_SYNC_CLIPBOARD_WRITE_PERMISSION = "clipboard.write"
internal const val JS_CLIPBOARD_SYNC_MEDIA_READ_PERMISSION = "media.read"
internal const val JS_CLIPBOARD_SYNC_NETWORK_PERMISSION = "network.request"
internal const val JS_CLIPBOARD_SYNC_LAN_PERMISSION = "network.lan"
internal const val JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION = "background.task"

internal sealed interface JsClipboardSyncClipboardValue {
    data class Text(val text: String) : JsClipboardSyncClipboardValue
    data class Media(val mimeType: String, val bytes: ByteArray, val name: String = "", val local: Boolean = false) : JsClipboardSyncClipboardValue
    data object Empty : JsClipboardSyncClipboardValue
}

internal interface JsClipboardSyncClipboardAdapter {
    suspend fun read(): JsClipboardSyncClipboardValue?
    suspend fun write(value: JsClipboardSyncClipboardValue)
}

internal interface JsClipboardSyncMediaAdapter {
    suspend fun read(resourceId: String): JsClipboardSyncClipboardValue.Media
}

/**
 * Observes newly captured images and reports them as
 * `{type,uri,displayName,mimeType,timestamp}`. The adapter never reads pixels; it only lists
 * MediaStore rows. [start] returns false when the platform grants no image access, so the
 * script keeps running without screenshot sync.
 */
internal interface JsClipboardSyncMediaWatcherAdapter {
    fun start(onEvents: (List<JsonObject>) -> Unit): Boolean
    fun stop()
}

internal data class JsClipboardSyncHttpResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
    val ok: Boolean = status in 200..299,
)

internal interface JsClipboardSyncHttpAdapter {
    suspend fun request(url: HttpUrl, options: JsonObject): JsClipboardSyncHttpResponse
}

internal interface JsClipboardSyncWebSocketAdapter {
    fun setEventListener(listener: (JsonObject) -> Unit) {}
    fun connect(url: HttpUrl, secretField: String, authHeader: String, authPrefix: String, headers: Map<String, String>, authUsername: String?): String
    suspend fun waitOpen(socketId: String)
    fun send(socketId: String, message: String)
    fun sendBinary(socketId: String, bytes: ByteArray)
    fun close(socketId: String)
    fun closeAll()
}

internal interface JsClipboardSyncBackgroundAdapter {
    suspend fun sleep(milliseconds: Long)
    fun every(milliseconds: Long): String = error("Background timer adapter required")
    fun cancel(handle: String): Boolean = error("Background timer adapter required")
    fun wake(): Boolean = false
    fun close() {}
}

/** Owner supplied gates and adapters. Null adapters fail closed with an explicit error. */
internal data class JsClipboardSyncBindingAccess(
    val ensureCurrent: () -> Unit,
    val sourceGate: JsClipboardSyncSourceGate? = null,
    val sourceTicket: JsClipboardSyncSourceGate.Ticket? = null,
    val requirePermission: (String) -> Unit,
    val ensureResourceCurrent: (String) -> Unit = {},
    val endpointPolicy: JsClipboardSyncEndpointPolicy? = null,
    val isHostApproved: (String) -> Boolean = { false },
    val isLanHost: (String) -> Boolean = { false },
    val secretFor: (String) -> String? = { null },
    val clipboard: JsClipboardSyncClipboardAdapter? = null,
    val media: JsClipboardSyncMediaAdapter? = null,
    val mediaWatcher: JsClipboardSyncMediaWatcherAdapter? = null,
    val lan: JsClipboardSyncLanAdapter? = null,
    val http: JsClipboardSyncHttpAdapter? = null,
    val websocket: JsClipboardSyncWebSocketAdapter? = null,
    val background: JsClipboardSyncBackgroundAdapter? = null,
    val notifyEvents: () -> Unit = {},
    val closeResources: () -> Unit = {},
)

/** Reusable native bridge for one source-ticket-bound clipboard-sync session. */
internal class JsClipboardSyncBindings(private val access: JsClipboardSyncBindingAccess) {
    // Collections.newSetFromMap keeps minSdk 23: ConcurrentHashMap.newKeySet() needs API 24 for clear().
    private val sockets: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val closed = AtomicBoolean()
    private val wsEvents = ArrayBlockingQueue<JsonObject>(MAX_WS_EVENTS)
    private val mediaEvents = ArrayBlockingQueue<JsonObject>(MAX_MEDIA_EVENTS)
    private val lanEvents = ArrayBlockingQueue<JsonObject>(MAX_LAN_EVENTS)
    private var mediaWatching = false

    suspend fun install(js: QuickJs) {
        access.websocket?.setEventListener { event ->
            if (closed.get()) return@setEventListener Unit
            val type = event["type"]?.jsonPrimitive?.content
            val id = event["id"]?.jsonPrimitive?.contentOrNull
            if (id != null && (type == "close" || type == "error")) sockets.remove(id)
            if (wsEvents.offer(event)) {
                access.notifyEvents()
            } else if (id != null) {
                runCatching { access.websocket?.close(id) }
            }
        }
        js.hostFunction("__n_syncWsTakeEvents") { takeEvents(wsEvents) }
        js.hostAsyncFunction("__n_syncClipboardRead") { clipboardRead() }
        js.hostAsyncFunction("__n_syncClipboardWrite") { args -> clipboardWrite(text(args, 0)) }
        js.hostAsyncFunction("__n_syncMediaRead") { args -> mediaRead(text(args, 0)) }
        js.hostAsyncFunction("__n_syncHttp") { args -> httpRequest(text(args, 0)) }
        js.hostFunction("__n_syncWsAuthorize") { args ->
            before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, "websocket")
            val host = text(args, 0).lowercase(Locale.ROOT)
            check(access.endpointPolicy?.allows(host) == true && access.isHostApproved(host)) {
                "Network host permission denied"
            }
            true
        }
        js.hostFunction("__n_syncWsConnect") { args ->
            wsConnect(text(args, 0), text(args, 1), text(args, 2), text(args, 3), text(args, 4), text(args, 5))
        }
        js.hostAsyncFunction("__n_syncWsWaitOpen") { args -> wsWaitOpen(text(args, 0)) }
        js.hostFunction("__n_syncWsSend") { args -> wsSend(text(args, 0), text(args, 1)) }
        js.hostFunction("__n_syncWsSendBinary") { args -> wsSendBinary(text(args, 0), text(args, 1)) }
        js.hostFunction("__n_syncWsClose") { args -> wsClose(text(args, 0)) }
        js.hostFunction("__n_syncMediaWatchStart") { mediaWatchStart() }
        js.hostFunction("__n_syncMediaWatchStop") { mediaWatchStop() }
        js.hostFunction("__n_syncMediaTakeEvents") { takeEvents(mediaEvents) }
        js.hostFunction("__n_syncCryptoSha3Text") { args ->
            ensureSourceCurrent()
            access.ensureCurrent()
            JsClipboardSyncCrypto.sha3_512Hex(text(args, 0))
        }
        js.hostFunction("__n_syncCryptoSha3") { args -> sha3(text(args, 0)) }
        js.hostFunction("__n_syncCryptoDerivePbkdf2") { args -> derivePbkdf2(args) }
        js.hostFunction("__n_syncCryptoAesEncrypt") { args -> aesEncrypt(args) }
        js.hostFunction("__n_syncCryptoAesDecrypt") { args -> aesDecrypt(args) }
        js.hostFunction("__n_syncLanAllowed") { args -> lanAllowed(text(args, 0)) }
        js.hostFunction("__n_syncCanRead") { canPermission(JS_CLIPBOARD_SYNC_CLIPBOARD_READ_PERMISSION) }
        js.hostFunction("__n_syncCanWrite") { canPermission(JS_CLIPBOARD_SYNC_CLIPBOARD_WRITE_PERMISSION) }
        js.hostFunction("__n_syncSha256") { args -> sha256(text(args, 0), false) }
        js.hostFunction("__n_syncSha256Base64") { args -> sha256(text(args, 0), true) }
        js.hostFunction("__n_syncBackgroundEvery") { args -> backgroundEvery(text(args, 0)) }
        js.hostFunction("__n_syncBackgroundCancel") { args -> backgroundCancel(text(args, 0)) }
        js.hostFunction("__n_syncBackgroundWake") { backgroundWake() }
        js.hostFunction("__n_syncHmacSha1Base64") { args -> hmac(text(args, 0), text(args, 1), false) }
        js.hostFunction("__n_syncHmacSha256Base64") { args -> hmac(text(args, 0), text(args, 1), true) }
        access.lan?.setEventListener { event ->
            if (closed.get()) return@setEventListener
            if (lanEvents.offer(event)) {
                access.notifyEvents()
            } else {
                event["id"]?.jsonPrimitive?.contentOrNull?.let { runCatching { access.lan?.close(it) } }
            }
        }
        js.hostFunction("__n_syncLanTakeEvents") { takeEvents(lanEvents) }
        js.hostAsyncFunction("__n_syncLanIdentity") { lanIdentity() }
        js.hostAsyncFunction("__n_syncLanUdpOpen") { args -> lanUdpOpen(text(args, 0)) }
        js.hostAsyncFunction("__n_syncLanUdpSend") { args -> lanUdpSend(text(args, 0), text(args, 1), text(args, 2), text(args, 3)) }
        js.hostAsyncFunction("__n_syncLanListen") { args -> lanListen(text(args, 0), text(args, 1)) }
        js.hostAsyncFunction("__n_syncLanConnect") { args -> lanConnect(text(args, 0), text(args, 1)) }
        js.hostAsyncFunction("__n_syncLanStartTls") { args -> lanStartTls(text(args, 0), text(args, 1), text(args, 2)) }
        js.hostAsyncFunction("__n_syncLanReadLine") { args -> lanReadLine(text(args, 0)) }
        js.hostFunction("__n_syncLanWatchLines") { args -> lanWatchLines(text(args, 0)) }
        js.hostAsyncFunction("__n_syncLanSendLine") { args -> lanSendLine(text(args, 0), text(args, 1)) }
        js.hostAsyncFunction("__n_syncLanReadBytes") { args -> lanReadBytes(text(args, 0), text(args, 1)) }
        js.hostAsyncFunction("__n_syncLanServeBytes") { args -> lanServeBytes(text(args, 0), text(args, 1), text(args, 2), text(args, 3)) }
        js.hostFunction("__n_syncLanClose") { args -> lanClose(text(args, 0)) }
        js.hostFunction("__n_syncTimingNow") { ensureSourceCurrent(); access.ensureCurrent(); System.currentTimeMillis() }
        js.hostAsyncFunction("__n_syncTimingSleep") { args -> sleep(text(args, 0), "timing") }
        js.hostAsyncFunction("__n_syncBackgroundSleep") { args -> sleep(text(args, 0), "background") }
        JsVoiceRuntime.withAppExecution(js) { js.evaluate<Any?>(BRIDGE_SOURCE) }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { access.lan?.closeAll() }
        lanEvents.clear()
        mediaWatchStop()
        runCatching { access.websocket?.closeAll() }
        wsEvents.clear()
        runCatching { access.background?.close() }
        access.closeResources()
        sockets.clear()
    }

    private suspend fun clipboardRead(): String = checked(JS_CLIPBOARD_SYNC_CLIPBOARD_READ_PERMISSION, "clipboard") {
        val value = access.clipboard?.read() ?: unavailable("Clipboard adapter")
        clipboardJson(value)
    }

    private suspend fun clipboardWrite(json: String): Any? = checked(JS_CLIPBOARD_SYNC_CLIPBOARD_WRITE_PERMISSION, "clipboard") {
        access.clipboard?.write(parseClipboard(json)) ?: unavailable("Clipboard adapter")
        null
    }

    private suspend fun mediaRead(uri: String): String {
        val resourceId = requireMediaUri(uri)
        return checked(JS_CLIPBOARD_SYNC_MEDIA_READ_PERMISSION, resourceId) {
            val value = access.media?.read(resourceId) ?: unavailable("Media adapter")
            require(value.bytes.size <= MEDIA_BYTES) { "Media exceeds its 20 MiB limit" }
            buildJsonObject { put("mimeType", value.mimeType); put("base64", encode(value.bytes)) }.toString()
        }
    }

    private suspend fun httpRequest(json: String): String = checked(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, "http") {
        val root = parseObject(json, MAX_HTTP_JSON_CHARS)
        val policy = access.endpointPolicy ?: unavailable("HTTPS endpoint policy")
        val url = policy.checkUrl(root.requiredText("url"))
        check(access.isHostApproved(url.host)) { "Network host permission denied" }
        access.ensureResourceCurrent(url.host)
        require(root.keys.all { it in HTTP_OPTION_KEYS }) { "Unsupported HTTP request field" }
        val method = root.optionalText("method")?.uppercase(Locale.ROOT) ?: "GET"
        require(method in HTTP_METHODS) { "HTTP method is not allowed" }
        headers(root["headers"])
        val body = root.optionalText("body").orEmpty()
        require(body.length <= REQUEST_BYTES && body.utf8Size() <= REQUEST_BYTES) { "HTTP request body exceeds its limit" }
        val bodyBase64 = root.optionalText("bodyBase64").orEmpty()
        require(bodyBase64.isEmpty() || body.isEmpty()) { "Only one HTTP body format is allowed" }
        if (bodyBase64.isNotEmpty()) decode(bodyBase64, MEDIA_BYTES)
        val timeoutMs = root["timeoutMs"]?.jsonPrimitive?.longOrNull ?: 30_000L
        require(timeoutMs in 1..MAX_OPERATION_MS) { "Invalid HTTP timeout" }
        val responseBase64 = root["responseBase64"]?.jsonPrimitive?.booleanOrNull ?: false
        val response = access.http?.request(url, root) ?: unavailable("HTTP adapter")
        require(response.status in 100..599) { "Invalid HTTP response status" }
        val responseLimit = if (responseBase64) MAX_MEDIA_BASE64_CHARS else RESPONSE_BYTES
        require(response.body.length <= responseLimit && response.body.utf8Size() <= responseLimit) {
            "HTTP response exceeds its limit"
        }
        val responseHeaders = checkedHeaders(response.headers.entries.map { it.key to it.value }, rejectManaged = false)
        buildJsonObject {
            put("status", response.status)
            put("ok", response.ok)
            put("body", response.body)
            put("headers", buildJsonObject { responseHeaders.forEach { (key, value) -> put(key, value) } })
        }.toString()
    }

    private fun wsConnect(
        urlText: String, secretField: String, authHeader: String, authPrefix: String, headersJson: String, authUsernameText: String,
    ): String {
        before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, "websocket")
        val policy = access.endpointPolicy ?: unavailable("WSS endpoint policy")
        val url = policy.checkWebSocketUrl(urlText)
        check(access.isHostApproved(url.host)) { "Network host permission denied" }
        access.ensureResourceCurrent(url.host)
        check(sockets.size < MAX_SOCKETS) { "Too many clipboard sync WebSockets" }
        val id = access.websocket?.connect(
            url, secretField, authHeader, authPrefix, headers(parseObjectOrEmpty(headersJson, MAX_HEADER_JSON_CHARS)),
            authUsernameText.takeIf { it.isNotBlank() },
        ) ?: unavailable("WebSocket adapter")
        requireResourceId(id)
        check(sockets.add(id)) { "Duplicate WebSocket resource" }
        try {
            ensureSourceCurrent()
            access.ensureCurrent()
        } catch (error: Throwable) {
            sockets.remove(id)
            access.websocket.close(id)
            throw error
        }
        return id
    }

    private suspend fun wsWaitOpen(id: String): Any? {
        val resourceId = requireResourceId(id)
        return checked(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, resourceId) {
            val socket = requireSocket(resourceId)
            access.websocket?.waitOpen(socket) ?: unavailable("WebSocket adapter")
            null
        }
    }

    private fun wsSend(id: String, message: String): Any? {
        val resourceId = requireResourceId(id)
        before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, resourceId)
        requireSocket(resourceId)
        require(message.length <= WEBSOCKET_BYTES) { "WebSocket message exceeds its limit" }
        require(message.utf8Size() <= WEBSOCKET_BYTES) { "WebSocket message exceeds its limit" }
        access.websocket?.send(id, message) ?: unavailable("WebSocket adapter")
        access.ensureCurrent()
        return null
    }

    private fun wsSendBinary(id: String, value: String): Any? {
        val resourceId = requireResourceId(id)
        before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, resourceId)
        requireSocket(resourceId)
        val bytes = decode(value, WEBSOCKET_BYTES)
        access.websocket?.sendBinary(id, bytes) ?: unavailable("WebSocket adapter")
        access.ensureCurrent()
        return null
    }

    private fun wsClose(id: String): Any? {
        val resourceId = requireResourceId(id)
        before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, resourceId)
        if (sockets.remove(id)) access.websocket?.close(id)
        return null
    }

    private fun mediaWatchStart(): Boolean {
        before(JS_CLIPBOARD_SYNC_MEDIA_READ_PERMISSION, "media")
        if (mediaWatching) return true
        val started = access.mediaWatcher?.start { events ->
            if (closed.get()) return@start
            for (event in events) {
                if (!mediaEvents.offer(event)) break
            }
            if (events.isNotEmpty()) access.notifyEvents()
        } ?: false
        mediaWatching = started
        ensureSourceCurrent(); access.ensureCurrent()
        return started
    }

    private fun mediaWatchStop() {
        mediaWatching = false
        runCatching { access.mediaWatcher?.stop() }
        mediaEvents.clear()
    }

    private fun sha3(field: String): String {
        before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, "crypto")
        val value = JsClipboardSyncCrypto.sha3_512Secret(field, access.secretFor)
        access.ensureCurrent()
        return value
    }

    private fun derivePbkdf2(args: Array<Any?>): String {
        before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, "crypto")
        val rounds = number(args, 2)
        val keyLengthBits = number(args, 3)
        require(rounds in 0..Int.MAX_VALUE && keyLengthBits in 0..Int.MAX_VALUE) { "Invalid key derivation parameters" }
        val value = JsClipboardSyncCrypto.derivePbkdf2(
            secretField = text(args, 0),
            saltBase64 = text(args, 1),
            rounds = rounds,
            keyLengthBits = keyLengthBits,
            username = text(args, 4),
            saltText = text(args, 5),
            secretFor = access.secretFor,
        )
        access.ensureCurrent()
        return value
    }

    private fun aesEncrypt(args: Array<Any?>): String {
        val payload = text(args, 1)
        require(payload.length <= MAX_MEDIA_BASE64_CHARS) { "Encryption payload exceeds its limit" }
        before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, "crypto")
        val value = JsClipboardSyncCrypto.aesGcmEncrypt(
            keyBase64 = text(args, 0),
            payloadBase64 = payload,
            nonceBase64 = text(args, 2),
            nonceLength = number(args, 3),
        )
        access.ensureCurrent()
        return value
    }

    private fun aesDecrypt(args: Array<Any?>): String {
        before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, "crypto")
        val value = JsClipboardSyncCrypto.aesGcmDecrypt(
            keyBase64 = text(args, 0),
            nonceBase64 = text(args, 1),
            ciphertextBase64 = text(args, 2),
            tagBase64 = text(args, 3),
        )
        access.ensureCurrent()
        return value
    }

    private fun number(args: Array<Any?>, index: Int): Int {
        val raw = args.getOrNull(index) ?: throw IllegalArgumentException("Missing numeric argument")
        return when (raw) {
            is Number -> raw.toLong().takeIf { it in 0..Int.MAX_VALUE }?.toInt()
            else -> raw.toString().trim().toIntOrNull()?.takeIf { it >= 0 }
        } ?: throw IllegalArgumentException("Invalid numeric argument")
    }

    private fun lanAllowed(urlText: String): Boolean {
        before(JS_CLIPBOARD_SYNC_LAN_PERMISSION, "lan")
        val policy = access.endpointPolicy ?: unavailable("LAN endpoint policy")
        val url = if (urlText.startsWith("wss://", true)) policy.checkWebSocketUrl(urlText) else policy.checkUrl(urlText)
        check(access.isHostApproved(url.host)) { "Network host permission denied" }
        access.ensureResourceCurrent(url.host)
        JsClipboardSyncLan.requireAllowed(url, access.isLanHost)
        access.ensureCurrent()
        return true
    }

    private fun hmac(field: String, payload: String, sha256: Boolean): String {
        before(JS_CLIPBOARD_SYNC_NETWORK_PERMISSION, "crypto")
        val result = if (sha256) JsClipboardSyncCrypto.hmacSha256Base64(field, payload, access.secretFor)
        else JsClipboardSyncCrypto.hmacSha1Base64(field, payload, access.secretFor)
        access.ensureCurrent()
        return result
    }

    private suspend fun sleep(value: String, resource: String): Any? {
        val milliseconds = value.toLongOrNull() ?: throw IllegalArgumentException("Invalid delay")
        require(milliseconds in 0..MAX_DELAY_MS) { "Delay exceeds its limit" }
        if (resource == "background") {
            before(JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION, resource)
        } else {
            ensureSourceCurrent()
            access.ensureCurrent()
        }
        access.background?.sleep(milliseconds) ?: unavailable("Background adapter")
        ensureSourceCurrent()
        access.ensureCurrent()
        return null
    }

    private fun backgroundEvery(value: String): String {
        before(JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION, "background")
        val milliseconds = value.toLongOrNull() ?: throw IllegalArgumentException("Invalid interval")
        // The reference host clamps the interval into its supported range instead of rejecting,
        // so an out-of-range script value still schedules rather than failing the sync round.
        val clamped = milliseconds.coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        val handle = access.background?.every(clamped) ?: unavailable("Background adapter")
        requireResourceId(handle)
        ensureSourceCurrent(); access.ensureCurrent()
        return handle
    }

    private fun backgroundCancel(handle: String): Boolean {
        val id = requireResourceId(handle)
        before(JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION, id)
        val cancelled = access.background?.cancel(id) ?: unavailable("Background adapter")
        ensureSourceCurrent(); access.ensureCurrent()
        return cancelled
    }

    private fun backgroundWake(): Boolean {
        before(JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION, "background")
        return access.background?.wake() ?: false
    }

    private fun takeEvents(queue: ArrayBlockingQueue<JsonObject>): String {
        ensureSourceCurrent()
        access.ensureCurrent()
        val batch = ArrayList<JsonObject>(queue.size)
        queue.drainTo(batch)
        return JsonArray(batch).toString()
    }

    private suspend fun lanIdentity(): String =
        checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, "lan") {
            access.lan?.identity()?.toString() ?: unavailable("LAN adapter")
        }

    private suspend fun lanUdpOpen(portText: String): String {
        val port = lanPort(portText)
        return checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, "lan") {
            access.lan?.udpOpen(port)?.toString() ?: unavailable("LAN adapter")
        }
    }

    private suspend fun lanListen(firstText: String, lastText: String): String {
        val first = lanPort(firstText)
        val last = lanPort(lastText)
        require(first <= last) { "Invalid LAN port range" }
        return checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, "lan") {
            access.lan?.listen(first, last)?.toString() ?: unavailable("LAN adapter")
        }
    }

    private suspend fun lanUdpSend(idText: String, hostText: String, portText: String, payload: String): Any? {
        val id = requireResourceId(idText)
        val port = lanPort(portText)
        require(payload.length <= LAN_UDP_UNITS && payload.toByteArray(Charsets.UTF_8).size <= LAN_UDP_BYTES) {
            "UDP payload exceeds its limit"
        }
        return checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, id) {
            val host = if (hostText.trim().equals("broadcast", ignoreCase = true)) "broadcast"
            else JsClipboardSyncLanAddress.requireLan(hostText)
            access.lan?.udpSend(id, host, port, payload) ?: unavailable("LAN adapter")
            null
        }
    }

    private suspend fun lanConnect(hostText: String, portText: String): String {
        val port = lanPort(portText)
        return checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, "lan") {
            val host = JsClipboardSyncLanAddress.requireLan(hostText)
            val id = access.lan?.connect(host, port) ?: unavailable("LAN adapter")
            requireResourceId(id)
            id
        }
    }

    private suspend fun lanStartTls(idText: String, clientText: String, fingerprint: String): String {
        val id = requireResourceId(idText)
        val client = when (clientText.trim().lowercase(Locale.ROOT)) {
            "", "true" -> true
            "false" -> false
            else -> throw IllegalArgumentException("Invalid LAN TLS role")
        }
        require(fingerprint.length <= LAN_FINGERPRINT_CHARS) { "Invalid LAN peer fingerprint" }
        return checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, id) {
            access.lan?.startTls(id, client, fingerprint)?.toString() ?: unavailable("LAN adapter")
        }
    }

    private suspend fun lanReadLine(idText: String): String {
        val id = requireResourceId(idText)
        return checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, id) {
            access.lan?.readLine(id) ?: unavailable("LAN adapter")
        }.also {
            require(it.length <= LAN_LINE_UNITS && it.toByteArray(Charsets.UTF_8).size <= LAN_LINE_BYTES) {
                "LAN line exceeds its limit"
            }
        }
    }

    private fun lanWatchLines(idText: String): Any? {
        val id = requireResourceId(idText)
        before(JS_CLIPBOARD_SYNC_LAN_PERMISSION, id)
        access.lan?.watchLines(id) ?: unavailable("LAN adapter")
        return null
    }

    private suspend fun lanSendLine(idText: String, payload: String): Any? {
        val id = requireResourceId(idText)
        require(payload.length <= LAN_LINE_UNITS && payload.toByteArray(Charsets.UTF_8).size <= LAN_LINE_BYTES) {
            "LAN line exceeds its limit"
        }
        require(payload.none { it == '\n' || it == '\r' }) { "LAN line must not contain a newline" }
        return checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, id) {
            access.lan?.sendLine(id, payload) ?: unavailable("LAN adapter")
            null
        }
    }

    private suspend fun lanReadBytes(idText: String, lengthText: String): String {
        val id = requireResourceId(idText)
        val length = lanLength(lengthText)
        return checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, id) {
            encode(access.lan?.readBytes(id, length) ?: unavailable("LAN adapter"))
        }
    }

    private suspend fun lanServeBytes(firstText: String, lastText: String, payload: String, fingerprint: String): String {
        val first = lanPort(firstText)
        val last = lanPort(lastText)
        require(first <= last) { "Invalid LAN port range" }
        require(fingerprint.length <= LAN_FINGERPRINT_CHARS) { "Invalid LAN peer fingerprint" }
        val bytes = decode(payload, MEDIA_BYTES)
        return checked(JS_CLIPBOARD_SYNC_LAN_PERMISSION, "lan") {
            access.lan?.serveBytes(first, last, bytes, fingerprint)?.toString() ?: unavailable("LAN adapter")
        }
    }

    private fun lanClose(idText: String): Any? {
        val id = requireResourceId(idText)
        before(JS_CLIPBOARD_SYNC_LAN_PERMISSION, id)
        access.lan?.close(id)
        return null
    }

    private fun lanPort(value: String): Int {
        val port = value.trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid LAN port")
        require(port in 1..65535) { "Invalid LAN port" }
        return port
    }

    private fun lanLength(value: String): Int {
        val length = value.trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid LAN payload length")
        require(length in 0..MEDIA_BYTES) { "LAN payload exceeds its limit" }
        return length
    }

    private fun canPermission(permission: String): Boolean = runCatching {
        ensureSourceCurrent(); access.ensureCurrent(); access.requirePermission(permission); true
    }.getOrDefault(false)

    private fun sha256(value: String, base64: Boolean): String {
        ensureSourceCurrent(); access.ensureCurrent()
        return if (base64) JsClipboardSyncCrypto.sha256Base64(value) else JsClipboardSyncCrypto.sha256Hex(value)
    }

    private suspend fun <T> checked(permission: String, resource: String, block: suspend () -> T): T {
        before(permission, resource)
        val value = withTimeout(MAX_OPERATION_MS) { block() }
        ensureSourceCurrent()
        access.ensureCurrent()
        access.ensureResourceCurrent(resource)
        return value
    }

    private fun before(permission: String, resource: String) {
        ensureSourceCurrent()
        access.ensureCurrent()
        access.requirePermission(permission)
        access.ensureResourceCurrent(resource)
        ensureSourceCurrent()
        access.ensureCurrent()
    }

    private fun ensureSourceCurrent() {
        access.sourceGate?.ensureCurrent(access.sourceTicket ?: error("Source ticket is required"))
    }

    private fun parseClipboard(json: String): JsClipboardSyncClipboardValue {
        val root = parseObject(json, MAX_CLIPBOARD_JSON_CHARS)
        require(root.keys.size == 1) { "Clipboard write accepts text or media only" }
        return when (root.keys.single()) {
            "text" -> JsClipboardSyncClipboardValue.Text(root.requiredText("text").also { require(it.length <= TEXT_UNITS) { "Clipboard text exceeds its limit" } })
            "media" -> {
                val media = root["media"]?.jsonObject ?: error("Invalid clipboard media")
                require(media.keys.all { it in setOf("mimeType", "base64", "name", "local") } &&
                    setOf("mimeType", "base64").all { it in media.keys }) { "Clipboard media fields are invalid" }
                val name = media.optionalText("name").orEmpty()
                require(name.length <= 255 && name.none { it.isISOControl() || it == '/' || it == '\\' }) { "Invalid media name" }
                val local = media["local"]?.jsonPrimitive?.booleanOrNull ?: false
                val bytes = decode(media.requiredText("base64"), MEDIA_BYTES)
                JsClipboardSyncClipboardValue.Media(media.requiredText("mimeType"), bytes, name, local)
            }
            else -> error("Clipboard write accepts text or media only")
        }
    }

    private fun clipboardJson(value: JsClipboardSyncClipboardValue?): String {
        val normalized = value ?: JsClipboardSyncClipboardValue.Empty
        return when (normalized) {
            JsClipboardSyncClipboardValue.Empty -> "null"
            is JsClipboardSyncClipboardValue.Text -> buildJsonObject { put("text", normalized.text) }.toString()
            is JsClipboardSyncClipboardValue.Media -> {
                require(normalized.bytes.size <= MEDIA_BYTES) { "Media exceeds its 20 MiB limit" }
                buildJsonObject { put("media", buildJsonObject { put("mimeType", normalized.mimeType); put("base64", encode(normalized.bytes)) }) }.toString()
            }
        }
    }

    private fun headers(element: JsonElement?): Map<String, String> = when (element) {
        null, JsonNull -> emptyMap()
        else -> checkedHeaders(element.jsonObject.map { (key, value) -> key to value.jsonPrimitive.content })
    }

    private fun checkedHeaders(entries: Iterable<Pair<String, String>>, rejectManaged: Boolean = true): Map<String, String> {
        val result = linkedMapOf<String, String>()
        var totalBytes = 0
        for ((rawName, value) in entries) {
            require(result.size < MAX_HEADERS) { "Too many HTTP headers" }
            val name = safeHeaderName(rawName, rejectManaged)
            require(result.keys.none { it.equals(name, ignoreCase = true) }) { "Duplicate HTTP header name" }
            require(value.length <= MAX_HEADER_VALUE_UNITS) { "HTTP header value exceeds its limit" }
            require(value.none { it == '\r' || it == '\n' || it.isISOControl() && it != '\t' }) { "Invalid HTTP header value" }
            totalBytes += name.length + value.utf8Size()
            require(totalBytes <= MAX_HEADER_BYTES) { "HTTP headers exceed their limit" }
            result[name] = value
        }
        return result
    }

    private fun parseObject(json: String, maxChars: Int): JsonObject {
        require(json.length <= maxChars) { "JSON request exceeds its limit" }
        return Json.parseToJsonElement(json).jsonObject
    }
    private fun parseObjectOrEmpty(json: String, maxChars: Int): JsonObject =
        if (json.isBlank()) buildJsonObject {} else parseObject(json, maxChars)
    private fun JsonObject.requiredText(key: String): String = this[key]?.jsonPrimitive?.contentOrNull ?: error("Missing $key")
    private fun JsonObject.optionalText(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull
    private fun text(args: Array<Any?>, index: Int): String = args.getOrNull(index)?.toString().orEmpty()
    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(value: String, maxBytes: Int): ByteArray {
        require(maxBytes >= 0) { "Invalid decoded data limit" }
        val maxEncodedChars = ((maxBytes.toLong() + 2L) / 3L) * 4L
        require(value.length.toLong() <= maxEncodedChars) { "Encoded data exceeds its limit" }
        require(value.all { it in BASE64_ALPHABET }) { "Invalid base64" }
        val bytes = try { Base64.decode(value, Base64.NO_WRAP) }
        catch (error: IllegalArgumentException) { throw IllegalArgumentException("Invalid base64", error) }
        require(bytes.size <= maxBytes) { "Decoded data exceeds its limit" }
        return bytes
    }
    private fun String.utf8Size(): Int = toByteArray(Charsets.UTF_8).size
    private fun requireResourceId(value: String): String {
        require(value.length in 1..128 && RESOURCE_ID.matches(value)) { "Invalid resource id" }
        return value
    }
    private fun requireSocket(value: String): String { requireResourceId(value); check(value in sockets) { "WebSocket resource is unavailable" }; return value }
    private fun requireMediaUri(value: String): String {
        require(value.length in 1..4096) { "Invalid media URI" }
        val uri = runCatching { URI(value) }.getOrNull() ?: error("Invalid media URI")
        require(uri.scheme.equals("content", ignoreCase = true) && !uri.rawAuthority.isNullOrBlank() && uri.userInfo == null) {
            "Only content media URIs are allowed"
        }
        return value
    }
    private fun safeHeaderName(value: String, rejectManaged: Boolean = true): String {
        val name = value.trim()
        require(HEADER.matches(name)) { "Invalid header name" }
        if (rejectManaged) require(name.lowercase(Locale.ROOT) !in RESERVED_HEADERS) { "Managed header is not accepted" }
        return name
    }
    private fun unavailable(name: String): Nothing = error("$name unavailable; host adapter required")

    internal companion object {
        const val MEDIA_BYTES = 20 * 1024 * 1024
        const val WEBSOCKET_BYTES = 1 * 1024 * 1024
        const val MAX_OPERATION_MS = 60_000L
        const val MAX_SOCKETS = 4
        private const val MAX_WS_EVENTS = 64
        private const val MAX_MEDIA_EVENTS = 64
        private const val MAX_LAN_EVENTS = 64
        private const val LAN_LINE_UNITS = 64 * 1024
        private const val LAN_LINE_BYTES = 64 * 1024
        private const val LAN_UDP_UNITS = 8 * 1024
        private const val LAN_UDP_BYTES = 8 * 1024
        private const val LAN_FINGERPRINT_CHARS = 256
        private const val MIN_INTERVAL_MS = 1_000L
        private const val MAX_INTERVAL_MS = 86_400_000L
        private const val TEXT_UNITS = 64 * 1024
        private const val REQUEST_BYTES = 1 * 1024 * 1024
        private const val RESPONSE_BYTES = 2 * 1024 * 1024
        private const val MAX_DELAY_MS = 60_000L
        private const val MAX_HTTP_JSON_CHARS = 32 * 1024 * 1024
        private const val MAX_MEDIA_BASE64_CHARS = ((MEDIA_BYTES + 2) / 3) * 4
        private const val MAX_HEADER_JSON_CHARS = 512 * 1024
        private const val MAX_CLIPBOARD_JSON_CHARS = 28 * 1024 * 1024
        private const val MAX_HEADERS = 64
        private const val MAX_HEADER_VALUE_UNITS = 4 * 1024
        private const val MAX_HEADER_BYTES = 64 * 1024
        private val HTTP_METHODS = setOf("GET", "POST", "PUT", "PATCH", "DELETE")
        private val HTTP_OPTION_KEYS = setOf(
            "url", "method", "headers", "body", "bodyBase64", "responseBase64", "timeoutMs",
            "credential", "authUsername", "authHeader", "authPrefix", "sessionCookies",
        )
        private val RESOURCE_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")
        private val HEADER = Regex("^[!#$%&*+.^_`|~0-9A-Za-z-]{1,64}$")
        private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/="
        private val RESERVED_HEADERS = setOf("authorization", "cookie", "host", "content-length", "proxy-authorization")
        private val BRIDGE_SOURCE = listOf(
            "(function () {",
            "  if (typeof foxy !== \"object\" || !foxy) throw new Error(\"Foxy API is unavailable\");",
            "  foxy.storage = {get:function(key){var v=__n_storageGet(String(key));return v==null?null:JSON.parse(v);},set:function(key,value){var v=JSON.stringify(value);if(v===undefined)throw new Error();__n_storageSet(String(key),v);return value;},remove:function(key){return __n_storageRemove(String(key));}};",
            "  foxy.clipboard = foxy.clipboard || {};",
            "  foxy.clipboard.read = function () { return __n_syncClipboardRead().then(function (v) { return v === null ? null : JSON.parse(v); }); };",
            "  foxy.clipboard.write = function (value) { var v = typeof value === \"string\" ? {text:value} : value; return __n_syncClipboardWrite(JSON.stringify(v || {})); };",
            "  foxy.clipboard.publishText = function (text) { return __n_syncClipboardWrite(JSON.stringify({text:String(text)})); };",
            "  foxy.clipboard.publishMedia = function (bytes, mimeType, name) { return __n_syncClipboardWrite(JSON.stringify({media:{base64:String(bytes),mimeType:String(mimeType),name:String(name || \"clipboard-media\")}})); };",
            "  foxy.clipboard.publishLocalMedia = function (bytes, mimeType, name) { return __n_syncClipboardWrite(JSON.stringify({media:{base64:String(bytes),mimeType:String(mimeType),name:String(name || \"clipboard-media\"),local:true}})); };",
            "  foxy.clipboard.readMedia = function (uri) { return __n_syncMediaRead(String(uri)).then(function (v) { return JSON.parse(v).base64; }); };",
            "  foxy.clipboard.canRead = function () { return !!__n_syncCanRead(); };",
            "  foxy.clipboard.canWrite = function () { return !!__n_syncCanWrite(); };",
            "  foxy.media = foxy.media || {}; foxy.media.__handler = null;",
            "  foxy.media.read = function (uri) { return __n_syncMediaRead(String(uri)).then(function (v) { return JSON.parse(v); }); };",
            "  foxy.media.watchImages = function () { return Promise.resolve(!!__n_syncMediaWatchStart()); };",
            "  foxy.media.onEvents = function (handler) { if (typeof handler !== \"function\") throw new Error(\"Invalid media handler\"); foxy.media.__handler = handler; };",
            "  foxy.media.close = function () { foxy.media.__handler = null; try { __n_syncMediaWatchStop(); } catch (ignored) {} };",
            "  foxy.media.drain = function () { return JSON.parse(__n_syncMediaTakeEvents()); };",
            "  foxy.media.dispatchPending = function () { if (!foxy.media.__handler) return; var events = foxy.media.drain(); if (events.length) foxy.media.__handler(events); };",
            "  foxy.http = { supportsConfiguredEndpoints:true };",
            "  foxy.http.request = function (options) { return __n_syncHttp(JSON.stringify(options || {})); };",
            "  foxy.websocket = { __handlers:{} };",
            "  foxy.websocket.authorize = function (host) { return __n_syncWsAuthorize(String(host)); };",
            "  foxy.websocket.connect = function (url, secretField, authHeader, authPrefix, headersJson, authUsername) { return __n_syncWsConnect(String(url), String(secretField || \"\"), String(authHeader || \"Authorization\"), String(authPrefix === undefined ? \"Bearer \" : authPrefix), typeof headersJson === \"string\" ? headersJson : JSON.stringify(headersJson || {}), authUsername == null ? \"\" : String(authUsername)); };",
            "  foxy.websocket.waitOpen = function (id) { return __n_syncWsWaitOpen(String(id)); };",
            "  foxy.websocket.onMessage = function (handler) { if (typeof handler !== \"function\") throw new Error(\"Invalid onMessage handler\"); foxy.websocket.__handlers.message = handler; };",
            "  foxy.websocket.onBinary = function (handler) { if (typeof handler !== \"function\") throw new Error(\"Invalid onBinary handler\"); foxy.websocket.__handlers.binary = handler; };",
            "  foxy.websocket.onClose = function (handler) { if (typeof handler !== \"function\") throw new Error(\"Invalid onClose handler\"); foxy.websocket.__handlers.close = handler; };",
            "  foxy.websocket.onError = function (handler) { if (typeof handler !== \"function\") throw new Error(\"Invalid onError handler\"); foxy.websocket.__handlers.error = handler; };",
            "  foxy.websocket.send = function (id, message) { return __n_syncWsSend(String(id), String(message)); };",
            "  foxy.websocket.sendBinary = function (id, data) { return __n_syncWsSendBinary(String(id), String(data)); };",
            "  foxy.websocket.close = function (id) { return __n_syncWsClose(String(id)); };",
            "  foxy.websocket.dispatchPending = function () { var events = JSON.parse(__n_syncWsTakeEvents()); var h = foxy.websocket.__handlers || {}; for(var i=0;i<events.length;i++){var e=events[i];var fn=h[e.type];if(!fn)continue;try{if(e.type===\"close\")fn(e.id,e.expected===true);else if(e.type===\"error\")fn(e.id,String(e.message||e.data||\"WebSocket error\"));else fn(e.id,e.data);}catch(ignored){if(e.type!==\"error\"&&h.error){try{h.error(e.id,String(ignored));}catch(ignoredAgain){}}}} };",
            "  foxy.crypto = foxy.crypto || {};",
            "  foxy.crypto.sha256 = function (text) { return __n_syncSha256(String(text)); };",
            "  foxy.crypto.sha256Base64 = function (text) { return __n_syncSha256Base64(String(text)); };",
            "  foxy.crypto.hmacSha1Base64 = function (field, payload) { return __n_syncHmacSha1Base64(String(field), String(payload)); };",
            "  foxy.crypto.hmacSha256Base64 = function (field, payload) { return __n_syncHmacSha256Base64(String(field), String(payload)); };",
            "  foxy.crypto.sha3_512Secret = function (field) { return __n_syncCryptoSha3(String(field)); };",
            "  foxy.crypto.sha3_512 = function (text) { return __n_syncCryptoSha3Text(String(text)); };",
            "  foxy.crypto.derivePbkdf2 = function (field, salt, rounds, keyLength, username, saltText) { return __n_syncCryptoDerivePbkdf2(String(field), String(salt == null ? \"\" : salt), Number(rounds == null ? 100000 : rounds), Number(keyLength == null ? 256 : keyLength), String(username == null ? \"\" : username), String(saltText == null ? \"\" : saltText)); };",
            "  foxy.crypto.aesGcmEncrypt = function (key, payload, nonce, nonceLength) { return __n_syncCryptoAesEncrypt(String(key), String(payload == null ? \"\" : payload), String(nonce == null ? \"\" : nonce), Number(nonceLength == null ? 12 : nonceLength)); };",
            "  foxy.crypto.aesGcmDecrypt = function (key, nonce, ciphertext, tag) { return __n_syncCryptoAesDecrypt(String(key), String(nonce == null ? \"\" : nonce), String(ciphertext == null ? \"\" : ciphertext), String(tag == null ? \"\" : tag)); };",
            "  foxy.lan = foxy.lan || {}; foxy.lan.__handler = null;",
            "  foxy.lan.identity = function () { return __n_syncLanIdentity().then(function (v) { return JSON.parse(v); }); };",
            "  foxy.lan.udpOpen = function (port) { return __n_syncLanUdpOpen(String(port)).then(function (v) { return JSON.parse(v); }); };",
            "  foxy.lan.udpSend = function (id, host, port, text) { return __n_syncLanUdpSend(String(id), String(host == null ? \"broadcast\" : host), String(port), String(text == null ? \"\" : text)); };",
            "  foxy.lan.listen = function (firstPort, lastPort) { return __n_syncLanListen(String(firstPort), String(lastPort)).then(function (v) { return JSON.parse(v); }); };",
            "  foxy.lan.connect = function (host, port) { return __n_syncLanConnect(String(host), String(port)); };",
            "  foxy.lan.startTls = function (id, client, expectedFingerprint) { return __n_syncLanStartTls(String(id), String(client === undefined ? true : client), String(expectedFingerprint == null ? \"\" : expectedFingerprint)).then(function (v) { return JSON.parse(v); }); };",
            "  foxy.lan.readLine = function (id) { return __n_syncLanReadLine(String(id)); };",
            "  foxy.lan.watchLines = function (id) { __n_syncLanWatchLines(String(id)); };",
            "  foxy.lan.sendLine = function (id, text) { return __n_syncLanSendLine(String(id), String(text == null ? \"\" : text)); };",
            "  foxy.lan.readBytes = function (id, length) { return __n_syncLanReadBytes(String(id), String(length)); };",
            "  foxy.lan.serveBytes = function (firstPort, lastPort, bytes, peerFingerprint) { return __n_syncLanServeBytes(String(firstPort), String(lastPort), String(bytes), String(peerFingerprint == null ? \"\" : peerFingerprint)).then(function (v) { return JSON.parse(v); }); };",
            "  foxy.lan.close = function (id) { return __n_syncLanClose(String(id)); };",
            "  foxy.lan.onEvents = function (handler) { if (typeof handler !== \"function\") throw new Error(\"Invalid LAN handler\"); foxy.lan.__handler = handler; };",
            "  foxy.lan.drain = function () { return JSON.parse(__n_syncLanTakeEvents()); };",
            "  foxy.lan.dispatchPending = function () { if (!foxy.lan.__handler) return; var events = foxy.lan.drain(); if (events.length) foxy.lan.__handler(events); };",
            "  foxy.network = foxy.network || {};",
            "  foxy.network.lanAllowed = function (url) { return !!__n_syncLanAllowed(String(url)); };",
            "  foxy.timing = foxy.timing || {}; foxy.timing.now = function () { return __n_syncTimingNow(); }; foxy.timing.sleep = function (ms) { return __n_syncTimingSleep(String(ms)); };",
            "  foxy.background = foxy.background || {}; foxy.background.sleep = function (ms) { return __n_syncBackgroundSleep(String(ms)); }; foxy.background.every = function (ms) { return __n_syncBackgroundEvery(String(ms)); }; foxy.background.cancel = function (handle) { return __n_syncBackgroundCancel(String(handle)); }; foxy.background.wake = function () { return !!__n_syncBackgroundWake(); };",
            "  var caps = foxy.capabilities;",
            "  ['clipboard','media','lan','background','timing','storage','network','crypto','websocket'].forEach(function (name) {",
            "    var api = foxy[name];",
            "    caps[name] = {};",
            "    Object.keys(api).forEach(function (key) {",
            "      if (typeof api[key] === 'function' && key !== 'dispatchPending') caps[name][key] = true;",
            "    });",
            "  });",
            "  caps.http.request = caps.http.supportsConfiguredEndpoints = true;",
            "})();",
        ).joinToString("\n")
    }
}

internal suspend fun installJsClipboardSyncBindings(js: QuickJs, access: JsClipboardSyncBindingAccess): JsClipboardSyncBindings =
    JsClipboardSyncBindings(access).also { bindings ->
        try {
            bindings.install(js)
        } catch (error: Throwable) {
            bindings.close()
            throw error
        }
    }
