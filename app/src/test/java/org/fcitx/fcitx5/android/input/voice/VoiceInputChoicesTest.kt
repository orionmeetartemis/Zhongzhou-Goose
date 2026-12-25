/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.provider.Settings
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The picker must name the engine the system-default entry will really use, and must say so
 * when that engine is missing — both borrowed from foxy's engine list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class)
class VoiceInputChoicesTest {

    private val app: FcitxApplication = RuntimeEnvironment.getApplication() as FcitxApplication

    private fun installDefaultService(packageName: String, permission: String?): ComponentName {
        val appInfo = ApplicationInfo().apply {
            this.packageName = packageName
            enabled = true
        }
        val service = ServiceInfo().apply {
            name = "$packageName.Service"
            this.packageName = packageName
            applicationInfo = appInfo
            enabled = true
            exported = true
            this.permission = permission
        }
        shadowOf(app.packageManager).installPackage(
            PackageInfo().apply {
                this.packageName = packageName
                applicationInfo = appInfo
                services = arrayOf(service)
            }
        )
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(android.speech.RecognitionService.SERVICE_INTERFACE),
            ResolveInfo().apply { serviceInfo = service },
        )
        return ComponentName(packageName, service.name)
    }

    private fun defaultEntry(): VoiceInputChoices.Entry =
        VoiceInputChoices.list(app).first { it.id == SpeechRecognizerVoiceController.SYSTEM_DEFAULT_ID }

    @Test
    fun `the system default entry stays first among speech engines and is selectable`() {
        // no recognition service configured on a bare device
        val entry = defaultEntry()
        assertEquals(app.getString(R.string.voice_engine_speech_default), entry.label)
        assertFalse(entry.available)
        assertTrue(entry.source.contains(app.getString(R.string.voice_speech_unavailable_not_configured)))
    }

    @Test
    fun `a configured default engine is named on the entry`() {
        val component = installDefaultService("engine.default", null)
        Settings.Secure.putString(
            app.contentResolver, "voice_recognition_service", component.flattenToString()
        )
        val entry = defaultEntry()
        assertTrue(entry.available)
        assertTrue(entry.source.contains("engine.default"))
    }

    @Test
    fun defaultRequiringAnUndeclaredPermissionIsReportedUnavailable() {
        val component = installDefaultService("engine.fake", "com.example.permission.USE_ENGINE")
        Settings.Secure.putString(
            app.contentResolver, "voice_recognition_service", component.flattenToString()
        )
        val entry = defaultEntry()
        assertFalse(entry.available)
        assertTrue(entry.source.contains(app.getString(R.string.voice_speech_unavailable_permission)))
    }
}
