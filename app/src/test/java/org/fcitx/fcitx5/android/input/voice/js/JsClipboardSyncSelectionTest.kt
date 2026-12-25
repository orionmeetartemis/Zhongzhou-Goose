/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
class JsClipboardSyncSelectionTest {
    private lateinit var prefs: SharedPreferences
    private lateinit var grantPrefs: SharedPreferences
    private lateinit var grants: JsClipboardSyncPermissions.Store
    private lateinit var selection: JsClipboardSyncSelection.Store
    private var directBoot = false
    private var opens = 0
    private var catalogReads = 0
    private val sourceLock = Any()
    private var entries = emptyList<JsClipboardSyncSelection.Candidate>()
    private val capabilities = setOf("clipboard.read", "clipboard.write", "network.request", "network.lan", "media.read", "background.task")

    @Before fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        prefs = context.getSharedPreferences("sync_selection_test", Context.MODE_PRIVATE)
        grantPrefs = context.getSharedPreferences("sync_selection_grants_test", Context.MODE_PRIVATE)
        check(prefs.edit().clear().commit())
        check(grantPrefs.edit().clear().commit())
        directBoot = false
        opens = 0
        catalogReads = 0
        grants = JsClipboardSyncPermissions.Store({ grantPrefs }, { directBoot })
        entries = listOf(candidate())
        selection = newSelection()
    }

    @After fun tearDown() {
        check(prefs.edit().clear().commit())
        check(grantPrefs.edit().clear().commit())
    }

    @Test fun catalogDoesNotChooseOrGrantAnything() {
        assertEquals(1, selection.available().size)
        assertNull(selection.selected())
        assertTrue(prefs.all.isEmpty())
        assertTrue(grantPrefs.all.isEmpty())
        assertNull(selection.beginApproval(candidate().identity))
    }

    @Test fun exactIdentityIsPersistedAndRestoredWithoutUsingLabels() {
        val original = candidate()
        assertTrue(selection.select(original.identity))
        val saved = prefs.getString("selection", null).orEmpty()
        assertTrue(saved.contains(original.identity.pluginId))
        assertTrue(saved.contains(original.identity.registrationId))
        assertTrue(saved.contains(original.identity.sourceSha256))
        entries = listOf(candidate(label = "Renamed"))
        selection = newSelection()
        assertEquals(original.identity, selection.selected()?.identity)
        assertEquals("Renamed", selection.selected()?.label)
        assertTrue(grantPrefs.all.isEmpty())
    }

    @Test fun pausePersistsAcrossReopenAndReselectingExplicitlyResumes() {
        val identity = candidate().identity
        assertTrue(selection.select(identity))
        assertEquals(identity, selection.activeIdentity())
        assertTrue(selection.setPaused(true))
        selection = newSelection()
        assertNull(selection.activeIdentity())
        assertEquals(identity, selection.selected()?.identity)
        assertTrue(selection.select(identity))
        assertEquals(identity, selection.activeIdentity())
    }

    @Test fun disabledAndRemovedChoicesAreClearedAndNeverFallBack() {
        assertTrue(selection.select(candidate().identity))
        assertNull(selection.selected(enabled = false))
        assertNull(selection.selected())
        assertFalse(prefs.contains("selection"))
        assertTrue(selection.select(candidate().identity))
        entries = listOf(candidate(plugin = "js:other"))
        assertNull(selection.selected())
        assertFalse(prefs.contains("selection"))
        assertNull(selection.selected())
    }

    @Test fun replacingSourceClearsSelectionAndRejectsOldPickerResult() {
        val old = candidate()
        assertTrue(selection.select(old.identity))
        entries = listOf(candidate(sha = "b".repeat(64)))
        assertNull(selection.selected())
        assertFalse(selection.select(old.identity))
        assertFalse(prefs.contains("selection"))
        assertTrue(selection.select(entries.single().identity))
    }

    @Test fun duplicateRegistrationIsNotAnImplicitFirstChoice() {
        assertTrue(selection.select(candidate().identity))
        entries = listOf(candidate(), candidate(label = "Duplicate"))
        assertTrue(selection.available().isEmpty())
        assertNull(selection.selected())
        assertFalse(selection.select(candidate().identity))
        assertNull(selection.beginApproval(candidate().identity, setOf("clipboard.read")))
    }

    @Test fun malformedOrLegacySelectionDoesNotBecomeDefault() {
        for (raw in listOf("js:sample/default", "{}", "{\"pluginId\":\"js:sample\"}", "null")) {
            check(prefs.edit().putString("selection", raw).commit())
            assertNull(selection.selected())
            assertFalse(prefs.contains("selection"))
        }
    }

    @Test fun directBootNeverOpensStorageOrCatalogAndClearsObservedChoiceAfterUnlock() {
        assertTrue(selection.select(candidate().identity))
        val ticket = requireNotNull(selection.beginApproval(candidate().identity, setOf("clipboard.read")))
        opens = 0
        catalogReads = 0
        directBoot = true
        assertTrue(selection.available().isEmpty())
        assertNull(selection.selected())
        assertFalse(selection.select(candidate().identity))
        assertFalse(selection.approve(ticket))
        assertEquals(0, opens)
        assertEquals(0, catalogReads)
        directBoot = false
        assertNull(selection.selected())
        assertFalse(prefs.contains("selection"))
        assertFalse(selection.approve(ticket))
    }

    @Test fun eachCapabilityAndHostNeedsItsOwnFreshExplicitApproval() {
        val identity = candidate().identity
        val scope = entries.single().declaration
        for (permission in capabilities) {
            val ticket = requireNotNull(selection.beginApproval(identity, setOf(permission)))
            assertFalse(permission in grants.approved(scope).permissions)
            assertTrue(selection.approve(ticket))
            assertFalse(selection.approve(ticket))
            assertTrue(grants.approved(scope).hosts.isEmpty())
        }
        assertEquals(capabilities, grants.approved(scope).permissions)
        val hostTicket = requireNotNull(selection.beginApproval(identity, hosts = setOf("sync.example")))
        assertTrue(selection.approve(hostTicket))
        assertEquals(setOf("sync.example"), grants.approved(scope).hosts)
        assertTrue(selection.revokeHost(identity, "sync.example"))
        assertTrue(grants.approved(scope).hosts.isEmpty())
        assertTrue(selection.revokeCapability(identity, "clipboard.read"))
        assertFalse(grants.isApproved(scope, "clipboard.read"))
        assertTrue(grants.isApproved(scope, "clipboard.write"))
        assertNull(selection.selected())
    }

    @Test fun hostApprovalNeverGrantsNetworkOrInactiveUndeclaredHosts() {
        val identity = candidate().identity
        assertNull(selection.beginApproval(identity, hosts = setOf("inactive.example")))
        assertNull(selection.beginApproval(identity, hosts = setOf("voice.example")))
        assertNull(selection.beginApproval(identity, setOf("editor.read_text")))
        val ticket = requireNotNull(selection.beginApproval(identity, hosts = setOf("sync.example")))
        assertTrue(selection.approve(ticket))
        assertFalse(grants.isApproved(entries.single().declaration, "network.request"))
        assertFalse(grants.isHostApproved(entries.single().declaration, "sync.example"))
    }

    @Test fun cancelRevokeAndExplicitDisableInvalidateOutstandingPrompts() {
        val identity = candidate().identity
        val canceled = requireNotNull(selection.beginApproval(identity, setOf("clipboard.read")))
        selection.cancelApproval(canceled)
        assertFalse(selection.approve(canceled))
        val revoked = requireNotNull(selection.beginApproval(identity, setOf("clipboard.read")))
        // Persisting the empty grant succeeds and still invalidates the pending ticket.
        assertTrue(selection.revokeCapability(identity, "clipboard.read"))
        assertFalse(selection.approve(revoked))
        val disabled = requireNotNull(selection.beginApproval(identity, setOf("clipboard.write")))
        assertTrue(selection.select(null))
        assertFalse(selection.approve(disabled))
        assertTrue(grants.approved(entries.single().declaration).permissions.isEmpty())
    }

    @Test fun sourceOrDeclarationOrActiveHostChangeRejectsPendingApproval() {
        val original = candidate()
        val replacements = listOf(
            candidate(sha = "b".repeat(64)),
            candidate(permissions = setOf("clipboard.read", "network.request")),
            candidate(hosts = setOf("changed.example")),
        )
        for (replacement in replacements) {
            entries = listOf(original)
            val ticket = requireNotNull(selection.beginApproval(original.identity, setOf("clipboard.read")))
            entries = listOf(replacement)
            assertFalse(selection.approve(ticket))
            assertTrue(grants.approved(replacement.declaration).permissions.isEmpty())
        }
    }

    @Test fun explicitInvalidationPreventsReturningToIdenticalSourceFromRevivingPrompt() {
        val ticket = requireNotNull(selection.beginApproval(candidate().identity, setOf("clipboard.read")))
        selection.invalidate("js:sample")
        assertFalse(selection.approve(ticket))
        assertTrue(grantPrefs.all.isEmpty())
    }

    @Test fun sourceOwnerGateCoversFinalApprovalCommit() {
        val ticket = requireNotNull(selection.beginApproval(candidate().identity, setOf("clipboard.read")))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val replacement = pool.submit {
                synchronized(sourceLock) {
                    entries = listOf(candidate(sha = "b".repeat(64)))
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val approval = pool.submit<Boolean> { selection.approve(ticket) }
            release.countDown()
            replacement.get(5, TimeUnit.SECONDS)
            assertFalse(approval.get(5, TimeUnit.SECONDS))
            assertTrue(grantPrefs.all.isEmpty())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    private fun newSelection() = JsClipboardSyncSelection.Store(
        preferences = { opens++; prefs },
        isDirectBootMode = { directBoot },
        catalog = object : JsClipboardSyncSelection.Catalog {
            override fun <T> withCurrent(action: (List<JsClipboardSyncSelection.Candidate>) -> T): T =
                synchronized(sourceLock) { catalogReads++; action(entries.toList()) }
        },
        permissions = grants,
    )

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
