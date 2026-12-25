/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.google.android.material.button.MaterialButton
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.clipboardsync.SyncConnectionState
import org.fcitx.fcitx5.android.clipboardsync.SyncContentKind
import org.fcitx.fcitx5.android.clipboardsync.SyncDirection
import org.fcitx.fcitx5.android.clipboardsync.SyncReconnectReason
import org.fcitx.fcitx5.android.clipboardsync.SyncRuntimeModeKind
import org.fcitx.fcitx5.android.clipboardsync.SyncRuntimeStatus
import org.fcitx.fcitx5.android.clipboardsync.SyncRuntimeStatusStore
import org.fcitx.fcitx5.android.clipboardsync.SyncTransportMode
import org.fcitx.fcitx5.android.utils.settingsColor

class SyncStatusCardPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : Preference(context, attrs) {

    var onReconnectClick: (() -> Unit)? = null

    private var status: SyncRuntimeStatus = SyncRuntimeStatus()
    private var profileLabel: String = context.getString(R.string.server_profile_syncclipboard)
    private var nowEpochMs: Long = System.currentTimeMillis()
    private var lastHeartbeatAtEpochMs: Long = 0L
    private var detailsExpanded: Boolean = false
    private var boundView: View? = null

    private var lastBadgeVisible: Boolean? = null
    private var lastErrorVisible: Boolean? = null
    private var lastActionsVisible: Boolean? = null
    private var lastDetailsVisible: Boolean? = null

    init {
        isPersistent = false
        isSelectable = false
        isIconSpaceReserved = false
        layoutResource = R.layout.preference_sync_status_card
    }

    fun render(
        status: SyncRuntimeStatus,
        profileLabel: String,
        nowEpochMs: Long = System.currentTimeMillis(),
        lastHeartbeatAtEpochMs: Long = SyncRuntimeStatusStore.lastHeartbeatAtEpochMs,
    ) {
        this.status = status
        this.profileLabel = profileLabel
        this.nowEpochMs = nowEpochMs
        this.lastHeartbeatAtEpochMs = lastHeartbeatAtEpochMs
        if (status.state == SyncConnectionState.DISABLED) {
            detailsExpanded = false
        }
        val badgeVisible = status.transport != SyncTransportMode.NONE
        val errorVisible = shouldShowError(status)
        val actionsVisible = status.state != SyncConnectionState.DISABLED
        val detailsVisible = actionsVisible && detailsExpanded
        val layoutChanged = badgeVisible != lastBadgeVisible ||
            errorVisible != lastErrorVisible ||
            actionsVisible != lastActionsVisible ||
            detailsVisible != lastDetailsVisible
        val view = boundView
        if (view != null && !layoutChanged) {
            bindContent(view)
        } else {
            if (view != null) {
                bindContent(view)
            }
            notifyChanged()
        }
    }

    /**
     * Lightweight foreground clock tick update: refreshes only the relative-time and duration
     * TextViews without reallocating MaterialShapeDrawables or rebinding click listeners.
     */
    fun refreshClockTexts(
        nowEpochMs: Long = System.currentTimeMillis(),
        lastHeartbeatAtEpochMs: Long = SyncRuntimeStatusStore.lastHeartbeatAtEpochMs,
    ) {
        this.nowEpochMs = nowEpochMs
        this.lastHeartbeatAtEpochMs = lastHeartbeatAtEpochMs
        val root = boundView ?: return
        val meta = root.findViewById<TextView>(R.id.sync_status_meta)
        val nextMeta = buildSummaryMetaLine()
        if (meta.text.toString() != nextMeta) {
            meta.text = nextMeta
        }
        if (lastDetailsVisible == true) {
            val uptimeView = root.findViewById<TextView>(R.id.sync_status_detail_uptime)
            val nextUptime = formatUptimeValue()
            if (uptimeView.text.toString() != nextUptime) {
                uptimeView.text = nextUptime
            }

            val heartbeatView = root.findViewById<TextView>(R.id.sync_status_detail_heartbeat)
            val nextHeartbeat = formatHeartbeatValue()
            if (heartbeatView.text.toString() != nextHeartbeat) {
                heartbeatView.text = nextHeartbeat
            }

            val lastDataView = root.findViewById<TextView>(R.id.sync_status_detail_last_data)
            val nextLastData = formatLastDataSyncValue()
            if (lastDataView.text.toString() != nextLastData) {
                lastDataView.text = nextLastData
            }

            val recentErrorView = root.findViewById<TextView>(R.id.sync_status_detail_recent_error)
            val nextRecentError = formatRecentErrorValue()
            if (recentErrorView.text.toString() != nextRecentError) {
                recentErrorView.text = nextRecentError
            }
        }
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        // Do not overwrite holder.itemView.background; ExpressivePreferenceListStyle owns it.
        boundView = holder.itemView
        bindContent(holder.itemView)
    }

