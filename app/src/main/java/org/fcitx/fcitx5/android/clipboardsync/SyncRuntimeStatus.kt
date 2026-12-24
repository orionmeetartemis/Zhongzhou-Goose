/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

enum class SyncConnectionState {
    DISABLED,
    IDLE_PAUSED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    UNREACHABLE,
}

enum class SyncTransportMode {
    NONE,
    SIGNALR,
    HTTP_POLLING,
    WEBSOCKET,
    SSE,
}

enum class SyncBackendKind {
    SYNCCLIPBOARD,
    ONECLIP,
    CLIPCASCADE;

    companion object {
        fun fromProfileType(profileType: String?): SyncBackendKind = when {
            profileType.equals("oneclip", ignoreCase = true) -> ONECLIP
            profileType.equals("clipcascade", ignoreCase = true) -> CLIPCASCADE
            else -> SYNCCLIPBOARD
        }
    }
}

enum class SyncDirection {
    NONE,
    UPLOADED,
    RECEIVED,
}

enum class SyncContentKind {
    NONE,
    TEXT,
    IMAGE,
    FILE;

    companion object {
        fun fromRemoteType(rawType: String?): SyncContentKind = when {
            rawType.equals("Text", ignoreCase = true) -> TEXT
            rawType.equals("Image", ignoreCase = true) -> IMAGE
            !rawType.isNullOrBlank() -> FILE
            else -> NONE
        }

        fun fromLocalUri(uri: String, mimeType: String? = null): SyncContentKind {
            if (mimeType?.startsWith("image/", ignoreCase = true) == true) return IMAGE
            val lower = uri.substringBefore('?').substringBefore('#').lowercase()
            return if (
                lower.endsWith(".png") ||
                lower.endsWith(".jpg") ||
                lower.endsWith(".jpeg") ||
                lower.endsWith(".webp") ||
                lower.endsWith(".gif") ||
                lower.endsWith(".bmp") ||
                lower.endsWith(".heic") ||
                lower.endsWith(".heif")
            ) {
                IMAGE
            } else {
                FILE
            }
        }
    }
}

enum class SyncReconnectReason {
    NONE,
    MANUAL,
    NETWORK_CHANGE,
    STREAM_DISCONNECTED,
    STALE_HEARTBEAT,
    CONFIG_CHANGED,
    SCREEN_WAKE,
    POWER_SAVE,
}

enum class SyncRuntimeModeKind {
    NORMAL,
    IME_IDLE,
    POWER_SAVE,
    SCREEN_OFF,
}

data class SyncRuntimeStatus(
    val state: SyncConnectionState = SyncConnectionState.DISABLED,
    val transport: SyncTransportMode = SyncTransportMode.NONE,
    val backend: SyncBackendKind = SyncBackendKind.SYNCCLIPBOARD,
    val endpointAddress: String = "",
    val serviceActive: Boolean = false,
    val lastSyncAtEpochMs: Long = 0L,
    val pendingUploadCount: Int = 0,
    val lastErrorSummary: String? = null,
    val connectedSinceEpochMs: Long = 0L,
    val reconnectCount: Int = 0,
    val lastReconnectReason: SyncReconnectReason = SyncReconnectReason.NONE,
    val uploadedCount: Int = 0,
    val receivedCount: Int = 0,
    val lastSyncDirection: SyncDirection = SyncDirection.NONE,
    val lastSyncContentKind: SyncContentKind = SyncContentKind.NONE,
    val lastContentSyncAtEpochMs: Long = 0L,
    val runtimeMode: SyncRuntimeModeKind = SyncRuntimeModeKind.NORMAL,
    val effectivePollIntervalSec: Int = 0,
    val recentErrorSummary: String? = null,
    val recentErrorAtEpochMs: Long = 0L,
)

object SyncRuntimeStatusStore {
    private val USERINFO_REGEX = Regex("(?i)^((?:https?|wss?)://)[^/@]+@")
    private val HTTP_CODE_REGEX = Regex("\\bHTTP\\s+(\\d{3})\\b", RegexOption.IGNORE_CASE)

