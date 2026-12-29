/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import androidx.preference.PreferenceManager
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.SchemaKeyboardBindings
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream
import java.io.File

// Robolectric's ShadowLinux.fstat(fd) reports zero bytes for every descriptor.
// Use the real host FileChannel size without closing the descriptor owned by the backup.
@org.robolectric.annotation.Implements(android.system.Os::class)
class LayoutBackupOs {
    companion object {
        @JvmStatic @org.robolectric.annotation.Implementation
        fun fstat(fd: java.io.FileDescriptor): android.system.StructStat {
            val size = java.io.FileInputStream(fd).channel.size()
            return android.system.StructStat(0, 0, android.system.OsConstants.S_IFREG, 1, 0, 0, 0, size, 0, 0, 0, 0, 0)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class, LayoutBackupOs::class])
class LayoutBackupTest {
    private lateinit var previous: AppPrefs

    @Before fun useDefaultPreferences() {
        // The editor shadow normally uses editor-test.xml instead of the app's portable XML.
        previous = AppPrefs.getInstance()
        val prefs = PreferenceManager.getDefaultSharedPreferences(appContext)
        ReflectionHelpers.setStaticField(AppPrefs::class.java, "instance", AppPrefs(prefs))
    }

    @After fun restorePreferences() {
        ReflectionHelpers.setStaticField(AppPrefs::class.java, "instance", previous)
    }

    private val keyboard get() = AppPrefs.getInstance().keyboard
    private val external get() = requireNotNull(appContext.getExternalFilesDir(null))
    private fun layout(name: String) = requireNotNull(UserConfigFiles.textKeyboardLayoutJson(name))
    private fun rows(label: String) = """
        {"rime":{"default":[[{"type":"AlphabetKey","main":"q"}]],
          "fx_t9":{"__meta__":{"keyboard_height_percent":41,"keyboard_height_percent_landscape":52,"candidate_filter_mode":"stroke"},
            "default":[[{"type":"AlphabetKey","main":"q","iconSlot":"keys.letter.lowercase.q",
              "displayText":{"fx_t9":"$label","default":"Q"}}]],
            "__variant__:split":[[{"type":"AlphabetKey","main":"w"}]]},
          "__layer__:数字":[[{"type":"AlphabetKey","main":"1"}]]},
         "text_editor":[[{"type":"AlphabetKey","main":"x"}]]}
    """.trimIndent()

    private fun roundTrip(changeInstalledData: () -> Unit) {
        File(appContext.applicationInfo.dataDir, "databases").mkdirs()
        val profile = File(external, "data/rime").apply { mkdirs() }
        val state = RimeDataDirectoryState("rime", listOf("rime"), mapOf("rime" to profile.path))
        val output = ByteArrayOutputStream()
        UserDataManager.export(output, state).getOrThrow()
        changeInstalledData()
        assertTrue(PreferenceManager.getDefaultSharedPreferences(appContext).edit().commit())
        UserDataManager.prepareImport(output.toByteArray().inputStream()).use {
            UserDataManager.restore(it, RimeProfileRestorePlan(emptyMap()), closeClipboard = false).getOrThrow()
        }
        // The real restore kills the old process. Read the installed XML through a fresh cache key.
        val dir = File(appContext.applicationInfo.dataDir, "shared_prefs")
        File(dir, "${appContext.packageName}_preferences.xml").copyTo(File(dir, "reopened.xml"))
        val restored = AppPrefs(appContext.getSharedPreferences("reopened", 0))
        ReflectionHelpers.setStaticField(AppPrefs::class.java, "instance", restored)
    }

    @Test fun renamedProfilesAndSameNamedChildrenRoundTripWithoutRebinding() {
        val old = layout("旧名").apply { parentFile!!.mkdirs(); writeText(rows("q")) }
        val renamed = layout("新名 & FX")
        val global = layout("全局").apply { writeText(rows("全局")) }
        val default = layout("default").apply { writeText(rows("默认")) }
        val copy = layout("副本").apply { writeText(rows("副本")) }
        val icons = File(external, "icon_themes/双写.json").apply {
            parentFile!!.mkdirs()
            writeText("""{"name":"双写","icons":{"keys.letter.q":"Q","keys.letter.lowercase.q":"q"}}""")
        }
        keyboard.textKeyboardLayoutProfile.setValue("全局")
        keyboard.numericLayoutOverride.setValue("rime:__layer__:数字")
        AppPrefs.getInstance().textEditing.layoutOverride.setValue("text_editor")
        SchemaKeyboardBindings.bind("fx_t9", "旧名")
        SchemaKeyboardBindings.bind("wanxiang_t9", "旧名")
        SchemaKeyboardBindings.bind("explicit", "default")
        SchemaKeyboardBindings.bind("follow", "旧名")
        assertTrue(old.renameTo(renamed))
        SchemaKeyboardBindings.replaceProfile("旧名", "新名 & FX")
        val history = File(renamed.parentFile, "${renamed.nameWithoutExtension}_backup_20261201_123456.json")
            .apply { writeText(rows("旧标签")) }
        val files = listOf(global, default, renamed, copy, history, icons).associateWith { it.readBytes() }
        SchemaKeyboardBindings.bind("follow", null)
        roundTrip {
            old.writeText(rows("本机同名"))
            files.keys.forEach { assertTrue(it.delete()) }
            keyboard.textKeyboardLayoutProfile.setValue("旧名")
            keyboard.numericLayoutOverride.setValue("")
            AppPrefs.getInstance().textEditing.layoutOverride.setValue("")
            SchemaKeyboardBindings.bind("follow", "副本")
            SchemaKeyboardBindings.bind("fx_t9", "旧名")
        }
        assertEquals("全局", keyboard.textKeyboardLayoutProfile.getValue())
        assertEquals("rime:__layer__:数字", keyboard.numericLayoutOverride.getValue())
        assertEquals("text_editor", AppPrefs.getInstance().textEditing.layoutOverride.getValue())
        assertEquals("新名 & FX", SchemaKeyboardBindings.profile("fx_t9"))
        assertEquals("新名 & FX", SchemaKeyboardBindings.profile("wanxiang_t9"))
        assertEquals("default", SchemaKeyboardBindings.profile("explicit"))
        assertNull(SchemaKeyboardBindings.profile("follow"))
        assertEquals(rows("本机同名"), old.readText())
        files.forEach { (file, bytes) -> assertArrayEquals(file.name, bytes, file.readBytes()) }
    }

    @Test fun backupWithoutBindingsReplacesInstalledOverridesWithFollowGlobal() {
        layout("全局").apply { parentFile!!.mkdirs(); writeText(rows("全局")) }
        keyboard.textKeyboardLayoutProfile.setValue("全局")
        roundTrip { SchemaKeyboardBindings.bind("fx_t9", "default") }
        assertEquals("全局", keyboard.textKeyboardLayoutProfile.getValue())
        assertNull(SchemaKeyboardBindings.profile("fx_t9"))
        val bindings = keyboard.schemaKeyboardBindings
        assertFalse(bindings.sharedPreferences.contains(bindings.key))
    }
}
