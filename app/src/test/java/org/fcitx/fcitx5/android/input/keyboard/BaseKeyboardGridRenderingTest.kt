/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.ContextWrapper
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.data.prefs.SplitKeyboardStateManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class BaseKeyboardGridRenderingTest {
    @Test
    fun denseGridDoesNotResolveExternalFontStorageForEachLabel() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        SplitKeyboardStateManager.init(activity)
        val app = activity.application
        val original = app.baseContext
        val uiThread = Thread.currentThread()
        var storageQueries = 0
        val countingContext = object : ContextWrapper(original) {
            override fun getExternalFilesDir(type: String?): File? {
                if (Thread.currentThread() === uiThread) storageQueries++
                return super.getExternalFilesDir(type)
            }
        }
        fun buildGrid(count: Int): Int {
            val keys = List(count) { column ->
                AlphabetKey("a", "b", weight = 0.1f).also {
                    it.gridColumns = count
                    it.gridRows = 1
                    it.column = column
                    it.row = 0
                }
            }
            storageQueries = 0
            val keyboard = object : BaseKeyboard(activity, ThemePreset.PixelLight, { listOf(keys) }) {
                override fun currentLayoutSignature() = "font-storage-grid"
            }
            keyboard.setLayoutVariantOverride(LayoutVariant.Docked)
            assertEquals(count, keyboard.keyViewsForEditor(listOf(count)).size)
            return storageQueries
        }
        try {
            ReflectionHelpers.setField(app, "mBase", countingContext)
            val single = buildGrid(1)
            assertTrue("Storage probe should observe initialization", single > 0)
            val dense = buildGrid(48)
            assertTrue("Storage queries grew from $single to $dense", dense <= single)
        } finally {
            ReflectionHelpers.setField(app, "mBase", original)
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun mixedPreviewKeepsSideKeysForEveryPhysicalRowAndOneSourceIndexPerGridKey() {
        val layout = Json.parseToJsonElement("""{
            "preview": {
                "__meta__":{"aux_bar":{"position":"left","size_percent":20,"keys":[
                    {"type":"AlphabetKey","main":"x"}, {"type":"AlphabetKey","main":"y"},
                    {"type":"AlphabetKey","main":"z"}
                ]}},
                "sections":[
                    {"type":"rows","rows":[{"totalWeight":10,"keys":[
                        {"type":"AlphabetKey","main":"a"}, {"type":"AlphabetKey","main":"b","weight":2},
                        {"type":"SpaceKey","weight":"auto"}
                    ]}]},
                    {"type":"grid","columns":2,"rows":2,"rowHeights":[1,2],"keys":[
                        {"type":"ReturnKey","column":1,"row":0,"rowSpan":2,"rowHeightPercent":60},
                        {"type":"BackspaceKey","column":0,"row":0}
                    ]}
                ]
            }
        }""").jsonObject
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        SplitKeyboardStateManager.init(activity)
        try {
            TextKeyboard.withPreviewLayout(layout) {
                val ime = InputMethodEntry("preview")
                val keyboard = TextKeyboard(activity, ThemePreset.PixelLight, ime, isPreview = true)
                try {
                    activity.setContentView(keyboard)
                    keyboard.setLayoutVariantOverride(LayoutVariant.Docked)
                    keyboard.onInputMethodUpdate(ime)
                    keyboard.onAttach()
                    keyboard.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY))
                    keyboard.layout(0, 0, 600, 300)
                    val keys = keyboard.keyViewsForEditor(listOf(3, 2))
                    assertEquals(listOf(0, 1, 2), keyboard.auxBarViewsForEditor().map { it.key })
                    assertEquals(listOf(48, 96, 336), keys.filter { it.row == 0 }.map { it.view.width })
                    val grid = keys.filter { it.row == 1 }
                    assertEquals(listOf(0, 1), grid.map { it.key })
                    assertEquals(Rect(360, 120, 600, 300), editorBounds(keyboard, grid[0].view))
                    assertEquals(Rect(120, 120, 360, 180), editorBounds(keyboard, grid[1].view))
                } finally {
                    keyboard.onDetach()
                }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun strayLegacyGridColumnCountKeepsAnOrdinaryRowSplittable() {
        val key = AlphabetKey("a", "", weight = 0.1f).also { it.gridColumns = 1 }
        assertEquals(false, key.isGridKey)
        assertEquals(true, SplitRowLayoutPolicy.shouldSplit(listOf(key)))
    }

    @Test
    fun gridRowUsesBoundedMeasureSizeWithoutIntrinsicMinimum() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val definition = AlphabetKey("a", "", weight = 1f).also {
            it.gridColumns = 1
            it.gridRows = 1
        }
        val row = GridRowLayout(activity, listOf(definition)).apply {
            addView(View(activity))
        }

        row.measure(
            View.MeasureSpec.makeMeasureSpec(301, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(101, View.MeasureSpec.AT_MOST)
        )

        assertEquals(301, row.measuredWidth)
        assertEquals(101, row.measuredHeight)
    }

    @Test
    fun gridKeysUseCumulativeTracksAndKeepSourceOrder() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        SplitKeyboardStateManager.init(activity)

        fun gridKey(character: String, column: Int, row: Int, columnSpan: Int = 1, rowSpan: Int = 1): KeyDef =
            AlphabetKey(character, "", weight = 0.1f).also {
                it.gridColumns = 3
                it.gridRows = 2
                it.gridRowHeights = listOf(1f, 2f)
                it.column = column
                it.row = row
                it.columnSpan = columnSpan
                it.rowSpan = rowSpan
            }

        val rows = listOf(
            listOf(
                gridKey("a", 0, 0, columnSpan = 2),
                gridKey("b", 2, 0, rowSpan = 2),
                gridKey("c", 0, 1, columnSpan = 2)
            ),
            listOf(AlphabetKey("d", "", weight = 1f))
        )
        val keyboard = object : BaseKeyboard(activity, ThemePreset.PixelLight, { rows }) {
            override fun currentLayoutSignature() = "grid-rendering-test"
        }
        keyboard.setLayoutVariantOverride(LayoutVariant.Docked)
        activity.setContentView(keyboard)
        keyboard.measure(
            View.MeasureSpec.makeMeasureSpec(301, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY)
        )
        keyboard.layout(0, 0, 301, 300)

        val views = keyboard.keyViewsForEditor(listOf(3, 1)).sortedWith(compareBy({ it.row }, { it.key }))
        assertEquals(listOf(0, 1, 2, 0), views.map { it.key })
        val bounds = views.map { editorBounds(keyboard, it.view) }
        // The grid has two physical rows, so it receives two thirds of the keyboard height.
        assertEquals(Rect(0, 0, 201, 67), bounds[0])
        assertEquals(Rect(201, 0, 301, 200), bounds[1])
        assertEquals(Rect(0, 67, 201, 200), bounds[2])
        assertEquals(Rect(0, 200, 301, 300), bounds[3])
    }

    @Test
    fun expandedTouchAreaHandlesGridRowsWhoseOnlyKeyWasSkipped() {
        val layout = Json.parseToJsonElement("""{"preview":[
            {"type":"grid","columns":1,"rows":1,"keys":[{"type":"MacroKey","row":0,"column":0}]},
            [{"type":"SpaceKey"}]
        ]}""").jsonObject
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        SplitKeyboardStateManager.init(activity)
        val expand = AppPrefs.getInstance().keyboard.expandKeypressArea
        val previous = expand.getValue()
        try {
            expand.setValue(true)
            TextKeyboard.withPreviewLayout(layout) {
                val ime = InputMethodEntry("preview")
                val keyboard = TextKeyboard(activity, ThemePreset.PixelLight, ime, isPreview = true)
                try {
                    keyboard.setLayoutVariantOverride(LayoutVariant.Docked)
                    keyboard.onInputMethodUpdate(ime)
                    assertEquals(1, keyboard.keyViewsForEditor(listOf(0, 1)).single().row)
                } finally {
                    keyboard.onDetach()
                }
            }
        } finally {
            expand.setValue(previous)
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun malformedOptionalGridMetadataFallsBackToSafeEqualCells() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        SplitKeyboardStateManager.init(activity)

        fun malformedKey(character: String) = AlphabetKey(character, "", weight = 0.1f).also {
            it.gridColumns = 0
            it.gridRows = 0
            it.gridRowHeights = listOf(0f, Float.NaN, -2f)
            // Coordinate and span fields intentionally remain unset. These are optional fields
            // in older hand-written layouts and must not make the keyboard fail to load.
        }

        val keyboard = object : BaseKeyboard(
            activity,
            ThemePreset.PixelLight,
            { listOf(listOf(malformedKey("a"), malformedKey("b"))) }
        ) {
            override fun currentLayoutSignature() = "grid-malformed-metadata-test"
        }
        keyboard.setLayoutVariantOverride(LayoutVariant.Docked)
        activity.setContentView(keyboard)
        keyboard.measure(
            View.MeasureSpec.makeMeasureSpec(301, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY)
        )
        keyboard.layout(0, 0, 301, 100)

        val views = keyboard.keyViewsForEditor(listOf(2)).sortedBy { it.key }
        assertEquals(2, views.size)
        assertEquals(Rect(0, 0, 151, 100), editorBounds(keyboard, views[0].view))
        assertEquals(Rect(151, 0, 301, 100), editorBounds(keyboard, views[1].view))
    }

    @Test
    fun gridKeepsAdjacentTrackEdgesAndLeavesEmptyCellUntargeted() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        SplitKeyboardStateManager.init(activity)

        fun gridKey(character: String, column: Int, row: Int) = AlphabetKey(character, "", weight = 0.1f).also {
            it.gridColumns = 3
            it.gridRows = 3
            it.column = column
            it.row = row
        }

        val keyboard = object : BaseKeyboard(
            activity,
            ThemePreset.PixelLight,
            {
                listOf(
                    listOf(
                        gridKey("a", 0, 0),
                        gridKey("b", 0, 1),
                        gridKey("c", 0, 2)
                    )
                )
            }
        ) {
            override fun currentLayoutSignature() = "grid-track-and-hit-test"
        }
        keyboard.setLayoutVariantOverride(LayoutVariant.Docked)
        activity.setContentView(keyboard)
        keyboard.measure(
            View.MeasureSpec.makeMeasureSpec(301, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(301, View.MeasureSpec.EXACTLY)
        )
        keyboard.layout(0, 0, 301, 301)

        val views = keyboard.keyViewsForEditor(listOf(3)).sortedBy { it.key }
        assertEquals(Rect(0, 0, 100, 100), editorBounds(keyboard, views[0].view))
        assertEquals(Rect(0, 100, 100, 201), editorBounds(keyboard, views[1].view))
        assertEquals(Rect(0, 201, 100, 301), editorBounds(keyboard, views[2].view))

        val findTarget = BaseKeyboard::class.java.getDeclaredMethod(
            "findTargetChild",
            Float::class.javaPrimitiveType,
            Float::class.javaPrimitiveType
        ).apply { isAccessible = true }
        // Column 1 is an explicit empty cell. No neighbouring key may claim its bounds.
        assertNull(findTarget.invoke(keyboard, 150f, 50f))
        assertSame(views[0].view, findTarget.invoke(keyboard, 50f, 50f))
        assertSame(views[1].view, findTarget.invoke(keyboard, 50f, 150f))
        assertSame(views[2].view, findTarget.invoke(keyboard, 50f, 250f))
        // Hit testing keeps MotionEvent's fractional coordinate in the half-open track. Rounding
        // 99.75 to 100 would incorrectly move this point into the empty adjacent column or row.
        assertSame(views[0].view, findTarget.invoke(keyboard, 99.75f, 50f))
        assertSame(views[0].view, findTarget.invoke(keyboard, 50f, 99.75f))

        val findTouchTarget = BaseKeyboard::class.java.getDeclaredMethod(
            "findTouchTarget",
            MotionEvent::class.java,
            Int::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val event = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 99.75f, 50f, 1)
        try {
            val target = findTouchTarget.invoke(keyboard, event, 0)
            val targetView = target?.let {
                target.javaClass.getDeclaredField("view").apply { isAccessible = true }.get(it)
            }
            assertSame(views[0].view, targetView)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun splitVariantKeepsExplicitGridInOneRowContainer() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        SplitKeyboardStateManager.init(activity)

        val key = AlphabetKey("a", "", weight = 0.1f).also {
            it.gridColumns = 2
            it.gridRows = 1
            it.column = 0
            it.row = 0
        }
        val other = AlphabetKey("b", "", weight = 0.1f).also {
            it.gridColumns = 2
            it.gridRows = 1
            it.column = 1
            it.row = 0
        }
        val keyboard = object : BaseKeyboard(activity, ThemePreset.PixelLight, { listOf(listOf(key, other)) }) {
            override fun currentLayoutSignature() = "grid-split-integrity-test"
        }
        keyboard.setLayoutVariantOverride(LayoutVariant.Split)
        activity.setContentView(keyboard)
        keyboard.measure(
            View.MeasureSpec.makeMeasureSpec(301, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY)
        )
        keyboard.layout(0, 0, 301, 100)

        val views = keyboard.keyViewsForEditor(listOf(2)).sortedBy { it.key }
        assertEquals(2, views.size)
        assertSame(views[0].view.parent, views[1].view.parent)
        assertEquals(GridRowLayout::class.java, views[0].view.parent?.javaClass)
    }

    private fun editorBounds(keyboard: BaseKeyboard, view: View): Rect =
        Rect(0, 0, view.width, view.height).also { keyboard.offsetDescendantRectToMyCoords(view, it) }
}
