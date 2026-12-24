/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class SyncRuntimeStatusTest {

    @Before
    fun setUp() {
        SyncRuntimeStatusStore.reset()
    }

    @After
    fun tearDown() {
        SyncRuntimeStatusStore.reset()
    }

    @Test
    fun redactEndpointStripsCredentialsQueryAndFragment() {
        assertEquals(
            "https://sync.example.com:5033/path",
            SyncRuntimeStatusStore.redactEndpointForDisplay("https://admin:s3cr3t@sync.example.com:5033/path?id=token#frag"),
        )
        assertEquals(
            "http://192.168.1.10:5033",
            SyncRuntimeStatusStore.redactEndpointForDisplay("  http://user:pass@192.168.1.10:5033?foo=bar  "),
        )
        assertEquals(
            "wss://clip.example.com/SyncClipboardHub",
            SyncRuntimeStatusStore.redactEndpointForDisplay("wss://tok@clip.example.com/SyncClipboardHub?id=abc"),
        )
        assertEquals(
            "ws://10.0.0.2:8080/hub",
            SyncRuntimeStatusStore.redactEndpointForDisplay("ws://10.0.0.2:8080/hub#section"),
        )
        assertEquals("", SyncRuntimeStatusStore.redactEndpointForDisplay("   "))
    }

    @Test
    fun summarizeSyncErrorClassifiesAndNeverLeaksSensitiveDetails() {
        assertNull(SyncRuntimeStatusStore.summarizeSyncError(null))
        assertEquals(
            "认证失败，请检查账号与密码 (HTTP 401)",
            SyncRuntimeStatusStore.summarizeSyncError(IOException("SyncClipboard SignalR authentication failed: HTTP 401")),
        )
        assertEquals(
            "认证失败，请检查账号与密码",
            SyncRuntimeStatusStore.summarizeSyncError(IOException("ClipCascade login failed: invalid credentials")),
        )
        assertEquals(
            "服务器拒绝访问 (HTTP 403)",
            SyncRuntimeStatusStore.summarizeSyncError(IOException("HTTP 403 Forbidden")),
        )
        assertEquals(
            "连接或握手超时",
            SyncRuntimeStatusStore.summarizeSyncError(IOException("wrapped", SocketTimeoutException("read timed out"))),
        )
        assertEquals(
            "无法解析服务器域名",
            SyncRuntimeStatusStore.summarizeSyncError(UnknownHostException("secret.internal.example")),
        )
        assertEquals(
            "无法连接到服务器端口",
            SyncRuntimeStatusStore.summarizeSyncError(ConnectException("failed to connect to /192.168.1.9")),
        )
        assertEquals(
            "TLS 安全连接校验失败",
            SyncRuntimeStatusStore.summarizeSyncError(SSLHandshakeException("cert mismatch")),
        )
        assertEquals(
            "服务器返回错误 (HTTP 502)",
            SyncRuntimeStatusStore.summarizeSyncError(IOException("negotiate failed: HTTP 502 Bad Gateway")),
        )
        val fallback = SyncRuntimeStatusStore.summarizeSyncError(
            IOException("boom https://user:secret@host.example?token=xyz")
        )
        assertEquals("连接中断，正在等待重试", fallback)
        assertFalse(fallback!!.contains("secret"))
        assertFalse(fallback.contains("token"))
    }

    @Test
    fun resolveForDisplayHandlesDisabledBlankColdStartAndActiveStates() {
        val liveConnected = SyncRuntimeStatus(
            state = SyncConnectionState.CONNECTED,
            transport = SyncTransportMode.SIGNALR,
            backend = SyncBackendKind.SYNCCLIPBOARD,
            endpointAddress = "https://sync.example.com",
            serviceActive = true,
            lastSyncAtEpochMs = 1_000L,
            pendingUploadCount = 2,
            lastErrorSummary = null,
        )

        val disabled = SyncRuntimeStatusStore.resolveForDisplay(
            live = liveConnected.copy(lastErrorSummary = "旧错误"),
            quickSyncEnabled = false,
            quickSyncUnreachable = false,
            configuredBackend = SyncBackendKind.SYNCCLIPBOARD,
            configuredAddress = "https://admin:pw@sync.example.com?token=1",
        )
        assertEquals(SyncConnectionState.DISABLED, disabled.state)
        assertEquals(SyncTransportMode.NONE, disabled.transport)
        assertEquals("https://sync.example.com", disabled.endpointAddress)
        assertNull(disabled.lastErrorSummary)

        val blank = SyncRuntimeStatusStore.resolveForDisplay(
            live = SyncRuntimeStatus(),
            quickSyncEnabled = true,
            quickSyncUnreachable = false,
            configuredBackend = SyncBackendKind.SYNCCLIPBOARD,
            configuredAddress = "   ",
        )
        assertEquals(SyncConnectionState.DISABLED, blank.state)
        assertEquals(SyncTransportMode.NONE, blank.transport)
        assertEquals("", blank.endpointAddress)

        val coldIdle = SyncRuntimeStatusStore.resolveForDisplay(
            live = SyncRuntimeStatus(serviceActive = false),
            quickSyncEnabled = true,
            quickSyncUnreachable = false,
            configuredBackend = SyncBackendKind.SYNCCLIPBOARD,
            configuredAddress = "https://sync.example.com",
            signalRPreferred = true,
        )
        assertEquals(SyncConnectionState.IDLE_PAUSED, coldIdle.state)
        assertEquals(SyncTransportMode.SIGNALR, coldIdle.transport)

        val coldUnreachablePolling = SyncRuntimeStatusStore.resolveForDisplay(
            live = SyncRuntimeStatus(serviceActive = false),
            quickSyncEnabled = true,
            quickSyncUnreachable = true,
            configuredBackend = SyncBackendKind.SYNCCLIPBOARD,
            configuredAddress = "https://sync.example.com",
            signalRPreferred = false,
        )
        assertEquals(SyncConnectionState.UNREACHABLE, coldUnreachablePolling.state)
        assertEquals(SyncTransportMode.HTTP_POLLING, coldUnreachablePolling.transport)

        val activeFallback = SyncRuntimeStatusStore.resolveForDisplay(
            live = liveConnected.copy(transport = SyncTransportMode.HTTP_POLLING),
            quickSyncEnabled = true,
            quickSyncUnreachable = false,
            configuredBackend = SyncBackendKind.SYNCCLIPBOARD,
            configuredAddress = "https://user:pw@sync.example.com",
        )
        assertEquals(SyncConnectionState.CONNECTED, activeFallback.state)
        assertEquals(SyncTransportMode.HTTP_POLLING, activeFallback.transport)
        assertEquals("https://sync.example.com", activeFallback.endpointAddress)
        assertEquals(2, activeFallback.pendingUploadCount)
    }

    @Test
    fun storeUpdateAndResetMutateStateFlow() {
        assertEquals(SyncConnectionState.DISABLED, SyncRuntimeStatusStore.status.value.state)
        SyncRuntimeStatusStore.update {
            it.copy(
                state = SyncConnectionState.CONNECTED,
                transport = SyncTransportMode.SIGNALR,
                serviceActive = true,
                pendingUploadCount = 3,
            )
        }
        assertEquals(SyncConnectionState.CONNECTED, SyncRuntimeStatusStore.status.value.state)
        assertEquals(SyncTransportMode.SIGNALR, SyncRuntimeStatusStore.status.value.transport)
        assertTrue(SyncRuntimeStatusStore.status.value.serviceActive)
        assertEquals(3, SyncRuntimeStatusStore.status.value.pendingUploadCount)

        SyncRuntimeStatusStore.recordHeartbeat(9_999L)
        assertEquals(9_999L, SyncRuntimeStatusStore.lastHeartbeatAtEpochMs)

        SyncRuntimeStatusStore.reset()
        assertEquals(SyncConnectionState.DISABLED, SyncRuntimeStatusStore.status.value.state)
        assertEquals(0, SyncRuntimeStatusStore.status.value.pendingUploadCount)
        assertEquals(0L, SyncRuntimeStatusStore.lastHeartbeatAtEpochMs)
    }

    @Test
    fun contentKindClassifiesRemoteTypesAndLocalUris() {
        assertEquals(SyncContentKind.TEXT, SyncContentKind.fromRemoteType("Text"))
        assertEquals(SyncContentKind.IMAGE, SyncContentKind.fromRemoteType("image"))
        assertEquals(SyncContentKind.FILE, SyncContentKind.fromRemoteType("File"))
        assertEquals(SyncContentKind.NONE, SyncContentKind.fromRemoteType(""))

        assertEquals(SyncContentKind.IMAGE, SyncContentKind.fromLocalUri("content://media/1", "image/png"))
        assertEquals(SyncContentKind.IMAGE, SyncContentKind.fromLocalUri("file:///tmp/photo.WEBP?v=1", null))
        assertEquals(SyncContentKind.FILE, SyncContentKind.fromLocalUri("content://docs/report.pdf", "application/pdf"))
    }

    @Test
    fun resolveForDisplayClearsUptimeWhenInactiveButPreservesRecentError() {
        val live = SyncRuntimeStatus(
            state = SyncConnectionState.CONNECTED,
            transport = SyncTransportMode.SIGNALR,
            backend = SyncBackendKind.SYNCCLIPBOARD,
            endpointAddress = "https://sync.example.com",
            serviceActive = false,
            connectedSinceEpochMs = 50_000L,
            recentErrorSummary = "连接中断，正在等待重试",
            recentErrorAtEpochMs = 40_000L,
            runtimeMode = SyncRuntimeModeKind.IME_IDLE,
        )
        val idle = SyncRuntimeStatusStore.resolveForDisplay(
            live = live,
            quickSyncEnabled = true,
            quickSyncUnreachable = false,
            configuredBackend = SyncBackendKind.SYNCCLIPBOARD,
            configuredAddress = "https://sync.example.com",
        )
        assertEquals(SyncConnectionState.IDLE_PAUSED, idle.state)
        assertEquals(0L, idle.connectedSinceEpochMs)
        assertEquals("连接中断，正在等待重试", idle.recentErrorSummary)
        assertEquals(SyncRuntimeModeKind.IME_IDLE, idle.runtimeMode)
    }
}
