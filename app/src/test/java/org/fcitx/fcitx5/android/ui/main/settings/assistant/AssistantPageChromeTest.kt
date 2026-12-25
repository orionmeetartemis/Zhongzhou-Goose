/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import android.app.Activity
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.widget.Toolbar
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.view.ViewCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import java.time.Duration
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w1600dp-h1600dp-mdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class])
class AssistantPageChromeTest {
    private data class Page(val chrome: AssistantPageChrome, val content: LinearLayout,
        val conversation: NestedScrollView, val preview: NestedScrollView, val deepField: EditText,
        val input: EditText, val send: Button, val footer: LinearLayout,
        val appBar: AppBarLayout, val width: Int, val height: Int)

    private fun page(width: Int = 800, height: Int = 620, block: (Page) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.Theme_FcitxSettings_Base_Light)
        controller.setup()
        try {
            val deepField = EditText(activity).apply { setText("A field below the conversation") }
            val messages = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(View(activity), LinearLayout.LayoutParams(-1, 2800))
                addView(deepField, LinearLayout.LayoutParams(-1, 56))
            }
            val conversation = NestedScrollView(activity).apply {
                id = R.id.assistant_conversation_scroll
                addView(messages)
            }
            val preview = NestedScrollView(activity).apply {
                id = View.generateViewId()
                // A plain View ignores its requested height under NestedScrollView's
                // UNSPECIFIED child measure. A real preview container measures its tall child.
                addView(FrameLayout(activity).apply {
                    addView(View(activity), FrameLayout.LayoutParams(-1, 1200))
                })
            }
            val input = EditText(activity).apply { hint = "Request"; setSingleLine() }
            val send = Button(activity).apply { text = "Send" }
            val footer = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(input, LinearLayout.LayoutParams(0, -1, 1f))
                addView(send, LinearLayout.LayoutParams(112, -1))
            }
            val content = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(preview, LinearLayout.LayoutParams(-1, 96))
                addView(conversation, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(footer, LinearLayout.LayoutParams(-1, 80))
            }
            val chrome = AssistantPageChrome(activity, Toolbar(activity).apply {
                title = "Rime assistant"; minimumHeight = 64
            }, content).apply {
                setPadding(0, 28, 0, 12)
            }
            activity.setContentView(chrome, FrameLayout.LayoutParams(width, height))
            val fixture = Page(chrome, content, conversation, preview, deepField, input, send, footer,
                chrome.findViewById(R.id.assistant_app_bar), width, height)
            layout(fixture)
            block(fixture)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun layout(page: Page) {
        repeat(2) {
            page.chrome.measure(View.MeasureSpec.makeMeasureSpec(page.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(page.height, View.MeasureSpec.EXACTLY))
            page.chrome.layout(0, 0, page.width, page.height)
        }
    }

    private fun bounds(view: View): Rect {
        val position = IntArray(2).also(view::getLocationOnScreen)
        return Rect(position[0], position[1], position[0] + view.width, position[1] + view.height)
    }

    private fun assertBounded(page: Page) {
        val host = bounds(page.chrome)
        val content = bounds(page.content)
        assertEquals("The content must stop above the host's bottom inset", host.bottom - page.chrome.paddingBottom, content.bottom)
        assertTrue("The content must stay below the status inset", content.top >= host.top + page.chrome.paddingTop)
        for (view in listOf(page.footer, page.input, page.send)) {
            val visible = Rect()
            assertTrue("The composer must be visible", view.getGlobalVisibleRect(visible))
            assertEquals("No part of the composer may extend outside the page", bounds(view), visible)
        }
    }

    private fun drag(page: Page, viewport: NestedScrollView, upward: Boolean) {
        val area = Rect().also { assertTrue(viewport.getGlobalVisibleRect(it)) }
        val root = bounds(page.chrome)
        val start = area.top - root.top + area.height() * if (upward) 0.8f else 0.2f
        val distance = minOf(240f, area.height() * 0.6f) * if (upward) -1 else 1
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, elapsed: Long, fraction: Float) {
            val event = MotionEvent.obtain(downTime, downTime + elapsed, action,
                (area.left - root.left + 12).toFloat(), start + fraction * distance, 0).apply {
                source = InputDevice.SOURCE_TOUCHSCREEN
            }
            try { assertTrue(page.chrome.dispatchTouchEvent(event)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, 0, 0f)
        for (step in 1..6) send(MotionEvent.ACTION_MOVE, step * 30L, step / 6f)
        send(MotionEvent.ACTION_MOVE, 380, 1f)
        send(MotionEvent.ACTION_UP, 400, 1f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        layout(page)
    }

    @Test fun conversationDragHidesTheTitleAndReturnsItBeforeTheConversationReachesTheTop() = page { page ->
        val range = page.appBar.totalScrollRange
        val toolbar = page.chrome.findViewById<Toolbar>(R.id.assistant_top_bar)
        assertEquals(toolbar.height, range)
        assertTrue(range > 0)
        assertBounded(page)
        val expandedHeight = page.content.height
        val footer = bounds(page.footer)
        page.conversation.scrollTo(0, 800)
        assertEquals(0, page.appBar.top)

        drag(page, page.conversation, upward = true)
        assertEquals(-range, page.appBar.top)
        assertEquals(expandedHeight + range, page.content.height)
        assertEquals(bounds(page.chrome).top + page.chrome.paddingTop, bounds(page.content).top)
        assertEquals(footer, bounds(page.footer))
        assertBounded(page)

        drag(page, page.conversation, upward = false)
        assertTrue("The quick-return title must reappear while messages are still scrolled", page.conversation.scrollY > 0)
        assertEquals(0, page.appBar.top)
        assertEquals(expandedHeight, page.content.height)
        assertEquals(footer, bounds(page.footer))
        assertBounded(page)
    }

    @Test fun previewAndNonTouchScrollsCannotHideTheTitle() = page { page ->
        assertTrue("The preview fixture needs a real scroll range: viewport=${page.preview.height}, content=${page.preview.getChildAt(0).height}",
            page.preview.canScrollVertically(1))
        drag(page, page.preview, upward = true)
        assertTrue("The preview gesture must actually scroll its own content", page.preview.scrollY > 0)
        assertEquals(0, page.appBar.top)
        page.conversation.scrollTo(0, 800)
        page.conversation.startNestedScroll(ViewCompat.SCROLL_AXIS_VERTICAL, ViewCompat.TYPE_NON_TOUCH)
        val consumed = IntArray(2)
        page.conversation.dispatchNestedPreScroll(0, 300, consumed, null, ViewCompat.TYPE_NON_TOUCH)
        page.conversation.stopNestedScroll(ViewCompat.TYPE_NON_TOUCH)
        assertEquals(0, consumed[1])
        assertEquals(0, page.appBar.top)
        val coordinator = page.appBar.parent as CoordinatorLayout
        val behavior = (page.appBar.layoutParams as CoordinatorLayout.LayoutParams).behavior as AppBarLayout.Behavior
        assertFalse(behavior.onStartNestedScroll(coordinator, page.appBar, page.content, page.conversation,
            ViewCompat.SCROLL_AXIS_HORIZONTAL, ViewCompat.TYPE_TOUCH))
        assertBounded(page)
    }

    @Test fun focusedFieldsAndRectangleRequestsDoNotAutomaticallyCollapseOrExpandTheTitle() = page { page ->
        page.deepField.requestFocus()
        page.deepField.requestRectangleOnScreen(Rect(0, 0, page.deepField.width, page.deepField.height), true)
        shadowOf(Looper.getMainLooper()).idle()
        layout(page)
        assertTrue("The field request must move the conversation", page.conversation.scrollY > 0)
        assertEquals(0, page.appBar.top)
        drag(page, page.conversation, upward = true)
        assertEquals(-page.appBar.totalScrollRange, page.appBar.top)
        page.input.requestFocus()
        page.input.requestRectangleOnScreen(Rect(0, 0, page.input.width, page.input.height), true)
        shadowOf(Looper.getMainLooper()).idle()
        layout(page)
        assertEquals(-page.appBar.totalScrollRange, page.appBar.top)
        assertBounded(page)
    }

    @Test fun shortHostsKeepTheComposerTouchableAcrossCollapseAndExpansion() = page(width = 560, height = 400) { page ->
        page.conversation.scrollTo(0, 800)
        assertBounded(page)
        drag(page, page.conversation, upward = true)
        assertEquals(-page.appBar.totalScrollRange, page.appBar.top)
        assertBounded(page)
        var clicks = 0
        val touches = mutableListOf<Int>()
        page.send.setOnClickListener { clicks++ }
        page.send.setOnTouchListener { _, event -> touches += event.actionMasked; false }
        fun tapSend() {
            val target = bounds(page.send)
            val visible = Rect()
            assertTrue(page.send.getGlobalVisibleRect(visible))
            assertEquals(target, visible)
            val root = bounds(page.chrome)
            val downTime = SystemClock.uptimeMillis()
            touches.clear()
            for ((action, elapsed) in listOf(MotionEvent.ACTION_DOWN to 0L, MotionEvent.ACTION_UP to 32L)) {
                val event = MotionEvent.obtain(downTime, downTime + elapsed, action,
                    target.exactCenterX() - root.left, target.exactCenterY() - root.top, 0).apply {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                }
                try { assertTrue(page.chrome.dispatchTouchEvent(event)) } finally { event.recycle() }
            }
            assertEquals("Both real touch events must reach Send", listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), touches)
            // View posts PerformClick for controls inside scrolling containers.
            shadowOf(Looper.getMainLooper()).idle()
        }
        tapSend()
        assertEquals(1, clicks)
        drag(page, page.conversation, upward = false)
        assertEquals(0, page.appBar.top)
        assertBounded(page)
        tapSend()
        assertEquals(2, clicks)
    }
}
