/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.config.SchemaKeyboardBindings
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class LayoutSnapshotTest {
    private val keyboard get() = AppPrefs.getInstance().keyboard
    // EditorApplicationShadow reuses AppPrefs within the SDK sandbox; snapshot installs
    // must not leak bindings or selections into another method or test class.
    private lateinit var previous: Map<String, String?>
    @org.junit.Before fun isolateSelection() {
        val shared = keyboard.schemaKeyboardBindings.sharedPreferences
        previous = listOf(keyboard.schemaKeyboardBindings, keyboard.textKeyboardLayoutProfile,
            keyboard.numericLayoutOverride, AppPrefs.getInstance().textEditing.layoutOverride)
            .associate { it.key to shared.getString(it.key, null) }
        shared.edit().remove(keyboard.schemaKeyboardBindings.key).commit()
    }
    @org.junit.After fun restoreSelection() {
        val edit = keyboard.schemaKeyboardBindings.sharedPreferences.edit()
        previous.forEach { (k, v) -> edit.putString(k, v) }
        edit.commit()
    }
    private fun file(profile: String) = requireNotNull(UserConfigFiles.textKeyboardLayoutJson(profile))
    private fun layout(label: String) = """{"rime":{"default":[[{"type":"AlphabetKey","main":"A",
        "displayText":{"fx":"$label","default":"a"},"iconSlot":"keys.letter.lowercase.a"}]],
        "fx":{"__meta__":{"candidate_filter_mode":"stroke"}}}}"""
    private fun snapshot() = LayoutSnapshot(1, "甲", mapOf("fx" to "乙", "fx2" to "乙"),
        "数字", "editor", mapOf("甲" to layout("a"), "乙" to layout("b")))

    @Test fun applyCreatesConflictCopiesAndReusesUnchangedDataWithoutRebindingFollowers() {
        file("乙").apply { parentFile!!.mkdirs(); writeText(layout("本地")) }
        SchemaKeyboardBindings.bind("follow", "乙")
        val names = snapshot().install()
        assertEquals("甲", names["甲"])
        assertNotEquals("乙", names["乙"])
        assertEquals(layout("本地"), file("乙").readText())
        assertEquals(layout("b"), file(names.getValue("乙")).readText())
        assertEquals("甲", keyboard.textKeyboardLayoutProfile.getValue())
        assertEquals(names["乙"], SchemaKeyboardBindings.profile("fx"))
        assertEquals(names["乙"], SchemaKeyboardBindings.profile("fx2"))
        assertNull(SchemaKeyboardBindings.profile("follow"))
        assertEquals("数字", keyboard.numericLayoutOverride.getValue())
        assertEquals("editor", AppPrefs.getInstance().textEditing.layoutOverride.getValue())
        assertEquals(names, snapshot().install())
        val captured = LayoutSnapshot.capture()
        assertEquals(names["乙"], captured.bindings["fx"])
        assertEquals(layout("b"), captured.profiles[names.getValue("乙")])
        assertFalse(captured.profiles.keys.any { "_backup_" in it })
    }

    @Test fun retiredNumberPadSelectionIsAutomaticOnRestoreAndExport() {
        val restored = snapshot().copy(numeric = "@wanxiang-number")
        restored.install()
        assertEquals("", keyboard.numericLayoutOverride.getValue())
        assertEquals("editor", AppPrefs.getInstance().textEditing.layoutOverride.getValue())
        keyboard.numericLayoutOverride.setValue("@wanxiang-number")
        assertEquals("", LayoutSnapshot.capture().numeric)
        assertEquals("@wanxiang-number", keyboard.numericLayoutOverride.getValue())
    }

    @Test fun invalidSnapshotsNeverModifyTheLocalSelectionOrLeavePartialFiles() {
        val s = snapshot()
        keyboard.textKeyboardLayoutProfile.setValue("untouched")
        for (bad in listOf(s.copy(version = 2), s.copy(global = "missing"),
            s.copy(bindings = mapOf("other" to "missing")),
            s.copy(profiles = s.profiles + ("../A" to layout("a"))),
            s.copy(profiles = s.profiles + ("bad" to """{"rime":[42]}""")))) {
            assertThrows(IllegalArgumentException::class.java) { bad.install() }
            assertFalse(file("甲").exists())
            assertEquals("untouched", keyboard.textKeyboardLayoutProfile.getValue())
        }
    }

    @Test fun versionGuardedManualTransferDoesNotActivateBeforeConfirmation() {
        MockWebServer().use { server ->
            server.start()
            val client = WebDavClient(WebDavConfig(server.url("/").toString(), "layout", "", ""))
            val s = snapshot()
            server.enqueue(MockResponse().setResponseCode(201))
            s.upload(client, null)
            val put = server.takeRequest()
            assertEquals("PUT", put.method)
            assertEquals("/layout/layouts-v1.json", put.path)
            assertEquals("*", put.getHeader("If-None-Match"))
            assertEquals(s, Json.decodeFromString<LayoutSnapshot>(put.body.readUtf8()))
            server.enqueue(MockResponse().setResponseCode(412))
            val observed = WebDavClient.Entry(LayoutSnapshot.REMOTE, false, 1, 0, "\"v1\"")
            assertThrows(WebDavException::class.java) { s.upload(client, observed) }
            assertEquals("\"v1\"", server.takeRequest().getHeader("If-Match"))
            server.enqueue(MockResponse().setBody(Json.encodeToString(s)))
            assertEquals(s, LayoutSnapshot.download(client))
            assertEquals("GET", server.takeRequest().method)
            assertFalse(file("甲").exists())
            assertTrue(SchemaKeyboardBindings.bindings().isEmpty())
        }
    }
}
