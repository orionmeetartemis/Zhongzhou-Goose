/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.daemon

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.impl.utils.futures.SettableFuture
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import okhttp3.mockwebserver.Dispatcher as MockDispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.FcitxLifecycleRegistry
import org.fcitx.fcitx5.android.core.DirectRimeBackend
import org.fcitx.fcitx5.android.core.FcitxLifecycle
import org.fcitx.fcitx5.android.core.RimeUserDataSyncDeferred
import org.fcitx.fcitx5.android.data.RimeUserDictionaryState
import org.fcitx.fcitx5.android.data.webdav.WebDavConfig
import org.fcitx.fcitx5.android.data.webdav.WebDavRimeSync
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncPreferences
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncStateStore
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncWorker
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Resetter
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.Condition
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal interface ControlPlaneEngineDelegate {
    val lifecycle: FcitxLifecycle
    fun start()
    fun stop()
}

/** No native owner is constructed; every daemon method still runs its production implementation. */
@Implements(DirectRimeBackend::class, isInAndroidSdk = false)
internal class ControlPlaneEngineShadow {
    companion object {
        private var delegate: ControlPlaneEngineDelegate? = null
        private var deferWhenIdle = false
        val inputAwareSyncCalls = mutableListOf<Boolean>()
        private var deferOnIdleCall: Int? = null
        private var idleSyncCalls = 0
        fun install(value: ControlPlaneEngineDelegate) { delegate = value }
        fun deferInputSync(value: Boolean) { deferWhenIdle = value }
        fun deferOnIdleCall(call: Int?) { deferOnIdleCall = call; idleSyncCalls = 0 }
        @JvmStatic @Resetter fun reset() {
            delegate = null
            deferWhenIdle = false
            deferOnIdleCall = null
            idleSyncCalls = 0
            inputAwareSyncCalls.clear()
        }
        private fun current() = checkNotNull(delegate)
    }

    @Implementation fun __constructor__(context: Context) {}
    @Implementation fun getLifecycle() = current().lifecycle
    @Implementation fun start() = current().start()
    @Implementation fun stop() = current().stop()
    @Implementation fun requestStop() = Unit
    @Implementation suspend fun userDictionaryState(): RimeUserDictionaryState {
        val workspace = RuntimeEnvironment.getApplication().cacheDir.canonicalFile
        return RimeUserDictionaryState(workspace, File(workspace, "rime-sync"), "Local", emptyList())
    }
    @Implementation suspend fun synchronizeUserDataAndGetDirectory(): String =
        File(RuntimeEnvironment.getApplication().cacheDir, "rime-sync").absolutePath
    @Implementation suspend fun synchronizeUserDataAndGetDirectory(whenIdle: Boolean): String {
        val defer = synchronized(Companion.inputAwareSyncCalls) {
            Companion.inputAwareSyncCalls += whenIdle
            if (whenIdle) Companion.idleSyncCalls++
            whenIdle && (Companion.deferWhenIdle ||
                Companion.idleSyncCalls == Companion.deferOnIdleCall)
        }
        if (defer) throw RimeUserDataSyncDeferred()
        return File(RuntimeEnvironment.getApplication().cacheDir, "rime-sync").absolutePath
    }
}

