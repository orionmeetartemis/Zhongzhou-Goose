/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.allViews
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.job
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.BundledPresets
import org.fcitx.fcitx5.android.data.prefs.SplitKeyboardStateManager
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeFamily
import org.fcitx.fcitx5.android.data.theme.ThemeFilesManager
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.data.theme.ThemeStoragePaths
import org.fcitx.fcitx5.android.data.theme.withDefaultThemeBindings
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-mdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class])
class ThemeLibraryUiTest {
    @Test fun qrWriteFailureShowsImportErrorWithoutPublishingTheme() = checkQrSave(detach = false)
    @Test fun qrSaveAfterDetachPublishesThemeWithoutCallingTheView() = checkQrSave(detach = true)

    private fun checkQrSave(detach: Boolean) {
        val activity = Robolectric.buildActivity(Host::class.java).setup()
        val host = activity.get()
        val fragment = Fragment(android.R.layout.simple_list_item_1)
        var callbackReceived = false
        val manager = ThemeShareImportManager(fragment, { null }) { _, _, _ -> callbackReceived = true }
        val name = if (detach) "QR detached view" else "QR failed write"
        val theme = ThemePreset.PixelLight.deriveCustomNoBackground(name)
        val file = ThemeStoragePaths.json(FcitxApplication.getInstance().themeFilesDirectory, theme.name)
        val temp = File(file.parentFile, "${file.name}.tmp")
        val main = shadowOf(Looper.getMainLooper())
        try {
            host.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
            main.idle()
            assertNull(ThemeManager.getTheme(theme.name))
            val viewJob = fragment.viewLifecycleOwner.lifecycleScope.coroutineContext.job
            if (!detach) assertTrue(temp.mkdirs())
            // saveThemeFiles is synchronized. Keep it pending until the view has been removed.
            synchronized(ThemeFilesManager) {
                ReflectionHelpers.callInstanceMethod<Void>(
                    manager, "importDecodedTheme",
                    ReflectionHelpers.ClassParameter.from(Theme.Custom::class.java, theme),
                    ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType!!, false)
                )
                main.idle()
                if (detach) host.supportFragmentManager.beginTransaction().remove(fragment).commitNow()
            }
            val deadline = System.nanoTime() + 5_000_000_000L
            while (viewJob.children.any() && System.nanoTime() < deadline) {
                Thread.sleep(5)
                main.idle()
            }
            assertFalse("Import did not complete", viewJob.children.any())
            assertFalse(callbackReceived)
            if (detach) {
                assertTrue(file.isFile)
                assertNotNull(ThemeManager.getTheme(theme.name))
            } else {
                assertFalse(file.exists())
                assertNull(ThemeManager.getTheme(theme.name))
                val dialog = ShadowDialog.getLatestDialog() as AlertDialog
                assertTrue(dialog.isShowing)
                val title = dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)
                assertEquals(host.getString(R.string.import_error), title?.text.toString())
                dialog.dismiss()
            }
        } finally {
            activity.pause().stop().destroy()
            temp.delete()
            file.delete()
            ThemeManager.refreshThemes(ThemeFilesManager.listThemes())
        }
    }

    class Host : SettingsUiActivity()

    @Before fun initializePreviewKeyboard() { SplitKeyboardStateManager.init(RuntimeEnvironment.getApplication()) }

    private fun layout(view: View, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    private fun openLibrary(host: Host): AlertDialog {
        ReflectionHelpers.callInstanceMethod<Unit>(BundledPresets, "install")
        ThemeManager.refreshThemes(ThemeFilesManager.listThemes())
        val fragment = ThemeFragment()
        host.supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
        val link = fragment.requireView().allViews.filterIsInstance<TextView>().first { it.text == "全部皮肤" }
        (link.parent as View).performClick()
        return ShadowDialog.getLatestDialog() as AlertDialog
    }

    private fun measureLibrary(dialog: AlertDialog, availableHeight: Int): RecyclerView {
        val panel = dialog.findViewById<View>(androidx.appcompat.R.id.parentPanel)!!
        panel.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(availableHeight, View.MeasureSpec.AT_MOST))
        panel.layout(0, 0, panel.measuredWidth, panel.measuredHeight)
        return panel.allViews.filterIsInstance<RecyclerView>().single()
    }

    @Test fun bindingMenuChangesTheChosenCardWithoutSelectingItAndCanUnlink() = withDefaultThemeBindings(
        "水彩", ThemePreset.PixelLight.name, ThemePreset.PixelDark.name
    ) {
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        try {
            val host = controller.get()
            openLibrary(host).dismiss()
            val fragment = host.supportFragmentManager.fragments.filterIsInstance<ThemeFragment>().single()
            val kit = ThemeManager.getAllThemeFamilies().single { it.containsName("水彩") }
            val builtIn = ThemeManager.getAllThemeFamilies().single { it.containsName(ThemePreset.PixelLight.name) }
            ThemeManager.selectThemeFamily(builtIn, preferDark = false)
            val before = ThemeManager.activeTheme
            val main = shadowOf(Looper.getMainLooper())
            fun pick(family: ThemeFamily, label: String, choice: String) {
                ReflectionHelpers.callInstanceMethod<Unit>(fragment, "showFamilyMenu",
                    ReflectionHelpers.ClassParameter.from(ThemeFamily::class.java, family))
                val sheet = ShadowDialog.getLatestDialog() as AlertDialog
                val texts = sheet.window!!.decorView.allViews.filterIsInstance<TextView>().toList()
                assertTrue(texts.any { it.text == "绑定图标主题" })
                assertTrue(texts.any { it.text == "绑定字体集" })
                assertTrue(texts.none { it.text == "使用配套布局" })
                val title = texts.single { it.text == label }
                ((title.parent as View).parent as View).performClick()
                val deadline = System.nanoTime() + 12_000_000_000L
                while (ShadowDialog.getLatestDialog() === sheet && System.nanoTime() < deadline) {
                    main.idle()
                    Thread.sleep(5)
                }
                val picker = ShadowDialog.getLatestDialog() as AlertDialog
                assertNotSame(sheet, picker)
                val list = picker.listView
                val index = (0 until list.count).first { list.getItemAtPosition(it).toString().startsWith(choice) }
                list.performItemClick(list.adapter.getView(index, null, list), index, list.adapter.getItemId(index))
                picker.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                main.idle()
            }
            assertEquals(listOf("水彩"), ThemeManager.themesBindingFontSet("水彩").map { it.name })
            pick(kit, "绑定字体集", "跟随全局")
            assertTrue(ThemeManager.themesBindingFontSet("水彩").isEmpty())
            assertEquals(before, ThemeManager.activeTheme)
            pick(builtIn, "绑定字体集", "水彩")
            assertEquals(2, ThemeManager.themesBindingFontSet("水彩").size)
            assertEquals("水彩", org.fcitx.fcitx5.android.input.font.FontSets.activeEffectiveSetName(host))
            pick(builtIn, "绑定字体集", "跟随全局")
            assertTrue(ThemeManager.themesBindingFontSet("水彩").isEmpty())
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun libraryUsesTheRemainingWindowHeightAndKeepsTheFullActionRowWhenResized() {
        RuntimeEnvironment.setFontScale(1.6f)
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        try {
            val dialog = openLibrary(controller.get())
            val insets = Rect().also { dialog.window!!.decorView.background.getPadding(it) }
            assertEquals(16, insets.top)
            assertEquals(16, insets.bottom)
            val panel = dialog.findViewById<View>(androidx.appcompat.R.id.parentPanel)!!
            val title = dialog.findViewById<View>(androidx.appcompat.R.id.topPanel)!!
            val footer = dialog.findViewById<View>(androidx.appcompat.R.id.buttonPanel)!!
            val row = dialog.getButton(AlertDialog.BUTTON_POSITIVE).parent as View
            for (height in listOf(740, 340, 740)) {
                val grid = measureLibrary(dialog, height)
                assertEquals(height, panel.height)
                assertEquals(height - title.height - footer.height, grid.height)
                assertTrue(grid.height > 0)
                assertTrue("The full action row must be visible", footer.height >= row.height && row.height >= 48)
                assertTrue(grid.canScrollVertically(1))
            }
            val grid = measureLibrary(dialog, 340)
            val last = grid.adapter!!.itemCount - 1
            grid.scrollToPosition(last)
            measureLibrary(dialog, 340)
            assertEquals(last, (grid.layoutManager as GridLayoutManager).findLastVisibleItemPosition())
            assertEquals(340, footer.bottom)
        } finally { controller.pause().stop().destroy(); RuntimeEnvironment.setFontScale(1f) }
    }

    @Test fun shortLibraryWrapsItsCardsAndActions() {
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        try {
            val dialog = openLibrary(controller.get())
            val grid = measureLibrary(dialog, 740)
            grid.itemAnimator = null
            (grid.adapter as ThemeFamilyAdapter).submit(listOf(ThemeManager.activeThemeFamily()), null)
            measureLibrary(dialog, 740)
            val panel = dialog.findViewById<View>(androidx.appcompat.R.id.parentPanel)!!
            assertTrue(panel.height < 740)
            assertTrue(grid.height >= grid.getChildAt(0).height)
            assertFalse(grid.canScrollVertically(1))
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun dualCardUsesTheTwoFullSizeSinglePreviewsOnOppositeSidesOfTheDiagonal() {
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        try {
            val light = ThemePreset.PixelLight
            val dark = ThemePreset.PixelDark
            val ui = ThemeFamilyCardUi(controller.get(), horizontal = false)
            fun render(family: ThemeFamily): Bitmap {
                ui.bind(family, selected = false, deletionMode = false, showMore = false, onClick = {}, onMoreClick = {})
                layout(ui.root, 168, 150)
                return Bitmap.createBitmap(ui.card.width, ui.card.height, Bitmap.Config.ARGB_8888).also { ui.card.draw(Canvas(it)) }
            }
            val singleLight = ThemeFamily("light", "light", light, null)
            val singleDark = ThemeFamily("dark", "dark", null, dark)
            val a = render(singleLight)
            val b = render(singleDark)
            val pair = render(ThemeFamily("pair", "pair", light, dark))
            var lightPixels = 0
            var darkPixels = 0
            val inset = 7
            for (y in 12 until a.height - 12 step 3) for (x in 12 until a.width - 12 step 3) {
                val edgeY = inset + (x - inset).toFloat() * (a.height - 2 * inset) / (a.width - 2 * inset)
                if (kotlin.math.abs(y - edgeY) < 3 || a.getPixel(x, y) == b.getPixel(x, y)) continue
                val expected = if (y > edgeY) { lightPixels++; a } else { darkPixels++; b }
                assertEquals("pixel ($x,$y)", expected.getPixel(x, y), pair.getPixel(x, y))
            }
            assertTrue(lightPixels > 150 && darkPixels > 150)
            assertTrue(render(singleDark).sameAs(b))
            ui.cleanup()
        } finally { controller.pause().stop().destroy() }
    }

    @Test fun allSkinsActionsShareARowInBrowseAndSelectionModes() {
        RuntimeEnvironment.setFontScale(1.6f)
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        try {
            val dialog = openLibrary(controller.get())
            val buttons = listOf(AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE)
                .map(dialog::getButton)
            val panel = dialog.findViewById<View>(androidx.appcompat.R.id.buttonPanel)!!
            fun assertRow() {
                panel.measure(View.MeasureSpec.makeMeasureSpec(264, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                panel.layout(0, 0, 264, panel.measuredHeight)
                assertEquals(1, buttons.map { it.top }.distinct().size)
                assertTrue(buttons.zipWithNext().all { (a, b) -> a.right <= b.left })
                for (button in buttons) {
                    assertTrue("${button.text}: ${button.width} × ${button.height}", button.width >= 48 && button.height >= 48)
                    assertTrue("${button.text} must be fully readable", button.right <= 264 && button.layout.getEllipsisCount(button.lineCount - 1) == 0)
                }
            }
            assertRow()
            buttons[1].performClick()
            assertEquals("取消", buttons[1].text.toString())
            assertRow()
            buttons[1].performClick()
            assertEquals("批量删除", buttons[1].text.toString())
            buttons[2].performClick()
            assertFalse(dialog.isShowing)
        } finally { controller.pause().stop().destroy(); RuntimeEnvironment.setFontScale(1f) }
    }

    @Test fun shrinkingOnlyTheScrollViewportKeepsTheThemePreviewAtItsOriginalSize() {
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        try {
            val fragment = ThemeFragment()
            controller.get().supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
            val scroll = fragment.requireView()
            val preview = ReflectionHelpers.getField<KeyboardPreviewUi>(fragment, "previewUi")
            fun sizeAt(width: Int, height: Int): Pair<Int, Int> {
                scroll.layoutParams = scroll.layoutParams.apply { this.width = width; this.height = height }
                layout(scroll, width, height)
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(width, scroll.width)
                assertEquals(height, scroll.height)
                return preview.intrinsicWidth to preview.intrinsicHeight
            }
            val before = sizeAt(360, 720)
            assertTrue(before.first > 0 && before.second > 0)
            assertEquals(before, sizeAt(360, 340))
            assertEquals(before, sizeAt(360, 720))
            val narrower = sizeAt(250, 600)
            assertTrue("Resized preview $narrower should fit a narrower window than $before", narrower.first < before.first)
        } finally { controller.pause().stop().destroy() }
    }
}
