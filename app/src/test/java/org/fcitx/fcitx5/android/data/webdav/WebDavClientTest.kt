/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class WebDavClientTest {
    @Test
    fun listingOnlyReadsCompletedSnapshotsDirectlyInsideDeviceFolders() {
        MockWebServer().use { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = when (request.path) {
                    "/dav/sync/" -> listing(
                        "/dav/sync/" to true,
                        "/dav/sync/Phone/" to true,
                        "/dav/sync/Desk/" to true,
                        "/dav/sync/Desk/archive/" to true,
                        "/dav/sync/orphan.userdb.tsv" to false
                    )
                    "/dav/sync/Phone/" -> listing(
                        "/dav/sync/Phone/" to true,
                        "/dav/sync/Phone/zc.userdb.tsv" to false,
                        "/dav/sync/Phone/zc.pending.userdb.tsv" to false,
                        "/dav/sync/Phone/.hidden.userdb.tsv" to false,
                        "/dav/sync/Phone/settings.yaml" to false,
                        "/dav/sync/Phone/notes.tsv" to false,
                        "/dav/sync/Phone/archive/" to true,
                        "/dav/sync/Phone/archive/old.userdb.tsv" to false,
                        "/dav/sync/Desk/other.userdb.tsv" to false
                    )
                    "/dav/sync/Desk/" -> listing("/dav/sync/Desk/en.userdb.tsv" to false)
                    else -> MockResponse().setResponseCode(404)
                }
            }
            server.start()
            val config = WebDavConfig(server.url("/dav/").toString(), "sync", "", "")
            val snapshots = WebDavClient(config).listSnapshots()
            assertEquals(listOf("Phone/zc.userdb.tsv", "Desk/en.userdb.tsv"), snapshots.map { it.path })
            assertEquals(3, server.requestCount)
            repeat(3) {
                val request = server.takeRequest()
                assertEquals("PROPFIND", request.method)
                assertEquals("1", request.getHeader("Depth"))
            }
        }
    }

    @Test
    fun mirrorTransfersDictionariesButNeverLayoutsOrSchemePreferences() {
        val remote = "#@/db_type\tuserdb\n#@/db_name\tremote\n#@/record_count\t0\n"
        val root = Files.createTempDirectory("webdav-layout-test").toFile()
        try {
            val local = File(root, "sync/Phone").apply { mkdirs() }
            val layout = File(local, "TextKeyboardLayout.renamed.json")
            val prefs = File(local, "org.fcitx.fcitx5.android_preferences.xml")
            val files = mapOf(
                layout to """{"rime":{"fx_t9":[[{"type":"AlphabetKey","main":"q","displayText":{"fx_t9":"q"}}]]}}""",
                prefs to """<map><string name="text_keyboard_layout_profile">global</string>""" +
                    """<string name="schema_keyboard_bindings">{"fx_t9":"renamed"}</string></map>"""
            )
            files.forEach { (file, text) -> file.writeText(text) }
            File(local, "local.userdb.tsv").writeText("local dictionary")
            val state = WebDavSyncStateStore(File(root, "history.json"))
            state.save(WebDavSyncState(files = mapOf("Phone/${layout.name}" to SyncRecord(1, 2))))
            MockWebServer().use { server ->
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = when (request.method to request.path) {
                        "PROPFIND" to "/sync/" -> listing("/sync/Phone/" to true)
                        "PROPFIND" to "/sync/Phone/" -> listing(
                            "/sync/Phone/${layout.name}" to false,
                            "/sync/Phone/${prefs.name}" to false,
                            "/sync/Phone/TextKeyboardLayout.previous.json" to false,
                            "/sync/Phone/remote.userdb.tsv" to false
                        )
                        "MKCOL" to "/sync/", "MKCOL" to "/sync/Phone/" -> MockResponse().setResponseCode(405)
                        "PUT" to "/sync/Phone/local.userdb.tsv" -> MockResponse().setResponseCode(201)
                        "PROPFIND" to "/sync/Phone/local.userdb.tsv" -> listing("/sync/Phone/local.userdb.tsv" to false)
                        "GET" to "/sync/Phone/local.userdb.tsv" -> MockResponse().setBody("local dictionary")
                        "GET" to "/sync/Phone/remote.userdb.tsv" -> MockResponse().setBody(remote)
                        else -> MockResponse().setResponseCode(404)
                    }
                }
                server.start()
                val config = WebDavConfig(server.url("/").toString(), "sync", "", "")
                val outcome = runBlocking { WebDavSyncEngine(config, File(root, "sync"), "Local", state).run() }
                assertEquals(WebDavSyncEngine.Outcome(1, 1, emptyList(), emptyList()), outcome)
                val transfers = List(server.requestCount) { server.takeRequest() }
                    .filter { it.method == "PUT" || it.method == "GET" }
                assertEquals(setOf("/sync/Phone/local.userdb.tsv", "/sync/Phone/remote.userdb.tsv"),
                    transfers.map { it.path }.toSet())
                assertEquals("local dictionary", transfers.single { it.method == "PUT" }.body.readUtf8())
                assertEquals(remote, File(local, "remote.userdb.tsv").readText())
                val history = state.load()
                assertEquals(setOf("Phone/local.userdb.tsv", "Phone/remote.userdb.tsv"), history.files.keys)
                assertTrue(history.pendingMerge)
                files.forEach { (file, text) -> assertEquals(text, file.readText()) }
                assertFalse(File(local, "TextKeyboardLayout.previous.json").exists())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun invalidSnapshotPreservesLocalCopyAndCanBeRetried() {
        val root = Files.createTempDirectory("webdav-retry").toFile()
        try {
            val state = WebDavSyncStateStore(File(root, "history.json"))
            val directory = File(root, "sync").apply { mkdirs() }
            val target = File(directory, "Phone/zc.userdb.tsv")
            val header = "#@/db_type\tuserdb\r\n#@/db_name\tzc\r\n#@/record_count\t0\r\n"
            MockWebServer().use { server ->
                val config = WebDavConfig(server.url("/").toString(), "sync", "", "")
                val mirror = WebDavSyncEngine(config, directory, "Local", state)
                fun pull(body: String): WebDavSyncEngine.Outcome {
                    server.enqueue(listing("/sync/Phone/" to true))
                    server.enqueue(listing("/sync/Phone/zc.userdb.tsv" to false))
                    server.enqueue(MockResponse().setBody(body))
                    return runBlocking { mirror.run() }
                }
                val failed = pull(header.replace("zc", "other"))
                assertTrue(failed.failures.single().contains("Phone/zc.userdb.tsv"))
                assertFalse(target.exists())
                assertTrue(state.load().files.isEmpty())
                assertFalse(state.load().pendingMerge)
                assertEquals(WebDavSyncEngine.Outcome(0, 1, emptyList(), emptyList()), pull(header))
                assertTrue(state.load().pendingMerge)
                assertEquals(header, target.readText())

                val client = WebDavClient(config)
                for (bad in listOf(
                    header.replace("zc", "other"), header.replace("userdb", "tabledb"),
                    header.replace("#@/db_name\tzc", "#----"), header.replace("count\t0", "count\t-1"),
                    header.substringBefore("#@/record_count"), header + "#@/db_name\tzc\n",
                    header.replace("count\t0", "count\t00"), header.replace("count\t0", "count\t1"),
                    header + "unexpected\trow", header + "# no comment\n", header + "#@/file_name\tx",
                    header + "#@/tick\t1\n#@/tick\t1", header + "#@invalid\tx", header + "#@/bad\tx\ty",
                    header.replace("count\t0", "count\t1") + "row\n#@/tick\t1",
                    header + "data\n#@/db_name\tother", header + "z".repeat(16000) + "\u0000",
                    "# no comment\n" + header, "# sync_complete\n" + header, "<html>login</html>",
                    header + "#@/bad-key\t1\n", header + "#@/" + "a".repeat(129) + "\t1\n",
                    header.replace("\n#@/db_name", "\n\r#@/db_name")
                )) {
                    server.enqueue(MockResponse().setBody(bad))
                    assertThrows(IOException::class.java) { client.download("Phone/zc.userdb.tsv", target, directory) }
                    assertEquals(header, target.readText())
                    assertEquals(listOf(target), target.parentFile!!.listFiles()!!.toList())
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun snapshotMetadataMayCrossBuffersAndLegacyNamesCanContainDatabaseSuffixes() {
        fun validate(name: String, content: String) {
            val check = UserDictionarySnapshotValidator(name)
            for (byte in content.toByteArray()) check.accept(byteArrayOf(byte), 1)
            check.finish()
        }
        val prefix = "#--------\r\n#@/db_type\tuserdb\r\n\r\n#@/db_name\t词库"
        validate("词库.userdb.tsv", prefix + "\n#@/extra/key\t1\n#@/record_count\t0")
        validate("词库.userdb.tsv", prefix + "\n#--\n#@/record_count\t1\nzi\t字\tc=1\n")
        validate("词库.userdb.tsv", prefix + "\r\n#@/record_count\t2\r\n\r\nzi\t字\tc=1\r\n#--\nci\t词\tc=2")
        validate("词库.userdb.txt", prefix + "\n# no comment\r\n#@/db_name\t字\tc=1")
        assertThrows(IOException::class.java) { validate("词库.userdb.txt", "# no comment\n" + prefix) }
        for (suffix in listOf("", ".userdb", ".userdb.txt")) {
            validate("词库.userdb.txt", prefix + suffix + "\n")
        }
        assertThrows(IOException::class.java) { validate("别的.userdb.txt", prefix + ".userdb.txt\n") }
        assertThrows(IOException::class.java) { validate("词库.userdb.tsv", prefix + ".userdb\n#@/record_count\t0\n") }
        val largeMetadata = "#@/one\t" + "x".repeat(132000) + "\n#@/two\t" + "y".repeat(132000)
        assertThrows(IOException::class.java) { validate("词库.userdb.txt", prefix + "\n" + largeMetadata) }
    }

    private fun listing(vararg entries: Pair<String, Boolean>): MockResponse {
        val responses = entries.joinToString("") { (path, directory) ->
            val type = if (directory) "<D:collection/>" else ""
            "<D:response><D:href>$path</D:href><D:propstat>" +
                "<D:prop><D:resourcetype>$type</D:resourcetype></D:prop>" +
                "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
        }
        return MockResponse().setResponseCode(207).setBody("<D:multistatus xmlns:D=\"DAV:\">$responses</D:multistatus>")
    }

    @Test
    fun connectionTestUsesSelectedRemoteFolder() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(listing("/home/rime-sync/" to true))
            val config = WebDavConfig(server.url("/").toString(), "home/rime-sync", "", "")
            WebDavClient(config).checkConnection()
            val request = server.takeRequest()
            assertEquals("PROPFIND", request.method)
            assertEquals("/home/rime-sync/", request.path)
            assertEquals("0", request.getHeader("Depth"))
        }
    }

    @Test
    fun connectionRejectsLoginPagesWrongFoldersAndUnreadableCollections() {
        MockWebServer().use { server ->
            val client = WebDavClient(WebDavConfig(server.url("/").toString(), "sync", "", ""))
            server.enqueue(MockResponse().setResponseCode(207))
            assertThrows(WebDavException::class.java) { client.checkConnection() }
            for (response in listOf(
                MockResponse().setBody("<html><body>Login</body></html>"),
                listing("/sync/Phone/" to true),
                listing("/sync/" to false),
                MockResponse().setResponseCode(207).setBody("""
                    <d:multistatus xmlns:d="DAV:"><d:response><d:href>/sync/</d:href>
                    <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
                    <d:status>HTTP/1.1 403 Forbidden</d:status></d:propstat></d:response></d:multistatus>
                """.trimIndent())
            )) {
                server.enqueue(response)
                assertThrows(IllegalStateException::class.java) { client.checkConnection() }
            }
        }
    }

    @Test
    fun statUsesOnlyTheRequestedPathAndMergesSuccessfulPropertyGroups() {
        MockWebServer().use { server ->
            val client = WebDavClient(WebDavConfig(server.url("/").toString(), "sync", "", ""))
            server.enqueue(MockResponse().setResponseCode(207).setBody("""
                <d:multistatus xmlns:d="DAV:">
                <d:response><d:href>/sync/unrelated</d:href>
                    <d:propstat><d:prop/><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
                <d:response><d:href>/sync/A%2bB</d:href>
                    <d:propstat><d:prop><d:getetag>bad</d:getetag></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat>
                    <d:propstat><d:prop><d:getcontentlength>17</d:getcontentlength></d:prop><d:status>HTTP/2 200</d:status></d:propstat>
                    <d:propstat><d:prop><d:getetag> "ok" </d:getetag></d:prop><d:status>HTTP/1.1  200 OK</d:status></d:propstat>
                </d:response></d:multistatus>
            """.trimIndent()))
            assertEquals(WebDavClient.Entry("A+B", false, 17, 0, "\"ok\""), client.stat("A+B"))
            server.enqueue(listing("/sync/other" to false))
            assertThrows(WebDavException::class.java) { client.stat("A+B") }
            server.enqueue(listing("/sync/A+B" to false))
            assertEquals(-1L, client.stat("A+B")?.size)
        }
    }

    @Test
    fun downloadUsesObservedVersionAndChecksActualBytesBeforePublishing() {
        val root = Files.createTempDirectory("webdav-download-version").toFile()
        try {
            val file = File(root, "old").apply { writeText("untouched") }
            MockWebServer().use { server ->
                val client = WebDavClient(WebDavConfig(server.url("/").toString(), "sync", "", ""))
                val version = RemoteSnapshot(3, 1_000L, "\"v1\"")
                for (response in listOf(
                    MockResponse().setBody("abc").setHeader("ETag", "\"v2\""),
                    MockResponse().setBody("abc").setHeader("Last-Modified", "Thu, 01 Jan 1970 00:00:02 GMT"),
                    MockResponse().setChunkedBody("ab", 1),
                    MockResponse().setChunkedBody("abcd", 1)
                )) {
                    server.enqueue(response)
                    assertThrows(IllegalStateException::class.java) {
                        client.download("old", file, root, observed = version)
                    }
                    val request = server.takeRequest()
                    assertEquals("identity", request.getHeader("Accept-Encoding"))
                    assertEquals("\"v1\"", request.getHeader("If-Match"))
                    assertEquals("untouched", file.readText())
                }
                server.enqueue(MockResponse().setResponseCode(206).setBody("abc"))
                assertThrows(WebDavException::class.java) { client.download("old", file, root, observed = version) }
                server.takeRequest()
                assertEquals("untouched", file.readText())
                server.enqueue(MockResponse().setBody("abc"))
                client.download("old", file, root, observed = version.copy(etag = "W/\"v1\""))
                val weak = server.takeRequest()
                assertEquals(null, weak.getHeader("If-Match"))
                assertEquals("Thu, 01 Jan 1970 00:00:01 GMT", weak.getHeader("If-Unmodified-Since"))
                assertEquals("abc", file.readText())
                assertEquals(listOf("old"), root.list()?.toList())
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun uploadUsesObservedVersionAndSurfacesConcurrentChange() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(412).setBody("Precondition Failed"))
            val root = Files.createTempDirectory("webdav-upload-test").toFile()
            try {
                val source = File(root, "snapshot.txt").apply { writeText("local update") }
                val config = WebDavConfig(server.url("/dav/").toString(), "sync", "", "")
                val result = runCatching {
                    WebDavClient(config).upload(
                        source,
                        "device/snapshot.txt",
                        UploadPrecondition(expectedEtag = "\"observed\"")
                    )
                }
                assertTrue(result.isFailure)
                assertEquals(412, (result.exceptionOrNull() as? WebDavException)?.status)
                val request = server.takeRequest()
                assertNotNull(request)
                assertEquals("\"observed\"", request.getHeader("If-Match"))
                assertEquals(null, request.getHeader("If-None-Match"))
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun firstUploadRequiresRemotePathToRemainMissing() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setResponseCode(412).setBody("Precondition Failed"))
            val root = Files.createTempDirectory("webdav-upload-test").toFile()
            try {
                val source = File(root, "snapshot.txt").apply { writeText("local update") }
                val config = WebDavConfig(server.url("/dav/").toString(), "sync", "", "")
                runCatching {
                    WebDavClient(config).upload(
                        source,
                        "device/snapshot.txt",
                        UploadPrecondition(requireMissing = true)
                    )
                }
                assertEquals("*", server.takeRequest().getHeader("If-None-Match"))
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun interruptedDownloadPreservesExistingFile() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse()
                    .setBody("partial")
                    .setHeader("Content-Length", "100")
            )
            val root = Files.createTempDirectory("webdav-download-test").toFile()
            try {
                val target = File(root, "snapshot.txt").apply { writeText("previous snapshot") }
                val config = WebDavConfig(server.url("/dav/").toString(), "sync", "", "")
                val client = WebDavClient(
                    config,
                    OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).build()
                )

                val result = runCatching {
                    client.download("snapshot.txt", target, root)
                }

                assertTrue(result.isFailure)
                assertEquals("previous snapshot", target.readText())
                assertEquals(listOf("snapshot.txt"), root.listFiles()?.map { it.name })
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun completedDownloadAtomicallyReplacesExistingFile() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("complete snapshot"))
            val root = Files.createTempDirectory("webdav-download-test").toFile()
            try {
                val target = File(root, "snapshot.txt").apply { writeText("previous snapshot") }
                val config = WebDavConfig(server.url("/dav/").toString(), "sync", "", "")

                WebDavClient(config).download("snapshot.txt", target, root)

                assertEquals("complete snapshot", target.readText())
                assertEquals(listOf("snapshot.txt"), root.listFiles()?.map { it.name })
            } finally {
                root.deleteRecursively()
            }
        }
    }
}
