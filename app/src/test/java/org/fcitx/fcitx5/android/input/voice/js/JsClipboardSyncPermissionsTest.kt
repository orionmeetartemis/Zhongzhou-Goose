/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.fcitx.fcitx5.android.input.voice.js.JsClipboardSyncPermissions.Declaration
import org.fcitx.fcitx5.android.input.voice.js.JsClipboardSyncPermissions.Identity
import org.fcitx.fcitx5.android.input.voice.js.JsClipboardSyncPermissions.Store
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
class JsClipboardSyncPermissionsTest {
    private lateinit var prefs: SharedPreferences
    private lateinit var store: Store
    private var directBoot = false
    private val preferenceOpens = AtomicInteger()
    private val capabilities = setOf(
        "clipboard.read", "clipboard.write", "network.request", "network.lan",
        "media.read", "background.task",
    )

    @Before fun setUp() {
        prefs = RuntimeEnvironment.getApplication().getSharedPreferences("clipboard_sync_permission_test", Context.MODE_PRIVATE)
        check(prefs.edit().clear().commit())
        directBoot = false
        preferenceOpens.set(0)
        store = newStore()
    }

    @After fun tearDown() { check(prefs.edit().clear().commit()) }

    @Test fun declarationsAndLegacyRecordsNeverImplyConsent() {
        val scope = declaration()
        prefs.edit().putStringSet(scope.identity.pluginId, capabilities + scope.hosts).commit()
        assertDenied(scope)
        assertTrue(store.approved(scope).permissions.isEmpty())
        assertTrue(store.approved(scope).hosts.isEmpty())
    }

    @Test fun everyCapabilityNeedsItsOwnExplicitApproval() {
        val scope = declaration()
        val granted = linkedSetOf<String>()
        for (permission in capabilities) {
            grant(scope, setOf(permission))
            granted += permission
            assertEquals(granted, store.approved(scope).permissions)
            capabilities.forEach { assertEquals(it, it in granted, store.isApproved(scope, it)) }
            assertTrue(store.approved(scope).hosts.isEmpty())
        }
        assertFalse(store.isApproved(scope, "editor.read_text"))
    }

    @Test fun hostConsentDoesNotImplicitlyGrantNetworkOrLanCapabilities() {
        val scope = declaration()
        grant(scope, hosts = setOf("sync.example"))
        assertEquals(setOf("sync.example"), store.approved(scope).hosts)
        assertFalse(store.isHostApproved(scope, "sync.example"))
        assertFalse(store.isApproved(scope, "network.request"))
        grant(scope, setOf("network.request"))
        assertTrue(store.isHostApproved(scope, "sync.example"))
        assertFalse(store.isApproved(scope, "network.lan"))
    }

    @Test fun networkAndLanApprovalDoNotAuthorizeAnyHost() {
        val scope = declaration()
        grant(scope, setOf("network.request", "network.lan"))
        assertFalse(store.isHostApproved(scope, "sync.example"))
        assertFalse(store.isHostApproved(scope, "other.example"))
    }

    @Test fun hostsAreCanonicalizedButNeverSuffixOrWildcardMatched() {
        val scope = declaration(hosts = setOf("SYNC.EXAMPLE.", "other.example"))
        val ticket = requireNotNull(store.beginApproval(scope, setOf("network.request"), setOf("Sync.Example.")))
        assertEquals(setOf("sync.example", "other.example"), scope.hosts)
        assertEquals(setOf("sync.example"), ticket.hosts)
        assertTrue(store.approve(ticket, scope))
        assertTrue(store.isHostApproved(scope, "SYNC.EXAMPLE."))
        for (host in listOf("other.example", "sub.sync.example", "sync.example.evil", "*.sync.example", "https://sync.example/", "sync.example:443")) {
            assertFalse(host, store.isHostApproved(scope, host))
        }
    }

