/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync.network

import android.net.Uri
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class SyncClipboardFileNameTest {
    private val plainNames = listOf("photo.png", "报告 1.pdf", "a+b&c=d.txt", "50%.png")
    private val specialNames = listOf("C#笔记.pdf", "what?.txt", "a%20b.png", "100%25.txt")

    /** Like the SyncClipboard server: files are keyed by decoded name and JSON must refer to one. */
    private class Server : Dispatcher() {
        val files = ConcurrentHashMap<String, String>()
        @Volatile var current = "{}"
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.requestUrl!!.pathSegments
            val fileName = path.takeIf { it.size == 3 && it[0] == "root" && it[1] == "file" }?.last()
            return when {
                fileName != null && request.method == "PUT" -> {
                    files[fileName] = request.body.readUtf8()
                    MockResponse()
                }
                fileName != null -> files[fileName]?.let { MockResponse().setBody(it) }
                    ?: MockResponse().setResponseCode(404)
                path != listOf("root", "SyncClipboard.json") -> MockResponse().setResponseCode(404)
                request.method == "PUT" -> {
                    val json = request.body.readUtf8()
                    val name = Json.parseToJsonElement(json).jsonObject.getValue("DataName").jsonPrimitive.content
                    if (files.containsKey(name)) MockResponse().also { current = json } else MockResponse().setResponseCode(404)
                }
                else -> MockResponse().setBody(current)
            }
        }
    }

    private fun withServer(block: suspend (Server, String) -> Unit) = MockWebServer().use { web ->
        val server = Server()
        web.dispatcher = server
        web.start()
        runBlocking { block(server, web.url("/root").toString()) }
    }

    private fun checkUpload(names: List<String>) = withServer { server, url ->
        for (name in names) {
            val uri = Uri.parse("content://clipboard.test").buildUpon().appendPath(name).build()
            shadowOf(appContext.contentResolver).registerInputStream(uri, "data of $name".byteInputStream())
            val result = runCatching {
                SyncClient.putClipboard(appContext, url, "user", "pass",
                    SyncClient.ServerBackend.SYNCCLIPBOARD, uri.toString(), uriEntry = true)
            }
            assertNull("$name: ${result.exceptionOrNull()}", result.exceptionOrNull())
            assertEquals("data of $name", server.files[name])
        }
        assertEquals(names.toSet(), server.files.keys.toSet())
    }

    private fun checkDownload(names: List<String>) = withServer { server, url ->
        for (name in names) {
            server.files[name] = "data of $name"
            server.current = """{"Type":"Text","HasData":true,"DataName":${JsonPrimitive(name)}}"""
            val result = runCatching {
                SyncClient.fetchClipboard(appContext, url, "user", "pass", SyncClient.ServerBackend.SYNCCLIPBOARD)
            }
            assertNull("$name: ${result.exceptionOrNull()}", result.exceptionOrNull())
            assertEquals("data of $name", result.getOrThrow().items.single().text)
        }
    }

    @Test fun ordinaryNamesUpload() = checkUpload(plainNames)
    @Test fun ordinaryNamesDownload() = checkDownload(plainNames)
    @Test fun namesWithUrlSyntaxUpload() = checkUpload(specialNames)
    @Test fun namesWithUrlSyntaxDownload() = checkDownload(specialNames)
}
