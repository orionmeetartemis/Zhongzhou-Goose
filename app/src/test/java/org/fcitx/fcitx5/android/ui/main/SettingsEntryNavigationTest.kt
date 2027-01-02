/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main

import android.content.DialogInterface
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Looper
import android.os.UserManager
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.view.menu.MenuItemImpl
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.fragment.findNavController
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.DirectRimeConfig
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.testing.FcitxDaemonTestDelegate
import org.fcitx.fcitx5.android.testing.FcitxDaemonTestShadow
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.editing.TextEditingStyle
import org.fcitx.fcitx5.android.input.keyboard.StrokeGestureSensitivityLevel
import org.fcitx.fcitx5.android.input.preedit.AuxiliaryAlignment
import org.fcitx.fcitx5.android.input.preedit.PreeditCursorStyle
import org.fcitx.fcitx5.android.ui.main.modified.MyListPreferenceDialogFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardGroupFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.KeyboardSettingsFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.AdvancedSettingsFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.DataBackupFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.PopupEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.RimeDataUpdatesFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.TextKeyboardLayoutEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.TextKeyboardLayoutProfileManagerActivity
import org.fcitx.fcitx5.android.ui.main.settings.group.SettingsGroupFragment
import org.fcitx.fcitx5.android.ui.main.settings.im.InputMethodConfigFragment
import org.fcitx.fcitx5.android.ui.main.settings.behavior.webdav.WebDavSyncActivity
import org.fcitx.fcitx5.android.ui.main.settings.im.RimeEngineManagerActivity
import org.fcitx.fcitx5.android.ui.main.settings.im.RimeUserDictionariesActivity
import org.fcitx.fcitx5.android.ui.main.settings.voice.JsVoicePluginsActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.ui.main.settings.search.SettingsSearchIndex
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.update.ReleaseInfo
import org.fcitx.fcitx5.android.ui.main.update.UpdateCheckActivity
import org.fcitx.fcitx5.android.ui.main.update.UpdatePrefs
import org.fcitx.fcitx5.android.utils.Const
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class, FcitxDaemonTestShadow::class])
class SettingsEntryNavigationTest {
    private var originalAppPrefs: AppPrefs? = null
    private lateinit var navigationStorage: SharedPreferences

    @Before fun prepareDaemon() {
        val application = RuntimeEnvironment.getApplication()
        originalAppPrefs = AppPrefs.getInstance()
        // The editor shadow binds AppPrefs to editor-test, but real preference widgets use the
        // default file. Rebind only this test to the same storage used by PreferenceManager.
        val storageContext = if (Build.VERSION.SDK_INT >= 24 &&
            !application.getSystemService(UserManager::class.java).isUserUnlocked) {
            application.createDeviceProtectedStorageContext()
        } else application
        navigationStorage = PreferenceManager.getDefaultSharedPreferences(storageContext)
        ReflectionHelpers.setStaticField(AppPrefs::class.java, "instance", null)
        AppPrefs.init(navigationStorage)
        FcitxDaemonTestShadow.install(SettingsNavigationDaemonDelegate())
    }

    @After fun resetDaemon() {
        try {
            if (::navigationStorage.isInitialized) {
                val current = AppPrefs.getInstance()
                val listener = ReflectionHelpers.getField<SharedPreferences.OnSharedPreferenceChangeListener>(
                    current, "onSharedPreferenceChangeListener")
                navigationStorage.unregisterOnSharedPreferenceChangeListener(listener)
            }
        } finally {
            originalAppPrefs?.let { ReflectionHelpers.setStaticField(AppPrefs::class.java, "instance", it) }
            FcitxDaemonTestShadow.reset()
        }
    }

    private fun page(block: (MainActivity, () -> PreferenceFragmentCompat) -> Unit) {
        // STARTED is enough to navigate; About's foreground release check is outside this test.
        val controller = Robolectric.buildActivity(MainActivity::class.java, Intent()).create().start().resume().visible()
        try {
            val activity = controller.get()
            val nav = activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
            fun current(): PreferenceFragmentCompat {
                shadowOf(Looper.getMainLooper()).idle()
                nav.childFragmentManager.executePendingTransactions()
                shadowOf(Looper.getMainLooper()).idle()
                return nav.childFragmentManager.primaryNavigationFragment as PreferenceFragmentCompat
            }
            block(activity, ::current)
        } finally { controller.pause().stop().destroy() }
    }

    private fun PreferenceGroup.entries(): List<Preference> = (0 until preferenceCount).map(::getPreference)
    private fun PreferenceGroup.find(title: CharSequence): Preference = entries().firstOrNull { it.title == title }
        ?: entries().filterIsInstance<PreferenceGroup>().firstNotNullOfOrNull { group ->
            runCatching { group.find(title) }.getOrNull()
        } ?: error("Missing preference: $title")