    @Test fun canonicalIpv6AndAsciiIdnHostsAreSupportedWithoutDns() {
        val scope = declaration(hosts = setOf("2001:0DB8:0:0:0:0:0:1", "xn--bcher-kva.example"))
        assertEquals(setOf("2001:db8::1", "xn--bcher-kva.example"), scope.hosts)
        grant(scope, setOf("network.request"), setOf("2001:db8::1"))
        assertTrue(store.isHostApproved(scope, "2001:0db8:0:0:0:0:0:1"))
        assertFalse(store.isHostApproved(scope, "2001:db8::2"))
        assertFalse(store.isHostApproved(scope, "[2001:db8::1]"))
    }

    @Test fun malformedBareHostsAreRejectedRatherThanRepaired() {
        for (host in listOf("", " sync.example", "sync.example \n", "https://sync.example", "sync.example/path", "user@sync.example", "sync.example:443", "sync.example?x", "sync.example#x", "sync%2eexample", "sync\\example", "bücher.example", "a..example", "-a.example", "a-.example", "[::1]", "fe80::1%eth0", "a".repeat(64) + ".example", "a".repeat(254))) {
            assertNull(host, JsClipboardSyncPermissions.normalizeHost(host))
        }
    }

    @Test fun identitiesRequireExactPluginRegistrationAndLowercaseSha256Shapes() {
        val valid = declaration().identity
        for (id in listOf("sync-test", "js:", "js:../test", "js:bad/id", "js:bad:id")) {
            assertRejected { valid.copy(pluginId = id) }
        }
        for (id in listOf("", "bad/id", "bad:id", "a".repeat(65))) assertRejected { valid.copy(registrationId = id) }
        for (hash in listOf("", "a".repeat(63), "a".repeat(65), "A".repeat(64), "g".repeat(64))) {
            assertRejected { valid.copy(sourceSha256 = hash) }
        }
        assertEquals(0, preferenceOpens.get())
    }

    @Test fun declarationsRejectUnknownPermissionsAndHostsWithoutNetworkDeclaration() {
        assertRejected { declaration(permissions = setOf("clipboard.snoop")) }
        assertRejected { declaration(permissions = setOf("clipboard.read")) }
        assertRejected { declaration(hosts = setOf("*.example")) }
        assertRejected { declaration(hosts = (0..128).map { "host$it.example" }.toSet()) }
        assertTrue(declaration(permissions = emptySet(), hosts = emptySet()).permissions.isEmpty())
        assertEquals(0, preferenceOpens.get())
    }

    @Test fun requestsMustBeNonemptyWhitelistedSubsetsOfTheCurrentDeclaration() {
        val scope = declaration(permissions = setOf("clipboard.read"), hosts = emptySet())
        assertNull(store.beginApproval(scope))
        assertNull(store.beginApproval(scope, setOf("clipboard.write")))
        assertNull(store.beginApproval(scope, setOf("editor.read_text")))
        assertNull(store.beginApproval(scope, hosts = setOf("sync.example")))
        assertNull(store.beginApproval(declaration(), hosts = setOf("not-configured.example")))
        assertNull(store.beginApproval(declaration(), hosts = setOf("https://sync.example")))
        assertEquals(0, preferenceOpens.get())
    }

