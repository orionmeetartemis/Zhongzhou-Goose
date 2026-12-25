/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.SystemColorResourceId
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemeMonet
import org.fcitx.fcitx5.android.input.keyboard.LayoutKeyColorResolver
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeColorEditorActivity
import org.fcitx.fcitx5.android.utils.settingsColor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import splitties.dimensions.dp

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class KeyColorEditorTest {
    private val title = R.string.text_keyboard_layout_key_background_color
    private val field = "backgroundColor"

    private fun page(block: (Activity) -> Unit) {
        val controller = Robolectric.buildActivity(Activity::class.java)
        controller.get().setTheme(R.style.Theme_FcitxSettings_Base_Light)
        controller.setup()
        try { block(controller.get()) } finally {
            ShadowDialog.getShownDialogs().toList().forEach { it.dismiss() }
            controller.pause().stop().destroy()
        }
    }

    private fun select(dialog: AlertDialog, position: Int) {
        val list = dialog.listView
        val row = list.adapter.getView(position, null, list)
        assertTrue(list.performItemClick(row, position, list.adapter.getItemId(position)))
    }

    private fun show(
        activity: Activity,
        custom: Int? = null,
        ref: String? = null,
        fallback: Int = 0xff123456.toInt(),
        launch: (ThemeColorEditorActivity.EditorInput) -> Unit = { fail("Unexpected custom launch") },
        change: (Int?, String?) -> Unit = { _, _ -> fail("Unexpected color change") },
        before: () -> Unit = {}
    ) = KeyColorEditor.showOptions(activity, title, field, custom, ref, fallback,
        launchColor = launch, onChange = change, beforeChange = before)

    private fun mode(row: View) = ((row as LinearLayout).getChildAt(1) as LinearLayout).getChildAt(0) as TextView
    private fun swatch(row: View) = ((row as LinearLayout).getChildAt(1) as LinearLayout).getChildAt(1)
    private fun swatchColor(row: View) = (swatch(row).background as GradientDrawable).color!!.defaultColor

    @Test fun sharedRowKeepsTheExistingLabelModeSwatchAndRippleGeometry() = page { activity ->
        var clicks = 0
        val row = KeyColorEditor.createRow(activity, title, 0, null, -1, onClick = { clicks++ }) as LinearLayout
        val label = row.getChildAt(0) as TextView
        assertEquals(activity.getString(title), label.text.toString())
        assertEquals(13f * activity.resources.displayMetrics.scaledDensity, label.textSize, 0.01f)
        assertEquals(activity.settingsColor(android.R.attr.textColorSecondary), label.currentTextColor)
        assertEquals(activity.dp(96), label.layoutParams.width)
        assertEquals(activity.dp(8), (label.layoutParams as LinearLayout.LayoutParams).rightMargin)
        assertEquals("#00000000", mode(row).text.toString())
        assertEquals("#00000000", mode(row).contentDescription.toString())
        val modeParams = mode(row).layoutParams as LinearLayout.LayoutParams
        assertEquals(0, modeParams.width)
        assertEquals(1f, modeParams.weight, 0f)
        assertEquals(activity.dp(8), modeParams.rightMargin)
        assertEquals(1, mode(row).maxLines)
        assertEquals(TextUtils.TruncateAt.END, mode(row).ellipsize)
        assertEquals(Gravity.END, mode(row).gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
        assertEquals(activity.settingsColor(android.R.attr.textColorPrimary), mode(row).currentTextColor)
        assertEquals(activity.dp(56), row.minimumHeight)
        assertEquals(activity.dp(8), row.paddingTop)
        assertEquals(activity.dp(8), row.paddingBottom)
        assertEquals(activity.dp(28), swatch(row).layoutParams.width)
        assertEquals(activity.dp(28), swatch(row).layoutParams.height)
        assertEquals(0, swatchColor(row))
        assertTrue(row.background is RippleDrawable)
        assertTrue(row.isClickable)
        assertTrue(row.isFocusable)
        assertTrue(row.performClick())
        assertEquals(1, clicks)
    }

    // Ellipsis depends on real font metrics, not LEGACY's character-count measurement.
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun longThemeReferenceKeepsOneLineAndTheWholeSwatchInsideNarrowRowBounds() = page { activity ->
        val ref = "theme:genericActiveBackgroundColor"
        val fullModeText = KeyColorEditor.formatColorReferenceName(activity, ref)
        for (widthDp in listOf(180, 200, 240)) {
            val row = KeyColorEditor.createRow(activity, title, null, ref, -1, onClick = {}) as LinearLayout
            row.measure(
                View.MeasureSpec.makeMeasureSpec(activity.dp(widthDp), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)
            val label = row.getChildAt(0)
            val valueArea = row.getChildAt(1) as LinearLayout
            val mode = mode(row)
            val swatch = swatch(row)
            val textLayout = requireNotNull(mode.layout)
            assertEquals(activity.dp(widthDp), row.width)
            assertEquals(activity.dp(96), label.width)
            assertEquals(label.right + activity.dp(8), valueArea.left)
            assertEquals(row.width, valueArea.right)
            assertTrue("Even a narrow row must reserve real value width", mode.width > 0)
            assertEquals(1, mode.maxLines)
            assertEquals(1, textLayout.lineCount)
            assertEquals(TextUtils.TruncateAt.END, mode.ellipsize)
            assertEquals(Gravity.END, mode.gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
            assertTrue("Long references must be ellipsized, not clipped or wrapped",
                textLayout.getEllipsisCount(0) > 0)
            assertEquals(fullModeText, mode.text.toString())
            assertEquals(fullModeText, mode.contentDescription.toString())
            assertEquals(activity.dp(28), swatch.measuredWidth)
            assertEquals(activity.dp(28), swatch.measuredHeight)
            assertEquals(activity.dp(28), swatch.width)
            assertEquals(activity.dp(28), swatch.height)
            assertEquals(activity.dp(8), swatch.left - mode.right)
            for (child in listOf(mode, swatch)) {
                assertTrue(child.left >= 0)
                assertTrue(child.right <= valueArea.width)
                assertTrue(child.top >= 0)
                assertTrue(child.bottom <= valueArea.height)
                assertTrue(valueArea.left + child.left >= label.right)
                assertTrue(valueArea.left + child.right <= row.width)
                assertTrue(valueArea.top + child.top >= row.paddingTop)
                assertTrue(valueArea.top + child.bottom <= row.height - row.paddingBottom)
            }
            assertEquals(LayoutKeyColorResolver.resolve(activity, ThemeManager.activeTheme, null, ref), swatchColor(row))
        }
    }

    @Test fun rowUsesRuntimeReferenceResolutionAndRetainsThemeAndDisabledModes() = page { activity ->
        val theme = ThemeManager.activeTheme
        val ref = "theme:accentKeyBackgroundColor"
        val referenced = KeyColorEditor.createRow(activity, title, 0, ref, -1, onClick = {})
        assertEquals(LayoutKeyColorResolver.resolve(activity, theme, 0, ref), swatchColor(referenced))
        assertEquals(activity.getString(R.string.text_keyboard_layout_key_color_mode_theme_ref,
            "accent Key Background Color"), mode(referenced).text.toString())
        val invalid = KeyColorEditor.createRow(activity, title, 0x40123456, "theme:missing", -1, onClick = {})
        assertEquals(0x40123456, swatchColor(invalid))
        val disabled = KeyColorEditor.createRow(activity, title, null, null, 0x00123456,
            enabled = false, onClick = { fail("Disabled row clicked") })
        assertEquals(activity.getString(R.string.text_keyboard_layout_key_color_mode_theme), mode(disabled).text.toString())
        assertEquals(0x00123456, swatchColor(disabled))
        assertEquals(0.55f, disabled.alpha, 0f)
        assertFalse(disabled.isClickable)
        assertFalse(disabled.isFocusable)
        assertFalse(disabled.performClick())
        assertEquals("accent1 500", KeyColorEditor.formatColorReferenceName(activity, "system_accent1_500"))
    }

    @Test @Config(sdk = [30])
    fun legacySdkOptionsKeepTheirOrderAndThemeResetSnapshotsBeforeChanging() = page { activity ->
        val events = mutableListOf<String>()
        val dialog = show(activity, custom = 0, before = { events += "before" },
            change = { color, ref ->
                assertNull(color)
                assertNull(ref)
                events += "change"
            })
        val expected = listOf(R.string.text_keyboard_layout_key_color_mode_theme,
            R.string.text_keyboard_layout_key_color_mode_custom,
            R.string.text_keyboard_layout_key_color_mode_theme_key_pick).map(activity::getString)
        assertEquals(expected, (0 until dialog.listView.adapter.count).map { dialog.listView.adapter.getItem(it).toString() })
        assertTrue(events.isEmpty())
        select(dialog, 0)
        assertEquals(listOf("before", "change"), events)
        assertFalse(dialog.isShowing)
        show(activity, before = { fail("Cancel must not snapshot") }).cancel()
    }

    @Test fun customOptionPassesTheRealEditorInputAndPreservesStaticRefFallbackPrecedence() = page { activity ->
        val ref = "theme:accentKeyBackgroundColor"
        for ((custom, colorRef, fallback) in listOf(
            Triple(0, ref, -1), Triple(0x40123456, null, -1),
            Triple(null, ref, -1), Triple(null, "theme:missing", 0x00123456))) {
            val events = mutableListOf<String>()
            var launched: ThemeColorEditorActivity.EditorInput? = null
            val dialog = show(activity, custom, colorRef, fallback,
                before = { events += "before" }, launch = { events += "launch"; launched = it })
            select(dialog, 1)
            assertEquals(listOf("before", "launch"), events)
            assertEquals(field, launched!!.fieldName)
            assertEquals(title, launched!!.titleRes)
            assertEquals(custom ?: KeyColorEditor.resolveColorReference(activity, colorRef) ?: fallback,
                launched!!.initialColor)
            assertFalse(launched!!.allowClear)
        }
    }

    @Test fun themeTokenPickerKeepsOriginalOrderSelectionPreviewAndOnlyCommitsConfirmedChoices() = page { activity ->
        val events = mutableListOf<String>()
        val dialog = show(activity, ref = "theme:keyTextColor", before = { events += "before" },
            change = { color, ref -> assertNull(color); events += ref!! })
        select(dialog, 2)
        assertTrue(events.isEmpty())
        val picker = ShadowDialog.getLatestDialog() as AlertDialog
        val list = picker.listView
        val expectedTokens = listOf("backgroundColor", "barColor", "keyboardColor", "keyBackgroundColor",
            "keyTextColor", "candidateTextColor", "candidateLabelColor", "candidateCommentColor",
            "altKeyBackgroundColor", "altKeyTextColor", "accentKeyBackgroundColor", "accentKeyTextColor",
            "keyPressHighlightColor", "keyShadowColor", "popupBackgroundColor", "popupTextColor",
            "spaceBarColor", "dividerColor", "clipboardEntryColor", "genericActiveBackgroundColor",
            "genericActiveForegroundColor")
        assertEquals(expectedTokens, (0 until list.adapter.count).map { list.adapter.getItem(it) })
        assertEquals(4, list.checkedItemPosition)
        val first = list.adapter.getView(0, null, list) as LinearLayout
        assertEquals(activity.dp(20), first.getChildAt(0).layoutParams.width)
        assertEquals(ThemeManager.activeTheme.backgroundColor,
            (first.getChildAt(0).background as GradientDrawable).color!!.defaultColor)
        val rebound = list.adapter.getView(10, first, list) as LinearLayout
        assertSame(first, rebound)
        assertEquals("accent Key Background Color", (rebound.getChildAt(1) as TextView).text.toString())
        assertEquals(ThemeManager.activeTheme.accentKeyBackgroundColor,
            (rebound.getChildAt(0).background as GradientDrawable).color!!.defaultColor)
        select(picker, 10)
        assertEquals(listOf("before", "theme:accentKeyBackgroundColor"), events)
        assertFalse(picker.isShowing)
        select(show(activity, before = { fail("Cancelled picker must not snapshot") }), 2)
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
    }

    @Test @Config(sdk = [31])
    fun monetOptionUsesTheExistingPlatformGateAndSnapshotsBeforeReturningAResourceRef() = page { activity ->
        val events = mutableListOf<String>()
        var selected: String? = null
        val dialog = show(activity, ref = "system_accent1_500", before = { events += "before" },
            change = { color, ref -> assertNull(color); selected = ref; events += "change" })
        val supportsMonet = ThemeMonet.supportsCustomMappingEditor(activity)
        assertEquals(if (supportsMonet) 4 else 3, dialog.listView.adapter.count)
        if (supportsMonet) {
            assertEquals(activity.getString(R.string.text_keyboard_layout_key_color_mode_monet_pick),
                dialog.listView.adapter.getItem(3).toString())
            select(dialog, 3)
            assertTrue(events.isEmpty())
            val picker = ShadowDialog.getLatestDialog() as AlertDialog
            assertTrue(picker.listView.adapter.count > 0)
            val resource = picker.listView.adapter.getItem(0) as SystemColorResourceId
            select(picker, 0)
            assertEquals(listOf("before", "change"), events)
            assertEquals(resource.resourceId, selected)
            val row = KeyColorEditor.createRow(activity, title, 0, selected, -1, onClick = {})
            assertEquals(LayoutKeyColorResolver.resolve(activity, ThemeManager.activeTheme, 0, selected), swatchColor(row))
        }
    }
}
