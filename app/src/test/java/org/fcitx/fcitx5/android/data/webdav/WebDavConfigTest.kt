/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
