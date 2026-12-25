/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import com.google.android.material.textfield.TextInputLayout
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class JsAppSampleUiTest {
    @Test fun submitOnCommitUsesFoxyEventAndPassesUpdatedValues() {
        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        val events = mutableListOf<Pair<String, JsonObject>>()
        val dialog = JsAppDialog(service, { event, values -> events += event to values },
            { service.jsAppInputConnection = null }, pluginId = "sample")
        try {
            dialog.render(Json.parseToJsonElement("""
                {"layout":{"type":"column","children":[
                  {"type":"input","id":"text","value":"start","submitOnCommit":true},
                  {"type":"input","id":"other","value":"untouched"}
                ]}}
            """.trimIndent()).jsonObject)
            service.commitText(" updated")
            assertEquals(1, events.size)
            assertEquals("commit", events.single().first)
            assertEquals("start updated", events.single().second.text("text"))
            assertEquals("untouched", events.single().second.text("other"))
        } finally { dialog.dismiss() }
    }

    @Test fun fillHeightReservesTheRemainingViewportAndKeyedPagesAreReusedSafely() {
        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        val dialog = JsAppDialog(service, { _, _ -> }, { service.jsAppInputConnection = null }, pluginId = "sample")
        try {
            dialog.render(webSpec("<html><body>one</body></html>"))
            val root = requireNotNull(dialog.findViewById<View>(android.R.id.content))
            val outerScroll = descendants(root).filterIsInstance<ScrollView>().single { it.isFillViewport }
            assertEquals(0, outerScroll.layoutParams.height)
            assertEquals(1f, (outerScroll.layoutParams as LinearLayout.LayoutParams).weight, 0f)
            val first = descendants(root).filterIsInstance<JsAppWebView>().single()

            dialog.render(webSpec("<html><body>one</body></html>"))
            val reused = descendants(root).filterIsInstance<JsAppWebView>().single()
            assertSame(first, reused)

            dialog.render(webSpec("<html><body>two</body></html>"))
            val replaced = descendants(root).filterIsInstance<JsAppWebView>().single()
            assertNotSame(first, replaced)
            assertThrows(IllegalStateException::class.java) { first.evaluatePluginScript("0") }

            dialog.render(webSpec("<html><body>ephemeral one</body></html>", id = null))
            val ephemeral = descendants(root).filterIsInstance<JsAppWebView>().single()
            dialog.render(webSpec("<html><body>ephemeral two</body></html>", id = null))
            assertThrows(IllegalStateException::class.java) { ephemeral.evaluatePluginScript("0") }
        } finally { dialog.dismiss() }
    }

    @Test fun fixedHeightWebViewsFitTheFoxyDinosaurAndGomokuDialogBudgets() {
        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        val cases = listOf(Triple(350, 290, 6), Triple(420, 350, 4))

        for ((maximumHeight, webViewHeight, gap) in cases) {
            val dialog = JsAppDialog(service, { _, _ -> }, { service.jsAppInputConnection = null }, pluginId = "sample")
            try {
                dialog.render(buildJsonObject {
                    put("maxHeight", maximumHeight)
                    put("scrollable", false)
                    put("layout", buildJsonObject {
                        put("type", "column")
                        put("gap", gap)
                        put("children", buildJsonArray {
                            add(buildJsonObject {
                                put("type", "row")
                                put("gap", 8)
                                put("align", "center")
                                put("children", buildJsonArray {
                                    add(buildJsonObject {
                                        put("type", "text")
                                        put("text", "WebView 游戏")
                                        put("size", 14)
                                        put("bold", true)
                                        put("weight", 1)
                                    })
                                    add(buildJsonObject {
                                        put("type", "button")
                                        put("id", "close")
                                        put("label", "收起")
                                        put("style", "text")
                                    })
                                })
                            })
                            add(buildJsonObject {
                                put("type", "webview")
                                put("html", "<html><body style='margin:0;height:100%'></body></html>")
                                put("height", webViewHeight)
                            })
                        })
                    })
                })

                val root = requireNotNull(dialog.findViewById<View>(android.R.id.content))
                val page = descendants(root).filterIsInstance<JsAppWebView>().single()
                val outerScroll = descendants(root).filterIsInstance<BoundedScrollView>().single()
                val density = service.resources.displayMetrics.density
                assertEquals((webViewHeight * density).toInt(), page.measuredHeight)
                assertFalse("The fixed WebView must not overflow its non-scrollable viewport", outerScroll.canScrollVertically(1))
            } finally {
                dialog.dismiss()
            }
        }
    }

    private fun webSpec(html: String, id: String? = "board") = buildJsonObject {
        put("fillHeight", true)
        put("scrollable", false)
        put("maxHeight", 320)
        put("layout", buildJsonObject {
            put("type", "column")
            put("children", buildJsonArray {
                add(buildJsonObject {
                    put("type", "webview")
                    id?.let { put("id", it) }
                    put("html", html)
                    put("height", 160)
                })
            })
        })
    }

    private fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) {
        (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) }
    } else emptyList()
}
