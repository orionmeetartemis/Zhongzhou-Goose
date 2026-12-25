/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import org.fcitx.fcitx5.android.input.EditorSessionTracker
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.AuxBarAction
import org.fcitx.fcitx5.android.core.CandidateTabActionContext
import org.fcitx.fcitx5.android.core.CandidateTabActionTarget
import org.fcitx.fcitx5.android.core.StrokeActionContext
import org.fcitx.fcitx5.android.core.StrokeActionTarget
import org.fcitx.fcitx5.android.core.StrokeFilterState
import org.fcitx.fcitx5.android.core.StrokeOperation
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** One renderer for syllables and strokes; only label, action and availability differ. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class AuxBarStrokeReuseTest {
    private val first = StrokeActionContext(31, 1)
    private val next = StrokeActionContext(31, 2)
    private val context get() = RuntimeEnvironment.getApplication()
    private val syllable = AuxBarAction(1, "ni", tabTarget = CandidateTabActionTarget(
        CandidateTabActionContext(31, 9), 1))

    private fun stroke(epoch: StrokeActionContext = first, enabled: Boolean = true) = AuxBarAction(
        -1, "㇐", strokeTarget = StrokeActionTarget(epoch, StrokeOperation.HORIZONTAL),
        accessibilityLabel = "横", enabled = enabled)

    private class Fixture(val owner: AuxBarStrokeReuseTest, position: AuxBarPosition = AuxBarPosition.Left) {
        var state = StrokeFilterState(available = true, context = owner.first)
        val calls = mutableListOf<AuxBarAction>()
        val parent = RecyclerView(owner.context)
        val hits = mutableListOf<View>()
        val adapter = AuxBarAdapter(ThemePreset.PixelLight, 3, 4, position, 23f,
            strokeState = { state }, onHit = { hits += it }) { calls += it }
        val holder = adapter.createViewHolder(parent, 0)
        val view get() = holder.view
        fun bind(value: AuxBarAction) {
            adapter.updateActions(listOf(value))
            adapter.setVerticalItemHeights(intArrayOf(90))
            adapter.bindViewHolder(holder, 0)
            view.measure(View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(90, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 120, 90)
        }
        fun touch(action: Int, x: Float = 60f, flags: Int = 0, fingers: Int = 1) {
            val properties = Array(fingers) { index -> MotionEvent.PointerProperties().apply { id = index } }
            val coords = Array(fingers) { MotionEvent.PointerCoords().apply {
                this.x = x; y = 40f; pressure = 1f; size = 1f
            } }
            val event = MotionEvent.obtain(0, 20, action, fingers, properties, coords,
                0, 0, 1f, 1f, 0, 0, 0, flags)
            try { view.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    @Test fun onlyConfirmedFilterTapsEmitOneHitFromTheCurrentRow() {
        val f = Fixture(this)
        f.bind(stroke())
        f.touch(MotionEvent.ACTION_DOWN)
        f.touch(MotionEvent.ACTION_CANCEL)
        f.touch(MotionEvent.ACTION_DOWN)
        f.state = StrokeFilterState(available = true, context = next)
        f.touch(MotionEvent.ACTION_UP)
        assertTrue(f.hits.isEmpty())
        assertTrue(f.calls.isEmpty())
        for (item in listOf(stroke(next), syllable)) {
            f.bind(item)
            f.touch(MotionEvent.ACTION_DOWN)
            f.touch(MotionEvent.ACTION_UP)
        }
        assertEquals(listOf(stroke(next), syllable), f.calls)
        assertEquals(listOf(f.view, f.view), f.hits)
    }

    @Test fun symbolsOnlyEmitHitsForTapsAndRespectRippleMode() {
        val prefs = ThemeManager.prefs
        val ripple = prefs.keyRippleMode.getValue()
        val jelly = prefs.keyJellyEnabled.getValue()
        try {
            prefs.keyJellyEnabled.setValue(false)
            val hits = mutableListOf<View>()
            val commits = mutableListOf<String>()
            val session = EditorSessionTracker()
            val first = EditorSessionTracker.Editor("example", 1, 1, 0)
            val second = first.copy(fieldId = 2)
            session.start(first, restarting = false)
            val adapter = AuxBarSymbolAdapter(ThemePreset.PixelLight, 3, 4, 23f,
                onHit = { hits += it }, editorSession = session) { commits += it }
            adapter.updateSymbols(listOf("+"))
            val holder = adapter.createViewHolder(RecyclerView(context), 0)
            val view = holder.view
            for (mode in org.fcitx.fcitx5.android.data.theme.ThemePrefs.KeyRippleMode.values()) {
                prefs.keyRippleMode.setValue(mode)
                adapter.onBindViewHolder(holder, 0)
                assertEquals(mode != org.fcitx.fcitx5.android.data.theme.ThemePrefs.KeyRippleMode.None,
                    view.foreground is android.graphics.drawable.RippleDrawable)
            }
            view.layout(0, 0, 120, 90)
            fun touch(action: Int, y: Float = 40f) {
                val event = MotionEvent.obtain(0, 20, action, 60f, y, 0)
                try { view.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            touch(MotionEvent.ACTION_DOWN)
            touch(MotionEvent.ACTION_MOVE, 150f)
            touch(MotionEvent.ACTION_UP)
            touch(MotionEvent.ACTION_DOWN)
            touch(MotionEvent.ACTION_CANCEL)
            touch(MotionEvent.ACTION_DOWN)
            session.start(second, restarting = false)
            touch(MotionEvent.ACTION_UP)
            touch(MotionEvent.ACTION_DOWN)
            session.end()
            touch(MotionEvent.ACTION_UP)
            touch(MotionEvent.ACTION_DOWN)
            session.start(second, restarting = false)
            touch(MotionEvent.ACTION_UP)
            assertTrue(hits.isEmpty())
            assertTrue(commits.isEmpty())
            touch(MotionEvent.ACTION_DOWN)
            session.start(second, restarting = true)
            touch(MotionEvent.ACTION_UP)
            assertEquals(listOf(view), hits)
            assertEquals(listOf("+"), commits)
        } finally {
            prefs.keyRippleMode.setValue(ripple)
            prefs.keyJellyEnabled.setValue(jelly)
        }
    }

    // bind rebuilds these wrappers. Compare the factory's style, not allocation identity.
    @Test fun clippedSymbolCannotCommitButVisibleContentCan() {
        val rv = AuxBarRecyclerView(context)
        rv.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(context)
        rv.layout(0, 0, 120, 180)
        rv.setT9ContentClip(4, 8, 12f)
        val commits = mutableListOf<String>()
        val adapter = AuxBarSymbolAdapter(ThemePreset.PixelLight, 3, 4, 23f) { commits += it }
        adapter.updateSymbols(listOf("+"))
        val holder = adapter.createViewHolder(rv, 0)
        adapter.onBindViewHolder(holder, 0)
        val view = holder.view
        rv.addView(view)
        fun tap(x: Float, y: Float) {
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(0, 20, action, x, y, 0)
                try { view.dispatchTouchEvent(event) } finally { event.recycle() }
            }
        }
        view.layout(0, -86, 120, 4)
        tap(60f, 88f) // y=2 in the list: the whole row is clipped.
        view.layout(0, 0, 120, 90)
        tap(5f, 9f) // rounded corner
        tap(2f, 40f)
        assertTrue(commits.isEmpty())
        tap(60f, 40f)
        assertEquals(listOf("+"), commits)
    }

    private fun assertDrawableStyleEquals(expected: Drawable?, actual: Drawable?) {
        assertEquals("drawable nullability", expected == null, actual == null)
        if (expected == null || actual == null) return
        assertEquals("drawable type", expected.javaClass, actual.javaClass)
        assertEquals("drawable alpha", expected.alpha, actual.alpha)
        val expectedPadding = Rect().also { expected.getPadding(it) }
        val actualPadding = Rect().also { actual.getPadding(it) }
        assertEquals("drawable padding/insets", expectedPadding, actualPadding)
        when (expected) {
            is StateListDrawable -> {
                actual as StateListDrawable
                val expectedState = expected.state.copyOf()
                val actualState = actual.state.copyOf()
                try {
                    // setState/current work on API 28 too; public state-list getters do not.
                    for (state in listOf(intArrayOf(), intArrayOf(android.R.attr.state_pressed))) {
                        expected.state = state
                        actual.state = state
                        assertDrawableStyleEquals(expected.current, actual.current)
                    }
                } finally {
                    expected.state = expectedState
                    actual.state = actualState
                }
            }
            is LayerDrawable -> {
                actual as LayerDrawable
                assertEquals("layer count", expected.numberOfLayers, actual.numberOfLayers)
                repeat(expected.numberOfLayers) { index ->
                    assertEquals("layer insets", listOf(expected.getLayerInsetLeft(index),
                        expected.getLayerInsetTop(index), expected.getLayerInsetRight(index),
                        expected.getLayerInsetBottom(index)), listOf(actual.getLayerInsetLeft(index),
                        actual.getLayerInsetTop(index), actual.getLayerInsetRight(index),
                        actual.getLayerInsetBottom(index)))
                    assertDrawableStyleEquals(expected.getDrawable(index), actual.getDrawable(index))
                }
            }
            is InsetDrawable -> {
                // getPadding above exposes the integer insets around these unpadded children.
                assertDrawableStyleEquals(expected.drawable, (actual as InsetDrawable).drawable)
            }
            is GradientDrawable -> {
                actual as GradientDrawable
                assertEquals("shape", expected.shape, actual.shape)
                assertEquals("fill color", expected.color?.getColorForState(expected.state, 0),
                    actual.color?.getColorForState(actual.state, 0))
                assertEquals("corner radius", expected.cornerRadius, actual.cornerRadius, 0f)
                // API 28's cornerRadii getter throws for a uniform radius. Read values
                // from GradientState; Shadow stroke history is lost when containers clone it.
                val expectedStyle = ReflectionHelpers.getField<Any>(expected, "mGradientState")
                val actualStyle = ReflectionHelpers.getField<Any>(actual, "mGradientState")
                assertArrayEquals(ReflectionHelpers.getField<FloatArray?>(expectedStyle, "mRadiusArray"),
                    ReflectionHelpers.getField<FloatArray?>(actualStyle, "mRadiusArray"), 0f)
                assertEquals("stroke width", ReflectionHelpers.getField<Int>(expectedStyle, "mStrokeWidth"),
                    ReflectionHelpers.getField<Int>(actualStyle, "mStrokeWidth"))
                val expectedStroke = ReflectionHelpers.getField<ColorStateList?>(expectedStyle, "mStrokeColors")
                val actualStroke = ReflectionHelpers.getField<ColorStateList?>(actualStyle, "mStrokeColors")
                assertEquals("stroke color", expectedStroke?.getColorForState(expected.state, expectedStroke.defaultColor),
                    actualStroke?.getColorForState(actual.state, actualStroke.defaultColor))
            }
            is ColorDrawable -> assertEquals("color", expected.color, (actual as ColorDrawable).color)
            else -> fail("Unsupported aux-bar drawable: ${expected.javaClass.name}")
        }
    }

    @Test fun strokeAndSyllableUseTheSameHolderTypographyPaddingAndThemeDrawables() {
        val border = ThemeManager.prefs.keyBorder
        val outline = ThemeManager.prefs.keyBorderStroke
        val oldBorder = border.getValue()
        val oldOutline = outline.getValue()
        try {
            for ((keyBorder, keyOutline) in listOf(false to false, true to false, true to true)) {
                border.setValue(keyBorder)
                outline.setValue(keyOutline)
                for (position in listOf(AuxBarPosition.Left, AuxBarPosition.Right, AuxBarPosition.Top, AuxBarPosition.Bottom)) {
                    val f = Fixture(this, position)
                    f.bind(syllable)
                    val label = f.holder.label
                    val fontSize = label.textSize
                    val face = label.typeface
                    val background: Drawable? = f.view.background
                    val foreground: Drawable? = f.view.foreground
                    val padding = listOf(f.view.paddingLeft, f.view.paddingTop, f.view.paddingRight, f.view.paddingBottom)
                    val width = f.view.layoutParams.width
                    val height = f.view.layoutParams.height
                    f.bind(stroke())
                    assertSame(label, f.holder.label)
                    assertEquals("㇐", label.text.toString())
                    assertEquals(fontSize, label.textSize, 0f)
                    assertEquals(face, label.typeface)
                    assertDrawableStyleEquals(background, f.view.background)
                    assertDrawableStyleEquals(foreground, f.view.foreground)
                    assertEquals(padding, listOf(f.view.paddingLeft, f.view.paddingTop, f.view.paddingRight, f.view.paddingBottom))
                    assertEquals(width, f.view.layoutParams.width)
                    assertEquals(height, f.view.layoutParams.height)
                    assertEquals("横", f.view.contentDescription)
                    assertEquals(keyBorder, f.view.background != null)
                }
            }
        } finally {
            border.setValue(oldBorder)
            outline.setValue(oldOutline)
        }
    }

    @Test fun strokeClicksDispatchTheirTargetAndRebindingSyllablesKeepsTheTabTarget() {
        val f = Fixture(this)
        f.bind(stroke())
        f.touch(MotionEvent.ACTION_DOWN)
        f.touch(MotionEvent.ACTION_UP)
        assertEquals(listOf(stroke()), f.calls)
        f.bind(syllable)
        assertNull(f.view.contentDescription)
        assertTrue(f.view.performClick())
        assertEquals(listOf(stroke(), syllable), f.calls)
        assertEquals(syllable.tabTarget, f.calls.last().tabTarget)
        assertNull(f.calls.last().strokeTarget)
    }

    @Test fun changedContextBeforeOrAfterRebindCannotRetargetAnOldRelease() {
        for (rebind in listOf(false, true)) {
            val f = Fixture(this)
            f.bind(stroke())
            f.touch(MotionEvent.ACTION_DOWN)
            f.state = f.state.copy(context = next)
            if (rebind) f.bind(stroke(next))
            f.touch(MotionEvent.ACTION_UP)
            f.touch(MotionEvent.ACTION_UP)
            assertTrue(f.calls.isEmpty())
            f.bind(stroke(next))
            f.touch(MotionEvent.ACTION_DOWN)
            f.touch(MotionEvent.ACTION_UP)
            assertEquals(listOf(stroke(next)), f.calls)
        }
    }

    @Test fun cancelOutsideFlaggedAndSecondFingerNeverLeakAnExtraStroke() {
        for (kind in listOf("cancel", "outside", "flagged", "second")) {
            val f = Fixture(this)
            f.bind(stroke())
            f.touch(MotionEvent.ACTION_DOWN)
            when (kind) {
                "cancel" -> f.touch(MotionEvent.ACTION_CANCEL)
                "outside" -> {
                    f.touch(MotionEvent.ACTION_MOVE, x = -1f)
                    f.touch(MotionEvent.ACTION_MOVE)
                }
                "second" -> {
                    f.touch(MotionEvent.ACTION_POINTER_DOWN or
                        (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), fingers = 2)
                    f.touch(MotionEvent.ACTION_POINTER_UP or
                        (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), fingers = 2)
                }
            }
            f.touch(MotionEvent.ACTION_UP,
                flags = if (kind == "flagged") MotionEvent.FLAG_CANCELED else 0)
            f.touch(MotionEvent.ACTION_UP)
            assertTrue(kind, f.calls.isEmpty())
            assertFalse(f.view.isPressed)
            f.touch(MotionEvent.ACTION_DOWN)
            f.touch(MotionEvent.ACTION_UP)
            assertEquals(listOf(stroke()), f.calls)
        }
    }

    @Test fun unavailableThenAvailableBeforeLayoutCannotReviveAPressedStroke() {
        val f = Fixture(this)
        f.bind(stroke())
        f.touch(MotionEvent.ACTION_DOWN)
        f.state = f.state.copy(available = false)
        f.adapter.updateActions(listOf(stroke(enabled = false)))
        f.state = f.state.copy(available = true)
        f.adapter.updateActions(listOf(stroke()))
        f.touch(MotionEvent.ACTION_UP)
        assertTrue(f.calls.isEmpty())
        f.bind(stroke())
        f.touch(MotionEvent.ACTION_DOWN)
        f.touch(MotionEvent.ACTION_UP)
        assertEquals(listOf(stroke()), f.calls)
    }

    @Test fun recycleOrSwitchToSyllablesCancelsResidualStrokeButAllowsFreshInput() {
        for (recycle in listOf(false, true)) {
            val f = Fixture(this)
            f.bind(stroke())
            f.touch(MotionEvent.ACTION_DOWN)
            if (recycle) f.adapter.onViewRecycled(f.holder)
            f.bind(syllable)
            f.touch(MotionEvent.ACTION_UP)
            f.touch(MotionEvent.ACTION_UP)
            assertTrue(f.calls.isEmpty())
            assertTrue(f.view.performClick())
            assertEquals(listOf(syllable), f.calls)
            f.bind(stroke())
            f.touch(MotionEvent.ACTION_DOWN)
            f.touch(MotionEvent.ACTION_UP)
            assertEquals(listOf(syllable, stroke()), f.calls)
        }
    }

    @Test fun heldSyllableCannotBecomeAStrokeBeforeOrAfterRebind() {
        for (rebind in listOf(false, true)) {
            val f = Fixture(this)
            f.bind(syllable)
            f.touch(MotionEvent.ACTION_DOWN)
            if (rebind) f.bind(stroke()) else f.adapter.updateActions(listOf(stroke()))
            f.touch(MotionEvent.ACTION_UP)
            f.touch(MotionEvent.ACTION_UP)
            assertTrue(f.calls.isEmpty())
            f.bind(stroke())
            f.touch(MotionEvent.ACTION_DOWN)
            f.touch(MotionEvent.ACTION_UP)
            assertEquals(listOf(stroke()), f.calls)
        }
    }

    @Test fun sequenceUpdatesDoNotReplaceActionsAndDisabledItemsKeepLabelsAndDescriptions() {
        val f = Fixture(this)
        f.bind(stroke())
        f.touch(MotionEvent.ACTION_DOWN)
        f.state = f.state.copy(sequence = "s")
        assertFalse(f.adapter.updateActions(listOf(stroke())))
        f.touch(MotionEvent.ACTION_UP)
        assertEquals(listOf(stroke()), f.calls)
        f.calls.clear()
        val unavailable = stroke(enabled = false).copy(accessibilityLabel = "横, 结果不全")
        f.state = f.state.copy(available = false)
        f.bind(unavailable)
        assertEquals("㇐", f.holder.label.text.toString())
        assertEquals("横, 结果不全", f.view.contentDescription)
        assertEquals(0.4f, f.view.alpha, 0f)
        assertFalse(f.view.isEnabled)
        f.view.performClick()
        assertTrue(f.calls.isEmpty())
    }
}
