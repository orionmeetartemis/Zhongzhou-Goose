/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class AssistantPendingStoreTest {
    private val directory get() = File(appContext.noBackupFilesDir, "assistant_pending")
    private fun file(kind: String = "layout") = File(directory, "$kind.json")
    private fun store(kind: String = "layout") = AssistantPendingStore(appContext, kind)
    private fun record(label: String = "review") = AssistantPendingRecord(
        target = "fixture-profile / keyboard", fingerprint = "fixture-source-sha256",
        connection = AssistantConnection("https://model.example/v1", "fixture-model", "chat", UUID.randomUUID().toString()),
        response = buildJsonObject {
            put("message", label)
            put("operations", buildJsonArray { add(buildJsonObject { put("type", "set_height"); put("value", 42) }) })
        },
        readBatches = listOf(buildJsonArray { add(buildJsonObject { put("type", "document"); put("name", "skill") }) }),
        summary = label, diff = "@@ -1 +1 @@\n-old\n+new",
    )

    private fun dataGuard(blocked: Boolean) {
        FcitxDaemon::class.java.getDeclaredField("userDataIoInProgress").apply { isAccessible = true }.setBoolean(null, blocked)
    }

    @Before fun reset() {
        dataGuard(false)
        directory.deleteRecursively()
    }

    @After fun cleanup() {
        dataGuard(false)
        directory.deleteRecursively()
    }

    @Test fun noBackupEnvelopeRestoresOnlyDetachedReviewedDataAcrossInstances() = runBlocking {
        val first = store()
        assertNull(first.read())
        val token = first.begin()
        assertEquals(token, UUID.fromString(token).toString())
        assertTrue(first.isCurrent(token))
        assertNull(first.read())
        val record = record()
        assertTrue(first.save(token, record))
        assertEquals(AssistantStoredPending(token, record), store().read())
        assertEquals(File(appContext.noBackupFilesDir, "assistant_pending").canonicalFile, file().parentFile!!.canonicalFile)
        assertFalse(file().canonicalPath.startsWith(appContext.filesDir.canonicalPath + File.separator))
        val envelope = Json.parseToJsonElement(file().readText()).jsonObject
        assertEquals(setOf("version", "token", "pending"), envelope.keys)
        assertEquals(1, envelope.getValue("version").jsonPrimitive.int)
        val pending = envelope.getValue("pending").jsonObject
        assertEquals(setOf("target", "fingerprint", "connection", "response", "readBatches", "summary", "diff"), pending.keys)
        assertEquals(setOf("endpoint", "model", "protocol", "revision"), pending.getValue("connection").jsonObject.keys)
        assertEquals(setOf("type", "name"), pending.getValue("readBatches").jsonArray.single().jsonArray.single().jsonObject.keys)
    }

    @Test fun openCodeCompatIsPersistedOnlyWhenEnabledAndOldRecordsDecodeAsDisabled() = runBlocking {
        val old = record("legacy")
        val token = store().begin()
        assertTrue(store().save(token, old))
        val legacyConnection = Json.parseToJsonElement(file().readText()).jsonObject.getValue("pending").jsonObject.getValue("connection").jsonObject
        assertEquals(setOf("endpoint", "model", "protocol", "revision"), legacyConnection.keys)
        assertEquals(old, store().read()!!.record)
        assertFalse(store().read()!!.record.connection.openCodeCompat)
        val enabled = record("enabled").copy(connection = record().connection.copy(openCodeCompat = true))
        assertTrue(store().save(token, enabled))
        val storedConnection = Json.parseToJsonElement(file().readText()).jsonObject.getValue("pending").jsonObject.getValue("connection").jsonObject
        assertTrue(storedConnection.getValue("openCodeCompat").jsonPrimitive.boolean)
        assertEquals(enabled, store().read()!!.record)
        assertTrue(store().read()!!.record.connection.openCodeCompat)
        // Non-boolean or unknown connection fields stay rejected.
        val envelope = Json.parseToJsonElement(file().readText()).jsonObject
        for (bad in listOf(JsonPrimitive("true"), JsonPrimitive(1), JsonNull)) {
            val connection = JsonObject(storedConnection + ("openCodeCompat" to bad))
            val pending = envelope.getValue("pending").jsonObject
            val tampered = JsonObject(envelope + ("pending" to JsonObject(pending + ("connection" to connection))))
            file().writeText(tampered.toString())
            assertTrue("Non-boolean openCodeCompat must be rejected", runCatching { store().read() }.isFailure)
        }
    }

    @Test fun codexCompatIsPersistedOnlyWhenEnabledAndRejectsConflictingOrNonBooleanFlags() = runBlocking {
        val old = record("legacy")
        val token = store().begin()
        assertTrue(store().save(token, old))
        val legacyConnection = Json.parseToJsonElement(file().readText()).jsonObject.getValue("pending").jsonObject.getValue("connection").jsonObject
        assertEquals(setOf("endpoint", "model", "protocol", "revision"), legacyConnection.keys)
        assertFalse(store().read()!!.record.connection.codexCompat)
        val enabled = record("enabled").copy(connection = record().connection.copy(codexCompat = true))
        assertTrue(store().save(token, enabled))
        val storedConnection = Json.parseToJsonElement(file().readText()).jsonObject.getValue("pending").jsonObject.getValue("connection").jsonObject
        assertTrue(storedConnection.getValue("codexCompat").jsonPrimitive.boolean)
        assertFalse(storedConnection.containsKey("openCodeCompat"))
        assertEquals(enabled, store().read()!!.record)
        assertTrue(store().read()!!.record.connection.codexCompat)
        // Non-boolean or conflicting connection fields stay rejected.
        val envelope = Json.parseToJsonElement(file().readText()).jsonObject
        for (bad in listOf(JsonPrimitive("true"), JsonPrimitive(1), JsonNull)) {
            val connection = JsonObject(storedConnection + ("codexCompat" to bad))
            val pending = envelope.getValue("pending").jsonObject
            val tampered = JsonObject(envelope + ("pending" to JsonObject(pending + ("connection" to connection))))
            file().writeText(tampered.toString())
            assertTrue("Non-boolean codexCompat must be rejected", runCatching { store().read() }.isFailure)
        }
        val conflicting = JsonObject(storedConnection + ("openCodeCompat" to JsonPrimitive(true)))
        val pending = envelope.getValue("pending").jsonObject
        file().writeText(JsonObject(envelope + ("pending" to JsonObject(pending + ("connection" to conflicting)))).toString())
        assertTrue("Conflicting compatibility flags must be rejected", runCatching { store().read() }.isFailure)
    }

    @Test
    @Config(sdk = [30])
    fun minSdkCredentialProtectedPendingCanBeSavedRestoredAndConsumed() = runBlocking {
        val page = store()
        val token = page.begin()
        val review = record()
        assertTrue(page.save(token, review))
        assertEquals(AssistantStoredPending(token, review), store().read())
        assertTrue(page.isCurrent(token))
        assertTrue(page.clear(token))
        assertNull(store().read())
    }

    @Test fun stalePageCannotSaveOrClearTheNewPageAndClearRotatesOwnership() = runBlocking {
        val oldPage = store()
        val newPage = store()
        val oldToken = oldPage.begin()
        assertTrue(oldPage.save(oldToken, record("old")))
        val newToken = newPage.begin()
        assertNotEquals(oldToken, newToken)
        assertNull(oldPage.read())
        assertTrue(newPage.isCurrent(newToken))
        val latest = record("latest")
        assertTrue(newPage.save(newToken, latest))
        val bytes = file().readBytes()
        assertFalse(oldPage.save(oldToken, record("late reply")))
        assertFalse(oldPage.clear(oldToken))
        assertFalse(oldPage.isCurrent(oldToken))
        assertArrayEquals(bytes, file().readBytes())
        assertEquals(AssistantStoredPending(newToken, latest), newPage.read())
        assertTrue(newPage.clear(newToken))
        assertFalse(newPage.isCurrent(newToken))
        assertFalse(newPage.save(newToken, latest))
        assertFalse(oldPage.clear(newToken))
        assertNull(store().read())
        val empty = Json.parseToJsonElement(file().readText()).jsonObject
        assertEquals(setOf("version", "token"), empty.keys)
        assertNotEquals(newToken, empty.getValue("token").jsonPrimitive.content)
    }

    @Test fun kindsAreIsolatedAndUnsafeNamespaceCannotEscapeTheDirectory() = runBlocking {
        val layout = store()
        val rime = store("rime")
        val layoutToken = layout.begin()
        val rimeToken = rime.begin()
        assertTrue(layout.save(layoutToken, record("layout")))
        assertTrue(rime.save(rimeToken, record("rime")))
        assertTrue(layout.clear(layoutToken))
        assertEquals("rime", rime.read()!!.record.summary)
        assertTrue(rime.isCurrent(rimeToken))
        for (invalid in listOf("", "../layout", "Layout", "a/b", "a".repeat(33))) {
            assertTrue(invalid, runCatching { store(invalid) }.isFailure)
        }
        val bounded = store("a" + "0_-".repeat(10) + "b")
        assertTrue(bounded.isCurrent(bounded.begin()))
    }

    @Test fun concurrentInstancesHaveExactlyOneCurrentTokenAndOnlyThatTokenCanPublish() = runBlocking {
        val tokens = coroutineScope {
            List(12) { async(Dispatchers.Default) { store().begin() } }.awaitAll()
        }
        assertEquals(tokens.size, tokens.toSet().size)
        val current = tokens.filter { store().isCurrent(it) }.single()
        val results = coroutineScope {
            tokens.map { token -> async(Dispatchers.Default) { token to store().save(token, record(token)) } }.awaitAll()
        }
        assertEquals(listOf(current), results.filter { it.second }.map { it.first })
        assertEquals(current, store().read()!!.record.summary)
        assertEquals(current, store().read()!!.token)
    }

    // Block only this instance's path resolution, before it can take the real file lock.
    private fun gatedContext(entered: CountDownLatch, release: CountDownLatch): Context = object : ContextWrapper(appContext) {
        override fun getApplicationContext(): Context = this
        override fun getNoBackupFilesDir(): File {
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS)) { "Timed out waiting to release pending IO" }
            return super.getNoBackupFilesDir()
        }
    }

    @Test fun newerBeginInvalidatesImmediatelyAndAnOlderIoScheduledLastCannotOverwriteIt() = runBlocking {
        val current = store()
        val previous = current.begin()
        assertTrue(current.save(previous, record("previous")))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val oldPage = AssistantPendingStore(gatedContext(entered, release), "layout")
        val oldBegin = async(start = CoroutineStart.UNDISPATCHED) { oldPage.begin() }
        try {
            assertFalse(current.isCurrentInMemory(previous))
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val newest = current.begin()
            val review = record("newest")
            assertTrue(current.save(newest, review))
            val bytes = file().readBytes()
            release.countDown()
            val superseded = oldBegin.await()
            assertFalse(oldPage.isCurrentInMemory(superseded))
            assertFalse(oldPage.isCurrent(superseded))
            assertFalse(oldPage.clear(previous))
            assertArrayEquals(bytes, file().readBytes())
            assertEquals(AssistantStoredPending(newest, review), current.read())
        } finally { release.countDown() }
    }

    @Test fun acceptedNonCancellableBeginConsumesThePreviousProposalEvenWhenItsPageClosesDuringIo() = runBlocking {
        val current = store()
        val previous = current.begin()
        assertTrue(current.save(previous, record("previous")))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closing = AssistantPendingStore(gatedContext(entered, release), "layout")
        val begin = launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { closing.begin() } }
        try {
            assertFalse(current.isCurrentInMemory(previous))
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            begin.cancel()
            release.countDown()
            begin.join()
            assertNull(current.read())
            assertFalse(current.isCurrent(previous))
            val persisted = Json.parseToJsonElement(file().readText()).jsonObject.getValue("token").jsonPrimitive.content
            assertNotEquals(previous, persisted)
            assertTrue(current.isCurrent(persisted))
        } finally { release.countDown() }
    }

    @Test fun acceptedClearRevokesApplyOwnershipBeforeItsIoAndCannotConsumeANewerBegin() = runBlocking {
        val current = store()
        val previous = current.begin()
        assertTrue(current.save(previous, record("previous")))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closing = AssistantPendingStore(gatedContext(entered, release), "layout")
        val clear = async(start = CoroutineStart.UNDISPATCHED) { closing.clear(previous) }
        try {
            assertFalse(current.isCurrentInMemory(previous))
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val newest = current.begin()
            val review = record("newest")
            assertTrue(current.save(newest, review))
            val bytes = file().readBytes()
            release.countDown()
            assertFalse(clear.await())
            assertArrayEquals(bytes, file().readBytes())
            assertEquals(AssistantStoredPending(newest, review), current.read())
        } finally { release.countDown() }
    }

    @Test fun unfinishedAtomicWriteRecoversThePreviousCompleteRecord() = runBlocking {
        val store = store()
        val token = store.begin()
        val original = record("committed")
        assertTrue(store.save(token, original))
        val bytes = file().readBytes()
        File(file().path + ".new").writeText("{unfinished")
        assertEquals(AssistantStoredPending(token, original), this@AssistantPendingStoreTest.store().read())
        assertArrayEquals(bytes, file().readBytes())
    }

    @Test fun failedWritePreservesTheDiskStateAndFailedConsumptionDoesNotRestoreApplyOwnership() = runBlocking {
        val store = store()
        val token = store.begin()
        val original = record("original")
        assertTrue(store.save(token, original))
        val bytes = file().readBytes()
        val blockedTemporary = File(file().path + ".tmp")
        assertTrue(blockedTemporary.mkdir())
        for (action in listOf<suspend () -> Any>({ store.save(token, record("replacement")) }, { store.clear(token) }, { store.begin() })) {
            assertTrue(runCatching { action() }.exceptionOrNull() is IOException)
            assertArrayEquals(bytes, file().readBytes())
        }
        assertTrue(blockedTemporary.delete())
        assertFalse(store.isCurrent(token))
        assertFalse(store.isCurrentInMemory(token))
        assertEquals(AssistantStoredPending(token, original), store.read())
        val next = store.begin()
        assertTrue(store.isCurrent(next))
        assertNull(store.read())
    }

    @Test fun corruptStateThrowsWithoutDeletionAndExplicitNewSendCanRecover() = runBlocking {
        val store = store()
        val token = store.begin()
        assertTrue(store.save(token, record()))
        val good = Json.parseToJsonElement(file().readText()).jsonObject
        val pending = good.getValue("pending").jsonObject
        val connection = pending.getValue("connection").jsonObject
        val invalid = listOf(
            "{partial".toByteArray(),
            byteArrayOf(0xc3.toByte(), 0x28),
            JsonObject(good + ("extra" to JsonPrimitive(true))).toString().toByteArray(),
            JsonObject(good + ("version" to JsonPrimitive(2))).toString().toByteArray(),
            JsonObject(good + ("version" to JsonPrimitive("1"))).toString().toByteArray(),
            JsonObject(good + ("token" to JsonPrimitive("old-token"))).toString().toByteArray(),
            JsonObject(good + ("pending" to JsonNull)).toString().toByteArray(),
            JsonObject(good + ("pending" to JsonObject(pending - "response"))).toString().toByteArray(),
            JsonObject(good + ("pending" to JsonObject(pending + ("readResults" to JsonArray(emptyList()))))).toString().toByteArray(),
            JsonObject(good + ("pending" to JsonObject(pending + ("connection" to JsonObject(connection + ("apiKey" to JsonPrimitive("forbidden"))))))).toString().toByteArray(),
            JsonObject(good + ("pending" to JsonObject(pending + ("response" to buildJsonObject { put("message", "ok"); put("execute", true) })))).toString().toByteArray(),
        )
        invalid.forEach { bytes ->
            file().writeBytes(bytes)
            assertTrue(runCatching { store.read() }.isFailure)
            assertArrayEquals(bytes, file().readBytes())
        }
        val replacement = store.begin()
        assertFalse(store.isCurrent(token))
        assertTrue(store.isCurrent(replacement))
        assertNull(store.read())
        val recovered = record("recovered")
        assertTrue(store.save(replacement, recovered))
        assertEquals(AssistantStoredPending(replacement, recovered), store.read())
    }

    @Test fun responseAndClosedReadRequestValidationCannotOverwriteAValidRecord() = runBlocking {
        val store = store()
        val token = store.begin()
        val original = record()
        assertTrue(store.save(token, original))
        val bytes = file().readBytes()
        val invalid = listOf(
            original.copy(response = buildJsonObject { put("message", 1) }),
            original.copy(response = buildJsonObject { put("message", "ok"); put("authorization", "forbidden") }),
            original.copy(response = buildJsonObject { put("message", "ok"); put("operations", JsonArray(List(129) { buildJsonObject {} })) }),
            original.copy(response = buildJsonObject { put("message", "x".repeat(32 * 1024 + 1)) }),
            original.copy(connection = original.connection.copy(endpoint = "https://credential@model.example/v1")),
            original.copy(connection = original.connection.copy(endpoint = "https://model.example/v1?key=forbidden")),
            original.copy(connection = original.connection.copy(model = "")),
            original.copy(connection = original.connection.copy(revision = "x".repeat(129))),
            original.copy(readBatches = listOf(buildJsonArray { add(buildJsonObject { put("type", "document"); put("name", "skill"); put("text", "full read result") }) })),
            original.copy(readBatches = listOf(buildJsonArray { add(buildJsonObject { put("type", "context"); put("context", buildJsonObject {}) }) })),
            original.copy(readBatches = listOf(buildJsonArray { add(buildJsonObject { put("type", "read_file"); put("path", "default.yaml"); put("startLine", "1") }) })),
            original.copy(readBatches = listOf(buildJsonArray { add(buildJsonObject { put("type", "read_file"); put("path", "default.yaml"); put("endLine", JsonNull) }) })),
        )
        invalid.forEach { candidate ->
            assertTrue(runCatching { store.save(token, candidate) }.isFailure)
            assertArrayEquals(bytes, file().readBytes())
        }
        assertEquals(AssistantStoredPending(token, original), store.read())
    }

    @Test fun characterAndBatchLimitsRejectOverflowWithoutTruncatingThePreviousReview() = runBlocking {
        val store = store()
        val token = store.begin()
        val request = buildJsonObject { put("type", "context") }
        val boundary = record().copy(summary = "s".repeat(32 * 1024), diff = "中".repeat(1024 * 1024),
            readBatches = List(4) { JsonArray(List(16) { request }) })
        assertTrue(store.save(token, boundary))
        assertEquals(AssistantStoredPending(token, boundary), store.read())
        val bytes = file().readBytes()
        val invalid = listOf(
            boundary.copy(target = "x".repeat(4097)), boundary.copy(target = ""),
            boundary.copy(fingerprint = "x".repeat(257)), boundary.copy(fingerprint = ""),
            boundary.copy(summary = "s".repeat(32 * 1024 + 1)), boundary.copy(diff = "d".repeat(1024 * 1024 + 1)),
            boundary.copy(readBatches = List(5) { JsonArray(emptyList()) }),
            boundary.copy(readBatches = listOf(JsonArray(List(17) { request }))),
        )
        invalid.forEach { candidate ->
            assertTrue(runCatching { store.save(token, candidate) }.isFailure)
            assertArrayEquals(bytes, file().readBytes())
        }
    }

    @Test fun aggregateUtf8BudgetRejectsLargeEscapedSerializationAndOversizedReads() = runBlocking {
        val store = store()
        val token = store.begin()
        val original = record()
        assertTrue(store.save(token, original))
        val bytes = file().readBytes()
        val request = buildJsonObject { put("type", "read_file"); put("path", "中".repeat(4096)) }
        val huge = original.copy(
            response = buildJsonObject {
                put("message", "ok")
                put("operations", buildJsonArray { add(buildJsonObject { put("type", "write_file"); put("content", "中".repeat(480 * 1024)) }) })
            },
            readBatches = List(4) { JsonArray(List(16) { request }) },
            summary = 1.toChar().toString().repeat(32 * 1024), diff = 1.toChar().toString().repeat(1024 * 1024),
        )
        assertTrue(runCatching { store.save(token, huge) }.isFailure)
        assertArrayEquals(bytes, file().readBytes())
        val oversized = ByteArray(8 * 1024 * 1024 + 1) { 32 }
        file().writeBytes(oversized)
        assertTrue(runCatching { store.read() }.exceptionOrNull() is IOException)
        assertArrayEquals(oversized, file().readBytes())
        val next = store.begin()
        assertTrue(store.isCurrent(next))
        assertNull(store.read())
    }

    @Test fun backupOrRestoreGuardRejectsEveryOperationWithoutChangingTheFile() = runBlocking {
        val store = store()
        val token = store.begin()
        val record = record()
        assertTrue(store.save(token, record))
        val bytes = file().readBytes()
        dataGuard(true)
        for (action in listOf<suspend () -> Any?>({ store.begin() }, { store.read() }, { store.save(token, record) }, { store.isCurrent(token) }, { store.clear(token) })) {
            assertTrue(runCatching { action() }.exceptionOrNull() is IllegalStateException)
            assertArrayEquals(bytes, file().readBytes())
        }
        dataGuard(false)
        assertEquals(AssistantStoredPending(token, record), store.read())
    }

    @Test fun directBootContextIsRejectedBeforeResolvingAnyStorageDirectory() = runBlocking {
        val protected = object : ContextWrapper(appContext) {
            override fun getApplicationContext(): Context = this
            override fun isDeviceProtectedStorage(): Boolean = true
            override fun getNoBackupFilesDir(): File = error("Must not access device-protected pending storage")
        }
        assertTrue(runCatching { AssistantPendingStore(protected, "layout").begin() }.exceptionOrNull() is IllegalStateException)
        val convertsToCredentialApplication = object : ContextWrapper(appContext) {
            override fun isDeviceProtectedStorage(): Boolean = true
        }
        assertTrue(runCatching { AssistantPendingStore(convertsToCredentialApplication, "layout").begin() }.exceptionOrNull() is IllegalStateException)
        assertFalse(directory.exists())
    }
}
