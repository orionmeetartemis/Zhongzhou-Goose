/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class JsAppWebViewTest {
    @Test fun webViewUsesAnIsolatedOriginAndBlocksExternalAccess() {
        val origin = JsAppWebView.originFor("js:sample")
        assertEquals(origin, JsAppWebView.originFor("js:sample"))
        assertNotEquals(origin, JsAppWebView.originFor("js:other"))
        val view = JsAppWebView(RuntimeEnvironment.getApplication(), origin)
        try {
            assertEquals(origin, view.storageOrigin)
            assertTrue(view.settings.javaScriptEnabled)
            assertTrue(view.settings.domStorageEnabled)
            assertFalse(view.settings.allowFileAccess)
            assertFalse(view.settings.allowContentAccess)
            assertFalse(view.settings.allowFileAccessFromFileURLs)
            assertFalse(view.settings.allowUniversalAccessFromFileURLs)
            assertTrue(view.settings.blockNetworkLoads)
            assertFalse(view.settings.javaScriptCanOpenWindowsAutomatically)
            assertTrue(view.restrictedClient.shouldOverrideUrlLoading(view, "https://outside.example/"))
            assertNotNull(view.restrictedClient.shouldInterceptRequest(view, "https://outside.example/script.js"))
        } finally { view.dispose() }
    }

    @Test fun documentScriptAndPendingQueueHaveExplicitBounds() {
        val view = JsAppWebView(RuntimeEnvironment.getApplication(), JsAppWebView.originFor("js:bounds"))
        try {
            assertThrows(IllegalArgumentException::class.java) {
                view.loadPluginHtml("x".repeat(JsAppWebView.MAX_HTML_UTF16 + 1))
            }
            assertThrows(IllegalArgumentException::class.java) {
                view.evaluatePluginScript("x".repeat(JsAppWebView.MAX_SCRIPT_UTF16 + 1))
            }
            repeat(8) { view.evaluatePluginScript("window.queueItem = $it;") }
            assertThrows(IllegalArgumentException::class.java) { view.evaluatePluginScript("window.overflow = true;") }
            view.loadPluginHtml("<html><body>ok</body></html>")
            view.restrictedClient.onPageFinished(view, view.storageOrigin + "index.html")
            view.evaluatePluginScript("window.afterLoad = true;")
        } finally { view.dispose() }
        assertThrows(IllegalStateException::class.java) { view.evaluatePluginScript("0") }
    }
}