    @Test fun auxiliaryAlignmentPersistsFromTheCandidateStylePage() = page { activity, current ->
        val preference = AppPrefs.getInstance().keyboard.auxiliaryAlignment
        val previous = navigationStorage.getString(preference.key, null)
        try {
            assertTrue(navigationStorage.edit().remove(preference.key).commit())
            val host = activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
            host.navController.navigate(SettingsRoute.KeyboardGroup(KeyboardGroupFragment.GROUP_CANDIDATE))
            val page = current() as KeyboardGroupFragment
            val row = requireNotNull(page.findPreference<ListPreference>(preference.key))
            assertEquals("辅助候选栏", row.title)
            assertEquals(listOf("跟随编码", "尾部紧凑"), row.entries.toList())
            assertEquals("跟随编码", row.summary)
            val accent = requireNotNull(page.findPreference<ListPreference>("candidate_accent"))
            assertEquals("跟随主题", accent.summary)
            assertEquals(7, accent.entries.size)
            for (key in listOf("auxiliary_gradient", "preedit_single_line", "preedit_idle_date")) {
                val option = requireNotNull(page.findPreference<SwitchPreferenceCompat>(key))
                assertFalse(option.isChecked)
                option.performClick()
                assertTrue(navigationStorage.getBoolean(key, false))
                option.performClick()
                assertFalse(navigationStorage.getBoolean(key, true))
            }
            for (choice in listOf(AuxiliaryAlignment.End, AuxiliaryAlignment.Follow)) {
                val manager = page.parentFragmentManager
                row.performClick()
                manager.executePendingTransactions()
                shadowOf(Looper.getMainLooper()).idle()
                val dialog = manager.fragments.filterIsInstance<MyListPreferenceDialogFragment>().single()
                assertSame(row, dialog.preference)
                val list = (dialog.requireDialog() as AlertDialog).listView
                assertEquals(row.findIndexOfValue(row.value), list.checkedItemPosition)
                val index = row.findIndexOfValue(choice.name)
                assertTrue(list.performItemClick(null, index, list.adapter.getItemId(index)))
                shadowOf(Looper.getMainLooper()).idle()
                manager.executePendingTransactions()
                assertEquals(activity.getString(choice.stringRes), row.summary)
                assertEquals(choice, preference.getValue())
                assertEquals(choice.name, navigationStorage.getString(preference.key, null))
            }
        } finally {
            assertTrue(navigationStorage.edit().putString(preference.key, previous).commit())
        }
    }

    @Test fun freshBehaviorPageDefaultsToMediumAndDoesNotExposeDistances() = page { activity, current ->
        val preferences = AppPrefs.getInstance().keyboard
        val key = preferences.strokeGestureSensitivity.key
        val storage = preferences.strokeGestureSensitivity.sharedPreferences
        val previous = storage.all[key]
        try {
            assertTrue(storage.edit().remove(key).commit())
            assertEquals(StrokeGestureSensitivityLevel.MEDIUM, preferences.strokeGestureSensitivity.getValue())
            val host = activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
            host.navController.navigate(SettingsRoute.KeyboardGroup(KeyboardGroupFragment.GROUP_BEHAVIOR))
            val sensitivity = requireNotNull((current() as KeyboardGroupFragment)
                .findPreference<ListPreference>(key))
            assertEquals("MEDIUM", sensitivity.value)
            assertEquals(listOf("低", "中", "高"), sensitivity.entries.toList())
            assertEquals("中", sensitivity.summary.toString())
            assertFalse(sensitivity.summary.toString().contains("dp"))
            assertFalse(sensitivity.summary.toString().any(Char::isDigit))
            assertNull(sensitivity.dialogMessage)
        } finally {
            val editor = storage.edit()
            when (previous) {
                null -> editor.remove(key)
                is String -> editor.putString(key, previous)
                else -> error("Unexpected sensitivity fixture type: ${previous.javaClass.simpleName}")
            }
            assertTrue(editor.commit())
        }
    }

    @Test fun behaviorPagePlacesSensitivityDirectlyBelowTheStrokeSwitchWithThreeChoices() = page { activity, current ->
        val preferences = AppPrefs.getInstance().keyboard
        val oldEnabled = preferences.strokeGestureEnabled.getValue()
        val oldSensitivity = preferences.strokeGestureSensitivity.getValue()
        try {
            preferences.strokeGestureEnabled.setValue(true)
            preferences.strokeGestureSensitivity.setValue(StrokeGestureSensitivityLevel.HIGH)
            val host = activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
            host.navController.navigate(SettingsRoute.KeyboardGroup(KeyboardGroupFragment.GROUP_BEHAVIOR))
            val behavior = current() as KeyboardGroupFragment
            val entries = behavior.preferenceScreen.entries()
            val switchIndex = entries.indexOfFirst { it.key == preferences.strokeGestureEnabled.key }
            assertTrue(switchIndex >= 0)
            val sensitivity = entries[switchIndex + 1] as ListPreference
            assertEquals(preferences.strokeGestureSensitivity.key, sensitivity.key)
            assertSame(preferences.strokeGestureSensitivity.sharedPreferences, sensitivity.sharedPreferences)
            assertEquals(listOf("低", "中", "高"), sensitivity.entries.toList())
            assertEquals(listOf("LOW", "MEDIUM", "HIGH"), sensitivity.entryValues.toList())
            assertEquals(StrokeGestureSensitivityLevel.HIGH, preferences.strokeGestureSensitivity.getValue())
            assertEquals("HIGH", requireNotNull(sensitivity.sharedPreferences)
                .getString(preferences.strokeGestureSensitivity.key, null))
            assertTrue(sensitivity.isEnabled)
            val strokeSwitch = entries[switchIndex] as SwitchPreferenceCompat
            assertNull(strokeSwitch.summary)
            assertNull(sensitivity.dialogMessage)
            assertEquals("高", sensitivity.summary.toString())
        } finally {
            preferences.strokeGestureEnabled.setValue(oldEnabled)
            preferences.strokeGestureSensitivity.setValue(oldSensitivity)
        }
    }

