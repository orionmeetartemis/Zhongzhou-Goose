/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebDavSyncEngineTest {
    @get:Rule val temp = TemporaryFolder()
    private val sync by lazy { temp.newFolder("sync") }
    private val store by lazy { WebDavSyncStateStore(File(temp.root, "history.json")) }
    private val path = "Phone/zc.userdb.tsv"
    private val snapshot = "#@/db_type\tuserdb\n#@/db_name\tzc\n#@/record_count\t0\n"

    private fun engine(server: MockWebServer, id: String = "Local"): WebDavSyncEngine {
        val config = WebDavConfig(server.url("/").toString(), "sync", "", "")
        return WebDavSyncEngine(config, sync, id, store)
    }

    private fun listing(
        vararg paths: String, tag: String = "\"v1\"", size: Int = snapshot.length, modified: String? = null
    ): MockResponse {
        val entries = paths.joinToString("") { name ->
            val props = if (name.endsWith('/')) "<d:resourcetype><d:collection/></d:resourcetype>"
                else "<d:getcontentlength>$size</d:getcontentlength><d:getetag>$tag</d:getetag>" +
                    modified?.let { "<d:getlastmodified>$it</d:getlastmodified>" }.orEmpty()
            """<d:response><d:href>/sync/$name</d:href><d:propstat><d:prop>$props</d:prop>
                <d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"""
        }
        return MockResponse().setResponseCode(207).setBody("""<d:multistatus xmlns:d="DAV:">$entries</d:multistatus>""")
    }

    private fun localFile(): File = File(sync, path).apply {
        parentFile!!.mkdirs()
        writeText(snapshot)
    }

    @Test fun sameIdProtectsBothCopiesEvenWhenALocalRewriteHasTheNewerTimestamp() {
        MockWebServer().use { server ->
            val mirror = engine(server, "Phone")
            fun compare(remote: String?) = runBlocking {
                server.enqueue(listing("Phone/"))
                server.enqueue(listing(path))
                if (remote != null) server.enqueue(MockResponse().setBody(remote))
                mirror.run()
            }
            // Missing local copy: Rime must never import this under its own device ID.
            assertTrue(compare(null).failures.single().contains("同步 ID"))
            assertFalse(File(sync, path).exists())
            val file = localFile()
            val modified = file.lastModified()
            assertTrue(compare(snapshot.replace("zc", "ab")).failures.single().contains("同步 ID"))
            assertEquals(snapshot, file.readText())
            assertTrue(store.load().files.isEmpty())
            assertEquals(WebDavSyncEngine.Outcome(0, 0, emptyList(), emptyList(), unchanged = 1), compare(snapshot))
            assertEquals(modified, file.lastModified())
            assertEquals(snapshot.length.toLong(), store.load().files.getValue(path).remoteSize)
            assertFalse(store.load().pendingMerge)
            val requests = List(server.requestCount) { server.takeRequest().method }
            assertEquals(2, requests.count { it == "GET" })
            assertFalse("PUT" in requests)
        }
    }

    @Test fun sameLengthChangesWithoutVersionsAreCheckedAndRetryCannotPublishDifferentBytes() {
        MockWebServer().use { server ->
            val mirror = engine(server)
            val first = snapshot + "# A\n"
            val next = snapshot + "# B\n"
            val changed = snapshot + "# C\n"
            val file = File(sync, path)
            fun pull(vararg contents: String) = runBlocking {
                server.enqueue(listing("Phone/"))
                server.enqueue(listing(path, tag = "", size = first.length))
                contents.forEach { server.enqueue(MockResponse().setBody(it)) }
                mirror.run()
            }
            assertEquals(1, pull(first).downloaded)
            store.markMerged()
            val saved = store.load()
            assertEquals(1, pull(first).unchanged)
            assertFalse(store.load().pendingMerge)
            assertTrue(pull(next, changed).failures.single().contains("内容已变化"))
            assertEquals(first, file.readText())
            assertEquals(saved, store.load())
            assertEquals(1, pull(next, next).downloaded)
            assertEquals(next, file.readText())
            assertTrue(store.load().pendingMerge)
            file.writeText(changed)
            assertTrue(pull(next).failures.single().contains("安全更新"))
            assertTrue(pull(first).failures.single().contains("缺少远端修改时间"))
            assertEquals(changed, file.readText())
            assertTrue(store.load().pendingMerge)
            assertFalse(List(server.requestCount) { server.takeRequest().method }.contains("PUT"))
        }
    }

    @Test fun missingModificationTimeDoesNotMakeLocalCopyWinAgainstAnotherDevice() {
        MockWebServer().use { server ->
            val mirror = engine(server)
            val file = localFile()
            server.enqueue(listing("Phone/"))
            server.enqueue(listing(path, size = snapshot.length + 4))
            server.enqueue(MockResponse().setBody(snapshot + "# B\n"))
            val failure = runBlocking { mirror.run() }.failures.single()
            assertTrue(failure.contains("缺少远端修改时间"))
            assertEquals(snapshot, file.readText())
            assertTrue(store.load().files.isEmpty())
            val requests = List(server.requestCount) { server.takeRequest() }
            assertEquals(listOf("PROPFIND", "PROPFIND", "GET"), requests.map { it.method })
            assertEquals("\"v1\"", requests.last().getHeader("If-Match"))
        }
    }

    @Test fun ownWeakVersionsDetectSameLengthChangesAndTimestampOnlyPutStaysConditional() {
        MockWebServer().use { server ->
            val mirror = engine(server, "Phone")
            val file = localFile()
            val time = "Thu, 01 Jan 1970 00:00:01 GMT"
            val first = snapshot + "# A\n"
            val other = snapshot + "# B\n"
            file.writeText(first)
            fun enqueueRemote(body: String, modified: String?) {
                server.enqueue(listing("Phone/"))
                server.enqueue(listing(path, tag = "W/\"weak\"", size = body.length, modified = modified))
                server.enqueue(MockResponse().setBody(body))
            }
            enqueueRemote(first, null)
            assertEquals(1, runBlocking { mirror.run() }.unchanged)
            val saved = store.load()
            enqueueRemote(other, null)
            assertTrue(runBlocking { mirror.run() }.failures.single().contains("同步 ID"))
            assertEquals(first, file.readText())
            assertEquals(saved, store.load())
            enqueueRemote(first, time)
            assertEquals(1, runBlocking { mirror.run() }.unchanged)
            file.writeText(other)
            enqueueRemote(first, time)
            repeat(2) { server.enqueue(MockResponse().setResponseCode(405)) }
            server.enqueue(MockResponse().setResponseCode(204).setHeader("ETag", "\"v2\""))
            server.enqueue(listing(path, tag = "\"v2\"", size = other.length))
            assertEquals(1, runBlocking { mirror.run() }.uploaded)
            val put = List(server.requestCount) { server.takeRequest() }.single { it.method == "PUT" }
            assertEquals(time, put.getHeader("If-Unmodified-Since"))
            assertEquals(null, put.getHeader("If-Match"))
            assertEquals(other, put.body.readUtf8())
        }
    }

    @Test fun completedFilesAndPendingMergeSurviveCancellationBeforeTheNextItem() {
        MockWebServer().use { server ->
            val mirror = engine(server)
            val next = "Phone/zz.userdb.tsv"
            server.enqueue(listing("Phone/"))
            server.enqueue(listing(path, next))
            server.enqueue(MockResponse().setBody(snapshot))
            assertThrows(CancellationException::class.java) {
                runBlocking {
                    mirror.run { done, total, item ->
                        assertEquals(1, done)
                        assertEquals(2, total)
                        assertEquals(path, item)
                        assertTrue(store.load().pendingMerge)
                        assertEquals(setOf(path), store.load().files.keys)
                        throw CancellationException("stop between files")
                    }
                }
            }
            server.enqueue(listing("Phone/"))
            server.enqueue(listing(path, next))
            server.enqueue(MockResponse().setBody(snapshot.replace("zc", "zz")))
            val retry = runBlocking { mirror.run() }
            assertEquals(WebDavSyncEngine.Outcome(0, 1, emptyList(), emptyList(), unchanged = 1), retry)
            assertEquals(setOf(path, next), store.load().files.keys)
            assertTrue(store.load().pendingMerge)
            val gets = List(server.requestCount) { server.takeRequest() }.filter { it.method == "GET" }
            assertEquals(listOf("/sync/$path", "/sync/$next"), gets.map { it.path })
        }
    }

    @Test fun concurrentlyCreatedLocalSnapshotIsNotReplaced() {
        MockWebServer().use { server ->
            val mirror = engine(server)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/sync/" -> listing("Phone/")
                    "/sync/Phone/" -> listing(path)
                    "/sync/$path" -> {
                        localFile().writeText("new local contents")
                        MockResponse().setBody(snapshot)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
            val result = runBlocking { mirror.run() }
            assertTrue(result.failures.single().contains("本地快照"))
            assertEquals("new local contents", File(sync, path).readText())
            assertTrue(store.load().files.isEmpty())
            assertFalse(store.load().pendingMerge)
        }
    }

    @Test fun uploadRecordsOnlyTheVersionWrittenOrReadBack() {
        MockWebServer().use { server ->
            val mirror = engine(server, "Phone")
            val file = localFile()
            fun upload(putTag: String?, listedTag: String, readback: String? = null, size: Int = snapshot.length): WebDavSyncEngine.Outcome {
                server.enqueue(listing("Other.txt"))
                server.enqueue(MockResponse().setResponseCode(405))
                server.enqueue(MockResponse().setResponseCode(201))
                val put = MockResponse().setResponseCode(201)
                if (putTag != null) put.setHeader("ETag", putTag)
                server.enqueue(put)
                server.enqueue(listing(path, tag = listedTag, size = size))
                if (readback != null) server.enqueue(MockResponse().setBody(readback))
                return runBlocking { mirror.run() }
            }
            assertEquals(1, upload("\"v1\"", "\"v2\"").failures.size)
            assertEquals(1, upload("\"v2\"", "\"v2\"", size = 2).failures.size)
            assertEquals(1, upload(null, "\"v2\"", snapshot.replace("zc", "ab")).failures.size)
            assertTrue(store.load().files.isEmpty())
            assertEquals(1, upload("W/\"v2\"", "\"v2\"", snapshot).uploaded)
            val gets = List(server.requestCount) { server.takeRequest() }.filter { it.method == "GET" }
            assertEquals(listOf("\"v2\"", "\"v2\""), gets.map { it.getHeader("If-Match") })
            assertEquals("\"v2\"", store.load().files.getValue(path).remoteEtag)
            assertFalse(store.load().pendingMerge)
            assertEquals(snapshot, file.readText())

            file.appendText("# change\n")
            server.enqueue(listing("Phone/"))
            server.enqueue(listing(path, tag = "\"v2\""))
            repeat(2) { server.enqueue(MockResponse().setResponseCode(405)) }
            server.enqueue(MockResponse().setResponseCode(204).setHeader("ETag", "\"v3\""))
            server.enqueue(listing(path, tag = "\"v3\"", size = file.length().toInt()))
            val calls = server.requestCount
            assertEquals(1, runBlocking { mirror.run() }.uploaded)
            val requests = List(server.requestCount - calls) { server.takeRequest() }
            assertEquals("\"v2\"", requests.single { it.method == "PUT" }.getHeader("If-Match"))
            assertFalse(requests.any { it.method == "GET" })
            assertEquals("\"v3\"", store.load().files.getValue(path).remoteEtag)
        }
    }
}
