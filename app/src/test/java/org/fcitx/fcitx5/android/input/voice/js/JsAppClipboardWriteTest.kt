/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.app.Application
import android.content.ClipData
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class JsAppClipboardWriteTest {
    @Test
    fun clipboardApiIsAvailableInAppAndHiddenFromVoiceAndClipboardSync() = runBlocking {
        assertTrue(JsPluginApp.PERMISSIONS.contains(JS_APP_CLIPBOARD_WRITE_PERMISSION))
        val appCalls = mutableListOf<String>()
        val appJs = JsVoiceRuntime.create()
        try {
            JsVoiceStubNatives.install(appJs, "en", JsHostSession.APP)
            appJs.hostFunction("__n_appClipboardWrite") { args -> appCalls += args.single().toString(); true }
            JsVoiceRuntime.initialize(appJs, JsVoicePrelude.SOURCE)
            assertEquals("function", appJs.evaluate<String>("typeof foxy.app.clipboard.publishText"))
            assertEquals("true", appJs.evaluate<String>("String(foxy.capabilities.app.clipboard.publishText)"))
            assertEquals("true", appJs.evaluate<String>("String(foxy.app.clipboard.publishText('hello'))"))
            assertEquals(listOf("hello"), appCalls)
        } finally { appJs.close() }

        for (session in listOf(JsHostSession.VOICE, JsHostSession.CLIPBOARD_SYNC)) {
            val js = JsVoiceRuntime.create()
            try {
                JsVoiceStubNatives.install(js, "en", session)
                JsVoiceRuntime.initialize(js, JsVoicePrelude.SOURCE)
                assertEquals("undefined", js.evaluate<String>("typeof foxy.app.clipboard"))
                assertEquals("false", js.evaluate<String>("String(foxy.capabilities.app.clipboard.publishText)"))
            } finally { js.close() }
        }
    }

    @Test
    fun publishedClipIsRemoteAndSensitive() {
        val clip = jsAppClipboardTextClip("private plugin output")
        assertEquals("private plugin output", clip.getItemAt(0).text.toString())
        val extras = clip.description.extras
        assertEquals(ClipboardMetadata.SOURCE_REMOTE, extras?.getString(ClipboardMetadata.EXTRA_SOURCE))
        assertTrue(extras?.getBoolean(ClipboardEntry.IS_SENSITIVE) == true)
    }

    @Test
    fun deniedStaleAndOversizedCallsNeverReachClipboardWriter() {
        var granted = true
        var sourceCurrent = true
        var activeSession = true
        val checkedPermissions = mutableListOf<String>()
        val writes = mutableListOf<ClipData>()
        val writer = JsAppClipboardWriter(
            sessionLock = Any(),
            requirePermission = { permission ->
                checkedPermissions += permission
                check(granted) { "Permission denied" }
            },
            ensureCurrent = { check(sourceCurrent) { "Editor session ended" } },
            isCurrentSession = { activeSession },
            writePrimaryClip = writes::add,
        )

        writer.publishText("allowed")
        assertEquals(1, writes.size)
        assertEquals("allowed", writes.single().getItemAt(0).text.toString())

        granted = false
        assertTrue(runCatching { writer.publishText("denied") }.isFailure)
        granted = true
        sourceCurrent = false
        assertTrue(runCatching { writer.publishText("stale source") }.isFailure)
        sourceCurrent = true
        activeSession = false
        assertTrue(runCatching { writer.publishText("stale session") }.isFailure)
        activeSession = true
        assertTrue(runCatching {
            writer.publishText("x".repeat(JS_APP_CLIPBOARD_MAX_TEXT_UNITS + 1))
        }.isFailure)

        assertEquals(4, checkedPermissions.size)
        assertTrue(checkedPermissions.all { it == JS_APP_CLIPBOARD_WRITE_PERMISSION })
        assertEquals(1, writes.size)
    }

    @Test
    fun mediaPublishRequiresClipboardWriteAndForwardsOnlyWhenCurrent() = runBlocking {
        var granted = false
        var current = true
        var active = true
        val published = mutableListOf<Triple<ByteArray, String?, String?>>()
        val writer = JsAppClipboardWriter(
            sessionLock = Any(),
            requirePermission = { check(granted) { "Permission denied" } },
            ensureCurrent = { check(current) { "Editor session ended" } },
            isCurrentSession = { active },
            writePrimaryClip = {},
            publishMediaImpl = { bytes, mime, name -> published += Triple(bytes, mime, name) },
        )
        val bytes = byteArrayOf(1, 2, 3)

        assertTrue(runCatching { writer.publishMedia(bytes, "image/png", "x.png") }.isFailure)
        assertTrue(published.isEmpty())
        granted = true
        writer.publishMedia(bytes, "image/png", "x.png")
        assertEquals(1, published.size)
        assertEquals(bytes.toList(), published.single().first.toList())
        assertEquals("image/png", published.single().second)
        assertEquals("x.png", published.single().third)

        current = false
        assertTrue(runCatching { writer.publishMedia(bytes, "image/png", "x.png") }.isFailure)
        current = true
        active = false
        assertTrue(runCatching { writer.publishMedia(bytes, "image/png", "x.png") }.isFailure)
        assertEquals(1, published.size)
    }
}
