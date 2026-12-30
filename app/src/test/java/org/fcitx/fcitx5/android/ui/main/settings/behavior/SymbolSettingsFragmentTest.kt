/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.app.Activity
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ListView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.allViews
import androidx.preference.Preference
import com.google.android.material.button.MaterialButton
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.picker.SymbolCatalogType
import org.fcitx.fcitx5.android.input.picker.SymbolCatalogs
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [30], qualifiers = "w360dp-h640dp-mdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class],
)
class SymbolSettingsFragmentTest {

    private var restorePrefs: (() -> Unit)? = null
    private val createdFiles = mutableListOf<java.io.File>()

    @Before
    fun saveState() {
        val symbols = AppPrefs.getInstance().symbols
        val previous = SymbolCatalogType.entries.associateWith { symbols.catalogPreference(it).getValue() }
        restorePrefs = {
            previous.forEach { (type, value) -> symbols.catalogPreference(type).setValue(value) }
            SymbolCatalogs.invalidate()
        }
    }

    @After
    fun cleanup() {
        createdFiles.forEach { it.delete() }
        createdFiles.clear()
        restorePrefs?.invoke()
    }

    class HostActivity : SettingsUiActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            setContentView(FrameLayout(this).apply { id = android.R.id.content })
        }

        fun attachFragment() = SymbolSettingsFragment().also {
            supportFragmentManager.beginTransaction()
                .replace(android.R.id.content, it)
                .commitNow()
        }
    }

    @Test
    fun catalogDialogShowsChoiceListAndSwitchesBackToBuiltin() {
        val customName = "custom_test_symbols.json"
        val file = requireNotNull(UserConfigFiles.symbolCatalogFile(SymbolCatalogType.Symbols.subDir, customName))
        file.parentFile?.mkdirs()
        file.writeText("""{"groups":[{"names":{"zh":"测试"},"symbols":["★"]}]}""")
        createdFiles += file

        AppPrefs.getInstance().symbols.symbolCatalogSymbols.setValue(customName)
        SymbolCatalogs.invalidate()

        Robolectric.buildActivity(HostActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val fragment = activity.attachFragment()
            shadowOf(Looper.getMainLooper()).idle()

            val pref = requireNotNull(fragment.findPreference<Preference>("symbol_catalog_symbols"))
            assertEquals(activity.getString(R.string.symbol_catalog_summary_custom, customName), pref.summary)

            // Clicking the preference opens a dialog whose single-choice list is attached and visible.
            pref.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val listView = requireNotNull(dialog.listView)
            assertNotNull("Single-choice list must be attached to the dialog view hierarchy", listView.parent)
            assertEquals(View.VISIBLE, listView.visibility)
            assertEquals(UserConfigFiles.SYMBOL_CATALOG_BUILTIN, listView.adapter.getItem(0))
            assertTrue("Footer directory hint should be attached", listView.footerViewsCount >= 1)
            assertEquals(View.VISIBLE, dialog.getButton(DialogInterface.BUTTON_POSITIVE).visibility)

            // Selecting the built-in entry switches back immediately.
            val builtinRow = listView.adapter.getView(0, null, listView)
            assertNull("Built-in row must not show a delete button", builtinRow.allViews.filterIsInstance<ImageButton>().firstOrNull())
            builtinRow.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(UserConfigFiles.SYMBOL_CATALOG_BUILTIN, SymbolCatalogs.selectedName(SymbolCatalogType.Symbols))
            assertEquals(activity.getString(R.string.symbol_catalog_summary_builtin), pref.summary)

            // Reopening while on built-in hides the restore-default button.
            pref.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val builtinDialog = ShadowDialog.getLatestDialog() as AlertDialog
            assertEquals(View.GONE, builtinDialog.getButton(DialogInterface.BUTTON_POSITIVE).visibility)
            builtinDialog.dismiss()

            // Switching via the positive "恢复默认" button also restores built-in.
            AppPrefs.getInstance().symbols.symbolCatalogSymbols.setValue(customName)
            pref.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val restoreDialog = ShadowDialog.getLatestDialog() as AlertDialog
            restoreDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(UserConfigFiles.SYMBOL_CATALOG_BUILTIN, SymbolCatalogs.selectedName(SymbolCatalogType.Symbols))
            assertEquals(activity.getString(R.string.symbol_catalog_summary_builtin), pref.summary)
        }
    }

    @Test
    fun materialDialogExportsBuiltinTemplateAndCurrentSource() {
        val type = SymbolCatalogType.Emoji
        val customName = "custom_export_emoji.json"
        val customContent = "\uFEFF// user source\n" +
            """{"groups":[{"names":{"zh":"自定义表情"},"symbols":["🙂"]}]}"""
        val file = requireNotNull(UserConfigFiles.symbolCatalogFile(type.subDir, customName))
        file.parentFile?.mkdirs()
        file.writeText(customContent)
        createdFiles += file
        AppPrefs.getInstance().symbols.symbolCatalogEmoji.setValue(customName)
        SymbolCatalogs.invalidate()

        Robolectric.buildActivity(HostActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val fragment = activity.attachFragment()
            shadowOf(Looper.getMainLooper()).idle()

            val pref = requireNotNull(fragment.findPreference<Preference>("symbol_catalog_emoji"))
            pref.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val buttons = dialog.window!!.decorView.allViews.filterIsInstance<MaterialButton>()
            val exportTemplate = buttons.single {
                it.text.toString() == activity.getString(R.string.symbol_catalog_export_template)
            }
            val exportCurrent = buttons.single {
                it.text.toString() == activity.getString(R.string.symbol_catalog_export_current)
            }

            exportTemplate.performClick()
            val templateRequest = shadowOf(activity).nextStartedActivityForResult.intent
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, templateRequest.action)
            assertEquals("application/json", templateRequest.type)
            assertEquals("emoji.json", templateRequest.getStringExtra(Intent.EXTRA_TITLE))
            val templateDestination = Uri.parse("content://test/symbol-template.json")
            val templateOutput = ByteArrayOutputStream()
            shadowOf(activity.contentResolver).registerOutputStream(templateDestination, templateOutput)
            shadowOf(activity).receiveResult(
                templateRequest, Activity.RESULT_OK, Intent().setData(templateDestination)
            )
            val expectedTemplate = activity.assets.open(type.assetPath).use { it.readBytes() }
            waitUntil { templateOutput.toByteArray().contentEquals(expectedTemplate) }

            exportCurrent.performClick()
            val currentRequest = shadowOf(activity).nextStartedActivityForResult.intent
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, currentRequest.action)
            assertEquals("application/json", currentRequest.type)
            assertEquals(customName, currentRequest.getStringExtra(Intent.EXTRA_TITLE))
            val currentDestination = Uri.parse("content://test/current-symbol-source.json")
            val currentOutput = ByteArrayOutputStream()
            shadowOf(activity.contentResolver).registerOutputStream(currentDestination, currentOutput)
            shadowOf(activity).receiveResult(
                currentRequest, Activity.RESULT_OK, Intent().setData(currentDestination)
            )
            waitUntil { currentOutput.toString("UTF-8") == customContent }
        }
    }

    @Test
    fun deleteCustomCatalogRemovesFileAndFallsBackToBuiltinWhenActive() {
        val activeName = "custom_active_symbols.json"
        val otherName = "custom_other_symbols.json"
        val activeFile = requireNotNull(UserConfigFiles.symbolCatalogFile(SymbolCatalogType.Symbols.subDir, activeName))
        val otherFile = requireNotNull(UserConfigFiles.symbolCatalogFile(SymbolCatalogType.Symbols.subDir, otherName))
        activeFile.parentFile?.mkdirs()
        activeFile.writeText("""{"groups":[{"names":{"zh":"测试1"},"symbols":["★"]}]}""")
        otherFile.writeText("""{"groups":[{"names":{"zh":"测试2"},"symbols":["☆"]}]}""")
        createdFiles += activeFile
        createdFiles += otherFile

        AppPrefs.getInstance().symbols.symbolCatalogSymbols.setValue(activeName)
        SymbolCatalogs.invalidate()

        Robolectric.buildActivity(HostActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val fragment = activity.attachFragment()
            shadowOf(Looper.getMainLooper()).idle()

            val pref = requireNotNull(fragment.findPreference<Preference>("symbol_catalog_symbols"))
            pref.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val listView = requireNotNull(dialog.listView)

            // Find the non-selected custom item and delete it without changing active selection.
            val otherIndex = (0 until listView.adapter.count).first { listView.adapter.getItem(it) == otherName }
            val otherRow = listView.adapter.getView(otherIndex, null, listView)
            val otherDelete = requireNotNull(otherRow.allViews.filterIsInstance<ImageButton>().firstOrNull())
            otherDelete.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            val confirmOther = ShadowDialog.getLatestDialog() as AlertDialog
            confirmOther.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            // Allow Dispatchers.IO deletion coroutine to finish.
            val deadline = System.currentTimeMillis() + 5_000
            while (otherFile.exists() && System.currentTimeMillis() < deadline) {
                Thread.sleep(20)
                shadowOf(Looper.getMainLooper()).idle()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("Deleted non-active custom file should be removed", otherFile.exists())
            assertEquals(activeName, SymbolCatalogs.selectedName(SymbolCatalogType.Symbols))

            // Now delete the currently active custom item; selection must fall back to built-in.
            val refreshedList = awaitCatalogList { names ->
                activeName in names && otherName !in names
            }
            val activeIndex = (0 until refreshedList.adapter.count).first { refreshedList.adapter.getItem(it) == activeName }
            val activeRow = refreshedList.adapter.getView(activeIndex, null, refreshedList)
            val activeDelete = requireNotNull(activeRow.allViews.filterIsInstance<ImageButton>().firstOrNull())
            activeDelete.performClick()
            shadowOf(Looper.getMainLooper()).idle()

            val confirmActive = ShadowDialog.getLatestDialog() as AlertDialog
            confirmActive.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            val deadline2 = System.currentTimeMillis() + 5_000
            while ((activeFile.exists() ||
                    SymbolCatalogs.selectedName(SymbolCatalogType.Symbols) != UserConfigFiles.SYMBOL_CATALOG_BUILTIN) &&
                System.currentTimeMillis() < deadline2
            ) {
                Thread.sleep(20)
                shadowOf(Looper.getMainLooper()).idle()
            }
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("Deleted active custom file should be removed", activeFile.exists())
            assertEquals(UserConfigFiles.SYMBOL_CATALOG_BUILTIN, SymbolCatalogs.selectedName(SymbolCatalogType.Symbols))
            assertEquals(activity.getString(R.string.symbol_catalog_summary_builtin), pref.summary)
        }
    }

    private fun awaitCatalogList(matches: (List<String>) -> Boolean): ListView {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            val dialog = ShadowDialog.getLatestDialog() as? AlertDialog
            val listView = dialog?.takeIf { it.isShowing }?.listView
            val names = listView?.adapter?.let { adapter ->
                (0 until adapter.count).mapNotNull { adapter.getItem(it) as? String }
            }
            if (listView != null && names != null && matches(names)) {
                return listView
            }
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for the refreshed catalog dialog")
    }

    private fun waitUntil(predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for symbol catalog export")
    }
}
