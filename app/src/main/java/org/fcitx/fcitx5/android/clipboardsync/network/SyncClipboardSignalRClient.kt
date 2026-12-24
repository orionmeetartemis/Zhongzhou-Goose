/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed interface SyncClipboardPushEvent {
    data class ProfileChanged(val profile: ClipboardData) : SyncClipboardPushEvent
    data class HistoryChanged(val record: SyncClipboardHistoryRecord) : SyncClipboardPushEvent
}

/**
 * Lightweight ASP.NET Core SignalR JSON Hub Protocol v1 client for official SyncClipboard Server.
 *
 * Uses [BoundedWebSocketTransport] so WebSocket upgrades never share an unguarded HTTP socket pool
 * and oversized wire frames are aborted before full heap allocation in the IME process.
 */
class SyncClipboardSignalRClient internal constructor(
    serverUrl: String,
    private val username: String,
    private val password: String,
    httpTransport: OkHttpClient = sharedHttpClient,
    wsTransportBase: OkHttpClient = sharedWsBaseClient,
    private val handshakeTimeoutMs: Long = DEFAULT_HANDSHAKE_TIMEOUT_MS,
    private val keepAliveIntervalMs: Long = DEFAULT_KEEP_ALIVE_INTERVAL_MS,
    private val maxFrameBytes: Long = DEFAULT_MAX_FRAME_BYTES,
) {
    class SignalRUnsupportedException(message: String, cause: Throwable? = null) : IOException(message, cause)

    constructor(serverUrl: String, username: String, password: String) : this(
        serverUrl = serverUrl,
        username = username,
        password = password,
        httpTransport = sharedHttpClient,
        wsTransportBase = sharedWsBaseClient,
    )

    companion object {
        private const val HUB_SEGMENT = "SyncClipboardHub"
        private const val NEGOTIATE_SEGMENT = "negotiate"
        private const val NEGOTIATE_VERSION = "1"
        private const val RECORD_SEPARATOR = '\u001E'
        private const val HANDSHAKE_FRAME = "{\"protocol\":\"json\",\"version\":1}\u001E"
        private const val PING_FRAME = "{\"type\":6}\u001E"
        private const val TARGET_PROFILE_CHANGED = "RemoteProfileChanged"
        private const val TARGET_HISTORY_CHANGED = "RemoteHistoryChanged"

        private const val DEFAULT_HANDSHAKE_TIMEOUT_MS = 15_000L
        /** Matches ASP.NET Core SignalR default KeepAliveInterval (half of 30s ClientTimeoutInterval). */
        private const val DEFAULT_KEEP_ALIVE_INTERVAL_MS = 15_000L
        private const val DEFAULT_MAX_FRAME_BYTES = 4L * 1024 * 1024
        private const val MAX_NEGOTIATE_BODY_BYTES = 1L * 1024 * 1024

        private val UNSUPPORTED_HTTP_CODES = setOf(200, 204, 301, 302, 404, 405, 501)

        private val sharedTransport = OkHttpClient()
        private val sharedHttpClient = sharedTransport.newBuilder()
            .addNetworkInterceptor(SyncTransportPolicy)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
        private val sharedWsBaseClient = sharedTransport.newBuilder()
            .addNetworkInterceptor(SyncTransportPolicy)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
            .build()

        internal fun normalizeBaseHttpUrl(serverUrl: String): HttpUrl {
            var normalized = SyncServerAddress.normalize(serverUrl)
            if (normalized.endsWith("/SyncClipboard.json", ignoreCase = true)) {
                normalized = normalized.dropLast("/SyncClipboard.json".length)
            } else if (normalized.equals("SyncClipboard.json", ignoreCase = true)) {
                throw IOException("Invalid SyncClipboard server address")
            }
            normalized = normalized.trimEnd('/')
            return normalized.toHttpUrlOrNull()
                ?: throw IOException("Invalid SyncClipboard HTTP(S) server address")
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val baseHttpUrl: HttpUrl = normalizeBaseHttpUrl(serverUrl)
    private val httpClient: OkHttpClient = httpTransport
    private val wsClient: OkHttpClient = BoundedWebSocketTransport.client(
        base = wsTransportBase,
        secure = baseHttpUrl.isHttps,
        maxMessage = maxFrameBytes,
    )

    private val stateLock = Any()
    private val connectStarted = AtomicBoolean(false)
    private val connected = AtomicBoolean(false)
    private val closeRequested = AtomicBoolean(false)
    private val closeSignal = CompletableDeferred<Throwable?>()
    private val keepAliveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeCall: Call? = null

    @Volatile
    private var activeSocket: WebSocket? = null

    @Volatile
    private var activeAttemptAbandoned: AtomicBoolean? = null

    @Volatile
    private var keepAliveJob: Job? = null

    private sealed interface NegotiateResult {
        data class Negotiated(val connectionToken: String?) : NegotiateResult
        data object FallbackDirect : NegotiateResult
    }

    suspend fun connect(
        onActivity: () -> Unit = {},
        onEvent: (SyncClipboardPushEvent) -> Unit,
    ) {
        check(connectStarted.compareAndSet(false, true)) { "SyncClipboard SignalR connection already started" }
        try {
            when (val negotiated = negotiate()) {
                is NegotiateResult.Negotiated -> {
                    val token = negotiated.connectionToken
                    if (token != null) {
                        try {
                            openAndAwaitHandshake(connectionToken = token, onActivity = onActivity, onEvent = onEvent)
                            return
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            if (closeRequested.get() || error is SignalRUnsupportedException || isAuthFailure(error)) {
                                throw error
                            }
                            // Some reverse proxies strip or misroute `?id=`; retry once with skip-negotiation direct WS.
                            resetSocketForDirectFallback()
                        }
                    }
                    openAndAwaitHandshake(connectionToken = null, onActivity = onActivity, onEvent = onEvent)
                }

                NegotiateResult.FallbackDirect -> {
                    openAndAwaitHandshake(
                        connectionToken = null,
                        treatNon101AsUnsupported = true,
                        onActivity = onActivity,
                        onEvent = onEvent,
                    )
                }
            }
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    suspend fun awaitClose(): Throwable? = closeSignal.await()

    fun isConnected(): Boolean = connected.get()

    fun close() {
        val (callToCancel, socketToClose) = synchronized(stateLock) {
            closeRequested.set(true)
            connected.set(false)
            activeAttemptAbandoned?.set(true)
            activeAttemptAbandoned = null
            keepAliveJob?.cancel()
            keepAliveJob = null
            val call = activeCall.also { activeCall = null }
            val socket = activeSocket.also { activeSocket = null }
            call to socket
        }
        keepAliveScope.cancel()
        callToCancel?.cancel()
        runCatching { socketToClose?.send("{\"type\":7}\u001E") }
        socketToClose?.close(1000, "disconnect")
        if (!closeSignal.isCompleted) {
            closeSignal.complete(null)
        }
    }

    private fun resetSocketForDirectFallback() {
        val staleSocket = synchronized(stateLock) {
            if (closeRequested.get()) throw IOException("SyncClipboard SignalR connection closed")
            connected.set(false)
            activeAttemptAbandoned?.set(true)
            activeAttemptAbandoned = null
            keepAliveJob?.cancel()
            keepAliveJob = null
            activeSocket.also { activeSocket = null }
        }
        staleSocket?.cancel()
    }

    private suspend fun negotiate(): NegotiateResult {
        val negotiateUrl = baseHttpUrl.newBuilder()
            .addPathSegment(HUB_SEGMENT)
            .addPathSegment(NEGOTIATE_SEGMENT)
            .addQueryParameter("negotiateVersion", NEGOTIATE_VERSION)
            .build()

        val requestBuilder = Request.Builder()
            .url(negotiateUrl)
            .post(ByteArray(0).toRequestBody(null))
        applyAuthHeader(requestBuilder)

        val call = httpClient.newCall(requestBuilder.build())
        trackCall(call)
        return try {
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (!continuation.isActive) return
                        continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { resp ->
                            if (!continuation.isActive) return
                            val code = resp.code
                            when {
                                code == 401 || code == 403 -> {
                                    continuation.resumeWithException(
                                        AuthFailureException("SyncClipboard SignalR authentication failed: HTTP $code")
                                    )
                                }

                                code in UNSUPPORTED_HTTP_CODES && code !in 200..299 -> {
                                    continuation.resume(NegotiateResult.FallbackDirect)
                                }

                                !resp.isSuccessful -> {
                                    continuation.resumeWithException(
                                        IOException("SyncClipboard SignalR negotiate failed: HTTP $code ${resp.message}")
                                    )
                                }

                                else -> {
                                    val parsed = runCatching { parseNegotiateBody(resp) }
                                    parsed.fold(
                                        onSuccess = { continuation.resume(it) },
                                        onFailure = { continuation.resumeWithException(it) },
                                    )
                                }
                            }
                        }
                    }
                })
            }
        } finally {
            releaseCall(call)
        }
    }

    private fun parseNegotiateBody(response: Response): NegotiateResult {
        val body = response.body ?: return NegotiateResult.Negotiated(null)
        val declared = body.contentLength()
        if (declared > MAX_NEGOTIATE_BODY_BYTES) {
            throw IOException("SyncClipboard negotiate response too large: $declared bytes")
        }
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0L
        body.byteStream().use { input ->
            while (true) {
                val read = input.read(chunk)
                if (read <= 0) break
                total += read
                if (total > MAX_NEGOTIATE_BODY_BYTES) {
                    throw IOException("SyncClipboard negotiate response exceeds 1MB")
                }
                buffer.write(chunk, 0, read)
            }
        }
        val charset = body.contentType()?.charset() ?: Charsets.UTF_8
        val payload = String(buffer.toByteArray(), charset)
        val obj = json.parseToJsonElement(payload).jsonObject
        obj["error"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { err ->
            throw IOException("SyncClipboard SignalR negotiate error: $err")
        }
        val transports = obj["availableTransports"]?.jsonArray
        if (transports != null && transports.isNotEmpty()) {
            val supportsWebSockets = transports.any { elem ->
                elem.jsonObject["transport"]?.jsonPrimitive?.contentOrNull
                    .equals("WebSockets", ignoreCase = true)
            }
            if (!supportsWebSockets) {
                throw SignalRUnsupportedException("SyncClipboard SignalR hub does not advertise WebSockets transport")
            }
        }
        // ASP.NET Core SignalR negotiateVersion=1 expects `?id=<connectionToken>`,
        // whereas negotiateVersion=0 / custom hubs only return `connectionId`.
        val token = obj["connectionToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: obj["connectionId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        return NegotiateResult.Negotiated(token)
    }

    private suspend fun openAndAwaitHandshake(
        connectionToken: String?,
        treatNon101AsUnsupported: Boolean = false,
        onActivity: () -> Unit,
        onEvent: (SyncClipboardPushEvent) -> Unit,
    ) {
        val handshakeSignal = CompletableDeferred<Unit>()
        val attemptAbandoned = AtomicBoolean(false)
        val hubHttpUrl = baseHttpUrl.newBuilder()
            .addPathSegment(HUB_SEGMENT)
            .apply {
                if (!connectionToken.isNullOrBlank()) {
                    addQueryParameter("id", connectionToken)
                }
            }
            .build()

        val wsScheme = if (hubHttpUrl.isHttps) "wss://" else "ws://"
        val wsUrl = wsScheme + hubHttpUrl.toString().substringAfter("://")
        val requestBuilder = Request.Builder().url(wsUrl)
        applyAuthHeader(requestBuilder)

        val listener = object : WebSocketListener() {
            private var handshakeConfirmed = false
            private val pendingFragment = StringBuilder()

            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (closeRequested.get() || attemptAbandoned.get()) {
                    webSocket.close(1000, "closed")
                    return
                }
                if (!webSocket.send(HANDSHAKE_FRAME)) {
                    val err = IOException("Failed to send SyncClipboard SignalR handshake")
                    if (!handshakeSignal.isCompleted) handshakeSignal.completeExceptionally(err)
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (closeRequested.get() || attemptAbandoned.get()) return
                onActivity()
                if (pendingFragment.length.toLong() + text.length.toLong() > maxFrameBytes) {
                    failSession(webSocket, IOException("SyncClipboard SignalR buffered record exceeds limit"))
                    return
                }
                pendingFragment.append(text)
                var start = 0
                while (true) {
                    val sepIndex = pendingFragment.indexOf(RECORD_SEPARATOR, start)
                    if (sepIndex < 0) break
                    val record = pendingFragment.substring(start, sepIndex).trim()
                    start = sepIndex + 1
                    if (record.isEmpty()) continue
                    if (!processSignalRRecord(webSocket, record)) return
                }
                if (start > 0) {
                    pendingFragment.delete(0, start)
                }
            }

            private fun processSignalRRecord(ws: WebSocket, rawRecord: String): Boolean {
                val obj = try {
                    json.parseToJsonElement(rawRecord).jsonObject
                } catch (e: Exception) {
                    if (!handshakeConfirmed) {
                        failSession(ws, IOException("Invalid SyncClipboard SignalR handshake response", e))
                        return false
                    }
                    return true
                }

                if (!handshakeConfirmed) {
                    val error = obj["error"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    if (error != null) {
                        failSession(ws, IOException("SyncClipboard SignalR handshake rejected: $error"))
                        return false
                    }
                    handshakeConfirmed = true
                    connected.set(true)
                    startKeepAlive(ws, attemptAbandoned)
                    if (!handshakeSignal.isCompleted) {
                        handshakeSignal.complete(Unit)
                    }
                    if (obj["type"] == null) {
                        return true
                    }
                }

                when (obj["type"]?.jsonPrimitive?.intOrNull) {
                    1 -> {
                        val target = obj["target"]?.jsonPrimitive?.contentOrNull ?: return true
                        val firstArg = obj["arguments"]?.jsonArray?.firstOrNull() ?: return true
                        when (target) {
                            TARGET_PROFILE_CHANGED -> {
                                runCatching {
                                    json.decodeFromJsonElement(ClipboardData.serializer(), firstArg)
                                }.onSuccess { profile ->
                                    onEvent(SyncClipboardPushEvent.ProfileChanged(profile))
                                }
                            }

                            TARGET_HISTORY_CHANGED -> {
                                runCatching {
                                    json.decodeFromJsonElement(SyncClipboardHistoryRecord.serializer(), firstArg)
                                }.onSuccess { record ->
                                    onEvent(SyncClipboardPushEvent.HistoryChanged(record))
                                }
                            }
                        }
                    }

                    6 -> {
                        // SignalR Ping (type 6) is a one-way keepalive; client keepalive is sent by startKeepAlive.
                    }

                    7 -> {
                        val error = obj["error"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        val cause = IOException(
                            if (error != null) "SyncClipboard SignalR closed by server: $error"
                            else "SyncClipboard SignalR closed by server"
                        )
                        failSession(ws, cause)
                        return false
                    }
                }
                return true
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (attemptAbandoned.get()) return
                connected.set(false)
                webSocket.close(code, reason)
                if (!closeRequested.get()) {
                    val cause = IOException("SyncClipboard SignalR closing: $code $reason")
                    if (!handshakeSignal.isCompleted) handshakeSignal.completeExceptionally(cause)
                    if (!closeSignal.isCompleted) closeSignal.complete(cause)
                } else if (!closeSignal.isCompleted) {
                    closeSignal.complete(null)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (attemptAbandoned.get()) return
                connected.set(false)
                if (!closeRequested.get()) {
                    val cause = IOException("SyncClipboard SignalR closed: $code $reason")
                    if (!handshakeSignal.isCompleted) handshakeSignal.completeExceptionally(cause)
                    if (!closeSignal.isCompleted) closeSignal.complete(cause)
                } else if (!closeSignal.isCompleted) {
                    closeSignal.complete(null)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (attemptAbandoned.get()) return
                connected.set(false)
                if (closeRequested.get()) {
                    if (!handshakeSignal.isCompleted) {
                        handshakeSignal.completeExceptionally(IOException("SyncClipboard SignalR connection closed", t))
                    }
                    if (!closeSignal.isCompleted) closeSignal.complete(null)
                    return
                }
                val code = response?.code
                val nonUpgradeFromGuard = t is IOException &&
                    t.message == "The WebSocket endpoint must return an HTTP 101 upgrade"
                val mapped: Throwable = when {
                    code == 401 || code == 403 ->
                        AuthFailureException("SyncClipboard SignalR authentication failed: HTTP $code", t)

                    !handshakeConfirmed && connectionToken == null &&
                        ((code != null && code in UNSUPPORTED_HTTP_CODES) ||
                            (treatNon101AsUnsupported && nonUpgradeFromGuard)) ->
                        SignalRUnsupportedException(
                            "Server does not expose SyncClipboardHub" + (code?.let { " (HTTP $it)" }.orEmpty()),
                            t
                        )

                    else -> t
                }
                if (!handshakeSignal.isCompleted) {
                    handshakeSignal.completeExceptionally(mapped)
                } else if (!closeSignal.isCompleted) {
                    closeSignal.complete(mapped)
                }
            }

            private fun failSession(ws: WebSocket, cause: Throwable) {
                connected.set(false)
                if (!handshakeSignal.isCompleted) {
                    handshakeSignal.completeExceptionally(cause)
                } else if (!closeSignal.isCompleted) {
                    closeSignal.complete(cause)
                }
                ws.close(1000, "protocol-close")
            }
        }

        val created = synchronized(stateLock) {
            if (closeRequested.get()) throw IOException("SyncClipboard SignalR connection closed")
            activeAttemptAbandoned = attemptAbandoned
            wsClient.newWebSocket(requestBuilder.build(), listener).also { activeSocket = it }
        }

        try {
            withTimeout(handshakeTimeoutMs) {
                handshakeSignal.await()
            }
        } catch (e: TimeoutCancellationException) {
            attemptAbandoned.set(true)
            created.cancel()
            throw IOException("SyncClipboard SignalR handshake timed out after ${handshakeTimeoutMs}ms", e)
        }
    }

    private fun startKeepAlive(ws: WebSocket, attemptAbandoned: AtomicBoolean) {
        if (keepAliveIntervalMs <= 0L) return
        synchronized(stateLock) {
            if (closeRequested.get() || attemptAbandoned.get()) return
            keepAliveJob?.cancel()
            keepAliveJob = keepAliveScope.launch {
                while (isActive && !closeRequested.get() && !attemptAbandoned.get() && connected.get()) {
                    delay(keepAliveIntervalMs)
                    if (!isActive || closeRequested.get() || attemptAbandoned.get() || !connected.get()) break
                    if (!ws.send(PING_FRAME)) break
                }
            }
        }
    }

    private fun applyAuthHeader(builder: Request.Builder) {
        if (username.isNotEmpty() || password.isNotEmpty()) {
            builder.header("Authorization", Credentials.basic(username, password))
        }
    }

    private fun trackCall(call: Call) = synchronized(stateLock) {
        if (closeRequested.get()) {
            call.cancel()
            throw IOException("SyncClipboard SignalR connection closed")
        }
        activeCall = call
    }

    private fun releaseCall(call: Call) = synchronized(stateLock) {
        if (activeCall === call) {
            activeCall = null
        }
    }

    private class AuthFailureException(message: String, cause: Throwable? = null) : IOException(message, cause)

    private fun isAuthFailure(error: Throwable): Boolean = error is AuthFailureException
}
