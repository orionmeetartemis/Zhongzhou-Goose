/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class, manifest = Config.NONE)
class JsClipboardSyncStoreInvalidationTest {
    private lateinit var prefs: SharedPreferences
    private lateinit var grantPrefs: SharedPreferences
    private lateinit var settingsPrefs: SharedPreferences
    private lateinit var grants: JsClipboardSyncPermissions.Store
    private lateinit var selection: JsClipboardSyncSelection.Store
    private val sourceLock = Any()
    private var entries = emptyList<JsClipboardSyncSelection.Candidate>()
    private val capabilities = setOf(
        "clipboard.read", "clipboard.write", "network.request", "network.lan", "media.read", "background.task",
    )

    @Before fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        prefs = context.getSharedPreferences("sync_store_invalidation_selection", Context.MODE_PRIVATE)
        grantPrefs = context.getSharedPreferences("sync_store_invalidation_grants", Context.MODE_PRIVATE)
        settingsPrefs = context.getSharedPreferences("js_voice_plugins", Context.MODE_PRIVATE)
        check(prefs.edit().clear().commit())
        check(grantPrefs.edit().clear().commit())
        check(settingsPrefs.edit().clear().commit())
        grants = JsClipboardSyncPermissions.Store({ grantPrefs }, { false })
        selection = JsClipboardSyncSelection.Store(
            preferences = { prefs },
            isDirectBootMode = { false },
            catalog = object : JsClipboardSyncSelection.Catalog {
                override fun <T> withCurrent(action: (List<JsClipboardSyncSelection.Candidate>) -> T): T =
                    synchronized(sourceLock) { action(entries.toList()) }
            },
            permissions = grants,
        )
    }

    @After fun tearDown() {
        check(prefs.edit().clear().commit())
        check(grantPrefs.edit().clear().commit())
        check(settingsPrefs.edit().clear().commit())
        JsClipboardSyncSourceLifetime.invalidatePlugin("js:sample")
        JsClipboardSyncSourceLifetime.invalidatePlugin("js:other")
    }

    @Test fun selectingAnotherIdentityInvalidatesTheOldSourceBeforeReturning() = runBlocking {
        val old = candidate()
        val replacement = candidate(plugin = "js:other")
        entries = listOf(old, replacement)
        assertTrue(selection.select(old.identity))
        val ticket = JsClipboardSyncSourceLifetime.gate.replace(old.identity)

        assertTrue(selection.select(replacement.identity))
        assertFalse(JsClipboardSyncSourceLifetime.gate.isCurrent(ticket))
        assertEquals(replacement.identity, selection.selected()?.identity)
    }

    @Test fun selectingTheSameIdentityKeepsTheCurrentGeneration() = runBlocking {
        val selected = candidate()
        entries = listOf(selected)
        assertTrue(selection.select(selected.identity))
        val ticket = JsClipboardSyncSourceLifetime.gate.replace(selected.identity)

        assertTrue(selection.select(selected.identity))
        assertTrue(JsClipboardSyncSourceLifetime.gate.isCurrent(ticket))
        assertEquals(selected.identity, selection.selected()?.identity)
    }

    @Test fun clearingSelectionInvalidatesTheSourceInsideTheSelectionOwner() = runBlocking {
        val selected = candidate()
        entries = listOf(selected)
        assertTrue(selection.select(selected.identity))
        val ticket = JsClipboardSyncSourceLifetime.gate.replace(selected.identity)

        assertTrue(selection.select(null))
        assertFalse(JsClipboardSyncSourceLifetime.gate.isCurrent(ticket))
        assertNull(selection.selected())
    }

    @Test fun capabilityAndHostRevocationInvalidateTheSourceButKeepSelection() = runBlocking {
        val selected = candidate()
        entries = listOf(selected)
        assertTrue(selection.select(selected.identity))

        val capabilityTicket = JsClipboardSyncSourceLifetime.gate.replace(selected.identity)
        assertTrue(selection.revokeCapability(selected.identity, "clipboard.read"))
        assertFalse(JsClipboardSyncSourceLifetime.gate.isCurrent(capabilityTicket))
        assertEquals(selected.identity, selection.selected()?.identity)

        val hostTicket = JsClipboardSyncSourceLifetime.gate.replace(selected.identity)
        assertTrue(selection.revokeHost(selected.identity, "sync.example"))
        assertFalse(JsClipboardSyncSourceLifetime.gate.isCurrent(hostTicket))
        assertEquals(selected.identity, selection.selected()?.identity)
    }

    @Test fun settingsUpdatesRetireOnlyTheirOwnPluginSource() = runBlocking {
        val selected = candidate()
        entries = listOf(selected)
        assertTrue(selection.select(selected.identity))
        val ticket = JsClipboardSyncSourceLifetime.gate.replace(selected.identity)

        // 配置助手等非插件来源共用同一个设置存储，失效调用必须是无害的空操作。
        JsClipboardSyncSourceLifetime.invalidatePlugin("configuration-assistants")
        assertTrue(JsClipboardSyncSourceLifetime.gate.isCurrent(ticket))

        JsClipboardSyncSourceLifetime.invalidatePlugin(selected.identity.pluginId)
        assertFalse(JsClipboardSyncSourceLifetime.gate.isCurrent(ticket))
    }

    private fun candidate(
        plugin: String = "js:sample",
        registration: String = "default",
        sha: String = "a".repeat(64),
        label: String = "Sample",
        permissions: Set<String> = capabilities,
        hosts: Set<String> = setOf("sync.example"),
    ): JsClipboardSyncSelection.Candidate {
        val identity = JsClipboardSyncPermissions.Identity(plugin, registration, sha)
        return JsClipboardSyncSelection.Candidate(identity, label,
            JsClipboardSyncPermissions.Declaration(identity, permissions, hosts))
    }
}
