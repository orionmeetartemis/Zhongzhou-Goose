/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

/**
 * Pure state-transition coordinator for [SyncRuntimeStatusStore].
 *
 * Extracted out of [MainService] to keep runtime telemetry isolated from Android Service
 * lifecycle code and minimize merge-conflict surface against upstream changes.
 */
internal class SyncStatusReporter(
    private val nowEpochMs: () -> Long = System::currentTimeMillis,
) {
    fun updateStatus(
        endpointAddress: String,
        backend: SyncBackendKind,
        transport: SyncTransportMode,
        runtimeMode: SyncRuntimeModeKind,
        pendingUploadCount: Int,
        state: SyncConnectionState? = null,
        serviceActive: Boolean = false,
        markSyncedNow: Boolean = false,
        clearError: Boolean = false,
        errorCause: Throwable? = null,
        effectivePollIntervalSec: Int? = null,
        reconnectReason: SyncReconnectReason? = null,
        resetSessionStats: Boolean = false,
    ) {
        val resolvedAddress = SyncRuntimeStatusStore.redactEndpointForDisplay(endpointAddress)
        val errorSummary = errorCause?.let(SyncRuntimeStatusStore::summarizeSyncError)
        val nowMs = nowEpochMs()
        if (resetSessionStats) {
            SyncRuntimeStatusStore.recordHeartbeat(0L)
        }
        SyncRuntimeStatusStore.update { prev ->
            val nextState = state ?: prev.state
            val nextConnectedSince = when {
                resetSessionStats -> 0L
                nextState == SyncConnectionState.CONNECTED ->
                    if (prev.state == SyncConnectionState.CONNECTED && prev.connectedSinceEpochMs > 0L) {
                        prev.connectedSinceEpochMs
                    } else {
                        nowMs
                    }
                else -> 0L
            }
            val nextPollInterval = when {
                effectivePollIntervalSec != null -> effectivePollIntervalSec
                transport == SyncTransportMode.HTTP_POLLING -> prev.effectivePollIntervalSec
                else -> 0
            }
            val enteringReconnecting = nextState == SyncConnectionState.RECONNECTING &&
                prev.state != SyncConnectionState.RECONNECTING
            val nextReconnectCount = when {
                resetSessionStats -> 0
                enteringReconnecting -> prev.reconnectCount + 1
                else -> prev.reconnectCount
            }
            val nextReconnectReason = when {
                resetSessionStats -> SyncReconnectReason.NONE
                reconnectReason != null -> reconnectReason
                enteringReconnecting -> SyncReconnectReason.STREAM_DISCONNECTED
                else -> prev.lastReconnectReason
            }
            prev.copy(
                state = nextState,
                transport = transport,
                backend = backend,
                endpointAddress = resolvedAddress,
                serviceActive = serviceActive,
                lastSyncAtEpochMs = when {
                    resetSessionStats -> 0L
                    markSyncedNow -> nowMs
                    else -> prev.lastSyncAtEpochMs
                },
                pendingUploadCount = pendingUploadCount,
                lastErrorSummary = when {
                    clearError -> null
                    errorSummary != null -> errorSummary
                    else -> prev.lastErrorSummary
                },
                connectedSinceEpochMs = nextConnectedSince,
                reconnectCount = nextReconnectCount,
                lastReconnectReason = nextReconnectReason,
                uploadedCount = if (resetSessionStats) 0 else prev.uploadedCount,
                receivedCount = if (resetSessionStats) 0 else prev.receivedCount,
                lastSyncDirection = if (resetSessionStats) SyncDirection.NONE else prev.lastSyncDirection,
                lastSyncContentKind = if (resetSessionStats) SyncContentKind.NONE else prev.lastSyncContentKind,
                lastContentSyncAtEpochMs = if (resetSessionStats) 0L else prev.lastContentSyncAtEpochMs,
                runtimeMode = runtimeMode,
                effectivePollIntervalSec = nextPollInterval,
                recentErrorSummary = when {
                    resetSessionStats -> null
                    errorSummary != null -> errorSummary
                    else -> prev.recentErrorSummary
                },
                recentErrorAtEpochMs = when {
                    resetSessionStats -> 0L
                    errorSummary != null -> nowMs
                    else -> prev.recentErrorAtEpochMs
                },
            )
        }
    }

    fun noteReconnect(reason: SyncReconnectReason, runtimeMode: SyncRuntimeModeKind) {
        SyncRuntimeStatusStore.update { prev ->
            val alreadyRecovering = prev.state == SyncConnectionState.RECONNECTING ||
                prev.state == SyncConnectionState.CONNECTING
            val nextCount = if (alreadyRecovering && reason != SyncReconnectReason.MANUAL) {
                prev.reconnectCount
            } else {
                prev.reconnectCount + 1
            }
            prev.copy(
                reconnectCount = nextCount,
                lastReconnectReason = reason,
                runtimeMode = runtimeMode,
            )
        }
    }

    fun noteContentSync(
        direction: SyncDirection,
        kind: SyncContentKind,
        runtimeMode: SyncRuntimeModeKind,
    ) {
        val nowMs = nowEpochMs()
        SyncRuntimeStatusStore.recordHeartbeat(nowMs)
        SyncRuntimeStatusStore.update { prev ->
            prev.copy(
                lastSyncAtEpochMs = nowMs,
                uploadedCount = if (direction == SyncDirection.UPLOADED) prev.uploadedCount + 1 else prev.uploadedCount,
                receivedCount = if (direction == SyncDirection.RECEIVED) prev.receivedCount + 1 else prev.receivedCount,
                lastSyncDirection = direction,
                lastSyncContentKind = kind,
                lastContentSyncAtEpochMs = nowMs,
                runtimeMode = runtimeMode,
                lastErrorSummary = if (prev.state == SyncConnectionState.CONNECTED) null else prev.lastErrorSummary,
            )
        }
    }

    fun noteRemoteSyncSuccess(runtimeMode: SyncRuntimeModeKind) {
        val nowMs = nowEpochMs()
        SyncRuntimeStatusStore.recordHeartbeat(nowMs)
        SyncRuntimeStatusStore.update { prev ->
            prev.copy(
                lastSyncAtEpochMs = nowMs,
                runtimeMode = runtimeMode,
                lastErrorSummary = if (prev.state == SyncConnectionState.CONNECTED) null else prev.lastErrorSummary,
            )
        }
    }

    fun updatePendingUploadCount(count: Int) {
        SyncRuntimeStatusStore.update { it.copy(pendingUploadCount = count) }
    }

    fun recordHeartbeat() {
        SyncRuntimeStatusStore.recordHeartbeat(nowEpochMs())
    }
}
