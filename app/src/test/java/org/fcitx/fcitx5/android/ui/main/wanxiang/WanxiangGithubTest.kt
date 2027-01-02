/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.wanxiang

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.fcitx.fcitx5.android.ui.main.update.MirrorRule
import org.junit.Assert.*
import org.junit.Test

class WanxiangGithubTest {
    @Test fun acceptsOnlyHttpsProxyPrefixesAndNormalizesTheirTrailingSlash() {
        assertEquals("", WanxiangGithub.normalizeProxyPrefix("  "))
        assertEquals("https://proxy.example/", WanxiangGithub.normalizeProxyPrefix(" HTTPS://Proxy.Example  "))
        assertEquals("https://proxy.example:8443/gh/", WanxiangGithub.normalizeProxyPrefix("https://proxy.example:8443/gh///"))
        for (value in listOf("proxy.example", "http://proxy.example/", "https:///path", "https://user:pass@proxy.example/",
            "https://proxy.example/?token=test", "https://proxy.example/#section", "https://proxy.example/a b",
            "https://proxy.example/https://github.com/", "https://proxy.example/\$1", "https://api.github.com/repos/",
            "https://proxy.example/" + "a".repeat(2048))) {
            assertNull(value, WanxiangGithub.normalizeProxyPrefix(value))
        }
    }

    @Test fun importsOnlyMirrorRulesThatPrefixTheWholeGithubLink() {
        val rule = MirrorRule("id", "mirror", "(^.*$)", "https://proxy.example/gh/\$1")
        assertEquals("https://proxy.example/gh/", WanxiangGithub.mirrorPrefix(rule))
        assertEquals("https://proxy.example/", WanxiangGithub.mirrorPrefix(rule.copy(pattern = "^", replacement = "https://proxy.example/")))
        assertNull(WanxiangGithub.mirrorPrefix(rule.copy(pattern = "github[.]com", replacement = "mirror.example")))
        assertNull(WanxiangGithub.mirrorPrefix(rule.copy(pattern = "(")))
        assertNull(WanxiangGithub.mirrorPrefix(rule.copy(replacement = "https://proxy.example/\$2")))
        assertNull(WanxiangGithub.mirrorPrefix(rule.copy(replacement = "http://proxy.example/\$1")))
    }

    @Test fun proxyCoversReleaseArchiveAndRawFilesButExcludesCnbAndApi() {
        val prefix = "https://proxy.example/gh/"
        val github = WanxiangSelection(source = WanxiangSelection.Source.GITHUB, extraDictionaries = listOf("math"))
        val urls = (github.packages() + github.copy(channel = WanxiangSelection.Channel.PREVIEW).packages()).map { it.url } +
            listOf(WanxiangSelection.EVO_ARCHIVE_URL, WanxiangSelection.EVO_MODEL_FALLBACK_URL)
        for (url in urls) {
            assertEquals(url, WanxiangGithub.applyProxy(url, ""))
            val proxied = WanxiangGithub.applyProxy(url, prefix)
            assertEquals(prefix + url, proxied)
            val request = Request.Builder().url(proxied).header("Authorization", "Bearer test").build()
            assertNull(WanxiangGithub.apiRequest(request, "test").header("Authorization"))
        }
        for (url in listOf(WanxiangSelection.EVO_MODEL_URL, "https://api.github.com/repos/amzxyz/rime-wanxiang/releases/latest",
            "https://github.com.example/amzxyz/rime-wanxiang/file", "https://github.com/amzxyz/rime-wanxiang-other/file")) {
            assertEquals(url, WanxiangGithub.applyProxy(url, prefix))
        }
    }

    @Test fun credentialsAreRestrictedToHttpsApiRequestsForTheWanxiangRepositories() {
        val token = "test_token"
        fun request(url: String) = WanxiangGithub.apiRequest(Request.Builder().url(url).header("Authorization", "Bearer $token").build(), token)
        assertEquals("Bearer $token", request("https://api.github.com/repos/amzxyz/rime-wanxiang/releases/latest").header("Authorization"))
        assertEquals("Bearer $token", request("https://api.github.com/repos/amzxyz/rime-wanxiang-data/releases/tags/LTS").header("Authorization"))
        for (url in listOf("https://github.com/amzxyz/rime-wanxiang/releases/latest/download/a.zip", "https://raw.githubusercontent.com/amzxyz/rime-wanxiang-data/wanxiang/extra-dicts.json",
            "https://objects.githubusercontent.com/file", "https://api.github.com/repos/other/repository/releases", "http://api.github.com/repos/amzxyz/rime-wanxiang/releases/latest",
            "https://api.github.com/repos/amzxyz/RIME-LMDG/releases/tags/LTS", "https://api.github.com/user"
        )) assertNull(url, request(url).header("Authorization"))
    }

    @Test fun githubModelsUseTheCurrentLtsRepositoryForMetadataAndFallback() {
        val model = WanxiangSelection(source = WanxiangSelection.Source.GITHUB, scope = WanxiangSelection.Scope.MODEL)
            .packages().single()
        val download = "https://github.com/amzxyz/rime-wanxiang-data/releases/download/LTS/${model.name}"
        assertEquals(download, model.url)
        var metadataRequest: Request? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            metadataRequest = request
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(404).message("Not Found").body("".toResponseBody()).build()
        }.build()
        assertEquals(download, WanxiangGithub.downloadUrl(client, model))
        assertEquals("https://api.github.com/repos/amzxyz/rime-wanxiang-data/releases/tags/LTS", metadataRequest?.url.toString())
    }

    @Test fun tokensAreNormalizedWithoutAcceptingHeaderInjection() {
        assertEquals("ghp_example", WanxiangGithub.normalize(" Bearer ghp_example "))
        assertEquals("", WanxiangGithub.normalize("  "))
        assertTrue(runCatching { WanxiangGithub.normalize("ghp_example\nX-Header: value") }.isFailure)
    }
}
