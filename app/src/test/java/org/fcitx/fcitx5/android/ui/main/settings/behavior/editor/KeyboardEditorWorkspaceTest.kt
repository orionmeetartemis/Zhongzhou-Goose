/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import android.app.Activity
import org.fcitx.fcitx5.android.FcitxApplication
import android.graphics.Rect
import android.graphics.RectF
import android.os.Looper
import android.os.Parcelable
import android.os.SystemClock
import android.util.SparseArray
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.descendants
import androidx.core.widget.NestedScrollView
import androidx.appcompat.widget.Toolbar
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.tabs.TabLayout
import java.time.Duration
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.common.MaterialSpinner
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Measures actual Android views: compilation cannot detect a zero-height inspector. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w1600dp-h1600dp-mdpi", application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class KeyboardEditorWorkspaceTest {
    private fun page(block: (Activity) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(R.style.Theme_FcitxSettings_Base_Light)
        controller.setup()
        try { block(activity) } finally { controller.pause().stop().destroy() }
    }

    private fun layout(view: View, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    private fun preview(activity: Activity, overlay: View, height: Int) = FrameLayout(activity).apply {
        addView(View(activity), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun editorChrome(activity: Activity): KeyboardEditorChrome {
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(View(activity), LinearLayout.LayoutParams(-1, 2600))
            addView(EditText(activity))
        }
        val workspace = KeyboardEditorWorkspace(activity, TextView(activity), TextView(activity),
            preview(activity, KeyboardCanvasOverlay(activity), 480), form)
        return KeyboardEditorChrome(activity, Toolbar(activity).apply { title = "Editor"; minimumHeight = 64 }, workspace).apply {
            setPadding(0, 28, 0, 0)
        }
    }

    private fun dragChrome(chrome: KeyboardEditorChrome, viewport: NestedScrollView, upward: Boolean) {
        val area = Rect().also { assertTrue(viewport.getGlobalVisibleRect(it)) }
        val rootArea = Rect().also { assertTrue(chrome.getGlobalVisibleRect(it)) }
        val start = area.top - rootArea.top + area.height() * if (upward) 0.8f else 0.2f
        val distance = minOf(240f, area.height() * 0.6f) * if (upward) -1 else 1
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, elapsed: Long, fraction: Float) {
            val event = MotionEvent.obtain(downTime, downTime + elapsed, action, (area.left - rootArea.left + 12).toFloat(),
                start + fraction * distance, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try { assertTrue(chrome.dispatchTouchEvent(event)) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, 0, 0f)
        for (step in 1..6) send(MotionEvent.ACTION_MOVE, step * 30L, step / 6f)
        send(MotionEvent.ACTION_MOVE, 380, 1f)
        send(MotionEvent.ACTION_UP, 400, 1f)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
    }

    @Test fun onlyPropertyGesturesHideAndQuicklyReturnTheToolbarWithoutLosingTheStatusInset() = page { activity ->
        val chrome = editorChrome(activity)
        activity.setContentView(chrome)
        layout(chrome, 800, 960)
        val appBar = chrome.findViewById<AppBarLayout>(R.id.layout_editor_app_bar)
        val toolbar = chrome.findViewById<Toolbar>(R.id.layout_editor_top_bar)
        val preview = chrome.findViewById<NestedScrollView>(R.id.layout_editor_preview_scroll)
        val properties = chrome.findViewById<NestedScrollView>(R.id.layout_editor_properties_scroll)
        fun top() = IntArray(2).also(preview::getLocationOnScreen)[1]
        val expanded = top()
        val previewHeight = preview.height
        val formHeight = properties.height
        val range = appBar.totalScrollRange
        assertEquals(toolbar.height, range)
        assertTrue(range > 0)
        properties.scrollTo(0, 600)
        assertEquals(expanded, top())
        dragChrome(chrome, properties, upward = true)
        layout(chrome, 800, 960)
        assertEquals(-range, appBar.top)
        assertEquals(expanded - range, top())
        assertEquals(previewHeight, preview.height)
        assertEquals(formHeight + range, properties.height)
        val statusBottom = IntArray(2).also(chrome::getLocationOnScreen)[1] + chrome.paddingTop
        assertEquals(statusBottom, top())
        val offset = properties.scrollY
        dragChrome(chrome, properties, upward = true)
        layout(chrome, 800, 960)
        assertTrue(properties.scrollY > offset)
        assertEquals(statusBottom, top())
        dragChrome(chrome, properties, upward = false)
        layout(chrome, 800, 960)
        assertTrue("The toolbar returns before reaching the start of the form", properties.scrollY > 0)
        assertEquals(0, appBar.top)
        assertEquals(expanded, top())
        assertEquals(formHeight, properties.height)
    }

    @Test fun previewDragsAndFocusedFieldRequestsLeaveChromeAloneAndCollapsedStateSurvivesRecreation() = page { activity ->
        val chrome = editorChrome(activity)
        activity.setContentView(chrome, FrameLayout.LayoutParams(800, 440))
        layout(chrome, 800, 440)
        val appBar = chrome.findViewById<AppBarLayout>(R.id.layout_editor_app_bar)
        val preview = chrome.findViewById<NestedScrollView>(R.id.layout_editor_preview_scroll)
        val properties = chrome.findViewById<NestedScrollView>(R.id.layout_editor_properties_scroll)
        val initialHeight = preview.height
        assertTrue("The fixture needs a scrollable preview: chrome=${chrome.height}, viewport=$initialHeight, content=${preview.getChildAt(0).height}",
            preview.canScrollVertically(1))
        dragChrome(chrome, preview, upward = true)
        assertEquals("The compact host must keep its size after the gesture: chrome=${chrome.height}, content=${preview.getChildAt(0).height}", initialHeight, preview.height)
        assertTrue("The drag must move the preview", preview.scrollY > 0)
        assertEquals(0, appBar.top)
        val field = properties.descendants.filterIsInstance<EditText>().single()
        field.requestFocus()
        field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height), true)
        assertTrue(properties.scrollY > 0)
        assertEquals(0, appBar.top)
        properties.scrollTo(0, 500)
        dragChrome(chrome, properties, upward = true)
        layout(chrome, 800, 440)
        assertEquals(-appBar.totalScrollRange, appBar.top)
        val state = SparseArray<Parcelable>().also(chrome::saveHierarchyState)
        val restored = editorChrome(activity)
        activity.setContentView(restored, FrameLayout.LayoutParams(800, 440))
        restored.restoreHierarchyState(state)
        layout(restored, 800, 440)
        val restoredBar = restored.findViewById<AppBarLayout>(R.id.layout_editor_app_bar)
        assertTrue(restoredBar.totalScrollRange > 0)
        assertEquals(-restoredBar.totalScrollRange, restoredBar.top)
    }

    @Test fun overlayDoesNotConsumeTheSpaceReservedForTheInspector() = page { activity ->
        val overlay = KeyboardCanvasOverlay(activity)
        val keyboard = preview(activity, overlay, 320)
        val inspector = KeyboardKeyInspector(activity).apply {
            bind(EditorKeyPosition(0, 0), mapOf("type" to "AlphabetKey", "main" to "a", "alt" to "A"))
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(keyboard, LinearLayout.LayoutParams(-1, -2))
            addView(inspector, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        activity.setContentView(root)
        layout(root, 1080, 1600)
        assertEquals("The overlay must use the preview height, not the viewport", 320, keyboard.height)
        assertEquals(keyboard.height, overlay.height)
        assertTrue("The selected key properties must have visible height", inspector.height > 0)
        val fields = inspector.descendants.filterIsInstance<EditText>().filter { it.isShown }.toList()
        assertTrue(fields.isNotEmpty())
        assertTrue(fields.all { it.height > 0 })
    }

    @Test fun portraitAndLandscapeKeepThePreviewSizeAndScrollableProperties() = page { activity ->
        val overlay = KeyboardCanvasOverlay(activity)
        val keyboard = preview(activity, overlay, 480)
        val inspector = KeyboardKeyInspector(activity).apply {
            bind(EditorKeyPosition(0, 0), mapOf("type" to "AlphabetKey", "main" to "a", "alt" to "A"))
        }
        val selectors = MaterialSpinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, listOf("Default", "Schema A"))
        }
        val workspace = KeyboardEditorWorkspace(activity, selectors, TextView(activity), keyboard, inspector)
        activity.setContentView(workspace)
        val previewScroll = workspace.findViewById<NestedScrollView>(R.id.layout_editor_preview_scroll)
        val propertiesScroll = workspace.findViewById<NestedScrollView>(R.id.layout_editor_properties_scroll)
        for ((width, height) in listOf(1080 to 1600, 1600 to 700, 1080 to 260)) {
            layout(workspace, width, height)
            assertEquals("Preview width must not be halved in landscape", width, keyboard.width)
            assertEquals("Small windows and the IME must not squash the preview", 480, keyboard.height)
            assertEquals(480, overlay.height)
            assertTrue(inspector.height > 0)
            assertEquals(View.VISIBLE, selectors.visibility)
            assertTrue(selectors.height > 0)
            assertTrue(previewScroll.height in 1..keyboard.height)
            assertEquals(previewScroll.bottom, propertiesScroll.top)
            assertTrue(propertiesScroll.height > 0)
            val fields = inspector.descendants.filterIsInstance<EditText>().filter { it.isShown }.toList()
            assertTrue(fields.isNotEmpty())
            assertTrue(fields.all { it.height > 0 })
            workspace.revealProperties(inspector)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            val target = Rect()
            assertTrue("Properties must be reachable by scrolling", inspector.getGlobalVisibleRect(target))
            propertiesScroll.scrollTo(0, 0)
            assertTrue("The selector is reachable without dismissing the preview", selectors.getGlobalVisibleRect(Rect()))
        }
    }

    @Test fun selectedSpaceKeyHasAccessibleAppearanceControls() = page { activity ->
        val inspector = KeyboardKeyInspector(activity).apply {
            bind(EditorKeyPosition(4, 3), mapOf("type" to "SpaceKey", "weight" to 0.4f))
        }
        val workspace = KeyboardEditorWorkspace(activity, TextView(activity), TextView(activity),
            preview(activity, KeyboardCanvasOverlay(activity), 640), inspector)
        activity.setContentView(workspace)
        assertFalse(inspector.descendants.any { it is TabLayout })
        layout(workspace, 1080, 800)
        val width = inspector.descendants.filterIsInstance<EditText>().single { it.text.toString() == "40.0" }
        assertTrue(width.height > 0)
        assertEquals("40.0", width.text.toString())
        width.requestFocus()
        width.setSelection(1)
        layout(workspace, 1080, 260)
        assertTrue(width.hasFocus())
        assertEquals(1, width.selectionStart)
        width.requestRectangleOnScreen(Rect(0, 0, width.width, width.height), true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertTrue("The space key width editor must scroll into view", width.getGlobalVisibleRect(Rect()))
    }

    @Test fun scrollingDeepPropertiesNeverMovesThePreviewAndShortWindowsCanTapItsLastRow() = page { activity ->
        var selected: EditorKeyPosition? = null
        val lastKey = EditorKeyPosition(4, 0)
        val overlay = KeyboardCanvasOverlay(activity).apply {
            boundsProvider = { listOf(EditorKeyBounds(lastKey, RectF(0f, 380f, 180f, 480f), "last", false)) }
            onSelect = { selected = it; true }
        }
        val keyboard = preview(activity, overlay, 480)
        val form = LinearLayout(activity).apply { minimumHeight = 3000 }
        val workspace = KeyboardEditorWorkspace(activity, TextView(activity), TextView(activity), keyboard, form)
        activity.setContentView(workspace)
        val previewScroll = workspace.findViewById<NestedScrollView>(R.id.layout_editor_preview_scroll)
        val propertiesScroll = workspace.findViewById<NestedScrollView>(R.id.layout_editor_properties_scroll)
        for (height in listOf(1100, 240)) {
            layout(workspace, 800, height)
            val before = IntArray(2).also(keyboard::getLocationOnScreen)
            propertiesScroll.scrollTo(0, 700)
            assertEquals(700, propertiesScroll.scrollY)
            assertArrayEquals(before, IntArray(2).also(keyboard::getLocationOnScreen))
            assertTrue(previewScroll.getGlobalVisibleRect(Rect()))
        }
        previewScroll.scrollTo(0, keyboard.height)
        assertTrue(previewScroll.scrollY > 0)
        val tapY = 450f - previewScroll.scrollY
        assertTrue(tapY in 0f..previewScroll.height.toFloat())
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 50f, tapY, 0)
        val up = MotionEvent.obtain(0, 20, MotionEvent.ACTION_UP, 50f, tapY, 0)
        try { workspace.dispatchTouchEvent(down); workspace.dispatchTouchEvent(up) } finally { down.recycle(); up.recycle() }
        assertEquals(lastKey, selected)
        assertEquals(700, propertiesScroll.scrollY)
    }

    @Test fun dragStartingOnClickablePropertyScrollsOnlyTheEditor() = page { activity ->
        val events = mutableListOf<Int>()
        var clicks = 0
        val button = Button(activity).apply {
            setOnClickListener { clicks++ }
            setOnTouchListener { _, event -> events.add(event.actionMasked); false }
        }
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = 3000
            addView(View(activity), LinearLayout.LayoutParams(-1, 240))
            addView(button, LinearLayout.LayoutParams(-1, 96))
        }
        val keyboard = preview(activity, KeyboardCanvasOverlay(activity), 360)
        val workspace = KeyboardEditorWorkspace(activity, View(activity), View(activity), keyboard, form)
        activity.setContentView(workspace)
        layout(workspace, 800, 1100)
        val propertiesScroll = workspace.findViewById<NestedScrollView>(R.id.layout_editor_properties_scroll)
        assertEquals(0, propertiesScroll.scrollY)
        assertTrue(propertiesScroll.canScrollVertically(1))
        fun previewScreenRect() = IntArray(2).also(keyboard::getLocationOnScreen).let { location ->
            Rect(location[0], location[1], location[0] + keyboard.width, location[1] + keyboard.height)
        }
        val before = previewScreenRect()
        val target = Rect(0, 0, button.width, button.height).also { workspace.offsetDescendantRectToMyCoords(button, it) }
        val downTime = SystemClock.uptimeMillis()
        fun send(action: Int, elapsed: Long, upward: Float) {
            val event = MotionEvent.obtain(downTime, downTime + elapsed, action,
                target.exactCenterX(), target.exactCenterY() - upward, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try { workspace.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, 0, 0f)
        send(MotionEvent.ACTION_MOVE, 40, 48f)
        send(MotionEvent.ACTION_MOVE, 80, 112f)
        send(MotionEvent.ACTION_MOVE, 120, 180f)
        send(MotionEvent.ACTION_UP, 200, 180f)
        assertEquals(MotionEvent.ACTION_DOWN, events.firstOrNull())
        assertTrue("The properties scroller must take over the button's drag", MotionEvent.ACTION_CANCEL in events)
        assertEquals(0, clicks)
        assertTrue("The drag must actually scroll the properties", propertiesScroll.scrollY > 0)
        assertEquals(before, previewScreenRect())
    }

    @Test fun recreationRestoresBothViewportOffsetsAfterTheFormIsReady() = page { activity ->
        fun newWorkspace(): KeyboardEditorWorkspace {
            val assistantHeader = LinearLayout(activity)
            val assistant = LinearLayout(activity).apply { addView(assistantHeader) }
            return KeyboardEditorWorkspace(activity, TextView(activity), TextView(activity),
                preview(activity, KeyboardCanvasOverlay(activity), 480), LinearLayout(activity).apply { minimumHeight = 3000 },
                TextView(activity).apply { minimumHeight = 48 }, assistant, assistantHeader)
        }
        val first = newWorkspace()
        activity.setContentView(first)
        layout(first, 800, 240)
        first.findViewById<NestedScrollView>(R.id.layout_editor_preview_scroll).scrollTo(0, 95)
        first.findViewById<NestedScrollView>(R.id.layout_editor_properties_scroll).scrollTo(0, 700)
        val saved = first.scrollPositions()
        assertArrayEquals(intArrayOf(95, 700), saved)
        val rebuilt = newWorkspace()
        activity.setContentView(rebuilt)
        layout(rebuilt, 800, 1000)
        rebuilt.restoreScrollPositions(saved)
        rebuilt.showAssistantPanel(true)
        layout(rebuilt, 800, 240)
        assertEquals(View.VISIBLE, rebuilt.findViewById<View>(R.id.layout_editor_preview_scroll).visibility)
        assertArrayEquals("Both editor viewports must retain their pending offsets", saved, rebuilt.scrollPositions())
        rebuilt.showAssistantPanel(false)
        layout(rebuilt, 800, 240)
        assertArrayEquals(saved, rebuilt.scrollPositions())
    }

    @Test fun assistantKeepsTheKeyboardFixedAndScrollsTabsWithMessages() = page { activity ->
        val tabs = TabLayout(activity).apply {
            addTab(newTab().setText("KEY")); addTab(newTab().setText("STRUCTURE")); addTab(newTab().setText("AI"))
        }
        val selectors = TextView(activity)
        val actions = TextView(activity)
        val form = LinearLayout(activity).apply { minimumHeight = 1800 }
        val assistantHeader = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val assistantContent = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(assistantHeader)
            addView(View(activity), LinearLayout.LayoutParams(-1, 1800))
        }
        val assistantScroll = NestedScrollView(activity).apply { addView(assistantContent) }
        val assistant = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(assistantScroll, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(TextView(activity), LinearLayout.LayoutParams(-1, 96))
        }
        val keyboard = preview(activity, KeyboardCanvasOverlay(activity), 480)
        val workspace = KeyboardEditorWorkspace(activity, selectors, actions, keyboard, form, tabs, assistant, assistantHeader)
        activity.setContentView(workspace)
        layout(workspace, 800, 1000)

        val previewScroll = workspace.findViewById<NestedScrollView>(R.id.layout_editor_preview_scroll)
        val propertiesScroll = workspace.findViewById<NestedScrollView>(R.id.layout_editor_properties_scroll)
        val tabRect = Rect()
        val previewRect = Rect()
        assertTrue(tabs.getGlobalVisibleRect(tabRect))
        assertTrue(keyboard.getGlobalVisibleRect(previewRect))
        assertTrue("The tabs belong immediately below the keyboard preview", tabRect.top >= previewRect.bottom)
        assertSame(propertiesScroll, tabs.parent.parent)
        propertiesScroll.scrollTo(0, 500)
        val inspectorScroll = propertiesScroll.scrollY
        assertTrue(inspectorScroll > 0)
        assertFalse("KEY/STRUCTURE tabs keep scrolling with the inspector", tabs.getGlobalVisibleRect(Rect()))

        workspace.showAssistantPanel(true)
        layout(workspace, 800, 1000)
        assertEquals(View.VISIBLE, previewScroll.visibility)
        assertTrue(keyboard.isShown)
        assertTrue(tabs.isShown)
        assertFalse(selectors.isShown)
        assertTrue(assistant.isShown)
        assertTrue(assistant.height > 0)
        assertSame(workspace, assistant.parent)
        assertSame(assistantHeader, tabs.parent)
        assertEquals(View.GONE, propertiesScroll.visibility)

        listOf(800 to 1000, 1000 to 480, 800 to 240, 800 to 1000).forEach { (width, height) ->
            layout(workspace, width, height)
            assertEquals(3, tabs.tabCount)
            assertEquals(previewScroll.bottom, assistant.top)
            assertEquals(height - previewScroll.height, assistant.height)
            assertTrue(assistantScroll.height > 0)
            assertTrue(keyboard.height * keyboard.scaleY <= previewScroll.height + 1)
            assertEquals(keyboard.scaleX, keyboard.scaleY, 0.001f)
            val fixed = Rect().also { assertTrue(previewScroll.getGlobalVisibleRect(it)) }
            assistantScroll.scrollTo(0, 500)
            assertTrue(assistantScroll.scrollY > 0)
            assertFalse(tabs.getGlobalVisibleRect(Rect()))
            assertEquals(fixed, Rect().also { assertTrue(previewScroll.getGlobalVisibleRect(it)) })
        }

        workspace.showAssistantPanel(false)
        layout(workspace, 800, 1000)
        assertTrue(selectors.isShown)
        assertFalse(assistant.isShown)
        assertSame(propertiesScroll, tabs.parent.parent)
        assertEquals(0, assistantHeader.childCount)
        assertEquals("Switching tabs must preserve the inspector position", inspectorScroll, propertiesScroll.scrollY)
        assertTrue(previewScroll.getGlobalVisibleRect(Rect()))
        val restoredPreview = Rect().also { assertTrue(keyboard.getGlobalVisibleRect(it)) }
        assertEquals("Editor pages recover the original preview geometry", previewRect, restoredPreview)
    }

    @Test fun tappingThePreviewBindsTheInspectorAndKeepsTheSchemaSelectorUsable() = page { activity ->
        val keys = listOf(
            mapOf<String, Any?>("type" to "AlphabetKey", "main" to "a", "alt" to "A"),
            mapOf<String, Any?>("type" to "AlphabetKey", "main" to "b", "alt" to "B")
        )
        val inspector = KeyboardKeyInspector(activity)
        val selectors = MaterialSpinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, listOf("Default", "Schema A"))
        }
        var selected = false
        val overlay = KeyboardCanvasOverlay(activity).apply {
            boundsProvider = { listOf(EditorKeyBounds(EditorKeyPosition(0, 0), RectF(0f, 0f, 200f, 200f), "a", false)) }
            onSelect = {
                inspector.bind(it, keys[selectors.selectedItemPosition])
                selected = true
                true
            }
        }
        val workspace = KeyboardEditorWorkspace(activity, selectors, TextView(activity), preview(activity, overlay, 480), inspector)
        overlay.onShowInspector = { workspace.revealProperties(inspector) }
        activity.setContentView(workspace)
        layout(workspace, 1080, 1600)
        fun tap() {
            val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 50f, 50f, 0)
            val up = MotionEvent.obtain(0, 20, MotionEvent.ACTION_UP, 50f, 50f, 0)
            overlay.onTouchEvent(down)
            overlay.onTouchEvent(up)
            down.recycle(); up.recycle()
            layout(workspace, 1080, 1600)
            shadowOf(Looper.getMainLooper()).idle()
        }
        tap()
        assertTrue(selected)
        assertEquals("a", inspector.descendants.filterIsInstance<EditText>().first().text.toString())
        assertTrue(inspector.height > 0)
        assertTrue(selectors.isShown)
        selectors.setSelection(1)
        tap()
        assertEquals("b", inspector.descendants.filterIsInstance<EditText>().first().text.toString())
        assertTrue(selectors.isShown)
    }
}