    private fun bindContent(root: View) {
        val dot = root.findViewById<View>(R.id.sync_status_dot)
        val headline = root.findViewById<TextView>(R.id.sync_status_headline)
        val badge = root.findViewById<TextView>(R.id.sync_status_transport_badge)
        val endpoint = root.findViewById<TextView>(R.id.sync_status_endpoint)
        val meta = root.findViewById<TextView>(R.id.sync_status_meta)
        val errorBox = root.findViewById<View>(R.id.sync_status_error_box)
        val errorText = root.findViewById<TextView>(R.id.sync_status_error_text)
        val actions = root.findViewById<View>(R.id.sync_status_actions)
        val reconnectButton = root.findViewById<MaterialButton>(R.id.sync_status_reconnect_button)
        val toggleDetailsButton = root.findViewById<MaterialButton>(R.id.sync_status_toggle_details_button)
        val detailsContainer = root.findViewById<View>(R.id.sync_status_details_container)

        val onSurfaceColor = context.settingsColor(com.google.android.material.R.attr.colorOnSurface)
        val onSurfaceVariantColor = context.settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
        val secondaryContainerColor = context.settingsColor(com.google.android.material.R.attr.colorSecondaryContainer)
        val onSecondaryContainerColor = context.settingsColor(com.google.android.material.R.attr.colorOnSecondaryContainer)

        val dotColorAttr = when (status.state) {
            SyncConnectionState.CONNECTED -> androidx.appcompat.R.attr.colorPrimary
            SyncConnectionState.CONNECTING,
            SyncConnectionState.RECONNECTING -> com.google.android.material.R.attr.colorTertiary
            SyncConnectionState.UNREACHABLE -> androidx.appcompat.R.attr.colorError
            SyncConnectionState.DISABLED,
            SyncConnectionState.IDLE_PAUSED -> com.google.android.material.R.attr.colorOutline
        }
        dot.background = roundedSurface(context.settingsColor(dotColorAttr), dp(5f))

        headline.text = context.getString(stateLabelRes(status.state))
        headline.setTextColor(onSurfaceColor)

        val badgeVisible = status.transport != SyncTransportMode.NONE
        lastBadgeVisible = badgeVisible
        if (badgeVisible) {
            badge.visibility = View.VISIBLE
            badge.text = context.getString(transportLabelRes(status.transport))
            badge.setTextColor(onSecondaryContainerColor)
            badge.background = roundedSurface(secondaryContainerColor, dp(12f))
        } else {
            badge.visibility = View.GONE
        }

        val endpointText = if (status.endpointAddress.isBlank()) {
            context.getString(R.string.sync_status_endpoint_unset)
        } else {
            context.getString(R.string.sync_status_endpoint_line, profileLabel, status.endpointAddress)
        }
        endpoint.text = endpointText
        endpoint.setTextColor(onSurfaceVariantColor)

        meta.text = buildSummaryMetaLine()
        meta.setTextColor(onSurfaceVariantColor)

        val errorVisible = shouldShowError(status)
        lastErrorVisible = errorVisible
        if (errorVisible) {
            errorBox.visibility = View.VISIBLE
            errorBox.background = roundedSurface(
                context.settingsColor(com.google.android.material.R.attr.colorErrorContainer),
                dp(12f),
            )
            errorText.text = status.lastErrorSummary
            errorText.setTextColor(context.settingsColor(com.google.android.material.R.attr.colorOnErrorContainer))
        } else {
            errorBox.visibility = View.GONE
            errorText.text = ""
        }

        val actionsVisible = status.state != SyncConnectionState.DISABLED
        lastActionsVisible = actionsVisible
        actions.visibility = if (actionsVisible) View.VISIBLE else View.GONE
        if (actionsVisible) {
            reconnectButton.backgroundTintList = ColorStateList.valueOf(secondaryContainerColor)
            reconnectButton.setTextColor(onSecondaryContainerColor)
            reconnectButton.strokeWidth = 0
            reconnectButton.elevation = 0f
            reconnectButton.cornerRadius = dp(12f).toInt()
            reconnectButton.minHeight = dp(48f).toInt()
            reconnectButton.setOnClickListener { onReconnectClick?.invoke() }

            toggleDetailsButton.text = context.getString(
                if (detailsExpanded) R.string.sync_status_collapse_details else R.string.sync_status_expand_details
            )
            toggleDetailsButton.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            toggleDetailsButton.setTextColor(onSurfaceColor)
            toggleDetailsButton.strokeColor = ColorStateList.valueOf(
                context.settingsColor(com.google.android.material.R.attr.colorOutlineVariant)
            )
            toggleDetailsButton.strokeWidth = dp(1f).toInt().coerceAtLeast(1)
            toggleDetailsButton.elevation = 0f
            toggleDetailsButton.cornerRadius = dp(12f).toInt()
            toggleDetailsButton.minHeight = dp(48f).toInt()
            toggleDetailsButton.setOnClickListener {
                detailsExpanded = !detailsExpanded
                bindContent(root)
                notifyChanged()
            }
        }

        val detailsVisible = actionsVisible && detailsExpanded
        lastDetailsVisible = detailsVisible
        if (detailsVisible) {
            detailsContainer.visibility = View.VISIBLE
            detailsContainer.background = roundedSurface(
                context.settingsColor(com.google.android.material.R.attr.colorSurfaceContainer),
                dp(12f),
            )
            bindDetails(root, onSurfaceColor, onSurfaceVariantColor)
        } else {
            detailsContainer.visibility = View.GONE
        }
    }

