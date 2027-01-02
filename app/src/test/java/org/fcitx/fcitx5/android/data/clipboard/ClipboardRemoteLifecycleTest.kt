/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.Intent
import android.os.Looper
import android.os.Process
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.FcitxRemoteService
import org.fcitx.fcitx5.android.common.ipc.IClipboardEntryTransformer
import org.fcitx.fcitx5.android.common.ipc.IFcitxRemoteService
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowBinder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class ClipboardRemoteLifecycleTest {
    @Test fun emptyAndDestroyedRemoteServicesDoNotKeepAGlobalPluginCallback() {
        val previous = ClipboardManager.transformer
        val controller = Robolectric.buildService(FcitxRemoteService::class.java)
        var destroyed = false
        try {
            controller.create()
            assertNull("Built-in filtering must not retain an empty service", ClipboardManager.transformer)
            ClipboardManager.transformer = { text, _ -> text }
            controller.destroy()
            destroyed = true
            assertNull("A destroyed service must release the global callback", ClipboardManager.transformer)
        } finally {
            if (!destroyed) controller.destroy()
            ClipboardManager.transformer = previous
        }
    }

    @Test fun legacyTransformersWithoutTheUriCallbackStillRun() {
        val previous = ClipboardManager.transformer
        val controller = Robolectric.buildService(FcitxRemoteService::class.java)
        val legacy = object : IClipboardEntryTransformer.Stub() {
            override fun getPriority() = 0
            override fun getDescription() = "legacy"
            override fun transform(clipboardText: String) = "$clipboardText|legacy"
            override fun transformWithUriTag(clipboardText: String, uriEntry: Boolean): String? = null
        }
        ShadowBinder.setCallingUid(Process.myUid())
        ShadowBinder.setCallingPid(Process.myPid())
        try {
            controller.create()
            val remote = IFcitxRemoteService.Stub.asInterface(controller.get().onBind(Intent()))
            remote.registerClipboardEntryTransformer(legacy)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                "content://example.test|legacy",
                ClipboardManager.transformer?.invoke("content://example.test", false)
            )
        } finally {
            ShadowBinder.reset()
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            ClipboardManager.transformer = previous
        }
    }

    @Test fun taggedTransformersReceiveTheExplicitUriFlag() {
        val previous = ClipboardManager.transformer
        val controller = Robolectric.buildService(FcitxRemoteService::class.java)
        var observed: Boolean? = null
        val tagged = object : IClipboardEntryTransformer.Stub() {
            override fun getPriority() = 0
            override fun getDescription() = "tagged"
            override fun transform(clipboardText: String) = clipboardText
            override fun transformWithUriTag(clipboardText: String, uriEntry: Boolean): String {
                observed = uriEntry
                return "$clipboardText|tagged"
            }
        }
        ShadowBinder.setCallingUid(Process.myUid())
        ShadowBinder.setCallingPid(Process.myPid())
        try {
            controller.create()
            val remote = IFcitxRemoteService.Stub.asInterface(controller.get().onBind(Intent()))
            remote.registerClipboardEntryTransformer(tagged)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                "content://example.test|tagged",
                ClipboardManager.transformer?.invoke("content://example.test", true)
            )
            assertEquals(true, observed)
        } finally {
            ShadowBinder.reset()
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            ClipboardManager.transformer = previous
        }
    }
}
