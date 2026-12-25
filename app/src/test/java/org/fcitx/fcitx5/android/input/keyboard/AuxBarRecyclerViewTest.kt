/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pixel regressions: an item straddles the viewport while the fixed key face stays put. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = Application::class, manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AuxBarRecyclerViewTest {
    private fun settle() = shadowOf(Looper.getMainLooper()).idle()

    private fun withRecycler(block: (AuxBarRecyclerView) -> Unit) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val host = FrameLayout(activity.get())
            val rv = AuxBarRecyclerView(activity.get()).apply {
                layoutManager = LinearLayoutManager(context)
                itemAnimator = null
                overScrollMode = View.OVER_SCROLL_NEVER
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
                    override fun getItemCount() = 20
                    override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder =
                        object : RecyclerView.ViewHolder(View(parent.context).apply {
                            setBackgroundColor(Color.RED)
                            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 40)
                        }) {}
                    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) = Unit
                }
            }
            host.addView(rv, FrameLayout.LayoutParams(100, 160))
            activity.get().setContentView(host)
            settle()
            assertEquals(100, rv.width)
            assertEquals(160, rv.height)
            assertFalse(rv.hasPendingAdapterUpdates())
            block(rv)
        } finally {
            activity.pause().stop().destroy()
        }
    }

    private fun bitmap(rv: RecyclerView): Bitmap =
        Bitmap.createBitmap(rv.width, rv.height, Bitmap.Config.ARGB_8888).also { rv.draw(Canvas(it)) }

    private fun assertFace(bitmap: Bitmap, h: Int, v: Int, outside: Int = Color.TRANSPARENT) {
        val x = bitmap.width / 2
        val y = bitmap.height / 2
        assertEquals("Top margin must not contain a scrolling child", outside, bitmap.getPixel(x, v - 2))
        assertEquals("Bottom margin must not contain a scrolling child", outside,
            bitmap.getPixel(x, bitmap.height - v + 1))
        assertEquals("Left margin", outside, bitmap.getPixel(h - 2, y))
        assertEquals("Right margin", outside, bitmap.getPixel(bitmap.width - h + 1, y))
        assertEquals("The round corner is outside the face", outside, bitmap.getPixel(h + 1, v + 1))
        assertEquals("Visible content remains present", Color.RED, bitmap.getPixel(x, y))
    }

    @Test fun partialRowsStayInsideMarginsAndCornersAtEveryScrollOffset() = withRecycler { rv ->
        // A disabled mask reproduces the old condition: children fill the background's margins.
        assertEquals(Color.RED, bitmap(rv).getPixel(50, 2))
        val range = rv.computeVerticalScrollRange()
        rv.setT9ContentClip(8, 12, 20f)
        for (delta in listOf(0, 17, 96, -35, 10000)) {
            rv.scrollBy(0, delta)
            settle()
            assertFace(bitmap(rv), 8, 12)
            assertEquals("Clipping must not change the scrollable content size", range,
                rv.computeVerticalScrollRange())
            assertEquals(0, rv.paddingTop)
            assertEquals(0, rv.paddingBottom)
            (0 until rv.childCount).forEach { assertEquals(40, rv.getChildAt(it).height) }
        }
        assertTrue(rv.computeVerticalScrollOffset() > 0)
    }

    @Test fun backgroundAndEdgeDecorationRemainOutsideTheChildMask() = withRecycler { rv ->
        rv.background = ColorDrawable(Color.BLUE)
        rv.setPadding(0, 0, 0, 0)
        rv.setT9ContentClip(8, 12, 20f)
        rv.addItemDecoration(object : RecyclerView.ItemDecoration() {
            private val paint = Paint().apply { color = Color.GREEN }
            override fun onDrawOver(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
                canvas.drawRect(0f, 20f, 4f, parent.height - 20f, paint)
            }
        })
        rv.scrollBy(0, 17)
        settle()
        val drawn = bitmap(rv)
        assertEquals("The surface itself is not clipped", Color.BLUE, drawn.getPixel(50, 2))
        assertEquals(Color.BLUE, drawn.getPixel(9, 13))
        assertEquals("onDrawOver edge scrollbar is not clipped", Color.GREEN, drawn.getPixel(2, 80))
        assertEquals(Color.RED, drawn.getPixel(50, 80))

        // Foreground/pressed feedback belongs to children and must use the same mask.
        (0 until rv.childCount).forEach { rv.getChildAt(it).foreground = ColorDrawable(Color.YELLOW) }
        val pressed = bitmap(rv)
        assertEquals(Color.YELLOW, pressed.getPixel(50, 80))
        assertEquals(Color.BLUE, pressed.getPixel(50, 2))
        assertEquals(Color.BLUE, pressed.getPixel(9, 13))
        assertEquals(Color.GREEN, pressed.getPixel(2, 80))
    }

    @Test fun resizingRestylingAndDisablingRefreshTheMaskWithoutChangingRows() = withRecycler { rv ->
        rv.setT9ContentClip(8, 12, 20f)
        rv.scrollBy(0, 23)
        settle()
        assertFace(bitmap(rv), 8, 12)
        rv.layoutParams = FrameLayout.LayoutParams(130, 200)
        settle()
        assertEquals(130, rv.width)
        assertEquals(200, rv.height)
        assertFace(bitmap(rv), 8, 12)

        rv.setT9ContentClip(14, 18, 24f)
        assertFace(bitmap(rv), 14, 18)
        rv.clearT9ContentClip()
        val ordinary = bitmap(rv)
        assertEquals("Non-T9 mode keeps its original rectangle", Color.RED, ordinary.getPixel(2, 2))
        assertEquals(Color.RED, ordinary.getPixel(ordinary.width - 2, ordinary.height - 2))
        rv.setT9ContentClip(8, 12, 20f)
        assertFace(bitmap(rv), 8, 12)
    }

    @Test fun collapsedFaceClipsToEmptyAndRecoversWhenSpaceReturns() = withRecycler { rv ->
        rv.setT9ContentClip(80, 100, 20f)
        val empty = bitmap(rv)
        for (x in listOf(0, 50, 99)) for (y in listOf(0, 80, 159)) {
            assertEquals("Insets consuming all space must never disable the clip",
                Color.TRANSPARENT, empty.getPixel(x, y))
        }
        rv.setT9ContentClip(8, 12, 20f)
        assertFace(bitmap(rv), 8, 12)
    }
}