    @Test fun preparingAPromptDoesNotReadOrWritePreferences() {
        assertNotNull(store.beginApproval(declaration(), setOf("clipboard.read"), setOf("sync.example")))
        assertEquals(0, preferenceOpens.get())
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun persistedConsentIsBoundToAllThreeIdentityComponents() {
        val scope = declaration()
        grant(scope, capabilities, scope.hosts)
        assertTrue(store.isApproved(scope, "clipboard.read"))
        assertDenied(declaration(plugin = "js:other"))
        assertDenied(declaration(registration = "other"))
        assertDenied(declaration(digest = "b".repeat(64)))
    }

    @Test fun changedDeclaredCapabilitiesCannotReuseAnOldRecordEvenWithTheSameSourceHash() {
        val scope = declaration()
        grant(scope, capabilities, scope.hosts)
        assertDenied(declaration(permissions = capabilities - "media.read"))
    }

    @Test fun inactiveOrRemovedHostsCannotBeUsedAndNewHostsAreNotAutomaticallyApproved() {
        val scope = declaration()
        grant(scope, setOf("network.request"), setOf("sync.example"))
        val changed = declaration(hosts = setOf("other.example"))
        assertTrue(store.isApproved(changed, "network.request"))
        assertTrue(store.approved(changed).hosts.isEmpty())
        assertFalse(store.isHostApproved(changed, "sync.example"))
        assertFalse(store.isHostApproved(changed, "other.example"))
        assertNull(store.beginApproval(changed, hosts = setOf("sync.example")))
    }

    @Test fun approvalRevalidatesTheWholeCurrentSnapshotAndConsumesMismatchingTickets() {
        val scope = declaration()
        val replacements = listOf(
            declaration(plugin = "js:other"), declaration(registration = "other"),
            declaration(digest = "b".repeat(64)),
            declaration(permissions = capabilities - "media.read"), declaration(hosts = setOf("sync.example")),
        )
        for (changed in replacements) {
            val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
            assertFalse(store.approve(ticket, changed))
            assertFalse(store.approve(ticket, scope))
        }
        assertEquals(0, preferenceOpens.get())
    }

    @Test fun declarationsTicketsAndGrantSnapshotsCannotBeMutatedThroughInputAliases() {
        val declared = capabilities.toMutableSet()
        val hosts = mutableSetOf("sync.example", "other.example")
        val scope = Declaration(declaration().identity, declared, hosts)
        declared.clear(); hosts.clear()
        val requested = mutableSetOf("clipboard.read")
        val requestedHosts = mutableSetOf("sync.example")
        val ticket = requireNotNull(store.beginApproval(scope, requested, requestedHosts))
        requested += "clipboard.write"; requestedHosts += "other.example"
        assertEquals(setOf("clipboard.read"), ticket.permissions)
        assertEquals(setOf("sync.example"), ticket.hosts)
        assertRejected { (scope.permissions as MutableSet<String>).clear() }
        assertRejected { (ticket.hosts as MutableSet<String>).add("other.example") }
        assertTrue(store.approve(ticket, scope))
        assertRejected { (store.approved(scope).permissions as MutableSet<String>).add("clipboard.write") }
        assertFalse(store.isApproved(scope, "clipboard.write"))
    }

    @Test fun ticketsAreSingleUseCancelableUnforgeableAndStoreLocal() {
        val scope = declaration()
        val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        assertFalse(newStore().approve(ticket, scope))
        val forged = JsClipboardSyncPermissions.ApprovalTicket(scope.identity, ticket.permissions, ticket.hosts)
        assertFalse(store.approve(forged, scope))
        assertTrue(store.approve(ticket, scope))
        assertFalse(store.approve(ticket, scope))
        val canceled = requireNotNull(store.beginApproval(scope, setOf("clipboard.write")))
        store.cancelApproval(canceled)
        assertFalse(store.approve(canceled, scope))
    }

    @Test fun pendingPromptBudgetIsBoundedAndCancellationFreesCapacity() {
        val scope = declaration()
        val tickets = (1..32).map { requireNotNull(store.beginApproval(scope, setOf("clipboard.read"))) }
        assertNull(store.beginApproval(scope, setOf("clipboard.read")))
        store.cancelApproval(tickets.first())
        assertNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        store.invalidate()
        assertNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        assertEquals(0, preferenceOpens.get())
    }

    @Test fun registrationRevocationInvalidatesOldPromptsAcrossSourceVersions() {
        val scope = declaration()
        val changed = declaration(digest = "b".repeat(64))
        grant(scope, capabilities, scope.hosts)
        val old = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        val otherSource = requireNotNull(store.beginApproval(changed, setOf("clipboard.write")))
        assertTrue(store.revoke(scope.identity))
        assertFalse(store.approve(old, scope))
        assertFalse(store.approve(otherSource, changed))
        assertDenied(scope)
        assertDenied(changed)
    }

    @Test fun capabilityRevocationKeepsUnrelatedConsentButInvalidatesEveryOldPrompt() {
        val scope = declaration()
        grant(scope, capabilities, scope.hosts)
        val old = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        assertTrue(store.revokeCapability(scope, "clipboard.read"))
        assertFalse(store.isApproved(scope, "clipboard.read"))
        assertTrue(store.isApproved(scope, "clipboard.write"))
        assertTrue(store.isHostApproved(scope, "sync.example"))
        assertFalse(store.approve(old, scope))
        assertTrue(store.revokeCapability(scope, "network.request"))
        assertFalse(store.isHostApproved(scope, "sync.example"))
        assertTrue(store.isApproved(scope, "network.lan"))
    }

    @Test fun hostRevocationIsExactAndInvalidatesCapabilityAndHostPrompts() {
        val scope = declaration()
        grant(scope, setOf("network.request"), scope.hosts)
        val cap = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        val host = requireNotNull(store.beginApproval(scope, hosts = setOf("sync.example")))
        assertTrue(store.revokeHost(scope, "SYNC.EXAMPLE."))
        assertFalse(store.isHostApproved(scope, "sync.example"))
        assertTrue(store.isHostApproved(scope, "other.example"))
        assertFalse(store.approve(cap, scope))
        assertFalse(store.approve(host, scope))
    }

    @Test fun pluginRevocationCoversAllRegistrationsButNotSimilarPluginIds() {
        val first = declaration()
        val second = declaration(registration = "second")
        val other = declaration(plugin = "js:sync-test-extra")
        listOf(first, second, other).forEach { grant(it, setOf("clipboard.read")) }
        val ticket = requireNotNull(store.beginApproval(second, setOf("clipboard.write")))
        assertTrue(store.revokePlugin(first.identity.pluginId))
        assertDenied(first); assertDenied(second)
        assertTrue(store.isApproved(other, "clipboard.read"))
        assertFalse(store.approve(ticket, second))
    }

    @Test fun invalidationIsStorageFreeAndDoesNotRevokeUnrelatedDurableConsent() {
        val scope = declaration()
        val other = declaration(plugin = "js:other")
        val old = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        val valid = requireNotNull(store.beginApproval(other, setOf("clipboard.write")))
        store.invalidate(scope.identity.pluginId)
        assertEquals(0, preferenceOpens.get())
        assertFalse(store.approve(old, scope))
        assertTrue(store.approve(valid, other))
        store.invalidate()
        assertTrue(store.isApproved(other, "clipboard.write"))
    }

    @Test fun revokeAllClearsPersistentGrantsAndAllPendingPrompts() {
        val scope = declaration()
        val other = declaration(plugin = "js:other")
        listOf(scope, other).forEach { grant(it, capabilities, it.hosts) }
        val ticket = requireNotNull(store.beginApproval(other, setOf("clipboard.read")))
        assertTrue(store.revokeAll())
        assertTrue(prefs.all.isEmpty())
        assertDenied(scope); assertDenied(other)
        assertFalse(store.approve(ticket, other))
    }

    @Test fun directBootRejectsEveryStoragePathBeforeOpeningCePreferences() {
        val scope = declaration()
        val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        directBoot = true
        assertDenied(scope)
        assertNull(store.beginApproval(scope, setOf("clipboard.read")))
        assertFalse(store.approve(ticket, scope))
        assertFalse(store.revokeCapability(scope, "clipboard.read"))
        assertFalse(store.revokeHost(scope, "sync.example"))
        assertFalse(store.revoke(scope.identity))
        assertFalse(store.revokePlugin(scope.identity.pluginId))
        assertFalse(store.revokeAll())
        store.invalidate(); store.cancelApproval(ticket)
        assertEquals(0, preferenceOpens.get())
    }

    @Test fun unknownBootStateFailsClosedBeforeCePreferences() {
        val opens = AtomicInteger()
        store = Store(preferences = { opens.incrementAndGet(); error("CE must not be touched") },
            isDirectBootMode = { error("Boot state unavailable") })
        val scope = declaration()
        assertDenied(scope)
        assertNull(store.beginApproval(scope, setOf("clipboard.read")))
        assertFalse(store.revoke(scope.identity))
        assertFalse(store.revokePlugin(scope.identity.pluginId))
        assertFalse(store.revokeAll())
        assertEquals(0, opens.get())
    }

    @Test fun approvalRefusedWhileLockedCannotBeReplayedAfterUnlock() {
        val scope = declaration()
        val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        directBoot = true
        assertFalse(store.approve(ticket, scope))
        directBoot = false
        assertFalse(store.approve(ticket, scope))
        assertDenied(scope)
    }

    @Test fun malformedUnknownAndMismatchedPersistentRecordsFailClosed() {
        val scope = declaration()
        grant(scope, capabilities, scope.hosts)
        val key = prefs.all.keys.single()
        val valid = requireNotNull(prefs.getString(key, null))
        val root = Json.parseToJsonElement(valid) as JsonObject
        fun field(name: String, value: kotlinx.serialization.json.JsonElement) = JsonObject(root + (name to value)).toString()
        val corrupt = listOf(
            "", "not-json", "[]", "{}", "null", "{", "x".repeat(65537),
            "{\"schema\":2," + valid.drop(1), " " + valid,
            JsonObject(root - "sourceSha256").toString(),
            field("extra", JsonPrimitive(true)), field("schema", JsonPrimitive(2)), field("schema", JsonPrimitive("1")),
            field("pluginId", JsonPrimitive("js:other")), field("registrationId", JsonPrimitive("other")),
            field("sourceSha256", JsonPrimitive("b".repeat(64))), field("sourceSha256", JsonNull),
            field("declaredPermissions", JsonArray(listOf(JsonPrimitive("clipboard.snoop")))),
            field("permissions", JsonArray(listOf(JsonPrimitive("editor.read_text")))),
            field("permissions", JsonArray(listOf(JsonPrimitive("clipboard.read"), JsonPrimitive("clipboard.read")))),
            field("permissions", JsonArray(listOf(JsonPrimitive(1)))), field("permissions", JsonNull),
            field("hosts", JsonArray(listOf(JsonPrimitive("*.example")))),
            field("hosts", JsonArray(listOf(JsonPrimitive("SYNC.EXAMPLE")))),
            field("hosts", JsonArray(listOf(JsonPrimitive("https://sync.example/")))),
            field("hosts", JsonArray(listOf(JsonPrimitive("sync.example"), JsonPrimitive("sync.example")))),
            field("hosts", JsonArray((0..128).map { JsonPrimitive("host$it.example") })),
        )
        corrupt.forEachIndexed { index, raw ->
            assertTrue(prefs.edit().putString(key, raw).commit())
            assertTrue("corrupt record $index", store.approved(scope).permissions.isEmpty())
            assertTrue("corrupt record $index", store.approved(scope).hosts.isEmpty())
        }
        prefs.edit().putString(key, valid).commit()
        assertTrue(store.isApproved(scope, "clipboard.read"))
    }

    @Test fun wrongPreferenceTypesAreDeniedWithoutCrashing() {
        val scope = declaration()
        grant(scope, capabilities, scope.hosts)
        val key = prefs.all.keys.single()
        prefs.edit().putInt(key, 1).commit()
        assertDenied(scope)
        grant(scope, setOf("clipboard.write"))
        assertTrue(store.isApproved(scope, "clipboard.write"))
        assertFalse(store.isApproved(scope, "clipboard.read"))
    }

    @Test fun explicitNewSourceApprovalNeverInheritsOldSourceCapabilitiesOrHosts() {
        val old = declaration()
        grant(old, capabilities, old.hosts)
        val current = declaration(digest = "b".repeat(64))
        grant(current, setOf("clipboard.read"))
        assertEquals(setOf("clipboard.read"), store.approved(current).permissions)
        assertTrue(store.approved(current).hosts.isEmpty())
        assertEquals(2, prefs.all.size)
        // The outer source guard rejects old sessions; an explicit registration revoke also
        // clears every stored digest, so selecting an older source cannot recover revoked grants.
        assertTrue(store.revoke(current.identity))
        assertDenied(old)
        assertDenied(current)
    }

    @Test fun validatedGrantsSurviveStoreRecreationButPendingTicketsDoNot() {
        val scope = declaration()
        grant(scope, setOf("network.request"), setOf("sync.example"))
        val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        store = newStore()
        assertTrue(store.isHostApproved(scope, "sync.example"))
        assertFalse(store.approve(ticket, scope))
        assertFalse(store.isApproved(scope, "clipboard.read"))
    }

    @Test fun failedApprovalCannotLeakAnInMemoryGrantOrResurrectItOnANewApproval() {
        var fail = true
        val wrapped = interceptCommits { editor -> editor.commit() && !fail }
        store = newStore(wrapped)
        val scope = declaration()
        val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read", "network.request"), setOf("sync.example")))
        assertFalse(store.approve(ticket, scope))
        assertFalse(store.approve(ticket, scope))
        assertDenied(scope)
        fail = false
        grant(scope, setOf("clipboard.write"))
        assertEquals(setOf("clipboard.write"), store.approved(scope).permissions)
        assertTrue(store.approved(scope).hosts.isEmpty())
    }

    @Test fun failedRegistrationRevocationDeniesEvenIfOldPreferenceDataIsStillPresent() {
        val scope = declaration()
        var fail = false
        store = newStore(interceptCommits { editor -> if (fail) false else editor.commit() })
        grant(scope, capabilities, scope.hosts)
        val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        fail = true
        assertFalse(store.revoke(scope.identity))
        assertFalse(store.approve(ticket, scope))
        assertFalse(prefs.all.isEmpty())
        assertDenied(scope)
        fail = false
        assertTrue(store.revoke(scope.identity))
        assertTrue(prefs.all.isEmpty())
        assertDenied(scope)
    }

    @Test fun failedPluginAndGlobalRevocationsBlockNewApprovalUntilSuccessfulRetry() {
        val scope = declaration()
        var fail = false
        store = newStore(interceptCommits { editor -> if (fail) false else editor.commit() })
        grant(scope, capabilities, scope.hosts)
        fail = true
        assertFalse(store.revokePlugin(scope.identity.pluginId))
        assertDenied(scope)
        val rejected = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        assertFalse(store.approve(rejected, scope))
        fail = false
        assertTrue(store.revokePlugin(scope.identity.pluginId))
        grant(scope, setOf("clipboard.write"))
        fail = true
        assertFalse(store.revokeAll())
        assertDenied(scope)
        fail = false
        assertTrue(store.revokeAll())
        grant(scope, setOf("clipboard.read"))
        assertEquals(setOf("clipboard.read"), store.approved(scope).permissions)
    }

    @Test fun unavailablePreferencesAreDeniedAndConsumeTheOldApproval() {
        store = Store(preferences = { error("CE unavailable") }, isDirectBootMode = { false })
        val scope = declaration()
        val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        assertFalse(store.approve(ticket, scope))
        assertFalse(store.approve(ticket, scope))
        assertDenied(scope)
        assertFalse(store.revoke(scope.identity))
    }

    @Test fun aDialogConfirmedAfterRevocationCannotRestoreConsent() {
        val scope = declaration()
        val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        val confirm = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val late = executor.submit<Boolean> { check(confirm.await(5, TimeUnit.SECONDS)); store.approve(ticket, scope) }
            assertTrue(store.revoke(scope.identity))
            confirm.countDown()
            assertFalse(late.get(5, TimeUnit.SECONDS))
            assertDenied(scope)
        } finally { confirm.countDown(); executor.shutdownNow(); assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS)) }
    }

    @Test fun revocationCannotSlipBetweenApprovalValidationAndPreferenceCommit() {
        val scope = declaration()
        val commitEntered = CountDownLatch(1)
        val releaseCommit = CountDownLatch(1)
        val revokeStarted = CountDownLatch(1)
        val commits = AtomicInteger()
        store = newStore(interceptCommits { editor ->
            if (commits.incrementAndGet() == 1) {
                commitEntered.countDown()
                check(releaseCommit.await(5, TimeUnit.SECONDS))
            }
            editor.commit()
        })
        val ticket = requireNotNull(store.beginApproval(scope, setOf("clipboard.read")))
        val executor = Executors.newFixedThreadPool(2)
        try {
            val approved = executor.submit<Boolean> { store.approve(ticket, scope) }
            assertTrue(commitEntered.await(5, TimeUnit.SECONDS))
            val revoked = executor.submit<Boolean> { revokeStarted.countDown(); store.revoke(scope.identity) }
            assertTrue(revokeStarted.await(5, TimeUnit.SECONDS))
            assertTrue(runCatching { revoked.get(100, TimeUnit.MILLISECONDS) }.exceptionOrNull() is TimeoutException)
            releaseCommit.countDown()
            assertTrue(approved.get(5, TimeUnit.SECONDS))
            assertTrue(revoked.get(5, TimeUnit.SECONDS))
            assertDenied(scope)
            assertFalse(store.approve(ticket, scope))
        } finally { releaseCommit.countDown(); executor.shutdownNow(); assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS)) }
    }

    private fun declaration(
        plugin: String = "js:sync-test", registration: String = "default", digest: String = "a".repeat(64),
        permissions: Set<String> = capabilities, hosts: Set<String> = setOf("sync.example", "other.example"),
    ): Declaration = Declaration(Identity(plugin, registration, digest), permissions, hosts)

    private fun newStore(backing: SharedPreferences = prefs): Store = Store(
        preferences = { preferenceOpens.incrementAndGet(); backing }, isDirectBootMode = { directBoot },
    )

    private fun grant(scope: Declaration, permissions: Set<String> = emptySet(), hosts: Set<String> = emptySet()) {
        val ticket = requireNotNull(store.beginApproval(scope, permissions, hosts))
        assertTrue(store.approve(ticket, scope))
    }

    private fun assertDenied(scope: Declaration) {
        capabilities.forEach { assertFalse(it, store.isApproved(scope, it)) }
        scope.hosts.forEach { assertFalse(it, store.isHostApproved(scope, it)) }
    }

    private fun assertRejected(block: () -> Unit) { assertNotNull(runCatching(block).exceptionOrNull()) }

    /** Preserve fluent editor calls so production's edit().putString(...).commit() is intercepted. */
    private fun interceptCommits(commitAction: (SharedPreferences.Editor) -> Boolean): SharedPreferences =
        object : SharedPreferences by prefs {
            override fun edit(): SharedPreferences.Editor {
                val editor = prefs.edit()
                return object : SharedPreferences.Editor {
                    override fun putString(key: String, value: String?) = apply { editor.putString(key, value) }
                    override fun putStringSet(key: String, values: MutableSet<String>?) = apply { editor.putStringSet(key, values) }
                    override fun putInt(key: String, value: Int) = apply { editor.putInt(key, value) }
                    override fun putLong(key: String, value: Long) = apply { editor.putLong(key, value) }
                    override fun putFloat(key: String, value: Float) = apply { editor.putFloat(key, value) }
                    override fun putBoolean(key: String, value: Boolean) = apply { editor.putBoolean(key, value) }
                    override fun remove(key: String) = apply { editor.remove(key) }
                    override fun clear() = apply { editor.clear() }
                    override fun commit(): Boolean = commitAction(editor)
                    override fun apply() { editor.apply() }
                }
            }
        }
}
