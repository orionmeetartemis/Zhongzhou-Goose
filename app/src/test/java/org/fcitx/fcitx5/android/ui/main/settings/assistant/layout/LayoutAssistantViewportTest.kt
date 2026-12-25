/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.layout

import android.app.Activity
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import okhttp3.OkHttpClient
import java.time.Duration
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantClient
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantConfigStore
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantConnection
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantPanel
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantPanelClientShadow
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantPanelPendingStoreShadow
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantProposal
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantSecretCryptoShadow
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantSnapshot
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantWorkspace
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardEditorChrome
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardEditorWorkspace
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w1000dp-h1000dp-mdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class, AssistantSecretCryptoShadow::class, AssistantPanelClientShadow::class,
        AssistantPanelPendingStoreShadow::class])
class LayoutAssistantViewportTest {
    private class Workspace : AssistantWorkspace {
        override val kind = "layout"
        private val snapshot = AssistantSnapshot("fixture-layout", "fixture-revision", buildJsonObject {})
        var applied = 0
        override suspend fun capture() = snapshot
        override suspend fun isCurrent(snapshot: AssistantSnapshot) = snapshot == this.snapshot
        override suspend fun systemPrompt() = "Fixture layout"
        override suspend fun read(requests: JsonArray, snapshot: AssistantSnapshot): JsonObject = error("No read expected")
        override suspend fun propose(response: JsonObject, snapshot: AssistantSnapshot) =
            AssistantProposal("Fixture layout change", "before → after\n".repeat(200)) { applied++; "Applied fixture" }
    }

