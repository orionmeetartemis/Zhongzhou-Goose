/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync.network

import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.IOException
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class SyncClipboardUnavailableDataTest {
    private class Server : Dispatcher() {
        @Volatile var records = listOf(text("old", 0))
        @Volatile var current = """{"Type":"Text","Text":"old"}"""
        @Volatile var data: () -> MockResponse = { MockResponse().setResponseCode(404) }
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.requestUrl!!.encodedPath
            return when {
                path == "/api/history/query" -> MockResponse().setBody(records.joinToString(",", "[", "]"))
                path == "/SyncClipboard.json" -> MockResponse().setBody(current)
                path == "/file/broken.bin" || path == "/api/history/File-broken/data" ||
                    path == "/api/history/Text-broken/data" -> data()
                else -> MockResponse().setResponseCode(500)
            }
        }
    }

    private companion object {
        fun time(second: Int) = "2026-01-01T00:00:%02dZ".format(second)
        fun text(value: String, second: Int) =
            """{"hash":"$value","text":"$value","type":"Text","createTime":"${time(second)}","lastModified":"${time(second)}"}"""
        fun broken(second: Int, type: String = "File") =
            """{"hash":"broken","text":"broken.bin","type":"$type","hasData":true,"createTime":"${time(second)}","lastModified":"${time(second)}"}"""
        const val BROKEN_CURRENT = """{"Type":"File","Text":"broken.bin","HasData":true,"DataName":"broken.bin"}"""

        fun historyAttachment(encoded: String) = MockResponse().setBody("contents").setHeader(
            "Content-Disposition", "attachment; filename*=UTF-8''$encoded; filename=fallback.txt"
        )
        val unavailable = mapOf<String, () -> MockResponse>(
            "missing" to { MockResponse().setResponseCode(404) },
            "damaged" to { MockResponse().setResponseCode(422) },
            "too large" to { MockResponse().setHeader("Content-Length", 32L * 1024 * 1024 + 1) },
        )
        val temporary = mapOf<String, () -> MockResponse>(
            "unauthorized" to { MockResponse().setResponseCode(401) },
            "server error" to { MockResponse().setResponseCode(500) },
            "unavailable" to { MockResponse().setResponseCode(503) },
        )
    }

    private suspend fun fetch(url: String, revision: String?) =
        SyncClient.fetchClipboard(appContext, url, "user", "pass", SyncClient.ServerBackend.SYNCCLIPBOARD, revision)

    /** Runs [block] with the revision left by a first, successful synchronisation. */
    private fun forEach(cases: Map<String, () -> MockResponse>, block: suspend (String, Server, String, String) -> Unit) {
        for ((name, response) in cases) MockWebServer().use { web ->
            val server = Server()
            web.dispatcher = server
            web.start()
            val url = web.url("/").toString()
            runBlocking {
                val revision = requireNotNull(fetch(url, null).revision)
                server.data = response
                block(name, server, url, revision)
            }
        }
    }

    @Test fun historyContinuesPastUnavailableData() = forEach(unavailable) { name, server, url, revision ->
        server.records = listOf(text("before", 1), broken(2), text("after", 3))
        val result = runCatching { fetch(url, revision) }
        assertNull("$name: ${result.exceptionOrNull()}", result.exceptionOrNull())
        assertEquals(name, listOf("before", "after"), result.getOrThrow().items.map { it.text })

        // The cursor has moved on: the same records are not delivered again.
        server.current = """{"Type":"Text","Text":"after"}"""
        val next = fetch(url, result.getOrThrow().revision)
        assertEquals(name, listOf("after"), next.items.map { it.text })
        assertEquals(name, result.getOrThrow().revision, next.revision)
    }

    @Test fun unavailableCurrentFileDoesNotStopSynchronisation() = forEach(unavailable) { name, server, url, revision ->
        server.current = BROKEN_CURRENT
        val result = runCatching { fetch(url, revision) }
        assertNull("$name: ${result.exceptionOrNull()}", result.exceptionOrNull())
        assertTrue(name, result.getOrThrow().items.isEmpty())
        assertEquals(name, revision, result.getOrThrow().revision)
        assertFalse(ShadowLog.getLogs().any { it.msg?.contains("broken.bin") == true })
        server.records = listOf(text("later", 5))
        assertEquals(name, listOf("later"), fetch(url, result.getOrThrow().revision).items.map { it.text })
    }

    @Test fun malformedOrSpecialHistoryNameCannotBlockTheNextRecord() = forEach(
        mapOf(
            "a+b c.txt" to { historyAttachment("a+b%20c.txt") },
            "fallback.txt" to { historyAttachment("bad%") }
        )
    ) { name, server, url, revision ->
        server.records = listOf(broken(1, type = "Text"), text("later", 2))
        val items = fetch(url, revision).items
        assertEquals(listOf("contents", "later"), items.map { it.text })
        assertEquals(name, items.first().dataName)
    }

    @Test fun currentFileWithoutHistoryIsRetriedUsingTheOldEtag() {
        MockWebServer().use { web ->
            val metadata = """{"Type":"Text","HasData":true,"DataName":"item.txt"}"""
            val jsonIfNoneMatchHeaders = mutableListOf<String?>()
            var historyQueries = 0
            var fileAttempts = 0
            web.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.requestUrl!!.encodedPath) {
                    "/api/history/query" -> {
                        historyQueries += 1
                        MockResponse().setResponseCode(404)
                    }
                    "/SyncClipboard.json" -> {
                        jsonIfNoneMatchHeaders += request.getHeader("If-None-Match")
                        MockResponse().setHeader("ETag", "new").setBody(metadata)
                    }
                    "/file/item.txt" -> {
                        fileAttempts += 1
                        if (fileAttempts == 1) MockResponse().setResponseCode(404) else MockResponse().setBody("now ready")
                    }
                    else -> MockResponse().setResponseCode(500)
                }
            }
            web.start()
            val url = web.url("/").toString()
            runBlocking {
                val missing = fetch(url, "etag:old")
                assertTrue(missing.items.isEmpty())
                assertEquals("etag:old", missing.revision)
                val retry = fetch(url, missing.revision)
                assertEquals("now ready", retry.items.single().text)
                assertEquals("etag:new", retry.revision)
            }
            assertEquals(1, historyQueries)
            assertEquals(listOf("old", "old"), jsonIfNoneMatchHeaders)
            assertEquals(2, fileAttempts)
        }
    }

    @Test fun temporaryFailuresAreStillRetried() = forEach(temporary) { name, server, url, revision ->
        server.records = listOf(broken(2), text("after", 3))
        assertTrue(name, runCatching { fetch(url, revision) }.exceptionOrNull() is IOException)
        server.records = emptyList()
        server.current = BROKEN_CURRENT
        assertTrue(name, runCatching { fetch(url, revision) }.exceptionOrNull() is IOException)
    }
}