    private val _status = MutableStateFlow(SyncRuntimeStatus())
    val status: StateFlow<SyncRuntimeStatus> = _status.asStateFlow()

    @Volatile
    var lastHeartbeatAtEpochMs: Long = 0L
        private set

    fun recordHeartbeat(nowEpochMs: Long = System.currentTimeMillis()) {
        lastHeartbeatAtEpochMs = nowEpochMs
    }

    fun update(transform: (SyncRuntimeStatus) -> SyncRuntimeStatus) {
        _status.update(transform)
    }

    fun reset() {
        lastHeartbeatAtEpochMs = 0L
        _status.value = SyncRuntimeStatus()
    }

    fun redactEndpointForDisplay(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return ""
        val withoutQuery = trimmed.substringBefore('?').substringBefore('#')
        return USERINFO_REGEX.replaceFirst(withoutQuery, "$1")
    }

    fun summarizeSyncError(cause: Throwable?): String? {
        if (cause == null) return null
        val chain = generateSequence(cause) { it.cause }.take(6).toList()
        val combinedMessage = chain.mapNotNull { it.message }.joinToString(" | ")
        val httpCode = HTTP_CODE_REGEX.find(combinedMessage)?.groupValues?.getOrNull(1)
        return when {
            httpCode == "401" -> "认证失败，请检查账号与密码 (HTTP 401)"
            combinedMessage.contains("invalid credentials", ignoreCase = true) ||
                combinedMessage.contains("authentication failed", ignoreCase = true) ->
                "认证失败，请检查账号与密码"
            httpCode == "403" -> "服务器拒绝访问 (HTTP 403)"
            chain.any { it is SocketTimeoutException } ||
                combinedMessage.contains("timed out", ignoreCase = true) ->
                "连接或握手超时"
            chain.any { it is UnknownHostException } -> "无法解析服务器域名"
            chain.any { it is ConnectException } -> "无法连接到服务器端口"
            chain.any { it is SSLException } -> "TLS 安全连接校验失败"
            httpCode != null -> "服务器返回错误 (HTTP $httpCode)"
            else -> "连接中断，正在等待重试"
        }
    }

    fun resolveForDisplay(
        live: SyncRuntimeStatus,
        quickSyncEnabled: Boolean,
        quickSyncUnreachable: Boolean,
        configuredBackend: SyncBackendKind,
        configuredAddress: String,
        signalRPreferred: Boolean = true,
    ): SyncRuntimeStatus {
        val displayAddress = redactEndpointForDisplay(configuredAddress).ifEmpty { live.endpointAddress }
        val expectedTransport = when (configuredBackend) {
            SyncBackendKind.SYNCCLIPBOARD ->
                if (signalRPreferred) SyncTransportMode.SIGNALR else SyncTransportMode.HTTP_POLLING
            SyncBackendKind.CLIPCASCADE -> SyncTransportMode.WEBSOCKET
            SyncBackendKind.ONECLIP -> SyncTransportMode.SSE
        }
        if (!quickSyncEnabled) {
            return live.copy(
                state = SyncConnectionState.DISABLED,
                transport = SyncTransportMode.NONE,
                backend = configuredBackend,
                endpointAddress = displayAddress,
                connectedSinceEpochMs = 0L,
                lastErrorSummary = null,
            )
        }
        if (displayAddress.isBlank()) {
            return live.copy(
                state = SyncConnectionState.DISABLED,
                transport = SyncTransportMode.NONE,
                backend = configuredBackend,
                endpointAddress = "",
                connectedSinceEpochMs = 0L,
                lastErrorSummary = null,
            )
        }
        if (!live.serviceActive) {
            return live.copy(
                state = if (quickSyncUnreachable) {
                    SyncConnectionState.UNREACHABLE
                } else {
                    SyncConnectionState.IDLE_PAUSED
                },
                transport = if (live.transport != SyncTransportMode.NONE) live.transport else expectedTransport,
                backend = configuredBackend,
                endpointAddress = displayAddress,
                connectedSinceEpochMs = 0L,
            )
        }
        return live.copy(
            backend = configuredBackend,
            endpointAddress = displayAddress,
        )
    }
}