    private fun bindDetails(root: View, valueColor: Int, labelColor: Int) {
        val labelIds = intArrayOf(
            R.id.sync_status_detail_uptime_label,
            R.id.sync_status_detail_heartbeat_label,
            R.id.sync_status_detail_reconnects_label,
            R.id.sync_status_detail_counts_label,
            R.id.sync_status_detail_last_data_label,
            R.id.sync_status_detail_mode_label,
            R.id.sync_status_detail_channel_label,
            R.id.sync_status_detail_recent_error_label,
        )
        for (id in labelIds) {
            root.findViewById<TextView>(id).setTextColor(labelColor)
        }

        val uptimeView = root.findViewById<TextView>(R.id.sync_status_detail_uptime)
        uptimeView.text = formatUptimeValue()
        uptimeView.setTextColor(valueColor)

        val heartbeatView = root.findViewById<TextView>(R.id.sync_status_detail_heartbeat)
        heartbeatView.text = formatHeartbeatValue()
        heartbeatView.setTextColor(valueColor)

        val reconnectsView = root.findViewById<TextView>(R.id.sync_status_detail_reconnects)
        reconnectsView.text = formatReconnectsValue()
        reconnectsView.setTextColor(valueColor)

        val countsView = root.findViewById<TextView>(R.id.sync_status_detail_counts)
        val countsBase = context.getString(
            R.string.sync_status_detail_counts_value,
            status.uploadedCount,
            status.receivedCount,
        )
        countsView.text = if (status.pendingUploadCount > 0) {
            "$countsBase · ${context.getString(R.string.sync_status_pending_uploads, status.pendingUploadCount)}"
        } else {
            countsBase
        }
        countsView.setTextColor(valueColor)

        val lastDataView = root.findViewById<TextView>(R.id.sync_status_detail_last_data)
        lastDataView.text = formatLastDataSyncValue()
        lastDataView.setTextColor(valueColor)

        val modeView = root.findViewById<TextView>(R.id.sync_status_detail_mode)
        modeView.text = context.getString(runtimeModeLabelRes(status.runtimeMode))
        modeView.setTextColor(valueColor)

        val channelView = root.findViewById<TextView>(R.id.sync_status_detail_channel)
        channelView.text = formatChannelDetailValue()
        channelView.setTextColor(valueColor)

        val recentErrorView = root.findViewById<TextView>(R.id.sync_status_detail_recent_error)
        recentErrorView.text = formatRecentErrorValue()
        recentErrorView.setTextColor(
            if (!status.recentErrorSummary.isNullOrBlank()) {
                context.settingsColor(androidx.appcompat.R.attr.colorError)
            } else {
                valueColor
            }
        )
    }

