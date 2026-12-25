/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.appcompat.content.res.AppCompatResources
import com.caverock.androidsvg.SVG
import java.io.File
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.action.ButtonAction
import org.fcitx.fcitx5.android.input.action.TextProcessingAction
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.icon.getDefaultIconResForSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The text-processing button uses its own artwork, not the assistant sparkle. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [30, 35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class TextProcessingIconTest {
    private val assets = File("src/main/assets/bundled")

    private fun drawableBitmap(drawable: Drawable, width: Int, height: Int) =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            drawable.setBounds(0, 0, width, height)
            drawable.draw(Canvas(bitmap))
        }

    private fun svgBitmap(svg: String, width: Int, height: Int) =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            SVG.getFromString(svg).renderToCanvas(Canvas(bitmap), RectF(0f, 0f, width.toFloat(), height.toFloat()))
        }

    @Test fun theTextButtonKeepsItsOwnSlotArtworkAndDefaultResource() {
        assertEquals(R.drawable.ic_text_sparkle_24, TextProcessingAction.defaultIcon)
        assertEquals("toolbar.text_processing", TextProcessingAction.iconSlot)
        assertEquals(R.drawable.ic_text_sparkle_24, getDefaultIconResForSlot("toolbar.text_processing"))
        assertTrue("the slot must be editable in icon themes", "toolbar.text_processing" in IconTheme.ALL_SLOTS)
        assertEquals("The assistant keeps its own artwork", R.drawable.ic_auto_awesome_24,
            requireNotNull(ButtonAction.fromId("ai_assistant")).defaultIcon)
    }

    @Test fun theVectorMatchesTheSuppliedSvgWithinAntiAliasingTolerance() {
        val context = RuntimeEnvironment.getApplication()
        val expected = svgBitmap(File(assets, "icon_sources/text-processing-toolbar.svg").readText(), 192, 192)
        val actual = drawableBitmap(
            requireNotNull(AppCompatResources.getDrawable(context, R.drawable.ic_text_sparkle_24)), 192, 192)
        try {
            var intersection = 0
            var union = 0
            for (y in 0 until expected.height) for (x in 0 until expected.width) {
                val referenceInk = Color.alpha(expected.getPixel(x, y)) >= 128
                val actualInk = Color.alpha(actual.getPixel(x, y)) >= 128
                if (referenceInk && actualInk) intersection++
                if (referenceInk || actualInk) union++
            }
            assertTrue("the icon must contain visible ink", union > 100)
            assertTrue("the vector changed the supplied outline: " + intersection + "/" + union,
                intersection.toDouble() / union >= 0.97)
        } finally {
            expected.recycle()
            actual.recycle()
        }
    }
}
