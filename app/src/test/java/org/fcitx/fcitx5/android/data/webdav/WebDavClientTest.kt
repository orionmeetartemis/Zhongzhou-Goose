/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.coroutines.runBlocking
import java.io.File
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
                        "GET" to "/sync/Phone/remote.userdb.tsv" -> MockResponse().setBody("remote dictionary")
                        else -> MockResponse().setResponseCode(404)
                    }
                }
                server.start()
                val config = WebDavConfig(server.url("/").toString(), "sync", "", "")
                val outcome = runBlocking { WebDavSyncEngine(config, File(root, "sync"), state).run() }
                assertEquals(WebDavSyncEngine.Outcome(1, 1, emptyList(), emptyList()), outcome)
                val transfers = List(server.requestCount) { server.takeRequest() }
                    .filter { it.method == "PUT" || it.method == "GET" }
                assertEquals(setOf("/sync/Phone/local.userdb.tsv", "/sync/Phone/remote.userdb.tsv"),
                    transfers.map { it.path }.toSet())
                assertEquals("local dictionary", transfers.single { it.method == "PUT" }.body.readUtf8())
                assertEquals("remote dictionary", File(local, "remote.userdb.tsv").readText())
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
            server.enqueue(MockResponse().setResponseCode(207))
            val config = WebDavConfig(server.url("/").toString(), "home/rime-sync", "", "")
            WebDavClient(config).checkConnection()
            val request = server.takeRequest()
            assertEquals("PROPFIND", request.method)
            assertEquals("/home/rime-sync/", request.path)
            assertEquals("0", request.getHeader("Depth"))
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
