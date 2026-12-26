/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Looper
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Job
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.clipboardsync.MainService
import org.fcitx.fcitx5.android.clipboardsync.SyncStateStore
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class MainServiceJsProviderTest {
    @Test fun jsOnlyCaptureDoesNotEnterCloudQueueAndPauseSurvivesRefresh() {
        val app = FcitxApplication.getInstance()
        ReflectionHelpers.setField(app, "isDirectBootMode", false)
        shadowOf(app).setComponentNameAndServiceForBindService(ComponentName(app, MainService::class.java), Binder())
        val source = """
            foxy.plugin.register({ id:'syncfixture', name:'Fixture' });
            foxy.clipboardSync.register({
              id:'provider', permissions:['clipboard.read'],
              onLocalEntry(entry) { foxy.storage.set('entry', entry.origin + '/' + entry.text); },
              onTick() { foxy.storage.set('tick', true); }
            });
        """.trimIndent()
        val meta = JsClipboardSyncMeta("provider", "provider", setOf("clipboard.read", "background.task"), emptyList(),
            setOf("onLocalEntry", "onTick"), inferredPermissions = setOf("background.task"))
        val plugin = JsVoicePluginMeta("syncfixture", "Fixture", "1", emptyList(), emptyList(), emptyList(),
            clipboardSync = listOf(meta))
        assertTrue(JsVoicePluginStore.save(JsVoicePluginRecord(plugin, "fixture.js", 1L), source))
        JsVoiceProviders.reload()
        val selection = JsClipboardSyncSelection.current
        val identity = selection.available().single { it.identity.pluginId == plugin.providerId }.identity
        assertTrue(selection.select(identity))
        assertTrue(selection.approve(requireNotNull(selection.beginApproval(identity, meta.permissions))))
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        prefs.edit().putBoolean("quick_sync", false).putString("server_address", "https://fixture.example").commit()
        val controller = Robolectric.buildService(MainService::class.java).create()
        val service = controller.get()
        val prefix = "org.fcitx.fcitx5.android.clipboardsync.action."
        try {
            val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("demo", "fixture-text"))
            service.onStartCommand(Intent().setAction(prefix + "START"), 0, 1)
            val deadline = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < deadline && (JsPluginStorage.get(plugin.providerId, "entry") == null ||
                    JsPluginStorage.get(plugin.providerId, "tick") == null)) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(20)
            }
            assertEquals("\"system-clipboard/fixture-text\"", JsPluginStorage.get(plugin.providerId, "entry"))
            assertEquals("true", JsPluginStorage.get(plugin.providerId, "tick"))
            assertNull(ReflectionHelpers.getField<Job?>(service, "syncJob"))
            val storage = ReflectionHelpers.getField<SyncStateStore>(service, "syncStateStore")
            assertFalse(storage.read("pending_uploads").orEmpty().contains("fixture-text"))
            service.onStartCommand(Intent().setAction(prefix + "PAUSE"), 0, 2)
            assertFalse(MainService.shouldAutoStart(service))
            assertFalse(MainService.wakeJsSync(service))
            service.onStartCommand(Intent().setAction(prefix + "START"), 0, 3)
            assertFalse(ReflectionHelpers.getField<Boolean>(service, "serviceRunning"))
            MainService.toggleQuickSync(service)
            assertTrue(MainService.shouldAutoStart(service))
            assertFalse(prefs.getBoolean("quick_sync", true))
            service.onTimeout(4, 1)
            assertFalse(MainService.shouldAutoStart(service))
            assertTrue(selection.select(identity))
            assertTrue(MainService.shouldAutoStart(service))
        } finally {
            controller.destroy()
            selection.select(null)
            JsVoicePluginStore.delete(plugin.id)
            JsVoiceProviders.reload()
        }
    }
}
