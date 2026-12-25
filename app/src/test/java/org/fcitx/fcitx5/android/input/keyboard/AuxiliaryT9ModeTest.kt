/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.AuxBarAction
import org.fcitx.fcitx5.android.core.CandidateTabActionContext
import org.fcitx.fcitx5.android.core.CandidateTabActionTarget
import org.fcitx.fcitx5.android.core.StrokeActionContext
import org.fcitx.fcitx5.android.core.StrokeActionTarget
import org.fcitx.fcitx5.android.core.StrokeFilterState
import org.fcitx.fcitx5.android.core.StrokeOperation
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.SplitKeyboardStateManager
import org.fcitx.fcitx5.android.data.theme.IconTheme
import org.fcitx.fcitx5.android.data.theme.IconThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.data.theme.ThemeSurface
import org.fcitx.fcitx5.android.data.theme.ThemeSurfaceImage
import org.fcitx.fcitx5.android.data.theme.surfaceDrawable
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.time.Duration

/** Real activity/ViewRoot/RecyclerView regressions; no replacement Android or adapter stubs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class AuxiliaryT9ModeTest {
    private val sides = listOf(AuxBarPosition.Left, AuxBarPosition.Right)
    private val keyCounts = listOf(0, 1, 4, 5, 9)

    private fun customKeys(count: Int, longPress: Boolean = false): List<KeyDef> =
        List(count) { index ->
            val text = ('a'.code + index).toChar().toString()
            val base = AlphabetKey(text, "!", popup = emptyArray())
            if (!longPress) base else KeyDef(base.appearance, setOf(
                KeyDef.Behavior.Press(KeyAction.FcitxKeyAction(text)),
                KeyDef.Behavior.LongPress(KeyAction.FcitxKeyAction("hold-$index"))
            ))
        }

    private fun withKeyboard(
        position: AuxBarPosition,
        keys: List<KeyDef>,
        pin: Boolean = true,
        visibleCount: Float = 6.5f,
        filterMode: CandidateFilterMode = CandidateFilterMode.PINYIN,
        symbols: List<String> = List(15) { if (it == 0) "整行符号……" else "符号$it" },
        backgroundColor: Int? = null,
        backgroundColorRef: String? = null,
        textColor: Int? = null,
        textColorRef: String? = null,
        shadowColor: Int? = null,
        shadowColorRef: String? = null,
        block: (BaseKeyboard) -> Unit
    ) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val split = AppPrefs.getInstance().keyboard.splitKeyboardEnabled
        val oldSplit = split.getValue()
        val oldManager = ReflectionHelpers.getStaticField<SplitKeyboardStateManager?>(
            SplitKeyboardStateManager::class.java, "instance"
        )
        val border = ThemeManager.prefs.keyBorder
        val stroke = ThemeManager.prefs.keyBorderStroke
        val oldBorder = border.getValue()
        val oldStroke = stroke.getValue()
        try {
            ReflectionHelpers.setStaticField(SplitKeyboardStateManager::class.java, "instance", null)
            SplitKeyboardStateManager.init(RuntimeEnvironment.getApplication())
            split.setValue(false)
            // A visible border makes per-item backgrounds observable in the legacy control.
            border.setValue(true)
            stroke.setValue(false)
            val rows = List(4) { listOf(AlphabetKey("q", "!", popup = emptyArray())) }
            val keyboard = object : BaseKeyboard(activity.get(), ThemePreset.PixelLight,
                { rows }, { AuxBarConfig(position, 15f, visibleCount, pin, filterMode,
                    t9 = AuxBarT9Config(symbols = symbols, backgroundColor = backgroundColor,
                        backgroundColorRef = backgroundColorRef, textColor = textColor,
                        textColorRef = textColorRef, shadowColor = shadowColor, shadowColorRef = shadowColorRef)) }, { keys }) {
                override fun currentLayoutSignature() = "auxiliary-t9-mode-regression"
            }
            val host = FrameLayout(activity.get())
            host.addView(keyboard, FrameLayout.LayoutParams(500, 400))
            activity.get().setContentView(host)
            keyboard.setViewTreeLifecycleOwner(activity.get())
            try {
                layout(keyboard)
                block(keyboard)
            } finally {
                keyboard.onDetach()
            }
        } finally {
            border.setValue(oldBorder)
            stroke.setValue(oldStroke)
            split.setValue(oldSplit)
            ReflectionHelpers.setStaticField(SplitKeyboardStateManager::class.java, "instance", oldManager)
            activity.get().finish()
            activity.pause().stop().destroy()
        }
    }

    private fun settle() = shadowOf(Looper.getMainLooper()).idle()
    private fun tick(millis: Long) =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    private fun layout(keyboard: BaseKeyboard, height: Int = 400, width: Int = 500) {
        // Use ViewRootImpl's real layout requests: repeated manual layout with the same
        // bounds can leave RecyclerView adapter updates pending behind View's cache.
        keyboard.layoutParams = FrameLayout.LayoutParams(width, height)
        settle()
        assertEquals(width, keyboard.width)
        assertEquals(height, keyboard.height)
        val rv = recycler(keyboard)
        if (rv.visibility == View.VISIBLE) {
            assertFalse("RecyclerView must finish adapter/layout work", rv.hasPendingAdapterUpdates())
        }
    }

    private fun recycler(keyboard: BaseKeyboard): RecyclerView =
        ReflectionHelpers.getField(keyboard, "auxBarScrollableRv")
    private fun holder(keyboard: BaseKeyboard): LinearLayout =
        ReflectionHelpers.getField(keyboard, "auxBarLastKeyHolder")
    private fun legacy(keyboard: BaseKeyboard): LinearLayout =
        ReflectionHelpers.getField(keyboard, "auxBarScrollableContainer")

    private fun keysIn(view: View): List<KeyView> = when (view) {
        is KeyView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { keysIn(view.getChildAt(it)) }
        else -> emptyList()
    }
    private fun appearance(key: KeyView): View = ReflectionHelpers.getField(key, "appearanceView")
    private fun rectIn(keyboard: BaseKeyboard, view: View): Rect =
        Rect(0, 0, view.width, view.height).also { keyboard.offsetDescendantRectToMyCoords(view, it) }

    private fun edgeDecoration(rv: RecyclerView): RecyclerView.ItemDecoration =
        (0 until rv.itemDecorationCount).map(rv::getItemDecorationAt)
            .filter { it.javaClass.simpleName == "EdgeScrollBarDecoration" }.single()

    private fun visibleItems(rv: RecyclerView): List<View> =
        (0 until rv.childCount).map(rv::getChildAt).filter {
            it.bottom > rv.paddingTop && it.top < rv.height - rv.paddingBottom
        }.sortedBy { it.top }

    private fun reveal(keyboard: BaseKeyboard, index: Int): View {
        val rv = recycler(keyboard)
        rv.stopScroll()
        (rv.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(index, 0)
        settle()
        return requireNotNull(rv.findViewHolderForAdapterPosition(index)) {
            "Adapter position $index must be reachable in the actual RecyclerView"
        }.itemView.also {
            assertTrue(it.width > 0 && it.height > 0)
            assertTrue(it.top >= rv.paddingTop && it.bottom <= rv.height - rv.paddingBottom)
        }
    }

    private fun touch(keyboard: BaseKeyboard, down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        try { assertTrue("Keyboard must dispatch the real touch stream", keyboard.dispatchTouchEvent(event)) }
        finally { event.recycle() }
    }

    private fun tap(keyboard: BaseKeyboard, view: View) {
        val hit = rectIn(keyboard, view)
        assertFalse(hit.isEmpty)
        val down = SystemClock.uptimeMillis()
        touch(keyboard, down, MotionEvent.ACTION_DOWN, hit.exactCenterX(), hit.exactCenterY())
        tick(20)
        touch(keyboard, down, MotionEvent.ACTION_UP, hit.exactCenterX(), hit.exactCenterY())
        settle()
    }

    private fun tabs(keyboard: BaseKeyboard, count: Int) {
        keyboard.updateAuxBarActions((1..count).map { AuxBarAction(it, "tab$it") })
        settle()
    }

    private fun assertKey(key: KeyView, def: KeyDef, originalIndex: Int) {
        assertSame("Keep the original definition, not a truncated/reindexed key", def.appearance, key.def)
        assertEquals("text/aux/${originalIndex + 1}", key.themeKeyAddress)
    }

    @Test fun originalSwitchResourceNowSaysT9Mode() {
        assertEquals("T9模式", RuntimeEnvironment.getApplication().getString(
            R.string.text_keyboard_layout_aux_bar_pin_last_key))
    }

    private fun fixedKeys(keyboard: BaseKeyboard): List<KeyView> =
        (0 until holder(keyboard).childCount).map { index ->
            val item = holder(keyboard).getChildAt(index)
            assertTrue(item is FrameLayout)
            (item.tag as KeyView).also { assertSame(it, keysIn(item).single()) }
        }

    private fun assertFunctions(keyboard: BaseKeyboard, defs: List<KeyDef>) {
        val fixed = holder(keyboard)
        assertEquals(defs.size, fixed.childCount)
        assertEquals(if (defs.isEmpty()) View.GONE else View.VISIBLE, fixed.visibility)
        fixedKeys(keyboard).forEachIndexed { index, key ->
            assertKey(key, defs[index], index)
            assertFalse("Every function key keeps an independent surface", key.usesSharedAuxBarBackground)
            assertNotNull(appearance(key).background)
        }
        val actualDefs = ReflectionHelpers.getField<List<KeyDef>>(keyboard, "auxBarLastKeyDefs")
        defs.forEachIndexed { index, def -> assertSame(def, actualDefs[index]) }
        if (defs.isNotEmpty()) {
            assertEquals(keyboard.height, rectIn(keyboard, fixed).bottom)
            assertTrue(fixed.height <= keyboard.height / 2)
            assertArrayEquals(AuxBarT9Layout.functionKeyHeights(keyboard.height, 4,
                defs.map { it.rowHeightPercent }, 25f),
                IntArray(fixed.childCount) { fixed.getChildAt(it).height })
        }
    }

    private fun assertSymbolAdapter(keyboard: BaseKeyboard, count: Int = 15) {
        val rv = recycler(keyboard)
        assertSame(ReflectionHelpers.getField<AuxBarSymbolAdapter>(keyboard, "auxBarSymbolAdapter"), rv.adapter)
        assertEquals(count, rv.adapter!!.itemCount)
        assertEquals(if (count == 0) View.GONE else View.VISIBLE, rv.visibility)
        assertEquals(View.GONE, legacy(keyboard).visibility)
        visibleItems(rv).forEach { assertTrue("Symbols are not key definitions", keysIn(it).isEmpty()) }
    }

    @Test fun idleKeepsIndependentSymbolsAndEveryFunctionKeyOnBothSides() {
        for (side in sides) for (count in keyCounts) {
            val custom = customKeys(count)
            withKeyboard(side, custom) { keyboard ->
                assertSymbolAdapter(keyboard)
                assertFunctions(keyboard, custom)
                val rv = recycler(keyboard)
                edgeDecoration(rv)
                assertNotNull(rv.background)
                assertTrue(rv.canScrollVertically(1))
                if (count > 0) assertTrue(rectIn(keyboard, rv).bottom <= rectIn(keyboard, holder(keyboard)).top)
                assertEquals(if (count == 1) 100 else if (count > 1) 200 else 0, holder(keyboard).height)
                val calls = mutableListOf<KeyAction>()
                keyboard.keyActionListener = KeyActionListener { action, _ -> calls += action }
                fixedKeys(keyboard).forEach { tap(keyboard, it) }
                assertEquals(('a' until ('a'.code + count).toChar()).map(Char::toString),
                    calls.map { (it as KeyAction.FcitxKeyAction).act })
            }
        }
    }

    @Test fun scrollingSymbolsCommitsTheCompleteRowAndNeverMovesAnyFunctionKey() {
        val symbols = listOf("……", "多字符整行", "“”") + List(15) { "符号$it" }
        for (side in sides) {
            val custom = customKeys(9)
            withKeyboard(side, custom, symbols = symbols) { keyboard ->
                val rv = recycler(keyboard)
                val original = (0 until holder(keyboard).childCount).map { holder(keyboard).getChildAt(it) }
                val bounds = original.map { rectIn(keyboard, it) }
                val defs = ReflectionHelpers.getField<List<KeyDef>>(keyboard, "auxBarLastKeyDefs")
                val calls = mutableListOf<KeyAction>()
                val sources = mutableListOf<KeyActionListener.Source>()
                keyboard.keyActionListener = KeyActionListener { action, source -> calls += action; sources += source }
                symbols.indices.forEach { index ->
                    tap(keyboard, reveal(keyboard, index))
                    original.forEachIndexed { i, item ->
                        assertSame(item, holder(keyboard).getChildAt(i))
                        assertEquals(bounds[i], rectIn(keyboard, item))
                    }
                    assertSame(defs, ReflectionHelpers.getField<List<KeyDef>>(keyboard, "auxBarLastKeyDefs"))
                }
                assertEquals(symbols, calls.map { (it as KeyAction.CommitAction).text })
                assertTrue(sources.all { it == KeyActionListener.Source.Keyboard })
                assertTrue(rv.computeVerticalScrollOffset() > 0)
            }
        }
    }

    @Test fun wanxiangCommandsKeepSymbolsUntilOrdinaryFilteringResumes() {
        for (side in sides) for (mode in listOf(CandidateFilterMode.PINYIN, CandidateFilterMode.STROKE)) {
            withKeyboard(side, customKeys(1), filterMode = mode) { keyboard ->
                val rv = recycler(keyboard)
                val state = StrokeFilterState(available = true, context = StrokeActionContext(72, 3))
                keyboard.updateStrokeFilter(state, hasPreedit = true)
                tabs(keyboard, 4)
                assertTrue(rv.adapter is AuxBarAdapter)
                keyboard.updateStrokeFilter(state, hasPreedit = true, wanxiangSymbolMode = true)
                settle()
                assertSymbolAdapter(keyboard)
                assertFalse(keyboard.showsStrokeControls)
                keyboard.updateStrokeFilter(state.copy(sequence = "1"), true, wanxiangSymbolMode = true)
                settle()
                assertTrue(keyboard.showsStrokeControls)
                assertTrue(rv.adapter is AuxBarAdapter)
                assertEquals(5, rv.adapter!!.itemCount)
                keyboard.updateStrokeFilter(state, true, wanxiangSymbolMode = true)
                settle()
                assertSymbolAdapter(keyboard)
                keyboard.updateAuxBarActions((1..6).map { AuxBarAction(it, "tab$it") })
                settle()
                assertSymbolAdapter(keyboard)
                keyboard.updateStrokeFilter(state, hasPreedit = true, wanxiangSymbolMode = false)
                settle()
                assertTrue(rv.adapter is AuxBarAdapter)
                assertEquals(if (mode == CandidateFilterMode.STROKE) 5 else 6, rv.adapter!!.itemCount)
            }
        }
    }

    @Test fun t9ListDoesNotPaintAFocusRectangleWhenReturningToSymbols() {
        for (side in sides) withKeyboard(side, customKeys(1)) { keyboard ->
            val rv = recycler(keyboard)
            assertFalse(rv.getDefaultFocusHighlightEnabled())
            tabs(keyboard, 12)
            tabs(keyboard, 0)
            assertSame(rv, recycler(keyboard))
            assertFalse(rv.getDefaultFocusHighlightEnabled())
            assertSymbolAdapter(keyboard)
        }
    }

    @Test fun onlySingleOperatorsOfferACalculatorKeyAndKeepTheirOriginalLiteral() {
        val symbols = listOf("+", "×", "÷", "V", "……", "++")
        withKeyboard(sides.first(), customKeys(1), symbols = symbols) { keyboard ->
            val calls = mutableListOf<KeyAction.CommitAction>()
            keyboard.keyActionListener = KeyActionListener { action, _ -> calls += action as KeyAction.CommitAction }
            symbols.indices.forEach { tap(keyboard, reveal(keyboard, it)) }
            assertEquals(symbols, calls.map { it.text })
            assertEquals(listOf('+', '*', '/', null, null, null), calls.map { it.calculatorKey })
        }
    }

    @Test fun symbolsAndSyllablesShareRecyclerSurfaceAndScrollbarButNotFunctionKeys() {
        for (side in sides) withKeyboard(side, customKeys(9)) { keyboard ->
            val rv = recycler(keyboard)
            val decoration = edgeDecoration(rv)
            val symbolAdapter = rv.adapter
            val fixed = fixedKeys(keyboard)
            visibleItems(rv).forEach { assertNull(it.background) }
            tabs(keyboard, 12)
            assertSame(rv, recycler(keyboard))
            assertSame(decoration, edgeDecoration(rv))
            assertTrue(rv.adapter is AuxBarAdapter)
            assertEquals(12, rv.adapter!!.itemCount)
            assertNotNull(rv.background)
            visibleItems(rv).forEach { assertNull(it.background) }
            tabs(keyboard, 0)
            assertSymbolAdapter(keyboard)
            assertSame(symbolAdapter, rv.adapter)
            assertSame(decoration, edgeDecoration(rv))
            fixed.forEachIndexed { index, key -> assertSame(key, fixedKeys(keyboard)[index]) }
        }
    }

    private fun assertMergedContentClip(rv: RecyclerView, h: Int, v: Int, radius: Float) {
        assertTrue(rv is AuxBarRecyclerView)
        assertTrue(ReflectionHelpers.getField<Boolean>(rv, "contentClipEnabled"))
        assertEquals(RectF(h.toFloat(), v.toFloat(), (rv.width - h).toFloat(), (rv.height - v).toFloat()),
            ReflectionHelpers.getField<RectF>(rv, "contentBounds"))
        assertEquals(radius, ReflectionHelpers.getField<Float>(rv, "contentRadius"), 0f)
        assertEquals(0, rv.paddingLeft)
        assertEquals(0, rv.paddingTop)
        assertEquals(0, rv.paddingRight)
        assertEquals(0, rv.paddingBottom)
    }

    @Test fun mergedContentClipFollowsBothListsThemeMarginsAndResizeWithoutMovingFunctionKeys() {
        val prefs = ThemeManager.prefs
        val h = prefs.keyHorizontalMargin
        val v = prefs.keyVerticalMargin
        val r = prefs.auxBarRadius
        val old = Triple(h.getValue(), v.getValue(), r.getValue())
        try {
            h.setValue(4); v.setValue(6); r.setValue(18)
            for (side in sides) withKeyboard(side, customKeys(2), backgroundColor = 0) { keyboard ->
                val rv = recycler(keyboard)
                val fixed = fixedKeys(keyboard)
                val density = keyboard.resources.displayMetrics.density
                fun px(value: Int) = (value * density).toInt()
                for ((marginH, marginV, corner) in listOf(Triple(4, 6, 18), Triple(7, 10, 24))) {
                    h.setValue(marginH); v.setValue(marginV); r.setValue(corner)
                    keyboard.updateTheme(ThemePreset.PixelDark)
                    settle()
                    for (encoded in listOf(false, true, false)) {
                        tabs(keyboard, if (encoded) 15 else 0)
                        assertSame(rv, recycler(keyboard))
                        for (height in listOf(400, 333)) {
                            layout(keyboard, height)
                            assertMergedContentClip(rv, px(marginH), px(marginV), corner * density)
                            val bounds = fixed.map { rectIn(keyboard, it) }
                            rv.scrollBy(0, 19)
                            settle()
                            assertMergedContentClip(rv, px(marginH), px(marginV), corner * density)
                            val heights = AuxBarT9Layout.itemHeights(rv.height, rv.adapter!!.itemCount, 6.5f)
                            visibleItems(rv).forEach { item ->
                                assertEquals(heights[rv.getChildAdapterPosition(item)], item.height)
                            }
                            fixed.forEachIndexed { index, key ->
                                assertSame(key, fixedKeys(keyboard)[index])
                                assertEquals(bounds[index], rectIn(keyboard, key))
                            }
                        }
                    }
                }
                h.setValue(4); v.setValue(6); r.setValue(18)
            }
        } finally {
            h.setValue(old.first); v.setValue(old.second); r.setValue(old.third)
        }
    }

    @Test fun ordinaryAuxiliaryModesNeverAcquireTheMergedContentClip() {
        for (position in listOf(AuxBarPosition.Left, AuxBarPosition.Right,
            AuxBarPosition.Top, AuxBarPosition.Bottom)) {
            withKeyboard(position, customKeys(1), pin = false) { keyboard ->
                val rv = recycler(keyboard)
                for (count in listOf(0, 12, 0)) {
                    tabs(keyboard, count)
                    keyboard.updateTheme(ThemePreset.PixelDark)
                    settle()
                    assertFalse(ReflectionHelpers.getField<Boolean>(rv, "contentClipEnabled"))
                }
            }
        }
    }

    @Test fun horizontalFallbackFirstLayoutAndResizeStaySettled() {
        for (position in listOf(AuxBarPosition.Top, AuxBarPosition.Bottom)) {
            for (count in listOf(1, 3)) {
                withKeyboard(position, customKeys(count), pin = false) { keyboard ->
                    val rv = recycler(keyboard)
                    val fallback = requireNotNull(rv.adapter)
                    fun assertSettledWidths() {
                        assertSame(fallback, rv.adapter)
                        assertEquals(count, fallback.itemCount)
                        assertEquals(View.VISIBLE, rv.visibility)
                        assertTrue("Horizontal viewport must be measured", rv.width > 0 && rv.height > 0)
                        assertFalse("Width refresh must finish without an external RV layout request",
                            rv.hasPendingAdapterUpdates())
                        assertFalse(ReflectionHelpers.getField<Boolean>(rv, "contentClipEnabled"))
                        val expectedWidth = (rv.width - rv.paddingLeft - rv.paddingRight) / count
                        assertTrue(expectedWidth > 0)
                        assertEquals(count, rv.childCount)
                        for (index in 0 until count) {
                            val item = requireNotNull(rv.findViewHolderForAdapterPosition(index)).itemView
                            assertEquals(expectedWidth, item.layoutParams.width)
                            assertEquals(expectedWidth, item.measuredWidth)
                            assertEquals(expectedWidth, item.width)
                        }
                    }
                    // Check the initial settled layout without an extra RV requestLayout().
                    assertSettledWidths()
                    for (width in listOf(333, 641, 500)) {
                        layout(keyboard, width = width)
                        assertSettledWidths()
                        tick(160)
                        assertSettledWidths()
                    }
                    tabs(keyboard, 12)
                    tabs(keyboard, 0)
                    assertSettledWidths()
                    keyboard.updateTheme(ThemePreset.PixelDark)
                    settle()
                    assertSettledWidths()
                }
            }
        }
    }

    @Test fun explicitMergedColorAndAlphaSurviveModeAndThemeUpdates() {
        val stroke = ThemeManager.prefs.keyBorderStroke
        val oldStroke = stroke.getValue()
        try {
            for (side in sides) for (color in listOf(0, 0x40123456, 0xff2468ac.toInt())) {
                withKeyboard(side, customKeys(2), backgroundColor = color) { keyboard ->
                    for (bordered in listOf(false, true)) {
                        stroke.setValue(bordered)
                        for (encoded in listOf(false, true, false)) {
                            tabs(keyboard, if (encoded) 12 else 0)
                            keyboard.updateTheme(ThemePreset.PixelLight)
                            settle()
                            val bg = recycler(keyboard).background
                            assertTrue("Explicit color must bypass theme surfaces and opaque shadow layers",
                                bg is android.graphics.drawable.InsetDrawable)
                            val fill = (bg as android.graphics.drawable.InsetDrawable).drawable
                                as android.graphics.drawable.GradientDrawable
                            assertEquals(color, fill.color!!.defaultColor)
                            fixedKeys(keyboard).forEach { assertFalse(it.usesSharedAuxBarBackground) }
                        }
                    }
                }
            }
        } finally { stroke.setValue(oldStroke) }
    }

    @Test fun themeReferenceTracksUpdatesAndTransparentZeroWithoutRecoloringFunctions() {
        val transparent = ThemePreset.PixelDark.copy(keyBackgroundColor = 0)
        for (side in sides) {
            val custom = customKeys(2)
            withKeyboard(side, custom, backgroundColor = 0xff123456.toInt(),
                backgroundColorRef = "theme:keyBackgroundColor") { keyboard ->
                val fixed = fixedKeys(keyboard)
                for (theme in listOf(ThemePreset.PixelLight, transparent, ThemePreset.PixelLight)) {
                    keyboard.updateTheme(theme)
                    settle()
                    for (count in listOf(0, 12, 0)) {
                        tabs(keyboard, count)
                        val background = recycler(keyboard).background
                        assertTrue(background is InsetDrawable)
                        val fill = (background as InsetDrawable).drawable as GradientDrawable
                        assertEquals("Resolve against the current theme, even when its color is 0",
                            theme.keyBackgroundColor, fill.color!!.defaultColor)
                        assertFunctions(keyboard, custom)
                        fixed.forEachIndexed { i, key -> assertSame(key, fixedKeys(keyboard)[i]) }
                    }
                }
            }
        }
    }

    @Test fun invalidReferencesKeepStaticFallbackIncludingTransparentZero() {
        for (ref in listOf("theme:missing", "missing_android_color")) {
            for (color in listOf(0, 0x40123456)) {
                withKeyboard(AuxBarPosition.Left, customKeys(1), backgroundColor = color,
                    backgroundColorRef = ref) { keyboard ->
                    for (theme in listOf(ThemePreset.PixelLight, ThemePreset.PixelDark)) {
                        keyboard.updateTheme(theme)
                        settle()
                        for (count in listOf(0, 12, 0)) {
                            tabs(keyboard, count)
                            val background = recycler(keyboard).background
                            assertTrue("Invalid references must retain the explicit static surface", background is InsetDrawable)
                            val fill = (background as InsetDrawable).drawable as GradientDrawable
                            assertEquals(color, fill.color!!.defaultColor)
                        }
                    }
                }
            }
        }
    }

    @Test fun monetReferenceUsesSystemColorOrStaticFallbackOnOlderSdk() {
        val context = RuntimeEnvironment.getApplication()
        val ref = "system_accent1_500"
        val resourceId = context.resources.getIdentifier(ref, "color", "android")
        if (android.os.Build.VERSION.SDK_INT >= 31) assertNotEquals(0, resourceId)
        else assertEquals(0, resourceId)
        val fallback = 0x40123456
        val expected = if (resourceId == 0) fallback else context.getColor(resourceId)
        withKeyboard(AuxBarPosition.Right, customKeys(1), backgroundColor = fallback,
            backgroundColorRef = ref) { keyboard ->
            for (theme in listOf(ThemePreset.PixelLight, ThemePreset.PixelDark)) {
                keyboard.updateTheme(theme)
                settle()
                for (count in listOf(0, 12, 0)) {
                    tabs(keyboard, count)
                    val background = recycler(keyboard).background
                    assertTrue(background is InsetDrawable)
                    val fill = (background as InsetDrawable).drawable as GradientDrawable
                    assertEquals(expected, fill.color!!.defaultColor)
                }
            }
        }
    }

    @Test
    @Config(sdk = [35])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun unresolvedOrUnsetReferencesKeepOriginalThemeSurfaceFallback() {
        val file = File.createTempFile("t9-surface-", ".9.png", RuntimeEnvironment.getApplication().cacheDir)
        val markers = Bitmap.createBitmap(5, 5, Bitmap.Config.ARGB_8888)
        try {
            for (y in 1..3) for (x in 1..3) markers.setPixel(x, y, Color.CYAN)
            markers.setPixel(2, 0, Color.BLACK)
            markers.setPixel(0, 2, Color.BLACK)
            file.outputStream().use { assertTrue(markers.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            assertTrue(ThemeSurfaceImage.isNinePatch(file.path))
            val base = ThemePreset.PixelLight.deriveCustomNoBackground("t9-ref-fallback")
            for (ref in listOf(null, "theme:missing", "missing_android_color")) {
                withKeyboard(AuxBarPosition.Left, customKeys(1), backgroundColorRef = ref) { keyboard ->
                    for (surface in listOf(ThemeSurface.FUNCTION, ThemeSurface.KEY)) {
                        val theme = base.copy(surfaceImages = mapOf(surface to file.path))
                        keyboard.updateTheme(theme)
                        settle()
                        for (count in listOf(0, 12, 0)) {
                            tabs(keyboard, count)
                            val background = recycler(keyboard).background
                            assertTrue(background is InsetDrawable)
                            val actual = (background as InsetDrawable).drawable
                            assertNotNull(actual)
                            assertEquals(theme.surfaceDrawable(surface)!!.javaClass, actual!!.javaClass)
                            assertFalse(actual is GradientDrawable)
                        }
                    }
                    keyboard.updateTheme(base)
                    settle()
                    assertTrue("Without a patch keep the original bordered/shadowed theme surface",
                        recycler(keyboard).background is android.graphics.drawable.LayerDrawable)
                    ThemeManager.prefs.keyBorder.setValue(false)
                    keyboard.updateTheme(base)
                    settle()
                    val fill = (recycler(keyboard).background as InsetDrawable).drawable as GradientDrawable
                    assertEquals(Color.TRANSPARENT, fill.color!!.defaultColor)
                }
            }
        } finally {
            markers.recycle()
            file.delete()
        }
    }

    @Test fun disabledT9IgnoresStoredReferenceAndStaticBackground() {
        for (side in sides) {
            val custom = customKeys(2)
            withKeyboard(side, custom, pin = false, backgroundColor = 0,
                backgroundColorRef = "theme:accentKeyBackgroundColor") { keyboard ->
                for (theme in listOf(ThemePreset.PixelLight, ThemePreset.PixelDark)) {
                    keyboard.updateTheme(theme)
                    settle()
                    for (count in listOf(0, 12, 0)) {
                        tabs(keyboard, count)
                        assertEquals(View.GONE, holder(keyboard).visibility)
                        assertNull("Stored T9 background must not leak into ordinary idle keys", legacy(keyboard).background)
                        assertNull("Stored T9 background must not leak into ordinary syllables", recycler(keyboard).background)
                        if (count == 0) {
                            keysIn(legacy(keyboard)).forEach { key ->
                                assertFalse(key.usesSharedAuxBarBackground)
                                assertNotNull(appearance(key).background)
                            }
                        } else visibleItems(recycler(keyboard)).forEach { assertNotNull(it.background) }
                    }
                }
            }
        }
    }

    private fun assertVisibleTextColor(keyboard: BaseKeyboard, expected: Int) {
        val items = visibleItems(recycler(keyboard))
        assertTrue(items.isNotEmpty())
        items.forEach { item ->
            val label = (item as ViewGroup).getChildAt(0) as android.widget.TextView
            assertEquals(expected, label.currentTextColor)
        }
    }

    @Test fun t9TextColorIncludesTransparentZeroAcrossSymbolsSyllablesAndRecycledHolders() {
        for (color in listOf(0, 0xff123456.toInt())) {
            withKeyboard(AuxBarPosition.Left, customKeys(1), textColor = color) { keyboard ->
                val function = fixedKeys(keyboard).single()
                for (theme in listOf(ThemePreset.PixelLight, ThemePreset.PixelDark)) {
                    keyboard.updateTheme(theme)
                    settle()
                    for (count in listOf(0, 15, 0)) {
                        tabs(keyboard, count)
                        assertVisibleTextColor(keyboard, color)
                        reveal(keyboard, 14)
                        assertVisibleTextColor(keyboard, color)
                        assertSame(function, fixedKeys(keyboard).single())
                        assertFalse(function.usesSharedAuxBarBackground)
                    }
                }
            }
        }
    }

    @Test fun t9TextReferenceTracksCurrentThemeAndUnknownReferenceKeepsStaticFallback() {
        for (ref in listOf("theme:accentKeyTextColor", "theme:missing")) {
            withKeyboard(AuxBarPosition.Right, customKeys(1), textColor = 0,
                textColorRef = ref) { keyboard ->
                for (theme in listOf(ThemePreset.PixelLight, ThemePreset.PixelDark)) {
                    keyboard.updateTheme(theme)
                    settle()
                    val expected = if (ref == "theme:missing") 0 else theme.accentKeyTextColor
                    for (count in listOf(0, 15, 0)) {
                        tabs(keyboard, count)
                        assertVisibleTextColor(keyboard, expected)
                    }
                }
            }
        }
    }

    @Test fun explicitShadowReferenceTracksThemeAndTransparentFillHasNoOpaqueUnderlay() {
        for (fill in listOf(0, 0x40123456, 0xff123456.toInt())) {
            withKeyboard(AuxBarPosition.Left, customKeys(1), backgroundColor = fill,
                shadowColor = Color.MAGENTA, shadowColorRef = "theme:accentKeyBackgroundColor") { keyboard ->
                for (theme in listOf(ThemePreset.PixelLight, ThemePreset.PixelDark)) {
                    keyboard.updateTheme(theme)
                    settle()
                    for (count in listOf(0, 12, 0)) {
                        tabs(keyboard, count)
                        val layers = recycler(keyboard).background as android.graphics.drawable.LayerDrawable
                        val opaque = Color.alpha(fill) == 255
                        assertEquals(if (opaque) 2 else 1, layers.numberOfLayers)
                        val surface = layers.getDrawable(if (opaque) 1 else 0) as GradientDrawable
                        assertEquals(fill, surface.color!!.defaultColor)
                        if (opaque) assertEquals(theme.accentKeyBackgroundColor,
                            (layers.getDrawable(0) as GradientDrawable).color!!.defaultColor)
                    }
                }
            }
        }
    }

    @Test fun disabledT9IgnoresTextAndShadowOverridesForOrdinarySyllables() {
        withKeyboard(AuxBarPosition.Left, customKeys(1), pin = false, textColor = Color.MAGENTA,
            textColorRef = "theme:accentKeyTextColor", shadowColor = Color.CYAN) { keyboard ->
            for (theme in listOf(ThemePreset.PixelLight, ThemePreset.PixelDark)) {
                keyboard.updateTheme(theme)
                tabs(keyboard, 12)
                assertVisibleTextColor(keyboard, theme.keyTextColor)
                assertNull(recycler(keyboard).background)
                visibleItems(recycler(keyboard)).forEach { assertNotNull(it.background) }
            }
        }
    }

    @Test fun emptySymbolsAndFunctionKeysRemainTrulyEmptyAcrossModes() {
        for (side in sides) withKeyboard(side, emptyList(), symbols = emptyList()) { keyboard ->
            assertSymbolAdapter(keyboard, 0)
            assertFunctions(keyboard, emptyList())
            tabs(keyboard, 8)
            assertTrue(recycler(keyboard).adapter is AuxBarAdapter)
            assertEquals(8, recycler(keyboard).adapter!!.itemCount)
            assertEquals(0, holder(keyboard).childCount)
            tabs(keyboard, 0)
            assertSymbolAdapter(keyboard, 0)
            assertEquals(0, legacy(keyboard).childCount)
        }
    }

    @Test fun fullWordAndPostSeparatorActionsKeepTheirOriginalTargets() {
        for (side in sides) withKeyboard(side, customKeys(9)) { keyboard ->
            val context = CandidateTabActionContext(71, 9)
            val actions = listOf(AuxBarAction(-1, "全字", tabTarget = CandidateTabActionTarget(context, -1)),
                AuxBarAction(4, "ni", tabTarget = CandidateTabActionTarget(context, 4)),
                AuxBarAction(-2, "n", tabTarget = CandidateTabActionTarget(context, -2)))
            val fixed = fixedKeys(keyboard)
            val calls = mutableListOf<KeyAction>()
            keyboard.keyActionListener = KeyActionListener { action, _ -> calls += action }
            keyboard.updateAuxBarActions(actions.take(2) + AuxBarAction(0, "", isSeparator = true) + actions.last())
            settle()
            assertTrue(recycler(keyboard).adapter is AuxBarAdapter)
            assertEquals(3, recycler(keyboard).adapter!!.itemCount)
            actions.indices.forEach { tap(keyboard, reveal(keyboard, it)) }
            assertEquals(actions.map { it.tabTarget }, calls.map { (it as KeyAction.AuxBarTrigger).target })
            fixed.forEachIndexed { i, key -> assertSame(key, fixedKeys(keyboard)[i]) }
        }
    }

    @Test fun fiveStrokeOperationsKeepTargetsAndAllFunctionsAcrossAvailabilityAndIdle() {
        val operations = listOf(StrokeOperation.HORIZONTAL, StrokeOperation.VERTICAL,
            StrokeOperation.LEFT_FALLING, StrokeOperation.DOT, StrokeOperation.TURN)
        for (side in sides) {
            val custom = customKeys(9)
            withKeyboard(side, custom, filterMode = CandidateFilterMode.STROKE) { keyboard ->
                val rv = recycler(keyboard)
                val fixed = fixedKeys(keyboard)
                val calls = mutableListOf<KeyAction>()
                keyboard.keyActionListener = KeyActionListener { action, _ -> calls += action }
                val context = StrokeActionContext(72, 3)
                keyboard.updateStrokeFilter(StrokeFilterState(available = true, context = context), hasPreedit = true)
                settle()
                assertTrue(rv.adapter is AuxBarAdapter)
                assertEquals(5, rv.adapter!!.itemCount)
                repeat(5) { index ->
                    val item = requireNotNull(rv.findViewHolderForAdapterPosition(index)).itemView
                    assertEquals(listOf("㇐", "㇑", "㇓", "㇔", "㇖")[index],
                        (item.tag as org.fcitx.fcitx5.android.input.AutoScaleTextView).text.toString())
                    assertEquals(rv.height / 5, item.height)
                    assertNull(item.background)
                    assertTrue(rectIn(keyboard, item).bottom <= rectIn(keyboard, holder(keyboard)).top)
                    tap(keyboard, item)
                }
                assertEquals(operations.map { StrokeActionTarget(context, it) },
                    calls.map { (it as KeyAction.StrokeFilter).target })
                calls.clear()
                keyboard.updateStrokeFilter(StrokeFilterState(available = false, context = context), hasPreedit = true)
                settle()
                repeat(5) {
                    val item = requireNotNull(rv.findViewHolderForAdapterPosition(it)).itemView
                    assertFalse(item.isEnabled); item.performClick()
                }
                assertTrue(calls.isEmpty())
                keyboard.updateStrokeFilter(StrokeFilterState(available = true, context = context), hasPreedit = false)
                settle()
                assertSymbolAdapter(keyboard)
                fixed.forEachIndexed { i, key -> assertSame(key, fixedKeys(keyboard)[i]) }
                assertFunctions(keyboard, custom)
                fixedKeys(keyboard).forEach { tap(keyboard, it) }
                assertEquals(('a'..'i').map(Char::toString), calls.map { (it as KeyAction.FcitxKeyAction).act })
            }
        }
    }

    @Test fun allHalfStepVisibleCountsControlBothSymbolsAndSyllablesAtOddHeights() {
        for (side in sides) for (visibleCount in (6..18).map { it / 2f }) {
            withKeyboard(side, customKeys(9), visibleCount = visibleCount) { keyboard ->
                val rv = recycler(keyboard)
                for (height in listOf(401, 403, 407)) for (encoded in listOf(false, true, false)) {
                    tabs(keyboard, if (encoded) 15 else 0)
                    layout(keyboard, height)
                    reveal(keyboard, 0)
                    val expected = AuxBarT9Layout.itemHeights(rv.height, 15, visibleCount)
                    val visible = visibleItems(rv)
                    visible.forEach { assertEquals(expected[rv.getChildAdapterPosition(it)], it.height) }
                    assertEquals(0, visible.first().top)
                    val fullRows = visibleCount.toInt()
                    if (visibleCount % 1f == 0f) {
                        assertEquals(fullRows, visible.size)
                        assertEquals(rv.height, visible.last().bottom)
                    } else {
                        assertEquals(fullRows + 1, visible.size)
                        val last = visible.last()
                        assertTrue(last.bottom > rv.height)
                        assertTrue(kotlin.math.abs((rv.height - last.top) * 2 - last.height) <= 1)
                    }
                }
            }
        }
    }

    @Test fun sparseSymbolsAndSyllablesStayAtTopWithoutStretching() {
        for (side in sides) withKeyboard(side, customKeys(4), symbols = listOf("……", "“”")) { keyboard ->
            val rv = recycler(keyboard)
            for (encoded in listOf(false, true, false)) {
                tabs(keyboard, if (encoded) 2 else 0)
                val expected = AuxBarT9Layout.itemHeights(rv.height, 2, 6.5f)
                visibleItems(rv).forEachIndexed { index, item ->
                    assertEquals(expected[index], item.height)
                    assertEquals(expected.take(index).sum(), item.top)
                }
                assertEquals(2, rv.adapter!!.itemCount)
                assertFalse(rv.canScrollVertically(1))
                assertTrue(visibleItems(rv).last().bottom < rv.height)
            }
        }
    }

    @Test fun customFunctionRowRatiosCompressTogetherAndKeepAllInstancesAcrossModes() {
        for (side in sides) {
            val custom = customKeys(4).onEachIndexed { i, key -> key.rowHeightPercent = (i + 1) * 10f }
            withKeyboard(side, custom) { keyboard ->
                val original = fixedKeys(keyboard)
                for (height in listOf(400, 240, 600)) {
                    layout(keyboard, height)
                    assertEquals(listOf(height / 20, height / 10, height * 3 / 20, height / 5),
                        (0 until holder(keyboard).childCount).map { holder(keyboard).getChildAt(it).height })
                    for (n in listOf(8, 0)) {
                        tabs(keyboard, n)
                        assertFunctions(keyboard, custom)
                        original.forEachIndexed { i, key -> assertSame(key, fixedKeys(keyboard)[i]) }
                    }
                }
            }
        }
    }

    @Test fun oversizeFunctionsTogetherLeaveAtLeastHalfForSymbolsAndSyllables() {
        for (side in sides) for (count in listOf(1, 2, 9)) {
            val custom = customKeys(count).onEach { it.rowHeightPercent = 90f }
            withKeyboard(side, custom) { keyboard ->
                for (height in listOf(120, 401)) {
                    layout(keyboard, height)
                    for (n in listOf(12, 0)) {
                        tabs(keyboard, n)
                        assertEquals(height / 2, holder(keyboard).height)
                        assertEquals(height - height / 2, recycler(keyboard).height)
                        assertFunctions(keyboard, custom)
                    }
                }
            }
        }
    }

    @Test fun rapidAdapterChangesKeepEveryFunctionAndDoNotCancelAPressedKey() {
        for (side in sides) for (count in keyCounts) {
            val custom = customKeys(count)
            withKeyboard(side, custom) { keyboard ->
                val original = fixedKeys(keyboard)
                val defs = ReflectionHelpers.getField<List<KeyDef>>(keyboard, "auxBarLastKeyDefs")
                val calls = mutableListOf<KeyAction>()
                keyboard.keyActionListener = KeyActionListener { action, _ -> calls += action }
                val down = SystemClock.uptimeMillis()
                val held = original.lastOrNull()
                val hit = held?.let { rectIn(keyboard, it) }
                if (hit != null) touch(keyboard, down, MotionEvent.ACTION_DOWN, hit.exactCenterX(), hit.exactCenterY())
                repeat(3) {
                    keyboard.updateAuxBarActions(listOf(AuxBarAction(1, "tab")))
                    keyboard.updateAuxBarActions(emptyList())
                    keyboard.updateAuxBarActions(List(12) { AuxBarAction(it + 1, "next$it") })
                    settle()
                    assertTrue(recycler(keyboard).adapter is AuxBarAdapter)
                    original.forEachIndexed { i, key -> assertSame(key, fixedKeys(keyboard)[i]) }
                    assertSame(defs, ReflectionHelpers.getField<List<KeyDef>>(keyboard, "auxBarLastKeyDefs"))
                    if (held != null) assertTrue(held.isPressed)
                    tabs(keyboard, 0)
                    assertSymbolAdapter(keyboard)
                    if (held != null) assertTrue(held.isPressed)
                }
                if (hit != null) {
                    touch(keyboard, down, MotionEvent.ACTION_UP, hit.exactCenterX(), hit.exactCenterY())
                    assertFalse(held!!.isPressed)
                    assertEquals(listOf(('a'.code + count - 1).toChar().toString()),
                        calls.map { (it as KeyAction.FcitxKeyAction).act })
                } else assertTrue(calls.isEmpty())
            }
        }
    }

    private fun assertFunctionGeometry(keyboard: BaseKeyboard, defs: List<KeyDef>) {
        assertFunctions(keyboard, defs)
        val fixed = holder(keyboard)
        val expected = AuxBarT9Layout.functionKeyHeights(keyboard.height, 4,
            defs.map { it.rowHeightPercent }, 25f)
        assertEquals("The WRAP_CONTENT holder must be remeasured, not just its children",
            expected.sum(), fixed.measuredHeight)
        assertEquals(expected.sum(), fixed.height)
        var top = 0
        for (index in expected.indices) {
            val item = fixed.getChildAt(index)
            assertEquals(expected[index], item.layoutParams.height)
            assertEquals(expected[index], item.measuredHeight)
            assertEquals(expected[index], item.height)
            assertEquals(top, item.top)
            assertEquals(expected[index], (item.tag as KeyView).height)
            top += expected[index]
        }
        val viewport = rectIn(keyboard, recycler(keyboard))
        assertEquals(rectIn(keyboard, fixed).top, viewport.bottom)
        assertEquals(keyboard.height - expected.sum(), viewport.height())
        val rv = recycler(keyboard)
        assertFalse(rv.hasPendingAdapterUpdates())
        val rows = AuxBarT9Layout.itemHeights(rv.height, rv.adapter!!.itemCount, 6.5f)
        visibleItems(rv).forEach { item ->
            val index = rv.getChildAdapterPosition(item)
            assertTrue(index in rows.indices)
            assertEquals(rows[index], item.height)
        }
    }

    @Test fun iconThemeSwitchAtUnchangedBoundsRemeasuresFunctionsAndViewport() {
        val previous = IconThemeManager.activeTheme
        val plain = IconTheme(name = "T9 geometry plain")
        val icon = """<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle"><solid android:color="#ff4080"/></shape>"""
        val decorated = IconTheme(name = "T9 geometry icons",
            icons = mapOf("keys.letter.a" to icon, "keys.letter.q" to icon))
        try {
            for (side in sides) for (count in listOf(1, 4)) {
                IconThemeManager.selectTheme(plain)
                val custom = customKeys(count)
                withKeyboard(side, custom) { keyboard ->
                    for (encoded in listOf(false, true)) {
                        tabs(keyboard, if (encoded) 15 else 0)
                        for (theme in listOf(decorated, plain, decorated, plain)) {
                            val oldHolder = holder(keyboard)
                            IconThemeManager.selectTheme(theme)
                            // KeyboardWindow's listener first rebuilds the current keyboard,
                            // then refreshes every cached keyboard's icon slots.
                            keyboard.refreshStyle()
                            keyboard.refreshIconTheme()
                            settle() // No resize or new engine actions to rescue the layout.
                            assertEquals(400, keyboard.height)
                            assertNotSame(oldHolder, holder(keyboard))
                            assertEquals(if (encoded) AuxBarAdapter::class.java else
                                AuxBarSymbolAdapter::class.java, recycler(keyboard).adapter!!.javaClass)
                            assertFunctionGeometry(keyboard, custom)
                        }
                    }
                }
            }
        } finally { IconThemeManager.selectTheme(previous) }
    }

    @Test fun iconThemeRebuildAllocatesFunctionsBeforeTheFirstLayoutCallback() {
        val previous = IconThemeManager.activeTheme
        try {
            for (side in sides) for (count in listOf(1, 4)) {
                val custom = customKeys(count)
                withKeyboard(side, custom) { keyboard ->
                    for ((index, height) in listOf(400, 520, 240, 400).withIndex()) {
                        IconThemeManager.selectTheme(IconTheme(name = "T9 first measure $index"))
                        keyboard.refreshStyle()
                        keyboard.refreshIconTheme()
                        // Inspect the first real measure, before any layout callback or
                        // posted corrective task can rescue a WRAP_CONTENT function row.
                        keyboard.measure(
                            View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
                        )
                        val expected = AuxBarT9Layout.functionKeyHeights(height, 4,
                            custom.map { it.rowHeightPercent }, 25f)
                        val fixed = holder(keyboard)
                        assertEquals(expected.sum(), fixed.measuredHeight)
                        assertEquals(height - expected.sum(), recycler(keyboard).measuredHeight)
                        for (i in expected.indices) {
                            val item = fixed.getChildAt(i)
                            assertEquals(expected[i], item.layoutParams.height)
                            assertEquals(expected[i], item.measuredHeight)
                        }
                        layout(keyboard, height = height)
                        assertFunctionGeometry(keyboard, custom)
                    }
                }
            }
        } finally { IconThemeManager.selectTheme(previous) }
    }

    @Test fun consecutiveRebuildsAndResizeIgnoreDetachedAuxiliaryLayoutCallbacks() {
        for (side in sides) withKeyboard(side, customKeys(2)) { keyboard ->
            val custom = ReflectionHelpers.getField<List<KeyDef>>(keyboard, "auxBarLastKeyDefs")
            val old = holder(keyboard)
            val oldHeight = old.height
            val oldParams = (0 until old.childCount).map { old.getChildAt(it).layoutParams.height }
            val oldInner = old.parent as ViewGroup
            // Queue a real layout callback on the outgoing tree, then replace it twice
            // before its posted height work can run.
            oldInner.layout(oldInner.left, oldInner.top, oldInner.right, oldInner.bottom + 37)
            keyboard.refreshStyle()
            keyboard.refreshStyle()
            keyboard.refreshIconTheme()
            layout(keyboard, height = 520)
            assertNotSame(old, holder(keyboard))
            assertNull(oldInner.parent)
            assertEquals(oldHeight, old.height)
            assertEquals(oldParams, (0 until old.childCount).map { old.getChildAt(it).layoutParams.height })
            assertFunctionGeometry(keyboard, custom)
            layout(keyboard, height = 240)
            assertFunctionGeometry(keyboard, custom)
        }
    }

    @Test fun resizingWithoutNewActionsUpdatesBothAdaptersAfterLayout() {
        for (side in sides) withKeyboard(side, customKeys(9)) { keyboard ->
            val rv = recycler(keyboard)
            val fixed = fixedKeys(keyboard)
            val symbolAdapter = rv.adapter
            for (encoded in listOf(false, true, false)) {
                tabs(keyboard, if (encoded) 15 else 0)
                val adapter = requireNotNull(rv.adapter)
                val notifications = mutableListOf<Boolean>()
                val observer = object : RecyclerView.AdapterDataObserver() {
                    override fun onChanged() { notifications += rv.isInLayout }
                    override fun onItemRangeChanged(start: Int, count: Int) { notifications += rv.isInLayout }
                }
                adapter.registerAdapterDataObserver(observer)
                try {
                    for ((width, height) in listOf(500 to 601, 320 to 241, 620 to 403)) {
                        val previous = notifications.size
                        layout(keyboard, height, width)
                        assertTrue("Resize alone schedules height changes", notifications.size > previous)
                        assertFalse(notifications.any { it })
                        assertSame(adapter, rv.adapter)
                        assertEquals(height / 2, holder(keyboard).height)
                        val expected = AuxBarT9Layout.itemHeights(rv.height, 15, 6.5f)
                        visibleItems(rv).forEach { assertEquals(expected[rv.getChildAdapterPosition(it)], it.height) }
                        fixed.forEachIndexed { i, key -> assertSame(key, fixedKeys(keyboard)[i]) }
                    }
                } finally { adapter.unregisterAdapterDataObserver(observer) }
                if (!encoded) assertSame(symbolAdapter, rv.adapter)
            }
        }
    }

    @Test fun draggingSymbolsScrollsWithoutCommitOrFunctionActionsThenAcceptsANewTap() {
        for (side in sides) withKeyboard(side, customKeys(9, longPress = true)) { keyboard ->
            val rv = recycler(keyboard)
            val item = reveal(keyboard, 2)
            val start = rectIn(keyboard, item)
            val calls = mutableListOf<KeyAction>()
            keyboard.keyActionListener = KeyActionListener { action, _ -> calls += action }
            val down = SystemClock.uptimeMillis()
            touch(keyboard, down, MotionEvent.ACTION_DOWN, start.exactCenterX(), start.exactCenterY())
            repeat(5) { step ->
                tick(16)
                touch(keyboard, down, MotionEvent.ACTION_MOVE, start.exactCenterX(),
                    start.exactCenterY() - rv.height * (step + 1) / 10f)
            }
            tick(1000)
            touch(keyboard, down, MotionEvent.ACTION_UP, start.exactCenterX(), start.exactCenterY() - rv.height / 2f)
            rv.stopScroll(); settle()
            assertTrue(rv.computeVerticalScrollOffset() > 0)
            assertTrue("List scrolling cannot trigger a symbol or function key", calls.isEmpty())
            tap(keyboard, reveal(keyboard, 14))
            assertEquals(listOf("符号14"), calls.map { (it as KeyAction.CommitAction).text })
        }
    }

    @Test fun symbolCancelAndAdapterReplacementNeverDeliverAStaleClick() {
        for (side in sides) withKeyboard(side, customKeys(9)) { keyboard ->
            val calls = mutableListOf<KeyAction>()
            keyboard.keyActionListener = KeyActionListener { action, _ -> calls += action }
            for (replace in listOf(false, true)) {
                tabs(keyboard, 0)
                val item = reveal(keyboard, 0)
                val hit = rectIn(keyboard, item)
                val down = SystemClock.uptimeMillis()
                touch(keyboard, down, MotionEvent.ACTION_DOWN, hit.exactCenterX(), hit.exactCenterY())
                tick(100)
                if (replace) tabs(keyboard, 12)
                touch(keyboard, down, MotionEvent.ACTION_CANCEL, hit.exactCenterX(), hit.exactCenterY())
                tick(1000)
                assertTrue(calls.isEmpty())
            }
            tabs(keyboard, 0)
            tap(keyboard, reveal(keyboard, 0))
            assertEquals(listOf("整行符号……"), calls.map { (it as KeyAction.CommitAction).text })
        }
    }

    @Test fun functionComposeRecreationRetainsIndependentSurfaceAddressAndRegistration() {
        for (side in sides) {
            val custom = customKeys(9)
            custom[0].composeOverride = KeyDef(KeyDef.Appearance.Image(R.drawable.ic_baseline_backspace_24),
                setOf(KeyDef.Behavior.Press(KeyAction.FcitxKeyAction("composed"))))
            withKeyboard(side, custom) { keyboard ->
                repeat(3) {
                    keyboard.onCompositionStateChanged(true); settle()
                    val composed = fixedKeys(keyboard)[0]
                    assertTrue(composed is ImageKeyView)
                    assertFalse(composed.usesSharedAuxBarBackground)
                    assertNotNull(appearance(composed).background)
                    assertEquals("text/aux/1", composed.themeKeyAddress)
                    assertEquals(1, ReflectionHelpers.getField<List<*>>(keyboard, "composeAwareKeys").size)
                    val calls = mutableListOf<KeyAction>()
                    keyboard.keyActionListener = KeyActionListener { action, _ -> calls += action }
                    tap(keyboard, composed)
                    assertEquals(listOf("composed"), calls.map { (it as KeyAction.FcitxKeyAction).act })
                    tabs(keyboard, 12); tabs(keyboard, 0)
                    assertSame(composed, fixedKeys(keyboard)[0])
                    keyboard.onCompositionStateChanged(false); settle()
                    val restored = fixedKeys(keyboard)[0]
                    assertTrue(restored is TextKeyView)
                    assertFalse(restored.usesSharedAuxBarBackground)
                    assertNotNull(appearance(restored).background)
                    assertEquals(1, ReflectionHelpers.getField<List<*>>(keyboard, "composeAwareKeys").size)
                }
            }
        }
    }

    @Test fun everyIndependentFunctionKeepsLongPressAndCancelSemantics() {
        val pref = AppPrefs.getInstance().keyboard.longPressDelay
        val old = pref.getValue()
        pref.setValue(300)
        try {
            for (side in sides) withKeyboard(side, customKeys(9, longPress = true)) { keyboard ->
                val calls = mutableListOf<KeyAction>()
                keyboard.keyActionListener = KeyActionListener { action, _ -> calls += action }
                fixedKeys(keyboard).forEachIndexed { index, key ->
                    val hit = rectIn(keyboard, key)
                    val down = SystemClock.uptimeMillis()
                    assertTrue(key.longPressEnabled)
                    touch(keyboard, down, MotionEvent.ACTION_DOWN, hit.exactCenterX(), hit.exactCenterY())
                    touch(keyboard, down, MotionEvent.ACTION_CANCEL, hit.exactCenterX(), hit.exactCenterY())
                    tick(500)
                    assertTrue(calls.isEmpty())
                    val hold = SystemClock.uptimeMillis()
                    touch(keyboard, hold, MotionEvent.ACTION_DOWN, hit.exactCenterX(), hit.exactCenterY())
                    tick(350)
                    touch(keyboard, hold, MotionEvent.ACTION_UP, hit.exactCenterX(), hit.exactCenterY())
                    assertEquals(listOf("hold-$index"), calls.map { (it as KeyAction.FcitxKeyAction).act })
                    calls.clear()
                }
            }
        } finally { pref.setValue(old) }
    }

    @Test fun disabledT9StrictlyKeepsLegacyIndependentKeysTruncationAndUnpinnedTabs() {
        for (side in sides) for (count in keyCounts) {
            val custom = customKeys(count)
            withKeyboard(side, custom, pin = false) { keyboard ->
                val rv = recycler(keyboard)
                val container = legacy(keyboard)
                val fixed = holder(keyboard)
                assertEquals(View.VISIBLE, container.visibility)
                assertEquals(View.GONE, rv.visibility)
                assertEquals(View.GONE, fixed.visibility)
                assertEquals(0, fixed.childCount)
                assertEquals(count.coerceAtMost(4), container.childCount)
                assertNull("Legacy idle must not acquire the merged T9 surface", container.background)
                val actions = mutableListOf<KeyAction>()
                keyboard.keyActionListener = KeyActionListener { action, _ -> actions += action }
                repeat(container.childCount) { index ->
                    val key = keysIn(container.getChildAt(index)).single()
                    assertKey(key, custom[index], index)
                    assertNotNull("Legacy idle keys keep individual backgrounds", appearance(key).background)
                    tap(keyboard, key)
                }
                assertEquals(('a' until ('a'.code + count.coerceAtMost(4)).toChar()).map(Char::toString),
                    actions.map { (it as KeyAction.FcitxKeyAction).act })
                tabs(keyboard, 12)
                assertEquals(View.GONE, container.visibility)
                assertEquals(View.VISIBLE, rv.visibility)
                assertTrue(rv.adapter is AuxBarAdapter)
                assertEquals(12, rv.adapter!!.itemCount)
                assertEquals(View.GONE, fixed.visibility)
                assertEquals(0, fixed.childCount)
                assertEquals(keyboard.height, rv.height)
                assertNull("Legacy syllables must not get a merged T9 background", rv.background)
                visibleItems(rv).forEach { item ->
                    assertNotNull("Legacy syllables keep independent backgrounds", item.background)
                    assertEquals((rv.height / 6.5f).toInt(), item.height)
                }
                tabs(keyboard, 0)
                assertEquals(View.VISIBLE, container.visibility)
                assertEquals(View.GONE, rv.visibility)
                assertEquals(View.GONE, fixed.visibility)
                assertEquals(count.coerceAtMost(4), container.childCount)
            }
        }
    }

    @Test fun disabledT9StillUsesLegacyCustomRowHeightsAndNeverShowsAnIndependentLastKey() {
        for (side in sides) {
            val custom = customKeys(4).onEachIndexed { index, key -> key.rowHeightPercent = (index + 1) * 10f }
            withKeyboard(side, custom, pin = false) { keyboard ->
                for (height in listOf(400, 240, 600)) {
                    layout(keyboard, height)
                    val container = legacy(keyboard)
                    assertEquals(listOf(height / 10, height / 5, height * 3 / 10, height * 2 / 5),
                        (0 until container.childCount).map { container.getChildAt(it).height })
                    assertEquals(View.GONE, holder(keyboard).visibility)
                    tabs(keyboard, 3)
                    assertEquals(height, recycler(keyboard).height)
                    assertEquals(View.GONE, holder(keyboard).visibility)
                    tabs(keyboard, 0)
                }
            }
        }
    }
}