    private fun formatHeartbeatValue(): String =
        if (lastHeartbeatAtEpochMs > 0L) {
            formatRelativeTime(lastHeartbeatAtEpochMs, nowEpochMs)
        } else {
            context.getString(R.string.sync_status_detail_none)
        }

    private fun formatRecentErrorValue(): String {
        val summary = status.recentErrorSummary
        if (summary.isNullOrBlank()) {
            return context.getString(R.string.sync_status_detail_no_error)
        }
        val timeSuffix = if (status.recentErrorAtEpochMs > 0L) {
            "（${formatRelativeTime(status.recentErrorAtEpochMs, nowEpochMs)}）"
        } else {
            ""
        }
        return "$summary$timeSuffix"
    }

    private fun buildSummaryMetaLine(): String {
        val parts = mutableListOf<String>()
        if (status.state == SyncConnectionState.CONNECTED && status.connectedSinceEpochMs > 0L) {
            parts += context.getString(
                R.string.sync_status_summary_uptime,
                formatDuration(nowEpochMs - status.connectedSinceEpochMs),
            )
        }
        parts += if (status.lastContentSyncAtEpochMs > 0L && status.lastSyncDirection != SyncDirection.NONE) {
            context.getString(R.string.sync_status_summary_last_data, formatLastDataSyncValue())
        } else {
            context.getString(R.string.sync_status_last_sync_never)
        }
        if (status.pendingUploadCount > 0) {
            parts += context.getString(R.string.sync_status_pending_uploads, status.pendingUploadCount)
        }
        return parts.joinToString(" · ")
    }

    private fun formatUptimeValue(): String {
        if (status.state != SyncConnectionState.CONNECTED || status.connectedSinceEpochMs <= 0L) {
            return context.getString(R.string.sync_status_detail_not_connected)
        }
        return formatDuration(nowEpochMs - status.connectedSinceEpochMs)
    }

    private fun formatReconnectsValue(): String {
        val countText = context.getString(R.string.sync_status_detail_reconnects_count, status.reconnectCount)
        val reasonRes = reconnectReasonLabelRes(status.lastReconnectReason)
        return if (status.reconnectCount > 0 && reasonRes != null) {
            context.getString(R.string.sync_status_detail_reconnects_with_reason, countText, context.getString(reasonRes))
        } else {
            countText
        }
    }

    private fun formatLastDataSyncValue(): String {
        if (status.lastContentSyncAtEpochMs <= 0L || status.lastSyncDirection == SyncDirection.NONE) {
            return context.getString(R.string.sync_status_detail_none)
        }
        val dir = context.getString(
            if (status.lastSyncDirection == SyncDirection.UPLOADED) {
                R.string.sync_status_direction_uploaded
            } else {
                R.string.sync_status_direction_received
            }
        )
        val kind = context.getString(contentKindLabelRes(status.lastSyncContentKind))
        val time = formatRelativeTime(status.lastContentSyncAtEpochMs, nowEpochMs)
        return "$dir$kind · $time"
    }

    private fun formatChannelDetailValue(): String = when (status.transport) {
        SyncTransportMode.SIGNALR -> context.getString(R.string.sync_status_channel_signalr)
        SyncTransportMode.HTTP_POLLING -> if (status.effectivePollIntervalSec > 0) {
            context.getString(R.string.sync_status_channel_polling_interval, status.effectivePollIntervalSec)
        } else {
            context.getString(R.string.sync_status_transport_polling)
        }
        SyncTransportMode.WEBSOCKET -> context.getString(R.string.sync_status_channel_websocket)
        SyncTransportMode.SSE -> context.getString(R.string.sync_status_channel_sse)
        SyncTransportMode.NONE -> context.getString(R.string.sync_status_detail_none)
    }

    private fun shouldShowError(status: SyncRuntimeStatus): Boolean =
        !status.lastErrorSummary.isNullOrBlank() &&
            (status.state == SyncConnectionState.RECONNECTING || status.state == SyncConnectionState.UNREACHABLE)

