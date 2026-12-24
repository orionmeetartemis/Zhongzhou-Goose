/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

import android.app.Application
import android.content.Context
import androidx.preference.PreferenceManager
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.clipboardsync.network.ClipboardData
import org.fcitx.fcitx5.android.clipboardsync.network.HashUtils
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClipboardHistoryRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SyncClipboardDedupAndRevisionTest {

    private lateinit var controller: ServiceController<MainService>
    private lateinit var service: MainService

    @Before
    fun setUp() {
        SyncClient.clearEndpointCache()
        controller = Robolectric.buildService(MainService::class.java).create()
        service = controller.get()
    }

    @After
    fun tearDown() {
        controller.destroy()
        SyncClient.clearEndpointCache()
    }

    private class MockHttpEndpoint(
        private val respond: (path: String, headers: Map<String, String>) -> Triple<Int, Map<String, String>, ByteArray>,
    ) : Closeable {
        private val server = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
        val url = "http://127.0.0.1:${server.localPort}"
        private val worker = thread(isDaemon = true, name = "mock-syncclipboard-http") {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                runCatching {
                    socket.use { peer ->
                        peer.soTimeout = 5000
                        val input = peer.getInputStream()
                        val raw = ByteArrayOutputStream()
                        while (raw.size() < 32 * 1024) {
                            val b = input.read()
                            if (b < 0) return@use
                            raw.write(b)
                            if (raw.toString("US-ASCII").endsWith("\r\n\r\n")) break
                        }
                        val lines = raw.toString("US-ASCII").split("\r\n").filter { it.isNotEmpty() }
                        if (lines.isEmpty()) return@use
                        val path = lines.first().split(' ').getOrElse(1) { "/" }
                        val headers = linkedMapOf<String, String>()
                        for (line in lines.drop(1)) {
                            val idx = line.indexOf(':')
                            if (idx > 0) {
                                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                            }
                        }
                        val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
                        repeat(contentLen) { if (input.read() < 0) return@repeat }

                        val (code, extraHeaders, body) = respond(path, headers)
                        val reason = when (code) {
                            200 -> "OK"
                            304 -> "Not Modified"
                            404 -> "Not Found"
                            else -> "Status"
                        }
                        val out = peer.getOutputStream()
                        val headerBuilder = StringBuilder()
                        headerBuilder.append("HTTP/1.1 $code $reason\r\n")
                        extraHeaders.forEach { (k, v) -> headerBuilder.append("$k: $v\r\n") }
                        headerBuilder.append("Content-Length: ${body.size}\r\n")
                        headerBuilder.append("Connection: close\r\n\r\n")
                        out.write(headerBuilder.toString().toByteArray(Charsets.US_ASCII))
                        if (body.isNotEmpty()) out.write(body)
                        out.flush()
                    }
                }
            }
        }

        override fun close() {
            runCatching { server.close() }
            worker.join(1000)
        }
    }

    @Test
    fun reconciliationSkipsBinaryDownloadWhenMetadataMatchesOrEtagIsUnchanged() = runBlocking {
        val imageBytes = "fake-png-payload-bytes".toByteArray()
        val fileName = "demo.png"
        val fileHash = HashUtils.calculateFileHash(fileName, imageBytes).uppercase()
        val fileDownloads = AtomicInteger(0)
        val historyQueries = AtomicInteger(0)
        val notModifiedHits = AtomicInteger(0)

        MockHttpEndpoint { path, headers ->
            when {
                path == "/api/history/query" -> {
                    historyQueries.incrementAndGet()
                    Triple(200, mapOf("Content-Type" to "application/json"), "[]".toByteArray())
                }

                path == "/SyncClipboard.json" -> {
                    if (headers["if-none-match"] == "\"etag-v1\"") {
                        notModifiedHits.incrementAndGet()
                        Triple(304, mapOf("ETag" to "\"etag-v1\""), ByteArray(0))
                    } else {
                        val json = """
                            {"Type":"Image","Hash":"$fileHash","Text":"$fileName","HasData":true,"DataName":"$fileName","Size":${imageBytes.size}}
                        """.trimIndent()
                        Triple(
                            200,
                            mapOf("Content-Type" to "application/json", "ETag" to "\"etag-v1\""),
                            json.toByteArray()
                        )
                    }
                }

                path == "/file/$fileName" -> {
                    fileDownloads.incrementAndGet()
                    Triple(200, mapOf("Content-Type" to "image/png"), imageBytes)
                }

                else -> Triple(404, emptyMap(), ByteArray(0))
            }
        }.use { server ->
            val context: Context = RuntimeEnvironment.getApplication()
            val first = SyncClient.fetchClipboard(
                context = context,
                serverUrl = server.url,
                username = "admin",
                pass = "admin123",
                backend = SyncClient.ServerBackend.SYNCCLIPBOARD,
                lastRevision = null,
            )
            assertEquals(1, first.items.size)
            assertEquals(1, fileDownloads.get())
            val firstKey = SyncClient.syncClipboardMetadataKey(first.items.single())

            // Second reconciliation with cached ETag hits 304 Not Modified and downloads 0 files.
            val second = SyncClient.fetchClipboard(
                context = context,
                serverUrl = server.url,
                username = "admin",
                pass = "admin123",
                backend = SyncClient.ServerBackend.SYNCCLIPBOARD,
                lastRevision = first.revision,
                skipCurrentIfUnchanged = { SyncClient.syncClipboardMetadataKey(it) == firstKey },
            )
            assertTrue(second.items.isEmpty())
            assertEquals(1, notModifiedHits.get())
            assertEquals(1, fileDownloads.get())

            // Even if ETag cache is cleared (e.g. server without ETag), skipCurrentIfUnchanged still prevents `/file/` download.
            SyncClient.clearEndpointCache(server.url)
            val third = SyncClient.fetchClipboard(
                context = context,
                serverUrl = server.url,
                username = "admin",
                pass = "admin123",
                backend = SyncClient.ServerBackend.SYNCCLIPBOARD,
                lastRevision = first.revision,
                skipCurrentIfUnchanged = { SyncClient.syncClipboardMetadataKey(it) == firstKey },
            )
            assertTrue(third.items.isEmpty())
            assertEquals(1, fileDownloads.get())
        }
    }

    @Test
    fun history404IsCachedPerEndpointInsteadOfProbingEveryCycle() = runBlocking {
        val historyCalls = AtomicInteger(0)
        MockHttpEndpoint { path, _ ->
            when (path) {
                "/api/history/query" -> {
                    historyCalls.incrementAndGet()
                    Triple(404, emptyMap(), ByteArray(0))
                }

                "/SyncClipboard.json" -> {
                    Triple(
                        200,
                        mapOf("Content-Type" to "application/json"),
                        """{"Type":"Text","Hash":"${HashUtils.sha256("hi")}","Text":"hi","HasData":false}""".toByteArray()
                    )
                }

                else -> Triple(404, emptyMap(), ByteArray(0))
            }
        }.use { server ->
            val context: Context = RuntimeEnvironment.getApplication()
            SyncClient.fetchClipboard(context, server.url, "u", "p", SyncClient.ServerBackend.SYNCCLIPBOARD)
            SyncClient.fetchClipboard(context, server.url, "u", "p", SyncClient.ServerBackend.SYNCCLIPBOARD)
            assertEquals(1, historyCalls.get())
        }
    }

    @Test
    fun signalRHistoryRecordAdvancesCursorAndFileHashMatchesContentDigest() {
        val r1 = SyncClipboardHistoryRecord(
            hash = "AAA111",
            text = "one",
            type = "Text",
            lastModified = "2026-12-24T10:00:00Z",
        )
        val r2 = SyncClipboardHistoryRecord(
            hash = "BBB222",
            text = "two",
            type = "Text",
            lastModified = "2026-12-24T10:00:05Z",
        )
        val rev1 = SyncClient.advanceSyncClipboardRevisionWithHistoryRecord(null, r1)
        assertNotNull(rev1)
        assertTrue(rev1!!.startsWith("synchistory:"))
        val rev2 = SyncClient.advanceSyncClipboardRevisionWithHistoryRecord(rev1, r2)
        assertNotEquals(rev1, rev2)
        // Re-applying the exact same record keeps the cursor stable.
        val rev2Again = SyncClient.advanceSyncClipboardRevisionWithHistoryRecord(rev2, r2)
        assertEquals(rev2, rev2Again)

        val payload = "binary-image-bytes".toByteArray()
        val contentSha = HashUtils.sha256(payload)
        assertEquals(
            HashUtils.calculateFileHash("folder/photo.png", payload),
            HashUtils.calculateFileHashFromContentSha256("folder/photo.png", contentSha)
        )
    }

    @Test
    fun identicalCacheFileIsReusedWithoutOverwritingDiskAndTypeNullClearsImeActiveFlag() {
        val context: Context = RuntimeEnvironment.getApplication()
        val cacheDir = File(context.cacheDir, "clipboard_shared").apply { mkdirs() }
        val target = File(cacheDir, "reuse_check.bin")
        val bytes = "unchanged-payload-12345".toByteArray()
        target.writeBytes(bytes)
        val forcedMtime = System.currentTimeMillis() - 60_000L
        assertTrue(target.setLastModified(forcedMtime))

        val resolveMethod = SyncClient.javaClass.getDeclaredMethod(
            "resolveWritableCacheTargetFile",
            File::class.java,
            String::class.java,
            ByteArray::class.java,
        ).apply { isAccessible = true }
        val resolved = resolveMethod.invoke(SyncClient, cacheDir, "reuse_check.bin", bytes)
        val alreadyMatches = resolved.javaClass.getDeclaredMethod("getAlreadyMatches")
            .apply { isAccessible = true }
            .invoke(resolved) as Boolean
        assertTrue(alreadyMatches)
        assertEquals(forcedMtime, target.lastModified())

        // Verify startSyncService clears PREF_IME_SYNC_ACTIVE when imeSyncActive = false (TYPE_NULL window focus).
        val prefs = PreferenceManager.getDefaultSharedPreferences(service)
        prefs.edit()
            .putString("server_address", "http://127.0.0.1:5033")
            .putString("server_profile_type", "syncclipboard")
            .putBoolean("quick_sync", true)
            .putBoolean("ime_sync_active", true)
            .putInt("sync_server_scheme_version", 1)
            .commit()
        MainService.startSyncService(service, "ime-start-input", imeSyncActive = false)
        assertFalse(prefs.getBoolean("ime_sync_active", true))

        // Verify isRecentUploadedFileEcho matches SyncClipboard file hash even when dataName is omitted (HistoryRecordDto).
        val recentListField = MainService::class.java.getDeclaredField("recentUploadedFiles").apply { isAccessible = true }
        val uploadedClass = Class.forName("org.fcitx.fcitx5.android.clipboardsync.MainService\$RecentUploadedFile")
        val ctor = uploadedClass.getDeclaredConstructor(
            String::class.java,
            Long::class.javaPrimitiveType,
            String::class.java,
            Long::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val contentSha = HashUtils.sha256(bytes)
        @Suppress("UNCHECKED_CAST")
        val recentList = recentListField.get(service) as MutableList<Any>
        recentList.clear()
        recentList += ctor.newInstance("clip.png", bytes.size.toLong(), contentSha, System.currentTimeMillis())

        val echoCheck = MainService::class.java.getDeclaredMethod("isRecentUploadedFileEcho", ClipboardData::class.java)
            .apply { isAccessible = true }
        val syncServerHash = HashUtils.calculateFileHashFromContentSha256("clip.png", contentSha).uppercase()
        val historyMetadataWithoutDataName = ClipboardData(
            type = "Image",
            hash = syncServerHash,
            text = "",
            hasData = true,
            dataName = "",
            size = bytes.size.toLong(),
        )
        assertTrue(echoCheck.invoke(service, historyMetadataWithoutDataName) as Boolean)
    }
}