    @Test fun sensitivityListDialogWritesThroughAndReopenedPageKeepsValueAfterToggling() = page { activity, current ->
        val preferences = AppPrefs.getInstance().keyboard
        val oldEnabled = preferences.strokeGestureEnabled.getValue()
        val oldSensitivity = preferences.strokeGestureSensitivity.getValue()
        val host = activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        fun openBehavior(): KeyboardGroupFragment {
            host.navController.navigate(SettingsRoute.KeyboardGroup(KeyboardGroupFragment.GROUP_BEHAVIOR))
            return current() as KeyboardGroupFragment
        }
        try {
            preferences.strokeGestureEnabled.setValue(true)
            preferences.strokeGestureSensitivity.setValue(StrokeGestureSensitivityLevel.MEDIUM)
            val behavior = openBehavior()
            val sensitivity = requireNotNull(behavior.findPreference<ListPreference>(preferences.strokeGestureSensitivity.key))
            assertSame(preferences.strokeGestureSensitivity.sharedPreferences, sensitivity.sharedPreferences)
            val dialogManager = behavior.parentFragmentManager
            val dialogTag = behavior.javaClass.name
            assertNull("A previous preference dialog must not block this click",
                dialogManager.findFragmentByTag(dialogTag))
            sensitivity.performClick()
            // MyPreferenceFragment uses the page's class name and commits show() asynchronously.
            // Finish this page's transaction; a global latest dialog may be null or unrelated.
            dialogManager.executePendingTransactions()
            shadowOf(Looper.getMainLooper()).idle()
            val dialogFragment = requireNotNull(dialogManager.findFragmentByTag(dialogTag)
                as? MyListPreferenceDialogFragment) { "Sensitivity list dialog was not created" }
            try {
                assertSame("The dialog must belong to the clicked sensitivity preference",
                    sensitivity, dialogFragment.preference)
                val dialog = requireNotNull(dialogFragment.dialog as? AlertDialog) {
                    "Sensitivity list dialog must create an AppCompat AlertDialog"
                }
                assertTrue("Sensitivity list dialog must be showing", dialog.isShowing)
                assertNull(sensitivity.dialogMessage)
                val messageView = dialog.findViewById<TextView>(android.R.id.message)
                assertTrue("Sensitivity choices must not show an explanation", messageView?.text.isNullOrEmpty())
                assertEquals(1, dialog.listView.checkedItemPosition)
                assertTrue("Selecting low sensitivity must be handled",
                    dialog.listView.performItemClick(null, 0, 0L))
                shadowOf(Looper.getMainLooper()).idle()
                dialogManager.executePendingTransactions()
                assertFalse("Selecting a choice must close the sensitivity dialog", dialog.isShowing)
                assertNull("The selected dialog must be removed", dialogManager.findFragmentByTag(dialogTag))
                assertEquals(StrokeGestureSensitivityLevel.LOW, preferences.strokeGestureSensitivity.getValue())
                assertEquals("LOW", requireNotNull(sensitivity.sharedPreferences)
                    .getString(preferences.strokeGestureSensitivity.key, null))
                assertEquals("LOW", sensitivity.value)
                assertEquals("低", sensitivity.summary.toString())
            } finally {
                dialogFragment.dismiss()
                dialogManager.executePendingTransactions()
                shadowOf(Looper.getMainLooper()).idle()
            }

            val switch = requireNotNull(behavior.findPreference<SwitchPreferenceCompat>(preferences.strokeGestureEnabled.key))
            switch.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(preferences.strokeGestureEnabled.getValue())
            assertFalse(sensitivity.isEnabled)
            assertEquals(StrokeGestureSensitivityLevel.LOW, preferences.strokeGestureSensitivity.getValue())
            switch.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(preferences.strokeGestureEnabled.getValue())
            assertTrue(sensitivity.isEnabled)
            assertEquals(StrokeGestureSensitivityLevel.LOW, preferences.strokeGestureSensitivity.getValue())

            assertTrue(host.navController.popBackStack())
            current()
            val reopened = requireNotNull(openBehavior()
                .findPreference<ListPreference>(preferences.strokeGestureSensitivity.key))
            assertNotSame(sensitivity, reopened)
            assertSame(preferences.strokeGestureSensitivity.sharedPreferences, reopened.sharedPreferences)
            assertEquals(StrokeGestureSensitivityLevel.LOW, preferences.strokeGestureSensitivity.getValue())
            assertEquals("LOW", requireNotNull(reopened.sharedPreferences)
                .getString(preferences.strokeGestureSensitivity.key, null))
            assertEquals("LOW", reopened.value)
            assertEquals("低", reopened.summary.toString())
            assertTrue(reopened.isEnabled)
        } finally {
            preferences.strokeGestureEnabled.setValue(oldEnabled)
            preferences.strokeGestureSensitivity.setValue(oldSensitivity)
        }
    }

    @Test fun homeHasOnlyTheKeyboardTestActionAndAboutIsTheLastMoreEntry() = page { activity, current ->
        val home = current() as MainFragment
        val menu = home.requireView().findViewById<MaterialToolbar>(R.id.toolbar).menu
        assertEquals(1, menu.size())
        val testInput = menu.getItem(0)
        assertEquals(R.id.keyboard_test_entry, testInput.itemId)
        assertTrue(testInput.isVisible && testInput.isEnabled)
        assertTrue((testInput as MenuItemImpl).requiresActionButton())
        val more = home.preferenceScreen.find(activity.getString(R.string.settings_home_category_more)) as PreferenceGroup
        assertEquals(activity.getString(R.string.about), more.entries().last().title)
        assertFalse(more.entries().any { it.title == activity.getString(R.string.faq) || it.title == activity.getString(R.string.developer) })
    }