    private fun stateLabelRes(state: SyncConnectionState): Int = when (state) {
        SyncConnectionState.DISABLED -> R.string.sync_status_state_disabled
        SyncConnectionState.IDLE_PAUSED -> R.string.sync_status_state_idle_paused
        SyncConnectionState.CONNECTING -> R.string.sync_status_state_connecting
        SyncConnectionState.CONNECTED -> R.string.sync_status_state_connected
        SyncConnectionState.RECONNECTING -> R.string.sync_status_state_reconnecting
        SyncConnectionState.UNREACHABLE -> R.string.sync_status_state_unreachable
    }

    private fun transportLabelRes(transport: SyncTransportMode): Int = when (transport) {
        SyncTransportMode.NONE -> R.string.sync_status_transport_polling
        SyncTransportMode.SIGNALR -> R.string.sync_status_transport_signalr
        SyncTransportMode.HTTP_POLLING -> R.string.sync_status_transport_polling
        SyncTransportMode.WEBSOCKET -> R.string.sync_status_transport_websocket
        SyncTransportMode.SSE -> R.string.sync_status_transport_sse
    }

    private fun contentKindLabelRes(kind: SyncContentKind): Int = when (kind) {
        SyncContentKind.TEXT -> R.string.sync_status_kind_text
        SyncContentKind.IMAGE -> R.string.sync_status_kind_image
        SyncContentKind.FILE -> R.string.sync_status_kind_file
        SyncContentKind.NONE -> R.string.sync_status_kind_data
    }

    private fun runtimeModeLabelRes(mode: SyncRuntimeModeKind): Int = when (mode) {
        SyncRuntimeModeKind.NORMAL -> R.string.sync_status_mode_normal
        SyncRuntimeModeKind.IME_IDLE -> R.string.sync_status_mode_ime_idle
        SyncRuntimeModeKind.POWER_SAVE -> R.string.sync_status_mode_power_save
        SyncRuntimeModeKind.SCREEN_OFF -> R.string.sync_status_mode_screen_off
    }

    private fun reconnectReasonLabelRes(reason: SyncReconnectReason): Int? = when (reason) {
        SyncReconnectReason.NONE -> null
        SyncReconnectReason.MANUAL -> R.string.sync_status_reconnect_manual
        SyncReconnectReason.NETWORK_CHANGE -> R.string.sync_status_reconnect_network
        SyncReconnectReason.STREAM_DISCONNECTED -> R.string.sync_status_reconnect_disconnected
        SyncReconnectReason.STALE_HEARTBEAT -> R.string.sync_status_reconnect_stale
        SyncReconnectReason.CONFIG_CHANGED -> R.string.sync_status_reconnect_config
        SyncReconnectReason.SCREEN_WAKE -> R.string.sync_status_reconnect_screen_wake
        SyncReconnectReason.POWER_SAVE -> R.string.sync_status_reconnect_power_save
    }

    private fun formatRelativeTime(timestampMs: Long, nowMs: Long): String {
        val elapsedSec = ((nowMs - timestampMs) / 1000L).coerceAtLeast(0L)
        return when {
            elapsedSec < 10L -> context.getString(R.string.sync_status_time_just_now)
            elapsedSec < 60L -> context.getString(R.string.sync_status_time_seconds_ago, elapsedSec.toInt())
            elapsedSec < 3600L -> context.getString(R.string.sync_status_time_minutes_ago, (elapsedSec / 60L).toInt())
            else -> context.getString(R.string.sync_status_time_hours_ago, (elapsedSec / 3600L).toInt())
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = (totalSec / 3600L).toInt()
        val minutes = ((totalSec % 3600L) / 60L).toInt()
        val seconds = (totalSec % 60L).toInt()
        return when {
            hours > 0 -> context.getString(
                R.string.sync_status_duration_hours_minutes_seconds,
                hours,
                minutes,
                seconds,
            )
            minutes > 0 -> context.getString(
                R.string.sync_status_duration_minutes_seconds,
                minutes,
                seconds,
            )
            else -> context.getString(R.string.sync_status_duration_seconds, seconds)
        }
    }

    private fun roundedSurface(fillColor: Int, radiusPx: Float): MaterialShapeDrawable =
        MaterialShapeDrawable(
            ShapeAppearanceModel.builder()
                .setAllCorners(CornerFamily.ROUNDED, radiusPx)
                .build()
        ).apply {
            this.fillColor = ColorStateList.valueOf(fillColor)
        }

    private fun dp(value: Float): Float = value * context.resources.displayMetrics.density
}
