/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The availability probe is the part borrowed from foxy: a RecognitionService that is
 * installed but cannot be bound must be reported before a dictation starts, and the system
 * default must be validated as a real RecognitionService rather than as "any handler".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class RecognitionServiceRegistryTest {

    private val app: Application = RuntimeEnvironment.getApplication()

    private fun installService(
        packageName: String,
        className: String,
        exported: Boolean = true,
        permission: String? = null,
        advertisesRecognitionService: Boolean = true,
    ): ComponentName {
        val info = ApplicationInfo().apply {
            this.packageName = packageName
            enabled = true
        }
        val service = ServiceInfo().apply {
            name = className
            this.packageName = packageName
            applicationInfo = info
            enabled = true
            this.exported = exported
            this.permission = permission
        }
        shadowOf(app.packageManager).installPackage(
            PackageInfo().apply {
                this.packageName = packageName
                applicationInfo = info
                services = arrayOf(service)
            }
        )
        val component = ComponentName(packageName, className)
        if (advertisesRecognitionService) {
            val resolve = ResolveInfo().apply { serviceInfo = service }
            shadowOf(app.packageManager).addResolveInfoForIntent(
                Intent(android.speech.RecognitionService.SERVICE_INTERFACE), resolve
            )
        }
        return component
    }

    @Test
    fun `a bindable service is available and not listed as unavailable`() {
        val component = installService("engine.ok", "engine.ok.Service")
        assertNull(RecognitionServiceRegistry.probe(app, component))
        assertTrue(RecognitionServiceRegistry.isAvailable(app, component))
    }

    @Test
    fun `a non-exported service is reported instead of silently failing at start`() {
        val component = installService("engine.hidden", "engine.hidden.Service", exported = false)
        assertEquals(
            RecognitionServiceUnavailable.NOT_EXPORTED,
            RecognitionServiceRegistry.probe(app, component)
        )
        assertFalse(RecognitionServiceRegistry.isAvailable(app, component))
    }

    @Test
    fun `a service guarded by a permission we do not hold is reported`() {
        val component = installService(
            "engine.guarded", "engine.guarded.Service",
            permission = "com.example.permission.USE_ENGINE",
        )
        assertEquals(
            RecognitionServiceUnavailable.MISSING_PERMISSION,
            RecognitionServiceRegistry.probe(app, component)
        )
    }

    @Test
    fun `an uninstalled component is reported as not installed`() {
        val component = ComponentName("engine.missing", "engine.missing.Service")
        assertEquals(
            RecognitionServiceUnavailable.NOT_INSTALLED,
            RecognitionServiceRegistry.probe(app, component)
        )
    }

    @Test
    fun `a missing default setting is reported as not configured`() {
        Settings.Secure.putString(app.contentResolver, "voice_recognition_service", null)
        assertEquals(
            RecognitionServiceUnavailable.NOT_CONFIGURED,
            RecognitionServiceRegistry.probeDefault(app)
        )
        assertNull(RecognitionServiceRegistry.defaultServiceLabel(app))
    }

    @Test
    fun `a default that is not a RecognitionService is rejected`() {
        val component = installService(
            "engine.fake", "engine.fake.Service",
            advertisesRecognitionService = false,
        )
        Settings.Secure.putString(
            app.contentResolver, "voice_recognition_service", component.flattenToString()
        )
        assertEquals(
            RecognitionServiceUnavailable.NOT_A_RECOGNITION_SERVICE,
            RecognitionServiceRegistry.probeDefault(app)
        )
        // The component is installed, but it does not advertise the RecognitionService interface.
        assertEquals(component, RecognitionServiceRegistry.defaultComponent(app))
    }

    @Test
    fun `a valid default is accepted and its label is resolved`() {
        val component = installService("engine.default", "engine.default.Service")
        Settings.Secure.putString(
            app.contentResolver, "voice_recognition_service", component.flattenToString()
        )
        assertNull(RecognitionServiceRegistry.probeDefault(app))
        assertEquals(component, RecognitionServiceRegistry.defaultComponent(app))
        // The label comes from the installed package; only its presence is guaranteed here.
        assertTrue(RecognitionServiceRegistry.defaultServiceLabel(app) != null)
    }

    @Test
    @Config(sdk = [31])
    fun systemManagerCanBindWithoutAppPermissionOrExport() {
        val component = installService(
            "engine.system_bound", "engine.system_bound.Service",
            exported = false,
            permission = "com.example.permission.USE_ENGINE",
        )
        Settings.Secure.putString(
            app.contentResolver, "voice_recognition_service", component.flattenToString()
        )

        assertNull(RecognitionServiceRegistry.probe(app, component))
        assertNull(RecognitionServiceRegistry.probeDefault(app))
    }
}
