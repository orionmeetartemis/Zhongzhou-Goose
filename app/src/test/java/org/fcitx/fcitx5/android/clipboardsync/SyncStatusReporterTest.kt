/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.IOException

class SyncStatusReporterTest {

    private var clockMs = 1_000_000L
    private lateinit var reporter: SyncStatusReporter

    @Before
    fun setUp() {
        SyncRuntimeStatusStore.reset()
        clockMs = 1_000_000L
        reporter = SyncStatusReporter(nowEpochMs = { clockMs })
    }

    @After
    fun tearDown() {
        SyncRuntimeStatusStore.reset()
    }

    @Test
    fun connectedTransitionPreservesConnectedSinceAcrossSubsequentUpdates() {
        reporter.updateStatus(
            endpointAddress = "https://user:pass@sync.example.com/path?token=1",
            backend = SyncBackendKind.SYNCCLIPBOARD,
            transport = SyncTransportMode.SIGNALR,
            runtimeMode = SyncRuntimeModeKind.NORMAL,
            pendingUploadCount = 0,
            state = SyncConnectionState.CONNECTED,
            serviceActive = true,
            clearError = true,
        )
        assertEquals("https://sync.example.com/path", SyncRuntimeStatusStore.status.value.endpointAddress)
        assertEquals(1_000_000L, SyncRuntimeStatusStore.status.value.connectedSinceEpochMs)

        clockMs += 15_000L
        reporter.updateStatus(
            endpointAddress = "https://sync.example.com/path",
            backend = SyncBackendKind.SYNCCLIPBOARD,
            transport = SyncTransportMode.SIGNALR,
            runtimeMode = SyncRuntimeModeKind.IME_IDLE,
            pendingUploadCount = 2,
            state = SyncConnectionState.CONNECTED,
            serviceActive = true,
        )
        val snapshot = SyncRuntimeStatusStore.status.value
        assertEquals(1_000_000L, snapshot.connectedSinceEpochMs)
        assertEquals(SyncRuntimeModeKind.IME_IDLE, snapshot.runtimeMode)
        assertEquals(2, snapshot.pendingUploadCount)
    }

    @Test
    fun reconnectDeduplicatesAutomaticRecoveryButCountsManualReconnect() {
        reporter.updateStatus(
            endpointAddress = "https://sync.example.com",
            backend = SyncBackendKind.SYNCCLIPBOARD,
            transport = SyncTransportMode.SIGNALR,
            runtimeMode = SyncRuntimeModeKind.NORMAL,
            pendingUploadCount = 0,
            state = SyncConnectionState.RECONNECTING,
            serviceActive = true,
            errorCause = IOException("reset"),
        )
        assertEquals(1, SyncRuntimeStatusStore.status.value.reconnectCount)
        assertEquals(SyncReconnectReason.STREAM_DISCONNECTED, SyncRuntimeStatusStore.status.value.lastReconnectReason)

        // Automatic retry while already reconnecting should not double-increment.
        reporter.noteReconnect(SyncReconnectReason.NETWORK_CHANGE, SyncRuntimeModeKind.NORMAL)
        assertEquals(1, SyncRuntimeStatusStore.status.value.reconnectCount)
        assertEquals(SyncReconnectReason.NETWORK_CHANGE, SyncRuntimeStatusStore.status.value.lastReconnectReason)

        // Manual reconnect always increments.
        reporter.noteReconnect(SyncReconnectReason.MANUAL, SyncRuntimeModeKind.NORMAL)
        assertEquals(2, SyncRuntimeStatusStore.status.value.reconnectCount)
        assertEquals(SyncReconnectReason.MANUAL, SyncRuntimeStatusStore.status.value.lastReconnectReason)
    }

    @Test
    fun contentSyncAndResetSessionStatsUpdateCountersAndHeartbeat() {
        clockMs = 2_000_000L
        reporter.noteContentSync(SyncDirection.UPLOADED, SyncContentKind.IMAGE, SyncRuntimeModeKind.NORMAL)
        clockMs = 2_005_000L
        reporter.noteContentSync(SyncDirection.RECEIVED, SyncContentKind.TEXT, SyncRuntimeModeKind.IME_IDLE)

        val afterSync = SyncRuntimeStatusStore.status.value
        assertEquals(1, afterSync.uploadedCount)
        assertEquals(1, afterSync.receivedCount)
        assertEquals(SyncDirection.RECEIVED, afterSync.lastSyncDirection)
        assertEquals(SyncContentKind.TEXT, afterSync.lastSyncContentKind)
        assertEquals(2_005_000L, afterSync.lastContentSyncAtEpochMs)
        assertEquals(2_005_000L, SyncRuntimeStatusStore.lastHeartbeatAtEpochMs)

        reporter.updateStatus(
            endpointAddress = "https://sync.example.com",
            backend = SyncBackendKind.SYNCCLIPBOARD,
            transport = SyncTransportMode.SIGNALR,
            runtimeMode = SyncRuntimeModeKind.NORMAL,
            pendingUploadCount = 0,
            state = SyncConnectionState.CONNECTING,
            serviceActive = true,
            resetSessionStats = true,
        )
        val afterReset = SyncRuntimeStatusStore.status.value
        assertEquals(0, afterReset.uploadedCount)
        assertEquals(0, afterReset.receivedCount)
        assertEquals(0, afterReset.reconnectCount)
        assertEquals(0L, afterReset.lastContentSyncAtEpochMs)
        assertEquals(0L, SyncRuntimeStatusStore.lastHeartbeatAtEpochMs)
        assertNull(afterReset.recentErrorSummary)
    }
}
