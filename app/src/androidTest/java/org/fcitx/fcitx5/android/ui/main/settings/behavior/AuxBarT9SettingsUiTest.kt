/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PointF
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.descendants
import androidx.core.view.doOnPreDraw
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.tabs.TabLayout
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.input.keyboard.AuxBarT9Config
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.ui.common.MaterialSpinner
import org.fcitx.fcitx5.android.ui.common.SettingsSlider
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDataManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.KeyEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.AuxBarT9SymbolsDialog
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.AUX_BAR_KEY_ROW
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.AUX_BAR_SYMBOLS_ROW
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorKeyBounds
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorKeyPosition
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardCanvasOverlay
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridSettings
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeColorEditorActivity
import org.junit.Assert.*
import org.junit.Test
import splitties.dimensions.dp
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Device regression tests for the auxiliary bar editor. */
@SdkSuppress(minSdkVersion = 30)
class AuxBarT9SettingsUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(instance)
    private fun call(instance: Any, name: String, vararg args: Any?) = instance.javaClass.declaredMethods
        .single { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(instance, *args)
    private fun tagged(tag: String): View = WindowInspector.getGlobalWindowViews().asSequence()
        .mapNotNull { it.findViewWithTag<View>(tag) }.first()
    private fun root(tag: String) = tagged(tag).rootView
    private fun button(root: View, id: Int) = root.findViewById<View>(id).performClick()
    private fun labels(root: View) = (root as ViewGroup).descendants.filterIsInstance<TextView>().map { it.text.toString() }.toList()
    private fun keyLabels(page: TextKeyboardLayoutEditorActivity): List<Any?> {
        val adapter = requireNotNull(field(page, "auxBarDialogKeysAdapter"))
        return (field(adapter, "keys") as List<*>).map { (it as Map<*, *>)["main"] }
    }

    private fun select(tag: String, position: Int) {
        val spinner = tagged(tag) as MaterialSpinner
        spinner.setSelection(position)
        spinner.onItemSelectedListener!!.onItemSelected(spinner, null, position, position.toLong())
    }

    private fun keyRow(page: TextKeyboardLayoutEditorActivity) =
        requireNotNull(field(page, "auxBarDialogKeysRv")) as RecyclerView

    /** Layout real RecyclerView holders synchronously; do not manufacture unbound adapter views. */
    private fun chip(page: TextKeyboardLayoutEditorActivity, position: Int): TextView {
        val row = keyRow(page)
        assertTrue("Dialog must be shown before measuring its chip row", row.width > 0)
        (row.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(position, 0)
        row.measure(
            View.MeasureSpec.makeMeasureSpec(row.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        row.layout(row.left, row.top, row.left + row.measuredWidth, row.top + row.measuredHeight)
        return requireNotNull(row.findViewHolderForAdapterPosition(position)).itemView as TextView
    }

    private fun assertChipGeometry(page: TextKeyboardLayoutEditorActivity, item: TextView) {
        // setSingleLine(true) makes TextView track minimum lines, not a pixel minimum.
        assertEquals(page.dp(48), item.layoutParams.height)
        assertEquals(page.dp(48), item.measuredHeight)
        assertEquals(page.dp(48), item.height)
        assertEquals(1, item.maxLines)
        assertEquals(TextUtils.TruncateAt.END, item.ellipsize)
        assertEquals(1, requireNotNull(item.layout).lineCount)
    }

    /** Compare all three attached, bound items in one real RecyclerView layout pass. */
    private fun assertAlignedChips(page: TextKeyboardLayoutEditorActivity, vararg items: TextView) {
        assertEquals(3, items.size)
        val row = keyRow(page)
        val first = items.first()
        for (item in items) {
            assertSame(row, item.parent)
            assertTrue(item.isLaidOut)
            assertChipGeometry(page, item)
            assertEquals(first.top, item.top)
            assertEquals(first.bottom, item.bottom)
            assertEquals(first.height, item.height)
        }
    }

    private fun assertRow(page: TextKeyboardLayoutEditorActivity, symbols: Boolean, keys: List<String>, enabled: Boolean = true) {
        val row = keyRow(page)
        val offset = if (symbols) 1 else 0
        assertEquals(LinearLayoutManager.HORIZONTAL, (row.layoutManager as LinearLayoutManager).orientation)
        assertEquals(keys.size + offset + 1, row.adapter!!.itemCount)
        assertEquals(keys, keyLabels(page))
        for (position in 0 until row.adapter!!.itemCount) {
            val item = chip(page, position)
            assertChipGeometry(page, item)
            assertEquals(enabled, item.isEnabled)
            assertEquals(enabled, item.isClickable)
            assertEquals(enabled && position >= offset && position < offset + keys.size, item.isLongClickable)
            if (symbols && position == 0) {
                assertEquals("aux_t9_symbols_button", item.tag)
                val symbolsCount = (field(page, "dataManager") as LayoutDataManager)
                    .getLayoutAuxBarT9Config("rime").symbols.size
                assertEquals(page.getString(R.string.text_keyboard_layout_aux_bar_t9_symbols_count,
                    symbolsCount), item.text.toString())
                assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, item.layoutParams.width)
                assertTrue(item.measuredWidth >= page.dp(112))
                assertTrue(item.measuredWidth <= page.dp(160))
                assertTrue("Symbols must not consume the full row", item.measuredWidth < row.width)
            } else {
                assertNull(item.tag)
                assertEquals(if (position == offset + keys.size) "+" else keys[position - offset], item.text.toString())
            }
        }
        chip(page, 0) // Return to the symbols entry for WindowInspector tag lookups.
        if (!symbols) assertNull(row.findViewWithTag<View>("aux_t9_symbols_button"))
    }

    /** Observe the actual chip launch intent without opening another activity or editing data. */
    private fun captureKeyLaunch(click: () -> Unit): Intent {
        var launched: Intent? = null
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.component?.className != KeyEditorActivity::class.java.name) return null
                launched = Intent(intent)
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        instrumentation.addMonitor(monitor)
        try {
            click()
            return requireNotNull(launched) { "Chip must launch the real key editor" }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun saveKey(main: String, index: Int? = null) = Intent()
        .putExtra(KeyEditorActivity.EXTRA_RESULT_ACTION, KeyEditorActivity.RESULT_ACTION_SAVE)
        .putExtra(KeyEditorActivity.EXTRA_RESULT_KEY_DATA, hashMapOf<String, Any?>("type" to "AlphabetKey", "main" to main))
        .apply { index?.let { putExtra(KeyEditorActivity.EXTRA_KEY_INDEX, it) } }

    private fun withT9Keys(manager: LayoutDataManager, vararg names: String) {
        val config = manager.getLayoutAuxBarConfig("rime")!!
        manager.setLayoutAuxBarConfig("rime", config.copy(t9 = manager.getLayoutAuxBarT9Config("rime").copy(
            keys = names.map { mapOf<String, Any?>("type" to "AlphabetKey", "main" to it) }
        )))
    }

    private fun exercise(
        configured: Boolean = true,
        previewKeys: Boolean = false,
        coloredT9: Boolean = false,
        gridKeys: List<MutableMap<String, Any?>> = emptyList(),
        block: (TextKeyboardLayoutEditorActivity, LayoutDataManager) -> Unit
    ) {
        val context = instrumentation.targetContext
        val profile = "aux-t9-ui-${UUID.randomUUID()}"
        val prefs = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile
        val previous = prefs.getValue()
        val file = requireNotNull(UserConfigFiles.textKeyboardLayoutJson(profile))
        val fixture = LayoutDataManager(context).apply {
            entries["rime"] = mutableListOf(mutableListOf(mutableMapOf("type" to "AlphabetKey", "main" to "a", "alt" to "1")))
            if (configured) setLayoutAuxBarConfig("rime", AuxBarConfig(AuxBarPosition.Left, 15f, pinLastKey = true,
                t9 = AuxBarT9Config(symbols = listOf("…", ":-)"))))
            if (configured) setLayoutAuxBarKeys("rime", listOf(mapOf("type" to "AlphabetKey", "main" to "legacy")))
            if (previewKeys) {
                withT9Keys(this, "x", "y")
                setLayoutAuxBarKeys("rime", listOf(mapOf("type" to "AlphabetKey", "main" to "z")))
                for (label in listOf("b", "c", "d")) {
                    entries.getValue("rime").add(mutableListOf(mutableMapOf("type" to "AlphabetKey", "main" to label)))
                }
            }
            if (gridKeys.isNotEmpty()) entries.getValue("rime").add(gridKeys.toMutableList())
            if (coloredT9) {
                val config = getLayoutAuxBarConfig("rime")!!
                val t9 = getLayoutAuxBarT9Config("rime").copy(textColor = 0xff123456.toInt())
                setLayoutAuxBarConfig("rime", config.copy(t9 = t9))
            }
        }.exportCurrentJsonCompact()
        file.parentFile!!.mkdirs(); file.writeText(fixture)
        var activity: TextKeyboardLayoutEditorActivity? = null
        try {
            onMain { prefs.setValue(profile) }
            activity = instrumentation.startActivitySync(Intent(context, TextKeyboardLayoutEditorActivity::class.java)
                .putExtra(TextKeyboardLayoutEditorActivity.EXTRA_INITIAL_LAYOUT, "rime")
                .putExtra(TextKeyboardLayoutEditorActivity.EXTRA_INITIAL_PROFILE, profile)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as TextKeyboardLayoutEditorActivity
            val page = requireNotNull(activity)
            val deadline = SystemClock.elapsedRealtime() + 60_000
            var loaded = false
            while (!loaded && SystemClock.elapsedRealtime() < deadline) {
                onMain { loaded = field(page, "stateLoaded") == true }
                if (!loaded) SystemClock.sleep(50)
            }
            assertTrue("Editor did not load", loaded)
            val manager = field(page, "dataManager") as LayoutDataManager
            block(page, manager) // The test controls main-thread steps and can wait for real dialog layout.
            assertEquals("UI edits must not implicitly save to disk", fixture, file.readText())
        } finally {
            onMain { activity?.finish(); prefs.setValue(previous) }
            file.delete()
        }
    }

    private fun KeyboardCanvasOverlay.touch(down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        try {
            dispatchTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    private fun tapPreview(page: TextKeyboardLayoutEditorActivity, position: EditorKeyPosition, fraction: Float = 0.5f) {
        instrumentation.waitForIdleSync()
        onMain {
            val overlay = call(page, "getCanvasOverlay") as KeyboardCanvasOverlay
            val bounds = overlay.boundsProvider()
            val target = bounds.filter { it.position == position }
            assertEquals("Expected one selection for $position in $bounds", 1, target.size)
            val rect = target.single().rect
            val down = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                overlay.touch(down, action, rect.centerX(), rect.top + fraction * rect.height())
            }
            assertEquals(position, overlay.selected)
            assertEquals(position, field(page, "selectedKey"))
        }
    }

    private fun dragPreview(
        page: TextKeyboardLayoutEditorActivity,
        source: EditorKeyPosition,
        destination: (List<EditorKeyBounds>) -> PointF
    ) {
        instrumentation.waitForIdleSync()
        val timeout = ViewConfiguration.getLongPressTimeout().toLong()
        val longPress = CountDownLatch(1)
        val frame = CountDownLatch(1)
        lateinit var overlay: KeyboardCanvasOverlay
        var down = 0L
        onMain {
            overlay = call(page, "getCanvasOverlay") as KeyboardCanvasOverlay
            val rect = overlay.boundsProvider().single { it.position == source }.rect
            down = SystemClock.uptimeMillis()
            overlay.touch(down, MotionEvent.ACTION_DOWN, rect.centerX(), rect.centerY())
            // Queue behind GestureDetector's long press on the same looper.
            overlay.postDelayed({ longPress.countDown() }, timeout)
        }
        assertTrue("Preview long press timed out", longPress.await(timeout + 5_000, TimeUnit.MILLISECONDS))
        onMain {
            assertEquals(source, overlay.selected)
            val point = destination(overlay.boundsProvider())
            overlay.touch(down, MotionEvent.ACTION_MOVE, point.x, point.y)
            overlay.touch(down, MotionEvent.ACTION_UP, point.x, point.y)
            overlay.doOnPreDraw { frame.countDown() }
            overlay.postInvalidateOnAnimation()
        }
        assertTrue("Preview did not redraw after drag", frame.await(5, TimeUnit.SECONDS))
    }

    @Test fun gridAndAuxiliaryKeysKeepSeparateSelectionAndDraftState() {
        val settings = KeyboardGridSettings(2, 2)
        val keys = listOf(
            settings.keyAt(0, 0).apply {
                put("type", "AlphabetKey")
                put("main", "q")
                put("rowSpan", 2)
            },
            settings.keyAt(1, 0).apply { put("type", "ReturnKey") }
        )
        exercise(previewKeys = true, gridKeys = keys) { page, manager ->
            val gridKey = EditorKeyPosition(manager.entries.getValue("rime").lastIndex, 0)
            val auxiliary = EditorKeyPosition(AUX_BAR_KEY_ROW, 1)
            tapPreview(page, gridKey, 0.9f)
            onMain {
                val bounds = (call(page, "getCanvasOverlay") as KeyboardCanvasOverlay).boundsProvider()
                assertTrue(bounds.single { it.position == gridKey }.movable)
                assertFalse(bounds.single { it.position == auxiliary }.movable)
                assertTrue(bounds.single { it.position == EditorKeyPosition(0, 0) }.movable)
                assertEquals(2, (call(page, "selectedKeyData") as Map<*, *>)["rowSpan"])
            }
            tapPreview(page, auxiliary)
            onMain {
                val inspector = call(page, "getInspector") as ViewGroup
                inspector.descendants.filterIsInstance<EditText>().first { it.text.toString() == "y" }.setText("w")
                assertEquals("w", manager.getLayoutAuxBarT9Config("rime").keys[1]["main"])
                call(page, "cancelInlineEdit")
            }
            tapPreview(page, gridKey, 0.1f)
            onMain {
                assertEquals("q", (call(page, "selectedKeyData") as Map<*, *>)["main"])
                assertEquals("y", manager.getLayoutAuxBarT9Config("rime").keys[1]["main"])
                assertFalse(manager.hasChanges())
            }
            val enter = EditorKeyPosition(gridKey.row, 1)
            dragPreview(page, enter) { bounds ->
                val target = bounds.single { it.position == auxiliary }.rect
                PointF(target.centerX(), target.centerY())
            }
            onMain { assertFalse("Dropping on an auxiliary key changed the draft", manager.hasChanges()) }
            dragPreview(page, enter) { bounds ->
                val source = bounds.single { it.position == enter }.rect
                val tall = bounds.single { it.position == gridKey }.rect
                // The lower-right cell is empty and has no preview key of its own.
                PointF(source.centerX(), tall.top + 0.75f * tall.height())
            }
            onMain {
                val bounds = (call(page, "getCanvasOverlay") as KeyboardCanvasOverlay).boundsProvider()
                val moved = bounds.single { it.position == enter }.rect
                val tall = bounds.single { it.position == gridKey }.rect
                assertTrue(moved.centerY() > tall.centerY())
                val grid = manager.entries.getValue("rime")[gridKey.row]
                assertEquals(2, grid[0]["rowSpan"])
                assertEquals("ReturnKey", grid[1]["type"])
                assertEquals(1, grid[1]["column"])
                assertEquals(1, grid[1]["row"])
                assertEquals(listOf("x", "y"), manager.getLayoutAuxBarT9Config("rime").keys.map { it["main"] })
                assertTrue(manager.hasChanges())
                call(page, "restoreHistory", false)
                assertFalse(manager.hasChanges())
            }
        }
    }

    @Test fun overflowSelectionEditsTheProjectedKeyAndKeepsItsDraftWhenDraggedBack() {
        val settings = KeyboardGridSettings(2, 2)
        fun letter(column: Int, row: Int, label: String) = settings.keyAt(column, row).apply {
            put("type", "AlphabetKey")
            put("main", label)
        }
        val keys = listOf(letter(0, 0, "q"), letter(0, 1, "w"), letter(1, 1, "e"))
        exercise(gridKeys = keys) { page, manager ->
            val section = manager.entries.getValue("rime").lastIndex
            val first = EditorKeyPosition(section, 0)
            val second = EditorKeyPosition(section, 1)
            val displaced = EditorKeyPosition(section, 2)
            dragPreview(page, first) { bounds ->
                val target = bounds.single { it.position == second }.rect
                PointF(target.centerX(), target.centerY())
            }
            tapPreview(page, displaced)
            val frame = CountDownLatch(1)
            onMain {
                assertNotNull(field(page, "pendingGrid"))
                val inspector = call(page, "getInspector") as ViewGroup
                inspector.descendants.filterIsInstance<EditText>().first { it.text.toString() == "e" }.setText("r")
                assertEquals("r", (call(page, "selectedKeyData") as Map<*, *>)["main"])
                assertFalse((field(page, "saveMenuItem") as MenuItem).isEnabled)
                (call(page, "getCanvasOverlay") as KeyboardCanvasOverlay).doOnPreDraw { frame.countDown() }
            }
            assertTrue("Preview did not redraw after editing the key", frame.await(5, TimeUnit.SECONDS))
            tapPreview(page, second)
            dragPreview(page, displaced) { bounds ->
                val left = bounds.single { it.position == first }.rect
                PointF(left.centerX(), left.centerY() - left.height())
            }
            onMain {
                assertNull(field(page, "pendingGrid"))
                val key = manager.entries.getValue("rime")[section][displaced.key]
                assertEquals("r", key["main"])
                assertEquals(0, key["column"])
                assertEquals(0, key["row"])
                assertTrue((field(page, "saveMenuItem") as MenuItem).isEnabled)
                call(page, "restoreHistory", false)
                assertNotNull(field(page, "pendingGrid"))
                assertEquals("r", manager.entries.getValue("rime")[section][displaced.key]["main"])
                call(page, "restoreHistory", false)
                assertNotNull(field(page, "pendingGrid"))
                assertFalse((field(page, "saveMenuItem") as MenuItem).isEnabled)
                assertEquals("e", manager.entries.getValue("rime")[section][displaced.key]["main"])
            }
        }
    }

    @Test fun previewSelectsWholeSymbolStripAndIndividualKeysWithInlineProperties() = exercise(previewKeys = true) { page, manager ->
        val symbols = EditorKeyPosition(AUX_BAR_SYMBOLS_ROW, 0)
        val first = EditorKeyPosition(AUX_BAR_KEY_ROW, 0)
        val second = EditorKeyPosition(AUX_BAR_KEY_ROW, 1)
        tapPreview(page, symbols, 0.15f)
        tapPreview(page, symbols, 0.85f)
        onMain {
            assertTrue(tagged("inline_aux_bar_symbols").isShown)
            assertFalse((call(page, "getInspector") as View).isShown)
        }
        tapPreview(page, first)
        tapPreview(page, second)
        onMain {
            assertFalse(manager.hasChanges())
            val properties = call(page, "getAuxBarInspector") as View
            val inspector = call(page, "getInspector") as ViewGroup
            val parent = inspector.parent as ViewGroup
            assertTrue(properties.isShown && inspector.isShown)
            assertTrue(parent.indexOfChild(properties) < parent.indexOfChild(inspector))
            inspector.descendants.filterIsInstance<EditText>().first { it.text.toString() == "y" }.setText("w")
            select("inline_aux_bar_position", 2)
            select("inline_aux_bar_filter", 1)
            assertEquals(AuxBarPosition.Right, manager.getLayoutAuxBarConfig("rime")!!.position)
            assertEquals(CandidateFilterMode.STROKE, manager.getLayoutCandidateFilterMode("rime"))
            assertEquals(listOf("x", "w"), manager.getLayoutAuxBarT9Config("rime").keys.map { it["main"] })
            assertEquals("z", manager.getLayoutAuxBarKeys("rime").single()["main"])
            call(page, "cancelInlineEdit")
            assertFalse(manager.hasChanges())
        }
        tapPreview(page, first)
        onMain {
            (tagged("inline_aux_bar_t9") as MaterialSwitch).isChecked = false
            assertEquals("z", (call(page, "selectedKeyData") as Map<*, *>)["main"])
        }
        tapPreview(page, first)
        onMain { select("inline_aux_bar_position", 3) }
        tapPreview(page, first)
        tapPreview(page, EditorKeyPosition(0, 0))
        onMain {
            assertFalse(tagged("inline_aux_bar_position").isShown)
            call(page, "restoreHistory", false)
            assertFalse(manager.hasChanges())
            (call(page, "getViewTabs") as TabLayout).getTabAt(1)!!.select()
            val structure = call(page, "getAuxBarStructureKeys") as ViewGroup
            assertTrue(structure.isShown)
            val items = structure.children.filter { it.isClickable }.toList()
            assertEquals(3, items.size)
            val card = call(page, "getAuxBarStructureView") as ViewGroup
            val content = card.getChildAt(0) as ViewGroup
            val header = content.getChildAt(0) as ViewGroup
            val launch = captureKeyLaunch { (header.getChildAt(1) as MaterialButton).performClick() }
            assertEquals(-1, launch.getIntExtra(KeyEditorActivity.EXTRA_ROW_INDEX, Int.MIN_VALUE))
            assertFalse(launch.hasExtra(KeyEditorActivity.EXTRA_KEY_INDEX))
            items.last().performClick()
            assertEquals(second, field(page, "selectedKey"))
            assertTrue(tagged("inline_aux_bar_position").isShown)
        }
    }

    @Test fun switchingToAShorterListKeepsTheBarDraftAndCancelRestoresBothLists() =
        exercise(previewKeys = true, coloredT9 = true) { page, manager ->
        tapPreview(page, EditorKeyPosition(AUX_BAR_KEY_ROW, 1))
        onMain {
            val toggle = tagged("inline_aux_bar_t9") as MaterialSwitch
            toggle.isChecked = false
            assertTrue(toggle.isShown)
            assertFalse((call(page, "getInspector") as View).isShown)
            assertEquals("z", manager.getLayoutAuxBarKeys("rime").single()["main"])
            toggle.isChecked = true
            assertTrue(tagged("inline_aux_bar_symbols").isShown)
            assertEquals(EditorKeyPosition(AUX_BAR_SYMBOLS_ROW, 0), field(page, "selectedKey"))
            select("inline_aux_bar_position", 2)
            call(page, "cancelInlineEdit")
            assertFalse(manager.hasChanges())
        }
        tapPreview(page, EditorKeyPosition(AUX_BAR_SYMBOLS_ROW, 0))
        onMain {
            val edited = tagged("inline_aux_bar_symbols") as EditText
            assertEquals("…\n:-)", edited.text.toString())
            assertTrue(tagged(AuxBarT9SymbolsDialog.TEXT_BUTTON_TAG).isShown)
            assertTrue(tagged(AuxBarT9SymbolsDialog.BACKGROUND_BUTTON_TAG).isShown)
            assertTrue(tagged(AuxBarT9SymbolsDialog.SHADOW_BUTTON_TAG).isShown)
            page.javaClass.getDeclaredField("pendingInlineAuxBarColorEntry").apply {
                isAccessible = true
                set(page, "rime")
            }
            page.javaClass.getDeclaredField("pendingInlineAuxBarColorResult").apply {
                isAccessible = true
                set(page, ThemeColorEditorActivity.EditorResult("aux_t9_text", 0xffabcdef.toInt()))
            }
            call(page, "applyPendingInlineAuxBarColorResult")
            assertEquals(0xffabcdef.toInt(), manager.getLayoutAuxBarT9Config("rime").textColor)
            edited.setText("！\n\n……\n！")
            assertEquals(listOf("！", "……", "！"), manager.getLayoutAuxBarT9Config("rime").symbols)
            assertEquals(listOf("x", "y"), manager.getLayoutAuxBarT9Config("rime").keys.map { it["main"] })
            assertEquals(0xffabcdef.toInt(), manager.getLayoutAuxBarT9Config("rime").textColor)
            call(page, "cancelInlineEdit")
            assertEquals(0xff123456.toInt(), manager.getLayoutAuxBarT9Config("rime").textColor)
            assertFalse(manager.hasChanges())
        }
    }

    @Test fun copyingAndDeletingAnAuxiliaryKeyLeavesOrdinaryRowsAndKeysAlone() = exercise(previewKeys = true) { page, manager ->
        tapPreview(page, EditorKeyPosition(AUX_BAR_KEY_ROW, 0))
        onMain {
            call(page, "duplicateSelectedAuxBarKey")
            assertEquals(listOf("x", "x", "y"), manager.getLayoutAuxBarT9Config("rime").keys.map { it["main"] })
            assertEquals(EditorKeyPosition(AUX_BAR_KEY_ROW, 1), field(page, "selectedKey"))
            call(page, "deleteSelectedAuxBarKey")
            assertFalse(manager.hasChanges())
            call(page, "restoreHistory", false)
            assertEquals(3, manager.getLayoutAuxBarT9Config("rime").keys.size)
            assertEquals("z", manager.getLayoutAuxBarKeys("rime").single()["main"])
            assertEquals("a", manager.entries.getValue("rime").first().single()["main"])
            call(page, "restoreHistory", false)
            assertFalse(manager.hasChanges())
        }
    }

    @Test fun inlineAuxBarPositionNoneRemovesTheSelectedBar() = exercise(previewKeys = true) { page, manager ->
        tapPreview(page, EditorKeyPosition(AUX_BAR_KEY_ROW, 0))
        onMain {
            select("inline_aux_bar_position", 0)
            assertNull(manager.getLayoutAuxBarConfig("rime"))
            assertFalse((call(page, "getAuxBarInspector") as View).isShown)
            assertNull(field(page, "selectedKey"))
        }
    }

    @Test fun splitOnlyOwnerAcceptsSymbolAndColorResult() = exercise { page, manager ->
        onMain {
            val owner = "rime:schema"
            val split = "$owner:__variant__:split"
            manager.entries[split] = manager.entries.getValue("rime")
            assertFalse(manager.entries.containsKey(owner))
            manager.setLayoutAuxBarConfig(owner, AuxBarConfig(AuxBarPosition.Left, 15f, pinLastKey = true))
            val result = android.os.Bundle().apply {
                putString(AuxBarT9SymbolsDialog.PROFILE, field(page, "currentLayoutProfile") as String)
                putString(AuxBarT9SymbolsDialog.ENTRY, owner)
                putStringArrayList(AuxBarT9SymbolsDialog.SYMBOLS, arrayListOf("+"))
                putInt(AuxBarT9SymbolsDialog.TEXT_COLOR, 0)
            }
            page.javaClass.getDeclaredField("pendingAuxBarSymbolsResult").apply {
                isAccessible = true
                set(page, result)
            }
            call(page, "applyPendingAuxBarSymbolsResult")
            val saved = manager.getLayoutAuxBarT9Config(split)
            assertEquals(listOf("+"), saved.symbols)
            assertEquals(0, saved.textColor)
            assertEquals(listOf("…", ":-)"), manager.getLayoutAuxBarT9Config("rime").symbols)
        }
    }

    @Test fun togglingT9RestoresSeparateListsAndStrokeKeepsVisibleCountWithHalfSteps() = exercise { page, manager ->
        onMain { call(page, "openAuxBarDialog") }
        instrumentation.waitForIdleSync()
        onMain {
            val window = root("aux_bar_t9_switch")
            val toggle = tagged("aux_bar_t9_switch") as MaterialSwitch
            val count = tagged("aux_bar_visible_count") as SettingsSlider
            assertRow(page, symbols = true, keys = emptyList())
            assertFalse("Old list must not be copied", keyLabels(page).contains("legacy"))
            assertTrue(manager.getLayoutAuxBarT9Config("rime").keys.isEmpty())
            assertEquals(12, count.max)
            for (step in 0..12) {
                count.progress = step
                assertTrue(labels(window).contains(page.getString(
                    R.string.text_keyboard_layout_aux_bar_tab_count_value, (step + 6) / 2f)))
            }
            select("aux_bar_filter_mode", 1)
            assertEquals(View.VISIBLE, count.visibility)
            toggle.isChecked = false
            assertRow(page, symbols = false, keys = listOf("legacy"))
            assertEquals(View.GONE, count.visibility)
            toggle.isChecked = true
            assertRow(page, symbols = true, keys = emptyList())
            select("aux_bar_position", 3)
            assertFalse(toggle.isEnabled)
            assertRow(page, symbols = false, keys = listOf("legacy"))
            assertTrue(toggle.isChecked)
            button(window, android.R.id.button1)
            assertEquals(listOf("…", ":-)"), manager.getLayoutAuxBarT9Config("rime").symbols)
            assertTrue(manager.getLayoutAuxBarConfig("rime")!!.pinLastKey)
            assertEquals(CandidateFilterMode.STROKE, manager.getLayoutCandidateFilterMode("rime"))
        }
    }

    @Test fun symbolCancelIsCleanAndConfirmSurvivesParentCommitFromAnUnconfiguredBar() = exercise(false) { page, manager ->
        onMain {
            assertNull(manager.getLayoutAuxBarConfig("rime"))
            assertTrue(manager.getLayoutAuxBarKeys("rime").isEmpty())
            call(page, "openAuxBarDialog")
            select("aux_bar_position", 2)
            (tagged("aux_bar_t9_switch") as MaterialSwitch).isChecked = true
        }
        instrumentation.waitForIdleSync()
        lateinit var parent: View
        onMain {
            parent = root("aux_bar_t9_switch")
            assertRow(page, symbols = true, keys = emptyList())
            chip(page, 0).performClick()
        }
        instrumentation.waitForIdleSync()
        onMain {
            val symbols = tagged(AuxBarT9SymbolsDialog.SYMBOLS_INPUT_TAG) as EditText
            symbols.setText("not saved")
            button(symbols.rootView, android.R.id.button2)
        }
        instrumentation.waitForIdleSync()
        onMain {
            assertNull(manager.getLayoutAuxBarConfig("rime"))
            assertTrue(manager.getLayoutAuxBarKeys("rime").isEmpty())
            // Without aux_bar, the file cannot contain keys. Stage an ordinary key before confirming symbols.
            manager.setLayoutAuxBarKeys("rime", listOf(mapOf("type" to "AlphabetKey", "main" to "legacy")))
            chip(page, 0).performClick()
        }
        instrumentation.waitForIdleSync()
        onMain {
            val edited = tagged(AuxBarT9SymbolsDialog.SYMBOLS_INPUT_TAG) as EditText
            edited.setText(" … \n\n :-) \n")
            button(edited.rootView, android.R.id.button1)
        }
        instrumentation.waitForIdleSync()
        onMain {
            assertEquals(AuxBarPosition.Right, manager.getLayoutAuxBarConfig("rime")!!.position)
            assertRow(page, symbols = true, keys = emptyList())
            assertEquals(page.getString(R.string.text_keyboard_layout_aux_bar_t9_symbols_count, 2), chip(page, 0).text.toString())
            button(parent, android.R.id.button1)
            assertEquals(listOf("…", ":-)"), manager.getLayoutAuxBarT9Config("rime").symbols)
            assertEquals("legacy", manager.getLayoutAuxBarKeys("rime").single()["main"])
            assertTrue(manager.hasChanges())
        }
    }

    @Test fun compactSymbolsChipIsFirstInTheRealHorizontalFunctionKeyRow() = exercise { page, manager ->
        onMain {
            withT9Keys(manager, "one", "two")
            call(page, "openAuxBarDialog")
        }
        instrumentation.waitForIdleSync()
        onMain {
            assertRow(page, symbols = true, keys = listOf("one", "two"))
            val row = keyRow(page)
            val symbols = chip(page, 0)
            val firstKey = requireNotNull(row.findViewHolderForAdapterPosition(1)).itemView
            assertSame(row, symbols.parent)
            assertSame(row, firstKey.parent)
            assertTrue("Symbols must be wider than an ordinary short key", symbols.width > firstKey.width)
            if (row.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                assertTrue(symbols.left >= firstKey.right)
            } else {
                assertTrue(symbols.right <= firstKey.left)
            }
            assertTrue("Entries must share the same horizontal row",
                symbols.top < firstKey.bottom && firstKey.top < symbols.bottom)
            assertEquals(symbols.top, firstKey.top)
            assertEquals(symbols.bottom, firstKey.bottom)
            assertEquals(symbols.height, firstKey.height)
            val container = row.parent as ViewGroup
            val title = container.children.filterIsInstance<TextView>().first {
                it.text == page.getString(R.string.text_keyboard_layout_aux_bar_t9_keys_title)
            }
            assertTrue(title.bottom <= row.top)
            assertEquals(1, (root("aux_bar_t9_switch") as ViewGroup).descendants.count { it.tag == "aux_t9_symbols_button" })
            val before = manager.getLayoutAuxBarT9Config("rime")
            assertFalse(symbols.performLongClick())
            assertEquals(before, manager.getLayoutAuxBarT9Config("rime"))
        }
    }

    @Test fun symbolsFunctionAndPlusKeepEqualBoundsWithLongSymbolsTitleAndFontScaling() = exercise { page, manager ->
        onMain {
            withT9Keys(manager, "F")
            call(page, "openAuxBarDialog")
        }
        instrumentation.waitForIdleSync()
        onMain {
            assertRow(page, symbols = true, keys = listOf("F"))
            val row = keyRow(page)
            val symbols = chip(page, 0)
            val function = requireNotNull(row.findViewHolderForAdapterPosition(1)).itemView as TextView
            val plus = requireNotNull(row.findViewHolderForAdapterPosition(2)).itemView as TextView
            assertEquals("F", function.text.toString())
            assertEquals("+", plus.text.toString())
            assertAlignedChips(page, symbols, function, plus)
            val before = manager.getLayoutAuxBarT9Config("rime")
            val normalTextSize = symbols.textSize
            // Exercise a localized title longer than the bounded symbols chip, without changing its data.
            val longTitle = page.getString(R.string.text_keyboard_layout_aux_bar_t9_symbols_count, Int.MAX_VALUE)
                .repeat(8)
            for (fontScale in listOf(1f, 1.5f, 2f)) {
                val fontContext = page.createConfigurationContext(Configuration(page.resources.configuration).apply {
                    this.fontScale = fontScale
                })
                val textSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f,
                    fontContext.resources.displayMetrics)
                symbols.text = longTitle
                listOf(symbols, function, plus).forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizePx) }
                assertSame(symbols, chip(page, 0))
                assertSame(function, requireNotNull(row.findViewHolderForAdapterPosition(1)).itemView)
                assertSame(plus, requireNotNull(row.findViewHolderForAdapterPosition(2)).itemView)
                assertAlignedChips(page, symbols, function, plus)
                assertTrue(symbols.width >= page.dp(112))
                assertTrue(symbols.width <= page.dp(160))
                assertTrue("A long symbols title must ellipsize instead of wrapping",
                    requireNotNull(symbols.layout).getEllipsisCount(0) > 0)
                if (fontScale == 2f) assertTrue(symbols.textSize > normalTextSize)
            }
            assertEquals(before, manager.getLayoutAuxBarT9Config("rime"))
        }
    }

    @Test fun functionAndPlusClicksUseRealIndicesAndDeleteNeverTargetsSymbols() = exercise { page, manager ->
        onMain {
            withT9Keys(manager, "one", "two")
            call(page, "openAuxBarDialog")
        }
        instrumentation.waitForIdleSync()
        onMain {
            assertRow(page, symbols = true, keys = listOf("one", "two"))
            for (index in 0..1) {
                val intent = captureKeyLaunch { chip(page, index + 1).performClick() }
                assertEquals(index, intent.getIntExtra(KeyEditorActivity.EXTRA_KEY_INDEX, -1))
                @Suppress("DEPRECATION")
                val data = intent.getSerializableExtra(KeyEditorActivity.EXTRA_KEY_DATA) as Map<*, *>
                assertEquals(listOf("one", "two")[index], data["main"])
            }
            val add = captureKeyLaunch { chip(page, 3).performClick() }
            assertFalse(add.hasExtra(KeyEditorActivity.EXTRA_KEY_INDEX))
            call(page, "applyAuxBarKeyEditorResult", saveKey("three"), "rime", true)
            assertRow(page, symbols = true, keys = listOf("one", "two", "three"))
            call(page, "applyAuxBarKeyEditorResult", saveKey("edited", 1), "rime", true)
            assertRow(page, symbols = true, keys = listOf("one", "edited", "three"))
        }
        // Let the intercepted editor launches deliver their cancellation callbacks first.
        instrumentation.waitForIdleSync()
        onMain {
            assertTrue(chip(page, 1).performLongClick())
        }
        instrumentation.waitForIdleSync()
        onMain {
            val message = page.getString(R.string.text_keyboard_layout_aux_bar_keys_delete_confirm)
            val confirmation = WindowInspector.getGlobalWindowViews().single {
                it.findViewById<TextView>(android.R.id.message)?.text?.toString() == message &&
                    it.findViewById<View>(android.R.id.button1)?.isShown == true
            }
            assertTrue(button(confirmation, android.R.id.button1))
        }
        instrumentation.waitForIdleSync()
        onMain {
            assertEquals(listOf("edited", "three"), manager.getLayoutAuxBarT9Config("rime").keys.map { it["main"] })
            assertRow(page, symbols = true, keys = listOf("edited", "three"))
            assertEquals(listOf("…", ":-)"), manager.getLayoutAuxBarT9Config("rime").symbols)
            assertEquals("legacy", manager.getLayoutAuxBarKeys("rime").single()["main"])
            val first = captureKeyLaunch { chip(page, 1).performClick() }
            assertEquals(0, first.getIntExtra(KeyEditorActivity.EXTRA_KEY_INDEX, -1))
            (tagged("aux_bar_t9_switch") as MaterialSwitch).isChecked = false
            assertRow(page, symbols = false, keys = listOf("legacy"))
            val legacy = captureKeyLaunch { chip(page, 0).performClick() }
            assertEquals(0, legacy.getIntExtra(KeyEditorActivity.EXTRA_KEY_INDEX, -1))
            assertFalse(captureKeyLaunch { chip(page, 1).performClick() }.hasExtra(KeyEditorActivity.EXTRA_KEY_INDEX))
            (tagged("aux_bar_t9_switch") as MaterialSwitch).isChecked = true
            assertRow(page, symbols = true, keys = listOf("edited", "three"))
        }
    }

    @Test fun filtersAndAllBarPositionsKeepSideT9DraftAndEditHorizontalKeys() = exercise { page, manager ->
        onMain {
            withT9Keys(manager, "one")
            call(page, "openAuxBarDialog")
        }
        instrumentation.waitForIdleSync()
        onMain {
            val before = manager.getLayoutAuxBarT9Config("rime")
            val toggle = tagged("aux_bar_t9_switch") as MaterialSwitch
            for (mode in 0..1) {
                select("aux_bar_filter_mode", mode)
                for (position in listOf(1, 2, 3, 4, 5, 0, 1)) {
                    select("aux_bar_position", position)
                    val enabled = position == 1 || position == 2
                    assertTrue(toggle.isChecked)
                    assertEquals(enabled, toggle.isEnabled)
                    val horizontal = position in 3..5
                    if (horizontal) {
                        assertRow(page, symbols = false, keys = listOf("legacy"))
                        val edit = captureKeyLaunch { chip(page, 0).performClick() }
                        assertEquals(0, edit.getIntExtra(KeyEditorActivity.EXTRA_KEY_INDEX, -1))
                        val add = captureKeyLaunch { chip(page, 1).performClick() }
                        assertFalse(add.hasExtra(KeyEditorActivity.EXTRA_KEY_INDEX))
                    } else {
                        assertRow(page, symbols = true, keys = listOf("one"), enabled = enabled)
                    }
                    if (position == 0) {
                        val windows = WindowInspector.getGlobalWindowViews().toSet()
                        val launches = mutableListOf<Intent>()
                        val monitor = object : Instrumentation.ActivityMonitor() {
                            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                                if (intent.component?.className != KeyEditorActivity::class.java.name) return null
                                launches.add(Intent(intent))
                                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                            }
                        }
                        instrumentation.addMonitor(monitor)
                        try {
                            for (index in 0..2) {
                                val item = chip(page, index)
                                item.performClick() // Programmatic calls must also be guarded.
                                assertFalse(item.performLongClick())
                            }
                        } finally { instrumentation.removeMonitor(monitor) }
                        assertTrue(launches.isEmpty())
                        assertEquals(windows, WindowInspector.getGlobalWindowViews().toSet())
                    }
                    assertEquals(before, manager.getLayoutAuxBarT9Config("rime"))
                    if (enabled) {
                        toggle.isChecked = false
                        assertRow(page, symbols = false, keys = listOf("legacy"))
                        toggle.isChecked = true
                        assertRow(page, symbols = true, keys = listOf("one"))
                    }
                }
            }
        }
    }

    @Test fun savedHorizontalBarReopensWithOrdinaryKeysWithoutLosingT9() = exercise { page, manager ->
        onMain {
            withT9Keys(manager, "side")
            call(page, "openAuxBarDialog")
        }
        instrumentation.waitForIdleSync()
        onMain {
            select("aux_bar_position", 5)
            assertRow(page, symbols = false, keys = listOf("legacy"))
            assertEquals(false, field(page, "auxBarDialogT9"))
            call(page, "applyAuxBarKeyEditorResult", saveKey("added"), "rime", false)
            assertRow(page, symbols = false, keys = listOf("legacy", "added"))
            button(root("aux_bar_t9_switch"), android.R.id.button1)
            assertEquals(AuxBarPosition.AbovePreedit, manager.getLayoutAuxBarConfig("rime")!!.position)
        }
        instrumentation.waitForIdleSync()
        onMain { call(page, "openAuxBarDialog") }
        instrumentation.waitForIdleSync()
        onMain {
            assertRow(page, symbols = false, keys = listOf("legacy", "added"))
            select("aux_bar_position", 2)
            assertRow(page, symbols = true, keys = listOf("side"))
            select("aux_bar_position", 4)
            assertRow(page, symbols = false, keys = listOf("legacy", "added"))
        }
    }

    @Test fun addEditDeleteT9ResultAlwaysUsesCapturedRoleRegardlessOfSwitch() = exercise { page, manager ->
        onMain { call(page, "openAuxBarDialog") }
        instrumentation.waitForIdleSync()
        onMain {
            val parent = root("aux_bar_t9_switch")
            (tagged("aux_bar_t9_switch") as MaterialSwitch).isChecked = false
            assertRow(page, symbols = false, keys = listOf("legacy"))
            call(page, "applyAuxBarKeyEditorResult", saveKey("added"), "rime", true)
            call(page, "applyAuxBarKeyEditorResult", saveKey("edited", 0), "rime", true)
            assertEquals("edited", manager.getLayoutAuxBarT9Config("rime").keys.single()["main"])
            assertEquals("legacy", manager.getLayoutAuxBarKeys("rime").single()["main"])
            assertRow(page, symbols = false, keys = listOf("legacy"))
            (tagged("aux_bar_t9_switch") as MaterialSwitch).isChecked = true
            assertRow(page, symbols = true, keys = listOf("edited"))
            (tagged("aux_bar_t9_switch") as MaterialSwitch).isChecked = false
            call(page, "applyAuxBarKeyEditorResult", Intent()
                .putExtra(KeyEditorActivity.EXTRA_RESULT_ACTION, KeyEditorActivity.RESULT_ACTION_DELETE)
                .putExtra(KeyEditorActivity.EXTRA_KEY_INDEX, 0), "rime", true)
            assertTrue(manager.getLayoutAuxBarT9Config("rime").keys.isEmpty())
            assertRow(page, symbols = false, keys = listOf("legacy"))
            (tagged("aux_bar_t9_switch") as MaterialSwitch).isChecked = true
            assertRow(page, symbols = true, keys = emptyList())
            button(parent, android.R.id.button1)
            assertEquals(listOf("…", ":-)"), manager.getLayoutAuxBarT9Config("rime").symbols)
            assertEquals("legacy", manager.getLayoutAuxBarKeys("rime").single()["main"])
        }
    }
}