    @Test fun homeVersionOpensUpdaterAndOnlyNewerCachedReleasesGetABadge() = page { activity, current ->
        val home = current() as MainFragment
        val about = home.preferenceScreen.find(activity.getString(R.string.about)) as SettingsHomeAboutPreference
        val newer = ReleaseInfo("v999999.0.0", "", "", emptyList(), Long.MAX_VALUE)
        val storage = PreferenceManager.getDefaultSharedPreferences(activity)
        val previous = storage.getString("update_release_cache_v1", null)
        try {
            about.showRelease(null)
            assertEquals(Const.versionName, about.summary)
            UpdatePrefs.saveReleaseCache(activity, newer)
            about.showRelease(UpdatePrefs.loadReleaseCache(activity))
            val view = activity.layoutInflater.inflate(about.layoutResource, home.listView, false)
            about.onBindViewHolder(PreferenceViewHolder.createInstanceForTests(view))
            val line = view.findViewById<TextView>(android.R.id.summary)
            assertEquals(Const.versionName + activity.getString(R.string.update_new_version_badge), line.text.toString())
            assertTrue(line.performClick())
            assertEquals(UpdateCheckActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
            assertSame(home, current())
            about.showRelease(newer.copy(tagName = Const.versionName, publishedAt = 0))
            assertEquals(Const.versionName, about.summary)
        } finally {
            storage.edit().putString("update_release_cache_v1", previous).commit()
        }
    }

    @Test fun aboutOpensFromHomeAndFaqFollowsTheGuideAndOpensItsUrl() = page { activity, current ->
        val home = current()
        home.preferenceScreen.find(activity.getString(R.string.about)).performClick()
        val about = current() as AboutFragment
        val groups = about.preferenceScreen.entries().filterIsInstance<PreferenceCategory>()
        assertEquals(
            listOf(
                activity.getString(R.string.direct_rime_app_name),
                activity.getString(R.string.version),
                activity.getString(R.string.source_code)
            ),
            groups.map { it.title.toString() }
        )
        val entries = groups.flatMap { it.entries() }.filterNot { it is PreferenceCategory }
        val guide = entries.single { it.title == activity.getString(R.string.direct_rime_about_guide) }
        val faq = entries[entries.indexOf(guide) + 1]
        assertEquals(activity.getString(R.string.faq), faq.title)
        faq.performClick()
        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(Const.faqUrl, intent.data.toString())
        val indexed = SettingsSearchIndex.entries(activity).single { it.titleRes == R.string.faq }
        assertEquals(SettingsRoute.About, indexed.route)
        assertEquals(listOf(R.string.about), indexed.pathRes)
    }

    @Test fun jsPluginSettingsOpensTheSameManagerFromConvenienceAndVoice() = page { activity, current ->
        current().preferenceScreen.find(activity.getString(R.string.settings_group_convenience)).performClick()
        val convenience = current() as SettingsGroupFragment
        convenience.preferenceScreen.find(activity.getString(R.string.js_voice_plugins_title)).performClick()
        val shortcut = shadowOf(activity).nextStartedActivity
        assertEquals(JsVoicePluginsActivity::class.java.name, shortcut.component?.className)
        assertTrue(convenience.findNavController().popBackStack())
        current().preferenceScreen.find(activity.getString(R.string.settings_group_input)).performClick()
        current().preferenceScreen.find(activity.getString(R.string.keyboard_category_voice)).performClick()
        current().preferenceScreen.find(activity.getString(R.string.js_voice_plugins_title)).performClick()
        val original = shadowOf(activity).nextStartedActivity
        assertEquals(shortcut.component, original.component)
        val indexed = SettingsSearchIndex.entries(activity).single { it.titleRes == R.string.js_voice_plugins_title }
        assertEquals(JsVoicePluginsActivity::class.java, indexed.activityClass)
        assertEquals(listOf(R.string.settings_search_group_android, R.string.settings_group_convenience), indexed.pathRes)
    }

    @Test fun developerOpensFromAdvanced() = page { activity, current ->
        current().preferenceScreen.find(activity.getString(R.string.settings_group_advanced)).performClick()
        val advanced = current() as AdvancedSettingsFragment
        advanced.preferenceScreen.find(activity.getString(R.string.developer)).performClick()
        assertTrue(current() is DeveloperFragment)
    }

    @Test fun engineEntriesFollowTheConfiguredInputWorkflow() = page { activity, current ->
        val rimeEngine = current().preferenceScreen.find(activity.getString(R.string.settings_home_category_rime_engine)) as PreferenceGroup
        assertEquals(
            listOf(
                activity.getString(R.string.rime_schema_selector_title),
                activity.getString(R.string.rime_resource_imports),
                activity.getString(R.string.user_dictionaries),
                activity.getString(R.string.settings_home_rime_data_updates),
                activity.getString(R.string.rime_engine_variants_title)
            ),
            rimeEngine.entries().map { it.title }
        )
        rimeEngine.find(activity.getString(R.string.rime_engine_variants_title)).performClick()
        assertEquals(RimeEngineManagerActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
        rimeEngine.find(activity.getString(R.string.rime_resource_imports)).performClick()
        assertEquals(org.fcitx.fcitx5.android.ui.main.settings.im.RimeResourceImportsActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className)
        rimeEngine.find(activity.getString(R.string.user_dictionaries)).performClick()
        assertEquals(RimeUserDictionariesActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className)
        rimeEngine.find(activity.getString(R.string.settings_home_rime_data_updates)).performClick()
        val dataAndUpdates = current() as RimeDataUpdatesFragment
        val sections = dataAndUpdates.preferenceScreen.entries().filterIsInstance<PreferenceCategory>()
        assertEquals(
            listOf(
                activity.getString(R.string.wanxiang_group),
                activity.getString(R.string.settings_rime_section_data)
            ),
            sections.map { it.title.toString() }
        )
        assertEquals(
            listOf("wanxiang_update", "scheme_update"),
            sections[0].entries().map { it.key }
        )
        assertEquals(
            listOf("UserDataDir", "DataDirManager", "ImportProfile", "rime_configuration_assistant",
                "DeployAction", "SynchronizeAction", "rime_clean_deploy"),
            sections[1].entries().map { it.key }
        )
        val indexedWanxiang = SettingsSearchIndex.entries(activity).single { it.titleRes == R.string.wanxiang_update }
        assertEquals(org.fcitx.fcitx5.android.ui.main.wanxiang.WanxiangUpdateActivity::class.java,
            indexedWanxiang.activityClass)
        val indexed = SettingsSearchIndex.entries(activity).single { it.titleRes == R.string.scheme_update_title }
        assertEquals(org.fcitx.fcitx5.android.ui.main.rimeupdate.RimeSchemeUpdateActivity::class.java, indexed.activityClass)
    }

    @Test fun engineSettingsGroupPrecedesDailyAdjustments() = page { activity, current ->
        val categories = current().preferenceScreen.entries().filterIsInstance<PreferenceGroup>()
        assertEquals(activity.getString(R.string.settings_home_category_rime_engine), categories.first().title)
        assertEquals(activity.getString(R.string.settings_home_category_daily), categories[1].title)
    }

    @Test fun layoutSelectorsOnlyOfferBuiltinAutoAndLocalEntriesWithoutOpeningAnEditor() = page { activity, current ->
        val prefs = AppPrefs.getInstance()
        val profile = "picker-only"
        val file = requireNotNull(UserConfigFiles.textKeyboardLayoutJson(profile))
        val original = """{"数字":[[{"type":"ReturnKey"}]],"editor":[[{"type":"ReturnKey"}]]}"""
        file.parentFile!!.mkdirs()
        file.writeText(original)
        prefs.keyboard.textKeyboardLayoutProfile.setValue(profile)
        prefs.keyboard.numericLayoutOverride.setValue("@wanxiang-number")
        prefs.textEditing.style.setValue(TextEditingStyle.Default)
        prefs.textEditing.layoutOverride.setValue("deleted")
        fun check(pref: Preference, auto: Int, builtin: Int) {
            pref.performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val dialog = ShadowDialog.getLatestDialog() as AlertDialog
            val list = requireNotNull(dialog.listView)
            assertEquals(0, list.checkedItemPosition)
            assertEquals(listOf(activity.getString(auto), activity.getString(builtin), "editor", "数字"),
                (0 until list.count).map { list.adapter.getItem(it).toString() })
            assertFalse(dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.isShown == true)
            list.performItemClick(list.getChildAt(1), 1, list.adapter.getItemId(1))
            assertEquals(activity.getString(builtin), pref.summary.toString())
            assertNull(shadowOf(activity).nextStartedActivity)
            assertEquals(original, file.readText())
        }
        try {
            current().preferenceScreen.find(activity.getString(R.string.settings_group_keyboard)).performClick()
            val keyboard = current()
            val numeric = requireNotNull(keyboard.findPreference<Preference>("tool_numeric_layout_override"))
            assertEquals(activity.getString(R.string.numeric_layout_override_auto_summary, "数字"), numeric.summary.toString())
            check(numeric, R.string.numeric_layout_override_auto, R.string.numeric_layout_override_builtin)
            assertEquals("@builtin", prefs.keyboard.numericLayoutOverride.getValue())
            assertTrue(keyboard.findNavController().popBackStack())
            current().preferenceScreen.find(activity.getString(R.string.settings_group_convenience)).performClick()
            current().preferenceScreen.find(activity.getString(R.string.text_editing)).performClick()
            val panel = current()
            assertNull(panel.findPreference<Preference>("text_editing_layout_editor"))
            val regular = requireNotNull(panel.findPreference<Preference>(prefs.textEditing.layoutOverride.key))
            assertTrue(regular.summary.toString().contains("editor"))
            check(regular, R.string.text_editing_layout_override_auto, R.string.text_editing_layout_override_builtin)
            prefs.textEditing.style.setValue(TextEditingStyle.FoxySwipe)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(regular.isEnabled)
            assertEquals(activity.getString(R.string.text_editing_foxy_builtin_bar), regular.summary.toString())
            assertEquals("@builtin", prefs.textEditing.layoutOverride.getValue())
            assertEquals(original, file.readText())
        } finally { file.delete() }
    }

    @Test fun keyboardSettingsPromoteLayoutToolsIntoTheParentPage() = page { activity, current ->
        current().preferenceScreen.find(activity.getString(R.string.settings_group_keyboard)).performClick()
        val page = current() as KeyboardSettingsFragment
        val section = requireNotNull(page.preferenceScreen.findPreference<PreferenceCategory>("keyboard_editors"))
        assertEquals(activity.getString(R.string.keyboard_category_editors), section.title.toString())
        assertEquals(
            listOf(
                "tool_text_layout_manager",
                "tool_text_layout_editor",
                "tool_numeric_layout_override",
                "tool_popup_editor",
                "tool_web_editor_bridge",
            ),
            section.entries().map { it.key },
        )

        section.find(activity.getString(R.string.text_keyboard_layout_manage_title)).performClick()
        assertEquals(TextKeyboardLayoutProfileManagerActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className)
        section.find(activity.getString(R.string.edit_text_keyboard_layout)).performClick()
        assertEquals(TextKeyboardLayoutEditorActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className)

        val search = SettingsSearchIndex.entries(activity)
        val sectionEntry = search.single { it.titleRes == R.string.keyboard_category_editors }
        assertEquals(SettingsRoute.VirtualKeyboard, sectionEntry.route)
        assertEquals("keyboard_editors", sectionEntry.preferenceKey)
        assertEquals(TextKeyboardLayoutProfileManagerActivity::class.java,
            search.single { it.titleRes == R.string.text_keyboard_layout_manage_title }.activityClass)
        assertEquals(TextKeyboardLayoutEditorActivity::class.java,
            search.single { it.titleRes == R.string.edit_text_keyboard_layout }.activityClass)
        assertEquals(PopupEditorActivity::class.java,
            search.single { it.titleRes == R.string.edit_popup_preset }.activityClass)
        for ((title, key) in listOf(
            R.string.numeric_layout_override_title to "tool_numeric_layout_override",
            R.string.web_editor_bridge_title to "tool_web_editor_bridge",
        )) {
            val entry = search.single { it.titleRes == title }
            assertEquals(SettingsRoute.VirtualKeyboard, entry.route)
            assertEquals(key, entry.preferenceKey)
        }
    }

    private fun rimePage(raw: RawConfig, block: (MainActivity, InputMethodConfigFragment) -> Unit) {
        val api = Proxy.newProxyInstance(FcitxAPI::class.java.classLoader, arrayOf(FcitxAPI::class.java)) { _, method, args ->
            when (method.name) {
                "getImConfig" -> {
                    assertEquals("rime", args!![0])
                    raw
                }
                else -> error("Unexpected engine read: ${method.name}")
            }
        } as FcitxAPI
        FcitxDaemonTestShadow.install(SettingsNavigationDaemonDelegate(api))
        page { activity, current ->
            val home = current()
            home.findNavController().navigate(SettingsRoute.InputMethodConfig(activity.getString(R.string.rime_settings), "rime"))
            val rime = current() as InputMethodConfigFragment
            shadowOf(Looper.getMainLooper()).idle()
            block(activity, rime)
        }
    }

    @Test fun mergedRimePageOffersDirectUpdateAndDataEntries() = page { activity, current ->
        current().preferenceScreen.find(activity.getString(R.string.settings_home_rime_data_updates)).performClick()
        val page = current() as RimeDataUpdatesFragment
        val sections = page.preferenceScreen.entries().filterIsInstance<PreferenceCategory>()
        assertEquals(
            listOf(activity.getString(R.string.wanxiang_group), activity.getString(R.string.settings_rime_section_data)),
            sections.map { it.title.toString() },
        )
        val data = sections[1]
        assertEquals(
            listOf("UserDataDir", "DataDirManager", "ImportProfile", "rime_configuration_assistant",
                "DeployAction", "SynchronizeAction", "rime_clean_deploy"),
            data.entries().map { it.key },
        )
        assertTrue(data.entries().all { it.icon != null })
        assertEquals(activity.getString(R.string.direct_rime_user_data_dir),
            data.find(activity.getString(R.string.direct_rime_user_data_dir)).title.toString())

        val search = SettingsSearchIndex.entries(activity)
        assertEquals(SettingsRoute.RimeDataUpdates,
            search.single { it.titleRes == R.string.settings_home_rime_data_updates }.route)
        assertEquals("UserDataDir",
            search.single { it.titleRes == R.string.settings_rime_section_data }.preferenceKey)
        for (title in listOf(R.string.direct_rime_redeploy, R.string.direct_rime_sync_user_dictionary, R.string.rime_clean_deploy)) {
            val result = search.single { it.titleRes == title }
            assertEquals(SettingsRoute.RimeDataUpdates, result.route)
            assertEquals(data.find(activity.getString(title)).key, result.preferenceKey)
        }
    }

    @Test fun preeditAndInputSwitchesUseTheInputGroupAndReadBackTheEngineValue() {
        val config = DirectRimeConfig(RuntimeEnvironment.getApplication())
        val raw = config.describe()
        val api = Proxy.newProxyInstance(FcitxAPI::class.java.classLoader, arrayOf(FcitxAPI::class.java)) { _, method, args ->
            when (method.name) {
                "getImConfig" -> raw
                "setImConfig" -> {
                    assertEquals("rime", args!![0])
                    assertEquals("ComposingText", (args[1] as RawConfig)["PreeditMode"].value)
                    raw["cfg"]["PreeditMode"].value = "CommitPreview"
                    Unit
                }
                else -> error("Unexpected engine operation: "+method.name)
            }
        } as FcitxAPI
        FcitxDaemonTestShadow.install(SettingsNavigationDaemonDelegate(api))
        page { activity, current ->
            current().preferenceScreen.find(activity.getString(R.string.settings_group_input)).performClick()
            val input = current().preferenceScreen
            val mode = requireNotNull(input.findPreference<ListPreference>("PreeditMode"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("No", mode.value)
            assertFalse(mode.callChangeListener("ComposingText"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("CommitPreview", mode.value)
            assertFalse(mode.isPersistent)
            val style = requireNotNull(input.findPreference<ListPreference>("preedit_cursor_style"))
            assertEquals("编码区光标样式", style.title)
            assertEquals(listOf("当前段下划线", "下游标（‸）", "隐藏"), style.entries.toList())
            assertEquals("当前段下划线", style.summary)
            for (choice in listOf(PreeditCursorStyle.Caret, PreeditCursorStyle.Hidden, PreeditCursorStyle.Underline)) {
                val manager = current().parentFragmentManager
                style.performClick()
                manager.executePendingTransactions()
                shadowOf(Looper.getMainLooper()).idle()
                val dialog = manager.fragments.filterIsInstance<MyListPreferenceDialogFragment>().single()
                assertSame(style, dialog.preference)
                val list = (dialog.requireDialog() as AlertDialog).listView
                assertEquals(style.findIndexOfValue(style.value), list.checkedItemPosition)
                val index = style.findIndexOfValue(choice.name)
                assertTrue(list.performItemClick(null, index, list.adapter.getItemId(index)))
                shadowOf(Looper.getMainLooper()).idle()
                manager.executePendingTransactions()
                assertEquals(activity.getString(choice.stringRes), style.summary)
                assertEquals(choice, AppPrefs.getInstance().keyboard.preeditCursorStyle.getValue())
            }
            assertEquals("CommitPreview", mode.value)
            for (key in listOf("start_in_chinese_mode", "use_single_rime_session", "allow_ime_in_password_fields")) {
                assertNotNull(input.findPreference<SwitchPreferenceCompat>(key))
            }
        }
    }

    @Test fun engineVariantsOpensFromRimeSettingsWhenConfigurationIsUnavailable() = rimePage(RawConfig()) { activity, rime ->
        val variants = rime.preferenceScreen.findPreference<Preference>("rime_engine_variants")!!
        assertEquals(activity.getString(R.string.user_dictionaries), rime.preferenceScreen.entries().first().title)
        rime.preferenceScreen.findPreference<Preference>("rime_user_dictionaries")!!.performClick()
        assertEquals(RimeUserDictionariesActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className)
        rime.preferenceScreen.find(activity.getString(R.string.direct_rime_config_unavailable))
        variants.performClick()
        assertEquals(RimeEngineManagerActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
    }

    @Test fun engineVariantsRemainsReachableWhenConfigurationProtocolIsNewer() {
        val raw = RawConfig(arrayOf(
            RawConfig("cfg", emptyArray()),
            RawConfig("desc", arrayOf(RawConfig("External", "fcitx://test?app_proto=999")))
        ))
        rimePage(raw) { activity, rime ->
            assertEquals(activity.getString(R.string.user_dictionaries), rime.preferenceScreen.entries().first().title)
            assertTrue(rime.preferenceScreen.entries().any {
                it.title == activity.getString(R.string.rime_engine_variants_title)
            })
            rime.preferenceScreen.find(activity.getString(R.string.config_protocol_not_supported_title))
            rime.preferenceScreen.findPreference<Preference>("rime_engine_variants")!!.performClick()
            assertEquals(RimeEngineManagerActivity::class.java.name, shadowOf(activity).nextStartedActivity.component?.className)
        }
    }

    @Test fun engineVariantsPrecedesNativeSettingsAndPasswordSwitch() {
        val raw = RawConfig(arrayOf(
            RawConfig("cfg", arrayOf(RawConfig("NativeOption", false))),
            RawConfig("desc", arrayOf(RawConfig("Rime", arrayOf(RawConfig("NativeOption", arrayOf(
                RawConfig("Type", "Boolean"), RawConfig("Description", "Engine option")
            ))))))
        ))
        rimePage(raw) { activity, rime ->
            assertEquals(listOf(activity.getString(R.string.user_dictionaries),
                activity.getString(R.string.rime_engine_variants_title),
                activity.getString(R.string.rime_assistant_title), activity.getString(R.string.rime_resource_imports),
                activity.getString(R.string.rime_clean_deploy), "Engine option",
                activity.getString(R.string.preedit_cursor_style),
                activity.getString(R.string.use_single_rime_session),
                activity.getString(R.string.start_in_chinese_mode),
                activity.getString(R.string.allow_ime_in_password_fields)),
                rime.preferenceScreen.entries().map { it.title })
            assertNull(rime.preferenceScreen.findPreference<Preference>("webdav_sync"))
        }
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun rimeSettingsUseSimplifiedChineseWithEnglishSystemLanguage() {
        val descriptor = DirectRimeConfig(RuntimeEnvironment.getApplication()).describe()
        rimePage(descriptor) { _, rime ->
            val screen = rime.preferenceScreen
            assertEquals("中州韵引擎设置", rime.getPageTitle())
            listOf("输入方案", "用户数据目录", "数据目录管理", "导入中州韵方案 ZIP",
                "重新部署", "同步用户词典").forEach { screen.find(it) }
            val preedit = screen.find("编辑器内预编辑") as ListPreference
            assertEquals(listOf("不显示", "编码", "候选预览"), preedit.entries.toList())
            assertEquals(listOf("No", "ComposingText", "CommitPreview"), preedit.entryValues.toList())
        }
    }

    @Test fun webDavSyncIsManagedFromUserDictionariesAndSearchUsesItsPage() = rimePage(RawConfig()) { activity, rime ->
        rime.preferenceScreen.findPreference<Preference>("rime_user_dictionaries")!!.performClick()
        assertEquals(RimeUserDictionariesActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className)
        val indexed = SettingsSearchIndex.entries(activity).single { it.titleRes == R.string.webdav_sync_title }
        assertEquals(WebDavSyncActivity::class.java, indexed.activityClass)
        assertEquals(
            listOf(
                R.string.settings_search_group_android,
                R.string.settings_home_category_rime_engine,
                R.string.user_dictionaries
            ),
            indexed.pathRes
        )
    }

    @Test fun engineSearchMatchesTheFiveHomeEntriesAndInputOptions() = page { activity, _ ->
        val entries = SettingsSearchIndex.entries(activity)
        val variants = entries.single { it.titleRes == R.string.rime_engine_variants_title }
        val home = listOf(R.string.settings_search_group_android, R.string.settings_home_category_rime_engine)
        val combined = home + R.string.settings_home_rime_data_updates
        val breadcrumb = listOf(R.string.settings_search_group_android, R.string.settings_group_input)
        assertEquals(home, variants.pathRes)
        assertEquals(home, entries.single { it.titleRes == R.string.rime_resource_imports }.pathRes)
        val userDictionaries = entries.single { it.titleRes == R.string.user_dictionaries }
        assertEquals(home, userDictionaries.pathRes)
        assertEquals(RimeUserDictionariesActivity::class.java, userDictionaries.activityClass)
        assertEquals(SettingsRoute.inputSchemes(activity), entries.single { it.titleRes == R.string.rime_schema_selector_title }.route)
        assertEquals(SettingsRoute.RimeDataUpdates, entries.single { it.titleRes == R.string.rime_clean_deploy }.route)
        assertEquals(combined, entries.single { it.titleRes == R.string.settings_rime_section_data }.pathRes)
        assertEquals(combined, entries.single { it.titleRes == R.string.wanxiang_group }.pathRes)
        assertEquals(RimeEngineManagerActivity::class.java, variants.activityClass)
        assertNull(variants.route)
        val cursor = entries.single { it.titleRes == R.string.preedit_cursor_style }
        assertEquals(breadcrumb, cursor.pathRes)
        assertEquals(entries.single { it.titleRes == R.string.direct_rime_preedit_mode }.route, cursor.route)
        assertEquals("preedit_cursor_style", cursor.preferenceKey)
        val auxiliary = entries.single { it.titleRes == R.string.auxiliary_candidate_bar }
        assertEquals(breadcrumb, auxiliary.pathRes)
        assertEquals(entries.single { it.titleRes == R.string.horizontal_candidate_style }.route, auxiliary.route)
        assertEquals("auxiliary_alignment", auxiliary.preferenceKey)
        for (key in listOf("candidate_accent", "auxiliary_gradient", "preedit_single_line", "preedit_idle_date")) {
            val entry = entries.single { it.preferenceKey == key }
            assertEquals(breadcrumb, entry.pathRes)
            assertEquals(auxiliary.route, entry.route)
        }
        assertEquals(breadcrumb, entries.single { it.titleRes == R.string.start_in_chinese_mode }.pathRes)
        assertEquals(breadcrumb, entries.single { it.titleRes == R.string.allow_ime_in_password_fields }.pathRes)
    }

    @Test fun inputStatisticsIsLastInConvenienceAndSearchUsesThatBreadcrumb() = page { activity, current ->
        current().preferenceScreen.find(activity.getString(R.string.settings_group_convenience)).performClick()
        val convenience = current()
        assertEquals(activity.getString(R.string.stats_title), convenience.preferenceScreen.entries().last().title)
        convenience.preferenceScreen.find(activity.getString(R.string.stats_title)).performClick()
        assertEquals(org.fcitx.fcitx5.android.ui.main.stats.InputStatsActivity::class.java.name,
            shadowOf(activity).nextStartedActivity.component?.className)
        assertTrue(convenience.findNavController().popBackStack())
        current().preferenceScreen.find(activity.getString(R.string.settings_group_input)).performClick()
        assertTrue(runCatching { current().preferenceScreen.find(activity.getString(R.string.stats_title)) }.isFailure)
        val indexed = SettingsSearchIndex.entries(activity).single { it.titleRes == R.string.stats_title }
        assertEquals(listOf(R.string.settings_search_group_android, R.string.settings_group_convenience), indexed.pathRes)
        assertEquals(org.fcitx.fcitx5.android.ui.main.stats.InputStatsActivity::class.java, indexed.activityClass)
    }
}

/** Navigation and entry placement do not require starting a native input engine. */
private class SettingsNavigationDaemonDelegate(private val api: FcitxAPI? = null) : FcitxDaemonTestDelegate {
    override fun connect(name: String): FcitxConnection = object : FcitxConnection {
        override fun <T> runImmediately(block: org.fcitx.fcitx5.android.core.FcitxImmediateState.() -> T): T = error("Unexpected engine read")
        override suspend fun <T> runOnReady(block: suspend FcitxAPI.() -> T): T = api?.let { block(it) } ?: awaitCancellation()
        override fun runIfReady(block: suspend FcitxAPI.() -> Unit) {}
        override val lifecycleScope = CoroutineScope(Dispatchers.Unconfined)
    }
    override fun disconnect(name: String) {}
}