    @Before fun reset() {
        AssistantSecretCryptoShadow.reset()
        AssistantPanelPendingStoreShadow.reset()
        AssistantPanelClientShadow.failure = null
        AssistantPanelClientShadow.completionGate = null
        AssistantPanelClientShadow.calls = 0
        assertTrue(appContext.getSharedPreferences("js_voice_plugins", 0).edit().clear().commit())
        assertTrue(appContext.getSharedPreferences("configuration_assistant_history", 0).edit().clear().commit())
        assertTrue(AssistantConfigStore.save(AssistantConnection("https://model.example/v1", "fixture-model"), "fixture-key"))
        AssistantConfigStore.approve(AssistantConfigStore.load())
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun layout(view: View, width: Int, height: Int) {
        view.layoutParams = view.layoutParams.apply { this.width = width; this.height = height }
        idle()
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    private fun screenRect(view: View): Rect {
        val position = IntArray(2).also(view::getLocationOnScreen)
        return Rect(position[0], position[1], position[0] + view.width, position[1] + view.height)
    }

    private fun assertFullyVisible(host: View, view: View) {
        val expected = screenRect(view)
        val visible = Rect()
        val hasVisibleRect = view.getGlobalVisibleRect(visible)
        val detail = "view=${view.javaClass.name} hint=${(view as? TextView)?.hint} " +
            "contentDescription=${view.contentDescription} width=${view.width} height=${view.height} " +
            "rect=$expected visible=$visible host=${screenRect(host)}"
        assertTrue("Control width must be positive: $detail", view.width > 0)
        assertTrue("Control height must be positive: $detail", view.height > 0)
        assertTrue("Control has no visible rectangle: $detail", hasVisibleRect)
        assertEquals("Control is clipped: $detail", expected, visible)
        val hostArea = Rect().also {
            assertTrue("Editor window has no visible rectangle: $detail", host.getGlobalVisibleRect(it))
        }
        assertTrue("Control lies outside the editor window: $detail", hostArea.contains(visible))
    }

    private fun dragChrome(chrome: KeyboardEditorChrome, viewport: NestedScrollView, upward: Boolean) {
        val area = Rect().also { assertTrue(viewport.getGlobalVisibleRect(it)) }
        val rootArea = Rect().also { assertTrue(chrome.getGlobalVisibleRect(it)) }
        val start = area.top - rootArea.top + area.height() * if (upward) 0.8f else 0.2f
        val distance = minOf(240f, area.height() * 0.6f) * if (upward) -1 else 1
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, elapsed: Long, fraction: Float) {
            val event = MotionEvent.obtain(downTime, downTime + elapsed, action,
                (area.left - rootArea.left + 12).toFloat(), start + fraction * distance, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            try { assertTrue(chrome.dispatchTouchEvent(event)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, 0, 0f)
        for (step in 1..6) send(MotionEvent.ACTION_MOVE, step * 30L, step / 6f)
        send(MotionEvent.ACTION_MOVE, 380, 1f)
        send(MotionEvent.ACTION_UP, 400, 1f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    }

    @Test fun assistantBodyGesturesCollapseAndReturnTheTitleWhilePreservingPinnedKeyboardInsetsAndShortWindowActions() {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.Theme_FcitxSettings_Base_Light)
        controller.setup()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val target = Workspace()
        val assistant = AssistantPanel(activity, scope, target,
            leadingContent = TextView(activity).apply { text = "Scrollable layout context"; minimumHeight = 3000 },
            scrollingActions = true)
        val noNetwork = OkHttpClient.Builder().addInterceptor { error("Layout gesture fixture attempted a network request") }.build()
        ReflectionHelpers.setField(assistant, "client", AssistantClient(client = noNetwork))
        var undone = 0
        assistant.setDraftUndo(true) { undone++ }
        try {
            val tabs = TabLayout(activity).apply {
                addTab(newTab().setText("KEY")); addTab(newTab().setText("STRUCTURE")); addTab(newTab().setText("AI"))
            }
            val preview = View(activity).apply { minimumHeight = 400 }
            val workspace = KeyboardEditorWorkspace(activity, TextView(activity), TextView(activity), preview,
                TextView(activity), tabs, assistant, assistant.scrollingHeaderHost)
            val chrome = KeyboardEditorChrome(activity, Toolbar(activity).apply { title = "Editor"; minimumHeight = 64 }, workspace).apply {
                setPadding(0, 28, 0, 0)
            }
            activity.setContentView(chrome)
            workspace.showAssistantPanel(true)
            layout(chrome, 600, 900)
            val input: EditText = ReflectionHelpers.getField(assistant, "input")
            val request: MaterialButton = ReflectionHelpers.getField(assistant, "send")
            val apply: MaterialButton = ReflectionHelpers.getField(assistant, "apply")
            val undo: MaterialButton = ReflectionHelpers.getField(assistant, "undoDraft")
            input.setText("Move the fixture key")
            request.performClick()
            idle()
            layout(chrome, 600, 900)
            assertEquals(1, AssistantPanelClientShadow.calls)
            assertEquals(0, target.applied)
            input.setText("Keep this composing draft")
            val appBar = chrome.findViewById<AppBarLayout>(R.id.layout_editor_app_bar)
            val body = chrome.findViewById<NestedScrollView>(R.id.assistant_conversation_scroll)
            val previewScroll = chrome.findViewById<NestedScrollView>(R.id.layout_editor_preview_scroll)
            val range = appBar.totalScrollRange
            assertTrue("The editor title must have a collapsible range", range > 0)
            assertEquals(View.VISIBLE, previewScroll.visibility)
            assertSame(assistant.scrollingHeaderHost, tabs.parent)
            assertFullyVisible(chrome, previewScroll)
            val expandedPreview = screenRect(previewScroll)
            assertFalse("Non-touch scrolling must not start title collapse",
                body.startNestedScroll(ViewCompat.SCROLL_AXIS_VERTICAL, ViewCompat.TYPE_NON_TOUCH))
            assertFalse("Horizontal gestures must not start title collapse",
                body.startNestedScroll(ViewCompat.SCROLL_AXIS_HORIZONTAL, ViewCompat.TYPE_TOUCH))
            assertTrue("Vertical body touches must participate in title scrolling",
                body.startNestedScroll(ViewCompat.SCROLL_AXIS_VERTICAL, ViewCompat.TYPE_TOUCH))
            body.stopNestedScroll(ViewCompat.TYPE_TOUCH)
            val controls = listOf(input, request, apply, undo)
            controls.forEach { assertFullyVisible(chrome, it) }
            val footerAreas = controls.map(::screenRect)
            body.scrollTo(0, 600)
            assertEquals("Programmatic scrolling must leave the title expanded", 0, appBar.top)
            body.smoothScrollBy(0, 120)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            layout(chrome, 600, 900)
            assertEquals("Smooth programmatic scrolling must leave the title expanded", 0, appBar.top)
            dragChrome(chrome, body, upward = true)
            layout(chrome, 600, 900)
            assertEquals("AI body gestures must collapse the same title as the properties page", -range, appBar.top)
            assertEquals(View.VISIBLE, previewScroll.visibility)
            val statusBottom = screenRect(chrome).top + chrome.paddingTop
            assertEquals("Keep the keyboard below the status inset", statusBottom, screenRect(previewScroll).top)
            assertEquals(expandedPreview.top - range, screenRect(previewScroll).top)
            assertFullyVisible(chrome, previewScroll)
            assertEquals("The fixed draft controls must not move with the title", footerAreas, controls.map(::screenRect))
            controls.forEach { assertFullyVisible(chrome, it) }
            assertTrue("The body must still be away from its beginning", body.scrollY > 0)
            dragChrome(chrome, body, upward = false)
            layout(chrome, 600, 900)
            assertTrue("A downward drag must restore the title before reaching the body beginning", body.scrollY > 0)
            assertEquals(0, appBar.top)
            assertEquals(expandedPreview, screenRect(previewScroll))
            assertEquals(footerAreas, controls.map(::screenRect))
            listOf(1000 to 480, 600 to 360, 600 to 900).forEach { (width, height) ->
                layout(chrome, width, height)
                assertEquals(View.VISIBLE, previewScroll.visibility)
                assertFullyVisible(chrome, previewScroll)
                assertEquals("Resizing for the IME must not collapse the title", 0, appBar.top)
                assertTrue("Reply viewport must remain visible at ${width}x$height; " +
                    "preview=${previewScroll.height}, assistant=${assistant.height}, " +
                    "input=${input.height}, apply=${apply.height}, undo=${undo.height}", body.height > 0)
                controls.forEach { assertFullyVisible(chrome, it) }
                assertEquals("Keep this composing draft", input.text.toString())
            }
            undo.performClick()
            idle()
            assertEquals(1, undone)
            assertEquals("Undoing the draft must not apply the pending proposal", 0, target.applied)
            assertEquals(View.GONE, apply.visibility)
        } finally {
            assistant.close(); scope.cancel(); idle()
            controller.pause().stop().destroy()
        }
    }

    @Test fun realAssistantKeepsKeyboardAndComposerFixedInPortraitLandscapeAndImeSizedWindows() {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.Theme_FcitxSettings_Base_Light)
        controller.setup()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val target = Workspace()
        val assistant = AssistantPanel(activity, scope, target, scrollingActions = true)
        val noNetwork = OkHttpClient.Builder().addInterceptor { error("Layout viewport fixture attempted a network request") }.build()
        ReflectionHelpers.setField(assistant, "client", AssistantClient(client = noNetwork))
        try {
            val tabs = TabLayout(activity).apply {
                addTab(newTab().setText("KEY")); addTab(newTab().setText("STRUCTURE")); addTab(newTab().setText("AI"))
            }
            val preview = View(activity).apply { minimumHeight = 400 }
            val properties = TextView(activity).apply { minimumHeight = 3000 }
            val workspace = KeyboardEditorWorkspace(activity, TextView(activity), TextView(activity), preview, properties,
                tabs, assistant, assistant.scrollingHeaderHost)
            val chrome = KeyboardEditorChrome(activity, Toolbar(activity).apply { minimumHeight = 56 }, workspace)
            activity.setContentView(chrome)
            workspace.showAssistantPanel(true)
            layout(chrome, 600, 900)
            val input: EditText = ReflectionHelpers.getField(assistant, "input")
            val request: MaterialButton = ReflectionHelpers.getField(assistant, "send")
            val apply: MaterialButton = ReflectionHelpers.getField(assistant, "apply")
            val configure: MaterialButton = ReflectionHelpers.getField(assistant, "configure")
            val clearHistory: MaterialButton = ReflectionHelpers.getField(assistant, "clearHistory")
            input.setText("Move the fixture key")
            request.performClick()
            idle()
            assertEquals(1, AssistantPanelClientShadow.calls)
            assertEquals(0, target.applied)
            assertEquals(View.VISIBLE, apply.visibility)
            layout(chrome, 600, 900)
            assertFullyVisible(chrome, input)
            assertFullyVisible(chrome, request)
            assertFullyVisible(chrome, apply)
            input.setText("Keep this composing draft")
            assertTrue("The measured composer must accept focus", input.requestFocus())

            listOf(600 to 900, 1000 to 480, 600 to 360, 600 to 900).forEach { (width, height) ->
                layout(chrome, width, height)
                val previewScroll = chrome.findViewById<NestedScrollView>(R.id.layout_editor_preview_scroll)
                val body: NestedScrollView = ReflectionHelpers.getField(assistant, "viewport")
                assertEquals(View.VISIBLE, previewScroll.visibility)
                assertTrue(preview.isShown)
                assertFullyVisible(chrome, previewScroll)
                assertEquals("The assistant starts beneath the keyboard", screenRect(previewScroll).bottom, screenRect(assistant).top)
                assertTrue(body.height > 0)
                assertFalse(properties.isShown)
                assertSame(workspace, assistant.parent)
                assertSame(assistant.scrollingHeaderHost, tabs.parent)
                assertEquals("Keep this composing draft", input.text.toString())
                assertFullyVisible(chrome, input)
                assertFullyVisible(chrome, request)
                assertFullyVisible(chrome, apply)
                assertTrue("Composer lost focus in ${width}x${height}; input=${input.width}x${input.height}, current=${activity.currentFocus?.javaClass?.simpleName}", input.hasFocus())
                val fixedPreview = screenRect(previewScroll)
                val footerAreas = listOf(input, request, apply).map(::screenRect)
                body.scrollTo(0, 0)
                assertTrue(tabs.getGlobalVisibleRect(Rect()))
                assertSame(body.getChildAt(0), configure.parent.parent)
                assertSame(body.getChildAt(0), clearHistory.parent.parent)
                assertTrue("Model connection must follow the AI tabs", screenRect(configure).top >= screenRect(tabs).bottom)
                assertTrue("Clear history must follow the AI tabs", screenRect(clearHistory).top >= screenRect(tabs).bottom)
                body.scrollTo(0, Int.MAX_VALUE)
                assertTrue(body.scrollY > 0)
                assertFullyVisible(chrome, previewScroll)
                assertEquals("Conversation scrolling must leave the keyboard fixed", fixedPreview, screenRect(previewScroll))
                assertFalse(tabs.getGlobalVisibleRect(Rect()))
                assertFalse("Model connection must scroll with the assistant body", configure.getGlobalVisibleRect(Rect()))
                assertFalse("Clear history must scroll with the assistant body", clearHistory.getGlobalVisibleRect(Rect()))
                assertEquals("Body scrolling must not move the composer or confirmation", footerAreas, listOf(input, request, apply).map(::screenRect))
                assertEquals(View.VISIBLE, previewScroll.visibility)
                assertFullyVisible(chrome, input)
                assertFullyVisible(chrome, request)
                assertFullyVisible(chrome, apply)
            }
            apply.performClick()
            idle()
            assertEquals(1, target.applied)
            workspace.showAssistantPanel(false)
            layout(chrome, 600, 900)
            assertEquals(View.GONE, assistant.visibility)
            assertTrue(properties.isShown)
            assertTrue(chrome.findViewById<NestedScrollView>(R.id.layout_editor_preview_scroll).getGlobalVisibleRect(Rect()))
            assertSame(chrome.findViewById<NestedScrollView>(R.id.layout_editor_properties_scroll), tabs.parent.parent)
        } finally {
            assistant.close(); scope.cancel(); idle()
            controller.pause().stop().destroy()
        }
    }
}