/** Keep the daemon's real lock, condition, lease counter and guard transitions; replace only native ownership. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class, ControlPlaneEngineShadow::class])
class FcitxDaemonControlPlaneLeaseTest {
    private lateinit var lock: ReentrantLock
    private lateinit var idle: Condition
    private lateinit var worker: ExecutorService
    private val workerThread = AtomicReference<Thread>()
    private val lifecycle = FcitxLifecycleRegistry()
    private val starts = AtomicInteger()
    private val stops = AtomicInteger()
    private var previousIo = false
    private var previousShutdown = false
    @Volatile private var stopFailure: IllegalStateException? = null

    @Before fun prepare() {
        RuntimeEnvironment.getApplication().getSharedPreferences(
            "webdav_sync", Context.MODE_PRIVATE
        ).edit().clear().commit()
        lock = ReflectionHelpers.getField(FcitxDaemon, "lock")
        idle = ReflectionHelpers.getField(FcitxDaemon, "controlPlaneIdle")
        lock.withLock {
            assertEquals(0, leaseCount())
            assertTrue(ReflectionHelpers.getField<Map<String, FcitxConnection>>(FcitxDaemon, "clients").isEmpty())
            previousIo = ReflectionHelpers.getField(FcitxDaemon, "userDataIoInProgress")
            previousShutdown = ReflectionHelpers.getField(FcitxDaemon, "shutdownRequested")
            ReflectionHelpers.setStaticField(FcitxDaemon::class.java, "userDataIoInProgress", false)
            ReflectionHelpers.setStaticField(FcitxDaemon::class.java, "shutdownRequested", false)
        }
        ControlPlaneEngineShadow.install(object : ControlPlaneEngineDelegate {
            override val lifecycle get() = this@FcitxDaemonControlPlaneLeaseTest.lifecycle
            override fun start() { starts.incrementAndGet() }
            override fun stop() {
                assertFalse("Engine stop must run outside the daemon lock", lock.isHeldByCurrentThread)
                assertEquals("Engine stop must wait for every control-plane lease", 0, lock.withLock { leaseCount() })
                stops.incrementAndGet()
                stopFailure?.let { throw it }
            }
        })
        worker = Executors.newSingleThreadExecutor()
    }

    @After fun close() {
        try {
            if (::worker.isInitialized) {
                worker.shutdownNow()
                assertTrue("Backup waiter did not terminate", worker.awaitTermination(5, TimeUnit.SECONDS))
            }
            if (::lock.isInitialized) lock.withLock {
                ReflectionHelpers.setStaticField(FcitxDaemon::class.java, "userDataIoInProgress", previousIo)
                ReflectionHelpers.setStaticField(FcitxDaemon::class.java, "shutdownRequested", previousShutdown)
                assertEquals("A test leaked a control-plane lease", 0, leaseCount())
            }
            RuntimeEnvironment.getApplication()
                .getSharedPreferences("webdav_sync", Context.MODE_PRIVATE).edit().clear().commit()
        } finally {
            ControlPlaneEngineShadow.reset()
            lifecycle.lifecycleScope.cancel()
        }
    }

    private fun leaseCount(): Int = ReflectionHelpers.getField(FcitxDaemon, "controlPlaneLeases")

    private fun beginBackup() = worker.submit<Unit> {
        workerThread.set(Thread.currentThread())
        FcitxDaemon.beginUserDataBackup()
    }

    private fun awaitDrain() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!lock.withLock { lock.hasWaiters(idle) }) {
            check(System.nanoTime() < deadline) { "Backup did not enter the real lease-drain condition" }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1))
        }
    }

    private fun assertRejected(block: () -> Unit) {
        assertTrue(runCatching(block).exceptionOrNull() is IllegalStateException)
    }

    @Test fun webDavWorkerReportsBackupBeforeWaitingForEngineReadiness() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        WebDavSyncPreferences(context).save(WebDavConfig("https://dav.invalid/", "sync", "", ""))
        fun immediate() = SettableFuture.create<Void>().apply { set(null) }
        val request = TestListenableWorkerBuilder.from(context, WebDavSyncWorker::class.java)
            .setInputData(workDataOf(WebDavSyncWorker.MANUAL to true))
            .setProgressUpdater { _, _, _ -> immediate() }
            .setForegroundUpdater { _, _, _ -> immediate() }
            .build()
        FcitxDaemon.beginUserDataBackup()
        try {
            val result = withTimeout(5_000) { request.doWork() }
            assertTrue(result is ListenableWorker.Result.Failure)
            val failure = result as ListenableWorker.Result.Failure
            assertEquals("用户数据正在备份或恢复，请完成后重试", failure.outputData.getString(WebDavSyncWorker.OUT_ERROR))
            assertNull(FcitxDaemon.getFirstConnectionOrNull())
            assertEquals(0, starts.get())
        } finally {
            FcitxDaemon.finishUserDataBackup()
        }
    }

    @Test fun cancellingWebDavWhileWaitingForReadyReleasesBackup() = runBlocking {
        val sync = launch(start = CoroutineStart.UNDISPATCHED) {
            WebDavRimeSync.withSyncDirectory { fail("The engine never became ready") }
        }
        assertEquals(1, starts.get())
        assertEquals(1, lock.withLock { leaseCount() })
        val backup = beginBackup()
        try {
            awaitDrain()
            assertEquals(0, stops.get())
            sync.cancelAndJoin()
            backup.get(5, TimeUnit.SECONDS)
            assertNull(FcitxDaemon.getFirstConnectionOrNull())
            assertEquals(1, stops.get())
            FcitxDaemon.finishUserDataBackup()
        } finally {
            sync.cancelAndJoin()
            backup.cancel(true)
        }
    }

    @Test fun webDavKeepsItsLeaseThroughTheMirrorAfterDisconnecting() = runBlocking {
        lifecycle.postEvent(FcitxLifecycle.Event.ON_START)
        lifecycle.postEvent(FcitxLifecycle.Event.ON_READY)
        val failure = IllegalStateException("mirror failed")
        val result = runCatching {
            WebDavRimeSync.withSyncDirectory { directory ->
                assertEquals(File(RuntimeEnvironment.getApplication().cacheDir, "rime-sync"), directory)
                assertNull(FcitxDaemon.getFirstConnectionOrNull())
                assertEquals(1, lock.withLock { leaseCount() })
                throw failure
            }
        }
        assertSame(failure, result.exceptionOrNull())
        assertEquals(0, lock.withLock { leaseCount() })
    }

    @Test fun webDavSyncSessionKeepsOneConnectionAndLeaseThroughPostDownloadMerge() = runBlocking {
        lifecycle.postEvent(FcitxLifecycle.Event.ON_START)
        lifecycle.postEvent(FcitxLifecycle.Event.ON_READY)
        WebDavRimeSync.withSyncSession(whenIdle = false) { target, synchronizeAgain ->
            assertEquals(File(RuntimeEnvironment.getApplication().cacheDir, "rime-sync").canonicalFile, target?.root)
            assertEquals("Local", target?.syncId)
            val connection = FcitxDaemon.getFirstConnectionOrNull()
            assertNotNull(connection)
            assertEquals(1, lock.withLock { leaseCount() })
            assertEquals(target, synchronizeAgain(true))
            assertSame(connection, FcitxDaemon.getFirstConnectionOrNull())
            assertEquals(1, lock.withLock { leaseCount() })
        }
        assertNull(FcitxDaemon.getFirstConnectionOrNull())
        assertEquals(0, lock.withLock { leaseCount() })
    }

    @Test fun scheduledWebDavSyncRetriesWithoutPushingBackTheNextScheduleWhileInputIsActive() = runBlocking {
        lifecycle.postEvent(FcitxLifecycle.Event.ON_START)
        lifecycle.postEvent(FcitxLifecycle.Event.ON_READY)
        ControlPlaneEngineShadow.deferInputSync(true)
        val context = RuntimeEnvironment.getApplication()
        val preferences = WebDavSyncPreferences(context)
        preferences.save(WebDavConfig("https://dav.invalid/", "sync", "", ""))
        preferences.saveSchedule(
            org.fcitx.fcitx5.android.data.webdav.WebDavSchedule(
                enabled = true, intervalMinutes = 60
            )
        )
        preferences.nextSyncAt = 1_234_567L
        val request = TestListenableWorkerBuilder.from(context, WebDavSyncWorker::class.java)
            .setProgressUpdater { _, _, _ -> SettableFuture.create<Void>().apply { set(null) } }
            .setForegroundUpdater { _, _, _ -> SettableFuture.create<Void>().apply { set(null) } }
            .build()

        val result = withTimeout(5_000) { request.doWork() }
        assertTrue(result is ListenableWorker.Result.Retry)
        assertEquals(1_234_567L, preferences.nextSyncAt)
        assertNull(FcitxDaemon.getFirstConnectionOrNull())
        assertEquals(0, lock.withLock { leaseCount() })
    }

    @Test fun manualWebDavSyncWaitsForActiveInputBeforeStarting() = runBlocking {
        lifecycle.postEvent(FcitxLifecycle.Event.ON_START)
        lifecycle.postEvent(FcitxLifecycle.Event.ON_READY)
        ControlPlaneEngineShadow.deferInputSync(true)
        val context = RuntimeEnvironment.getApplication()
        WebDavSyncPreferences(context).save(WebDavConfig("https://dav.invalid/", "sync", "", ""))
        val request = TestListenableWorkerBuilder.from(context, WebDavSyncWorker::class.java)
            .setInputData(workDataOf(WebDavSyncWorker.MANUAL to true))
            .setProgressUpdater { _, _, _ -> SettableFuture.create<Void>().apply { set(null) } }
            .setForegroundUpdater { _, _, _ -> SettableFuture.create<Void>().apply { set(null) } }
            .build()

        val result = withTimeout(5_000) { request.doWork() }

        assertTrue(result is ListenableWorker.Result.Retry)
        assertEquals(listOf(true), ControlPlaneEngineShadow.inputAwareSyncCalls)
        assertNull(FcitxDaemon.getFirstConnectionOrNull())
        assertEquals(0, lock.withLock { leaseCount() })
    }

    @Test fun downloadedSnapshotsStayPendingUntilARetryCanMergeThem() = runBlocking {
        lifecycle.postEvent(FcitxLifecycle.Event.ON_START)
        lifecycle.postEvent(FcitxLifecycle.Event.ON_READY)
        ControlPlaneEngineShadow.deferOnIdleCall(2)
        val context = RuntimeEnvironment.getApplication()
        val server = MockWebServer()
        val snapshot = "#@/db_name\tzc\n#@/db_type\tuserdb\n#@/user_id\tRemote\n#@/record_count\t1\nword\t码表\tc=1 t=2 d=0 r=0 p=0\n"
        server.dispatcher = object : MockDispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "PROPFIND" && request.path == "/dav/sync/" ->
                    listing("/dav/sync/" to true, "/dav/sync/Phone/" to true)
                request.method == "PROPFIND" && request.path == "/dav/sync/Phone/" ->
                    listing(
                        "/dav/sync/Phone/" to true,
                        "/dav/sync/Phone/zc.userdb.tsv" to false
                    )
                request.method == "GET" && request.path == "/dav/sync/Phone/zc.userdb.tsv" ->
                    MockResponse().setResponseCode(200).setBody(snapshot)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        val config = WebDavConfig(server.url("/dav/").toString(), "sync", "", "")
        val preferences = WebDavSyncPreferences(context)
        preferences.save(config)
        preferences.saveSchedule(
            org.fcitx.fcitx5.android.data.webdav.WebDavSchedule(
                enabled = true, intervalMinutes = 60
            )
        )
        val syncDirectory = File(context.cacheDir, "rime-sync")
        val stateFile = WebDavSyncStateStore.fileForTarget(
            context.filesDir, config, WebDavRimeSync.Target(syncDirectory, "Local")
        )
        val stateStore = WebDavSyncStateStore(stateFile)
        syncDirectory.deleteRecursively()
        fun worker() = TestListenableWorkerBuilder.from(context, WebDavSyncWorker::class.java)
            .setProgressUpdater { _, _, _ -> SettableFuture.create<Void>().apply { set(null) } }
            .setForegroundUpdater { _, _, _ -> SettableFuture.create<Void>().apply { set(null) } }
            .build()
        try {
            val first = withTimeout(10_000) { worker().doWork() }
            assertTrue("Expected deferred merge retry, got $first", first is ListenableWorker.Result.Retry)
            assertTrue("Remote snapshot should be downloaded before merge is deferred; sync calls=${ControlPlaneEngineShadow.inputAwareSyncCalls}",
                File(syncDirectory, "Phone/zc.userdb.tsv").isFile)
            assertTrue(
                "Downloaded snapshots must remain pending after an input deferral. state=${stateFile.takeIf(File::exists)?.readText()}",
                stateStore.load().pendingMerge
            )

            val retry = withTimeout(10_000) { worker().doWork() }
            assertTrue(retry is ListenableWorker.Result.Success)
            assertFalse("The durable pending marker clears only after Rime merge succeeds",
                stateStore.load().pendingMerge)
            assertTrue(File(syncDirectory, "Phone/zc.userdb.tsv").isFile)
        } finally {
            server.shutdown()
            syncDirectory.deleteRecursively()
            stateFile.delete()
        }
    }

    private fun listing(vararg entries: Pair<String, Boolean>): MockResponse {
        val responses = entries.joinToString("") { (path, directory) ->
            val type = if (directory) "<D:collection/>" else ""
            val etag = if (directory) "" else "<D:getetag>remote-v1</D:getetag>"
            "<D:response><D:href>$path</D:href><D:propstat><D:prop>" +
                "<D:resourcetype>$type</D:resourcetype>$etag</D:prop>" +
                "<D:status>HTTP/1.1 200 OK</D:status></D:propstat></D:response>"
        }
        return MockResponse().setResponseCode(207)
            .setBody("<D:multistatus xmlns:D=\"DAV:\">$responses</D:multistatus>")
    }

    @Test(timeout = 10_000) fun backupStopsOnlyAfterTheLastLeaseAndRejectsNewWorkWhileDraining() {
        val first = FcitxDaemon.controlPlaneLease()
        val last = FcitxDaemon.controlPlaneLease()
        val backup = beginBackup()
        try {
            awaitDrain()
            assertEquals(0, stops.get())
            assertFalse(backup.isDone)
            assertRejected { FcitxDaemon.controlPlaneLease().close() }
            assertRejected { FcitxDaemon.beginUserDataRestore() }
            FcitxDaemon.startFcitx()
            assertEquals(0, starts.get())
            first.close()
            first.close()
            assertEquals(1, lock.withLock { leaseCount() })
            assertEquals(0, stops.get())
            assertFalse(backup.isDone)
            last.close()
            backup.get(5, TimeUnit.SECONDS)
            assertEquals(1, stops.get())
            assertRejected { FcitxDaemon.requireUserDataAvailable() }
            FcitxDaemon.finishUserDataBackup()
            FcitxDaemon.requireUserDataAvailable()
            FcitxDaemon.controlPlaneLease().use { assertEquals(1, lock.withLock { leaseCount() }) }
        } finally {
            first.close()
            last.close()
            backup.cancel(true)
        }
    }

    @Test(timeout = 10_000) fun interruptingTheDrainRestoresAvailabilityWithoutReleasingAnotherOperationsLease() {
        val lease = FcitxDaemon.controlPlaneLease()
        val backup = beginBackup()
        try {
            awaitDrain()
            checkNotNull(workerThread.get()).interrupt()
            val failure = runCatching { backup.get(5, TimeUnit.SECONDS) }.exceptionOrNull()
            assertTrue(failure is ExecutionException && failure.cause is InterruptedException)
            assertEquals(0, stops.get())
            FcitxDaemon.requireUserDataAvailable()
            FcitxDaemon.controlPlaneLease().use { assertEquals(2, lock.withLock { leaseCount() }) }
            assertEquals(1, lock.withLock { leaseCount() })
            lease.close()
            FcitxDaemon.beginUserDataBackup()
            assertEquals(1, stops.get())
            FcitxDaemon.finishUserDataBackup()
        } finally {
            lease.close()
            backup.cancel(true)
        }
    }

    @Test fun stopFailureReopensTheGuardForALaterControlPlane() {
        val failure = IllegalStateException("engine stop failed")
        stopFailure = failure
        assertSame(failure, runCatching { FcitxDaemon.beginUserDataBackup() }.exceptionOrNull())
        FcitxDaemon.requireUserDataAvailable()
        FcitxDaemon.controlPlaneLease().use { assertEquals(1, lock.withLock { leaseCount() }) }
        stopFailure = null
        FcitxDaemon.beginUserDataBackup()
        assertEquals(2, stops.get())
        FcitxDaemon.finishUserDataBackup()
    }
}
