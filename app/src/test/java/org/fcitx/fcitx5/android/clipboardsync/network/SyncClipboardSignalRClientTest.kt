/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class SyncClipboardSignalRClientTest {

    private data class CapturedRequest(
        val requestLine: String,
        val headers: Map<String, String>,
    )

    private class MockSignalRServer(
        private val handle: (ordinal: Int, req: CapturedRequest, input: InputStream, output: OutputStream) -> Unit,
    ) : Closeable {
        private val server = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
        private val sockets = CopyOnWriteArrayList<Socket>()
        val requests = CopyOnWriteArrayList<CapturedRequest>()
        val url = "http://127.0.0.1:${server.localPort}"

        private val worker = thread(isDaemon = true, name = "mock-signalr-server") {
            var ordinal = 0
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                sockets += socket
                val currentOrdinal = ++ordinal
                thread(isDaemon = true, name = "mock-signalr-conn-$currentOrdinal") {
                    runCatching {
                        socket.use { peer ->
                            peer.soTimeout = 5000
                            val input = peer.getInputStream()
                            val req = readHttpHeaders(input) ?: return@use
                            requests += req
                            handle(currentOrdinal, req, input, peer.getOutputStream())
                        }
                    }
                }
            }
        }

        override fun close() {
            runCatching { server.close() }
            sockets.forEach { runCatching { it.close() } }
            worker.join(1000)
        }
    }

    @Test
    fun negotiateVersion1UsesUrlEncodedConnectionTokenAndDeliversEvents() = runBlocking {
        val clientFrames = LinkedBlockingQueue<String>()
        val events = CopyOnWriteArrayList<SyncClipboardPushEvent>()
        val allEventsArrived = CountDownLatch(2)
        val pongArrived = CountDownLatch(1)
        var activityCount = 0

        MockSignalRServer { _, req, input, output ->
            if (req.requestLine.startsWith("POST /SyncClipboardHub/negotiate?negotiateVersion=1 ")) {
                val body = """
                    {
                      "negotiateVersion": 1,
                      "connectionId": "wrong-conn-id",
                      "connectionToken": "tok+1/2=3:abc",
                      "availableTransports": [
                        { "transport": "WebSockets", "transferFormats": ["Text", "Binary"] }
                      ]
                    }
                """.trimIndent()
                writeHttpResponse(output, 200, "OK", "application/json", body)
            } else if (req.requestLine.startsWith("GET /SyncClipboardHub?id=tok%2B1%2F2%3D3%3Aabc ")) {
                acceptWebSocketUpgrade(req, output)
                val handshake = readMaskedClientTextFrame(input)
                clientFrames.offer(handshake)
                // Coalesce handshake response + camelCase ProfileDto push in one frame,
                // then send a split HistoryRecordDto + server ping across two frames.
                val frame1 = "{}\u001E" +
                    """{"type":1,"target":"RemoteProfileChanged","arguments":[{"type":"Image","hash":"ABCDEF01","text":"shot.png","hasData":true,"dataName":"shot.png","size":2048}]}""" +
                    "\u001E"
                writeServerTextFrame(output, frame1)

                val historyRecord = """{"type":1,"target":"RemoteHistoryChanged","arguments":[{"type":"Text","hash":"112233","text":"hello push","createTime":"2026-12-24T10:00:00Z","lastModified":"2026-12-24T10:00:01Z","size":10,"hasData":false,"isDeleted":false}]}""" + "\u001E"
                writeServerTextFrame(output, historyRecord.substring(0, 40))
                writeServerTextFrame(output, historyRecord.substring(40) + "{\"type\":6}\u001E")

                val reply = readMaskedClientTextFrame(input)
                clientFrames.offer(reply)
                if (reply == "{\"type\":6}\u001E") {
                    pongArrived.countDown()
                }
                allEventsArrived.await(5, TimeUnit.SECONDS)
            } else {
                writeHttpResponse(output, 404, "Not Found", "text/plain", "unexpected: ${req.requestLine}")
            }
        }.use { server ->
            val client = testClient(server.url, "admin", "secret")
            try {
                withTimeout(5000) {
                    client.connect(
                        onActivity = { activityCount += 1 },
                        onEvent = { event ->
                            events += event
                            allEventsArrived.countDown()
                        },
                    )
                }
                assertTrue(client.isConnected())
                assertTrue(allEventsArrived.await(5, TimeUnit.SECONDS))
                assertTrue(pongArrived.await(5, TimeUnit.SECONDS))
                assertEquals("{\"protocol\":\"json\",\"version\":1}\u001E", clientFrames.poll())
                assertEquals("{\"type\":6}\u001E", clientFrames.poll())
                assertTrue(activityCount >= 3)

                assertTrue(server.requests.all { it.headers["authorization"]?.startsWith("Basic ") == true })

                val profileEvent = events[0] as SyncClipboardPushEvent.ProfileChanged
                assertEquals("Image", profileEvent.profile.type)
                assertEquals("ABCDEF01", profileEvent.profile.hash)
                assertEquals("shot.png", profileEvent.profile.dataName)
                assertTrue(profileEvent.profile.hasData)
                assertEquals(2048L, profileEvent.profile.size)

                val historyEvent = events[1] as SyncClipboardPushEvent.HistoryChanged
                assertEquals("Text", historyEvent.record.type)
                assertEquals("112233", historyEvent.record.hash)
                assertEquals("hello push", historyEvent.record.text)
            } finally {
                client.close()
            }
        }
    }

    @Test
    fun fallsBackToDirectWebSocketWhenProxyRejectsNegotiatedQueryId() = runBlocking {
        MockSignalRServer { _, req, input, output ->
            when {
                req.requestLine.startsWith("POST /SyncClipboardHub/negotiate") -> {
                    writeHttpResponse(
                        output,
                        200,
                        "OK",
                        "application/json",
                        """{"connectionId":"cid-1","connectionToken":"tok-1"}""",
                    )
                }

                req.requestLine.startsWith("GET /SyncClipboardHub?id=") -> {
                    writeHttpResponse(output, 502, "Bad Gateway", "text/plain", "proxy rejected query id")
                }

                req.requestLine.startsWith("GET /SyncClipboardHub ") -> {
                    acceptWebSocketUpgrade(req, output)
                    readMaskedClientTextFrame(input)
                    writeServerTextFrame(output, "{}\u001E")
                    Thread.sleep(300)
                }
            }
        }.use { server ->
            val client = testClient("$server.url/SyncClipboard.json".replace("$server.url", server.url), "u", "p")
            try {
                withTimeout(5000) {
                    client.connect(onEvent = {})
                }
                assertTrue(client.isConnected())
            } finally {
                client.close()
            }
        }
    }

    @Test
    fun throwsSignalRUnsupportedWhenEndpointIsPlainHttpOrWebDav() = runBlocking {
        MockSignalRServer { _, _, _, output ->
            writeHttpResponse(output, 404, "Not Found", "text/plain", "no signalr here")
        }.use { server ->
            val client = testClient(server.url, "admin", "admin123")
            try {
                val failure = withTimeout(5000) {
                    runCatching { client.connect(onEvent = {}) }.exceptionOrNull()
                }
                assertTrue(
                    "Expected SignalRUnsupportedException, got $failure",
                    failure is SyncClipboardSignalRClient.SignalRUnsupportedException
                )
                assertFalse(client.isConnected())
            } finally {
                client.close()
            }
        }
    }

    @Test
    fun closeCancelsInFlightNegotiateAndHandshakeDeadlineBoundsSilentSockets() = runBlocking {
        val reachedNegotiate = CountDownLatch(1)
        val negotiateSocketClosed = CountDownLatch(1)

        MockSignalRServer { _, _, input, _ ->
            reachedNegotiate.countDown()
            try {
                while (input.read() >= 0) {
                    // Hang intentionally until client cancels.
                }
            } finally {
                negotiateSocketClosed.countDown()
            }
        }.use { server ->
            val client = testClient(server.url, "u", "p")
            try {
                val deferred = async(Dispatchers.IO) {
                    runCatching { client.connect(onEvent = {}) }
                }
                assertTrue(reachedNegotiate.await(5, TimeUnit.SECONDS))
                client.close()
                val outcome = withTimeout(2000) { deferred.await() }
                assertTrue(outcome.exceptionOrNull() is IOException)
                assertTrue(negotiateSocketClosed.await(2, TimeUnit.SECONDS))
            } finally {
                client.close()
            }
        }

        // Now verify handshake timeout when WS upgrades (101) but server never sends `{}\u001E`.
        MockSignalRServer { _, req, input, output ->
            if (req.requestLine.startsWith("POST ")) {
                writeHttpResponse(output, 404, "Not Found", "text/plain", "")
            } else {
                acceptWebSocketUpgrade(req, output)
                readMaskedClientTextFrame(input)
                Thread.sleep(2000)
            }
        }.use { server ->
            val client = testClient(server.url, "u", "p", handshakeMs = 250)
            try {
                val failure = withTimeout(5000) {
                    runCatching { client.connect(onEvent = {}) }.exceptionOrNull()
                }
                assertTrue(failure is IOException)
                assertTrue(failure!!.message.orEmpty().contains("timed out"))
                assertFalse(client.isConnected())
            } finally {
                client.close()
            }
        }
    }

    @Test
    fun oversizedWebSocketFrameIsRejectedBeforeHeapAssemblyAndPoolsStayIsolated() = runBlocking {
        MockSignalRServer { _, req, input, output ->
            if (req.requestLine.startsWith("POST ")) {
                writeHttpResponse(output, 404, "Not Found", "text/plain", "")
            } else {
                acceptWebSocketUpgrade(req, output)
                readMaskedClientTextFrame(input)
                // Declare a 64 MiB frame header without actually sending 64 MiB.
                output.write(wsFrameHeader(opcode = 1, length = 64L * 1024 * 1024))
                output.flush()
                delaySilently()
            }
        }.use { server ->
            val client = testClient(server.url, "u", "p", maxFrameBytes = 1024)
            try {
                val failure = withTimeout(5000) {
                    runCatching { client.connect(onEvent = {}) }.exceptionOrNull()
                }
                assertTrue(
                    "Expected ClipCascadeMessageTooLargeException, got $failure",
                    failure is ClipCascadeMessageTooLargeException
                )
            } finally {
                client.close()
            }
        }

        fun clientField(instance: Any, name: String): OkHttpClient =
            instance.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(instance) as OkHttpClient

        val a = SyncClipboardSignalRClient("http://127.0.0.1:5033", "a", "a")
        val b = SyncClipboardSignalRClient("http://127.0.0.1:5033", "b", "b")
        try {
            val httpA = clientField(a, "httpClient")
            val httpB = clientField(b, "httpClient")
            val wsA = clientField(a, "wsClient")
            assertSame(httpA.connectionPool, httpB.connectionPool)
            assertNotSame(httpA.connectionPool, wsA.connectionPool)
            assertSame(httpA.dispatcher, wsA.dispatcher)
        } finally {
            a.close()
            b.close()
        }
    }

    private fun testClient(
        url: String,
        user: String,
        pass: String,
        httpTimeoutMs: Long = 5000,
        handshakeMs: Long = 3000,
        maxFrameBytes: Long = 64 * 1024,
    ): SyncClipboardSignalRClient {
        val http = OkHttpClient.Builder()
            .readTimeout(httpTimeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(httpTimeoutMs, TimeUnit.MILLISECONDS)
            .build()
        val wsBase = http.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        return SyncClipboardSignalRClient(
            serverUrl = url,
            username = user,
            password = pass,
            httpTransport = http,
            wsTransportBase = wsBase,
            handshakeTimeoutMs = handshakeMs,
            keepAliveIntervalMs = 5000,
            maxFrameBytes = maxFrameBytes,
        )
    }

    companion object {
        private fun delaySilently() {
            runCatching { Thread.sleep(500) }
        }

        private fun readHttpHeaders(input: InputStream): CapturedRequest? {
            val raw = ByteArrayOutputStream()
            while (raw.size() < 32 * 1024) {
                val b = input.read()
                if (b < 0) return null
                raw.write(b)
                val bytes = raw.toByteArray()
                val n = bytes.size
                if (n >= 4 &&
                    bytes[n - 4] == '\r'.code.toByte() &&
                    bytes[n - 3] == '\n'.code.toByte() &&
                    bytes[n - 2] == '\r'.code.toByte() &&
                    bytes[n - 1] == '\n'.code.toByte()
                ) {
                    break
                }
            }
            val lines = raw.toString("US-ASCII").split("\r\n").filter { it.isNotEmpty() }
            if (lines.isEmpty()) return null
            val headers = linkedMapOf<String, String>()
            for (line in lines.drop(1)) {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
            }
            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            repeat(contentLength) { if (input.read() < 0) return@repeat }
            return CapturedRequest(lines.first(), headers)
        }

        private fun writeHttpResponse(
            output: OutputStream,
            code: Int,
            reason: String,
            contentType: String,
            body: String,
        ) {
            val bytes = body.toByteArray(Charsets.UTF_8)
            val header = "HTTP/1.1 $code $reason\r\n" +
                "Content-Type: $contentType; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n"
            output.write(header.toByteArray(Charsets.US_ASCII))
            output.write(bytes)
            output.flush()
        }

        private fun acceptWebSocketUpgrade(req: CapturedRequest, output: OutputStream) {
            val key = req.headers.getValue("sec-websocket-key")
            val accept = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII))
            )
            val response = "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n"
            output.write(response.toByteArray(Charsets.US_ASCII))
            output.flush()
        }

        private fun writeServerTextFrame(output: OutputStream, text: String) {
            val payload = text.toByteArray(Charsets.UTF_8)
            output.write(wsFrameHeader(opcode = 1, length = payload.size.toLong()))
            output.write(payload)
            output.flush()
        }

        private fun wsFrameHeader(opcode: Int, length: Long, fin: Boolean = true): ByteArray {
            val out = ByteArrayOutputStream()
            out.write((if (fin) 0x80 else 0x00) or (opcode and 0x0F))
            when {
                length <= 125L -> out.write(length.toInt())
                length <= 0xFFFFL -> {
                    out.write(126)
                    out.write((length.toInt() ushr 8) and 0xFF)
                    out.write(length.toInt() and 0xFF)
                }
                else -> {
                    out.write(127)
                    for (shift in 56 downTo 0 step 8) {
                        out.write(((length ushr shift) and 0xFFL).toInt())
                    }
                }
            }
            return out.toByteArray()
        }

        private fun readMaskedClientTextFrame(input: InputStream): String {
            val b0 = input.read()
            val b1 = input.read()
            check(b0 >= 0 && b1 >= 0) { "EOF while reading WebSocket frame" }
            val masked = (b1 and 0x80) != 0
            var length = (b1 and 0x7F).toLong()
            if (length == 126L) {
                length = (((input.read() and 0xFF) shl 8) or (input.read() and 0xFF)).toLong()
            } else if (length == 127L) {
                length = 0L
                repeat(8) { length = (length shl 8) or (input.read().toLong() and 0xFFL) }
            }
            val mask = ByteArray(4)
            if (masked) {
                var read = 0
                while (read < 4) {
                    val r = input.read(mask, read, 4 - read)
                    check(r > 0) { "EOF in mask" }
                    read += r
                }
            }
            val payload = ByteArray(length.toInt())
            var offset = 0
            while (offset < payload.size) {
                val r = input.read(payload, offset, payload.size - offset)
                check(r > 0) { "EOF in payload" }
                offset += r
            }
            if (masked) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                }
            }
            return String(payload, Charsets.UTF_8)
        }
    }
}
