/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

import android.app.Application
import android.net.Uri
import androidx.preference.PreferenceManager
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.fcitx.fcitx5.android.clipboardsync.network.ClipCascadeClient
import org.fcitx.fcitx5.android.clipboardsync.network.ClipCascadePayloadBudget
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContentKey
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/** Drives the real upload queue against a mock ClipCascade server. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ClipCascadeUploadQueueTest {
    private lateinit var controller: ServiceController<MainService>
    private lateinit var service: MainService
    private val server = MockWebServer()
    private val sent = LinkedBlockingQueue<String>()
    @Volatile private var loginStatus = 200
    @Volatile private var prefix = ""

    private val stomp = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            when (text.substringBefore('\n')) {
                "CONNECT" -> webSocket.send("CONNECTED\nversion:1.1\n\n\u0000")
                "SEND" -> sent.put(text)
            }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = Unit
    }

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.path) {
                "$prefix/login" -> MockResponse().setResponseCode(loginStatus)
                    .setHeader("Set-Cookie", "session=fixture; Path=$prefix/")
                "$prefix/api/validate-session" -> MockResponse().setBody("""{"valid":true}""")
                "$prefix/api/user-info" -> MockResponse().setBody("""{"salt":"salt","hash_rounds":1000}""")
                "$prefix/clipsocket" -> MockResponse().withWebSocketUpgrade(stomp)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        controller = Robolectric.buildService(MainService::class.java).create()
        service = controller.get()
        PreferenceManager.getDefaultSharedPreferences(service).edit()
            .putString("server_profile_type", "clipcascade")
            .putString("server_address", server.url("/").toString()).commit()
    }

    @After fun tearDown() {
        controller.destroy()
        server.shutdown()
    }

    private suspend fun call(name: String, vararg args: Any): Any? {
        val method = MainService::class.java.declaredMethods.single {
            it.name == name && it.parameterTypes.lastOrNull() == Continuation::class.java
        }.apply { isAccessible = true }
        return suspendCoroutineUninterceptedOrReturn { method.invoke(service, *args, it) }
    }

    private fun upload(vararg contents: ClipboardContentKey) = runBlocking {
        contents.forEach { call("enqueuePendingUpload", it, true) }
        call("flushPendingUploads", "test", true)
        Unit
    }

    private fun queued() = ReflectionHelpers.getField<List<ClipboardContentKey>>(service, "pendingUploads").toList()

    private fun register(name: String, stream: InputStream): ClipboardContentKey {
        val uri = Uri.parse("content://fixture/$name")
        shadowOf(service.contentResolver).registerInputStream(uri, stream)
        return ClipboardContentKey(uri.toString(), uriEntry = true)
    }

    private val after = ClipboardContentKey("after")

    private fun assertLaterTextIsSent(blocked: ClipboardContentKey) {
        upload(blocked, after)
        assertTrue("nothing may stay queued", queued().isEmpty())
        assertNotNull("the later text must be sent", sent.poll(10, TimeUnit.SECONDS))
        assertNull("only the later text may be sent", sent.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test fun loginAndWebSocketShareTheServerPrefixAndSession() {
        prefix = "/team/clip%20board"
        val client = ClipCascadeClient(server.url("$prefix/").toString(), "user", "pass")
        runBlocking { client.testConnection() }

        val paths = listOf("login", "api/validate-session", "api/user-info", "clipsocket")
        for (path in paths) {
            val request = requireNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertEquals("$prefix/$path", request.path)
            if (path != "login") assertEquals("session=fixture", request.getHeader("Cookie"))
        }
    }

    @Test fun unreadableFileDoesNotBlockLaterUploads() = assertLaterTextIsSent(
        register("deleted.png", object : InputStream() {
            override fun read(): Int = throw IOException("deleted")
        })
    )

    @Test fun invalidMediaReferenceIsNotUploadedAsText() = assertLaterTextIsSent(
        ClipboardContentKey("android.resource://fixture/unsupported", uriEntry = true)
    )

    @Test fun oversizedFileDoesNotBlockLaterUploads() = assertLaterTextIsSent(
        register("large.bin", ByteArrayInputStream(
            ByteArray(ClipCascadePayloadBudget.DEFAULT.maxOutgoingBinaryBytes.toInt() + 1)))
    )

    @Test fun oversizedTextIsSkippedWithoutLoggingItsContents() {
        val marker = "private-clipboard-text"
        val content = marker + "x".repeat(ClipCascadePayloadBudget.DEFAULT.maxPayloadBytes.toInt() + 1)
        assertLaterTextIsSent(ClipboardContentKey(content))
        assertFalse(ShadowLog.getLogs().any { it.msg?.contains(marker) == true })
    }

    @Test fun interruptedReadKeepsTheQueueForRetry() {
        val uri = register("slow.bin", object : InputStream() {
            override fun read(): Int = throw InterruptedIOException("timeout content://fixture/slow.bin")
        })
        upload(uri, after)
        assertEquals(listOf(uri, after), queued())
        assertFalse(ShadowLog.getLogs().any {
            it.msg?.contains(uri.content) == true || it.throwable?.message?.contains(uri.content) == true
        })
        assertTrue(sent.isEmpty())
    }

    @Test fun staleReadCannotDiscardANewerCopyAtTheSameUri() {
        val first = register("same.bin", object : InputStream() {
            override fun read(): Int {
                val replacement = register("same.bin", ByteArrayInputStream(byteArrayOf(1, 2)))
                runBlocking { call("enqueuePendingUpload", replacement, true) }
                throw IOException("gone")
            }
        })
        upload(first, after)
        assertTrue(queued().isEmpty())
        repeat(2) { assertNotNull(sent.poll(10, TimeUnit.SECONDS)) }
    }

    @Test fun readableFileIsSent() {
        upload(register("small.bin", ByteArrayInputStream(byteArrayOf(1, 2, 3))), after)
        assertTrue(queued().isEmpty())
        repeat(2) { assertNotNull(sent.poll(10, TimeUnit.SECONDS)) }
    }

    @Test fun temporaryServerErrorKeepsTheQueue() {
        loginStatus = 503
        val first = ClipboardContentKey("first")
        upload(first, first, after)
        assertEquals(listOf(first, after), queued())
        assertTrue(sent.isEmpty())
        loginStatus = 200
        upload()
        assertTrue(queued().isEmpty())
        repeat(2) { assertNotNull(sent.poll(10, TimeUnit.SECONDS)) }
    }
}
