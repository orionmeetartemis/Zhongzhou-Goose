/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class WebDavConfigTest {
    @Test
    fun rootUrlKeepsBasePathAndEncodesEverySegment() {
        val config = WebDavConfig(
            baseUrl = "https://dav.jianguoyun.com/dav/",
            remoteDir = "中州鹅/rime sync",
            username = "user",
            password = "pass"
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/%E4%B8%AD%E5%B7%9E%E9%B9%85/rime%20sync/",
            config.rootUrl
        )
    }

    @Test
    fun homeWithChineseFolderRoundTripsWithoutChangingTheServerRoot() {
        val config = WebDavConfig("https://nas.example.com:5006/", "home/万象拼音/rime sync", "", "")
        val file = "device/词.tsv"
        val url = config.fileUrl(file)
        assertEquals("https://nas.example.com:5006/home/%E4%B8%87%E8%B1%A1%E6%8B%BC%E9%9F%B3/rime%20sync/device/%E8%AF%8D.tsv", url)
        assertEquals(file, config.relativePathOf(url))
        assertEquals(file, config.relativePathOf(URI(url).rawPath.replace("%E4", "%e4")))
        assertNull(config.relativePathOf(url.replace("/home/", "/Home/")))
    }

    @Test
    fun emptyRemoteDirFallsBackToBaseUrl() {
        val config = WebDavConfig("https://example.com/dav", " / ", "", "")
        assertEquals("https://example.com/dav/", config.rootUrl)
    }

    @Test
    fun fileUrlAppendsEncodedRelativePath() {
        val config = WebDavConfig("https://example.com/dav/", "sync", "", "")
        assertEquals(
            "https://example.com/dav/sync/a%20b%2Bc.txt",
            config.fileUrl("a b+c.txt")
        )
    }

    @Test
    fun relativePathOfStripsTheConfiguredRoot() {
        val config = WebDavConfig("https://example.com/dav/", "sync", "", "")
        assertEquals(
            "sub/a.txt",
            config.relativePathOf("https://example.com/dav/sync/sub/a.txt")
        )
        assertEquals("a.txt", config.relativePathOf("/dav/sync/a.txt"))
        assertNull(config.relativePathOf("/dav/other/a.txt"))
        assertNull(config.relativePathOf("/dav/sync/"))
    }

    @Test
    fun relativePathOfPreservesLiteralPlus() {
        val config = WebDavConfig("https://example.com/dav/", "sync", "", "")
        assertEquals("a+b.txt", config.relativePathOf("/dav/sync/a+b.txt"))
        assertEquals("a+b.txt", config.relativePathOf("/dav/sync/a%2Bb.txt"))
    }

    @Test
    fun relativePathOfIgnoresPercentEscapeHexCaseOnly() {
        val config = WebDavConfig("https://example.com/dav/", "中州鹅/sync", "", "")
        assertEquals(
            "device/file.txt",
            config.relativePathOf("/dav/%e4%b8%ad%e5%b7%9e%e9%b9%85/sync/device/file.txt")
        )
        assertNull(config.relativePathOf("/dav/%e4%b8%ad%e5%b7%9e%e9%b9%85/SYNC/device/file.txt"))
    }

    @Test
    fun relativePathOfMatchesDecodedSegmentsWithinTheSelectedCollection() {
        val config = WebDavConfig("https://example.com/dav/user%40example.org/", "资料 (A+B)", "", "")
        val root = "/dav/user@example.org/资料%20(A+B)"
        assertEquals("", config.relativePathOf(root, includeRoot = true))
        assertEquals("Phone/词.userdb.tsv", config.relativePathOf("$root/Phone/词.userdb.tsv"))
        assertEquals("a%2Fb", config.relativePathOf("$root/a%252Fb"))
        assertNull(config.relativePathOf("$root-extra/Phone/词.userdb.tsv"))
        assertNull(config.relativePathOf("$root/a%2Fb"))
        assertNull(config.relativePathOf("$root/%2e."))
        assertNull(config.relativePathOf("$root/a//b"))
        assertNull(config.relativePathOf("$root/a%5cb"))
        assertNull(config.relativePathOf(root.replace("+", "%20"), includeRoot = true))
        val top = WebDavConfig("https://example.com/", "", "", "")
        assertEquals("", top.relativePathOf("/", includeRoot = true))
        assertEquals("Phone/file", top.relativePathOf("/Phone/file"))
    }

    @Test
    fun relativePathOfRejectsTraversalAndEncodedSeparators() {
        val config = WebDavConfig("https://example.com/dav/", "sync", "", "")
        assertNull(config.relativePathOf("/dav/sync/../private.txt"))
        assertNull(config.relativePathOf("/dav/sync/%2e%2e/private.txt"))
        assertNull(config.relativePathOf("/dav/sync/%2e%2e%2fprivate.txt"))
    }

    @Test
    fun validatesSchemeAndHost() {
        assertTrue(WebDavConfig("https://example.com/dav/", "x", "", "").isValid())
        assertTrue(WebDavConfig("http://127.0.0.1:8080/", "x", "", "").isValid())
        assertFalse(WebDavConfig("example.com/dav", "x", "", "").isValid())
        assertFalse(WebDavConfig("ftp://example.com", "x", "", "").isValid())
        assertFalse(WebDavConfig("https://", "x", "", "").isValid())
    }

    @Test
    fun editableAddressKeepsServerBasePathAndEncodesTheSelectedDirectory() {
        val address = checkNotNull(WebDavAddress.fromUrl("https://dav.example:5006/dav/"))
            .copy(directory = "中州鹅/rime sync")
        assertEquals("https://dav.example:5006/dav/", address.origin)
        assertEquals("中州鹅/rime sync", address.relativeDirectory())
        assertEquals(
            "https://dav.example:5006/dav/%E4%B8%AD%E5%B7%9E%E9%B9%85/rime%20sync/",
            WebDavConfig(address.origin, checkNotNull(address.relativeDirectory()), "", "").rootUrl
        )
    }

    @Test
    fun portHintsFollowTheEffectiveSchemeWithoutSavingADefaultPort() {
        for ((scheme, hint) in listOf("http" to "80", "https" to "443")) {
            val draft = WebDavAddress(scheme = scheme)
            assertEquals(hint, draft.portHint)
            val resolved = checkNotNull(draft.copy(host = "example.org").resolve())
            assertEquals(hint, resolved.portHint)
            assertEquals("", resolved.port)
            assertEquals("$scheme://example.org/", resolved.origin)
            assertEquals("5006", resolved.copy(port = "5006").resolve()?.port)
            assertNull(resolved.copy(port = "65536").resolve())
        }
        assertEquals("80", WebDavAddress(host = "http://example.org/dav").resolve()?.portHint)
        assertEquals("8080", WebDavAddress(host = "http://example.org:8080/dav").resolve()?.portHint)
    }

    @Test
    fun fullUrlCanClearPreservedServerBasePath() {
        val simpleHost = WebDavAddress(host = "new.example", directory = "sync", basePath = "dav").resolve()
        assertEquals("https://new.example/dav/", simpleHost?.origin)

        val fullUrl = WebDavAddress(host = "https://new.example/", directory = "sync", basePath = "dav").resolve()
        assertEquals("https://new.example/", fullUrl?.origin)
        assertEquals("sync", fullUrl?.relativeDirectory())
    }

    @Test
    fun editableAddressRejectsEncodedTraversalAndAuthorityCredentials() {
        assertNull(WebDavAddress.fromUrl("https://example.com/dav/%2e%2e/private"))
        assertNull(WebDavAddress.fromUrl("https://user:pass@example.com/dav"))
        assertNull(WebDavAddress.fromUrl("https://example.com:99999/dav"))
        assertNull(WebDavAddress(host = "example.com", directory = "sync/../private").relativeDirectory())
    }
}
