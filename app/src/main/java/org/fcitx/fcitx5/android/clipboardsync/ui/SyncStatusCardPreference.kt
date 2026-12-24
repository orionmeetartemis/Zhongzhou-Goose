/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync.ui

import android.content.Context
import android.content.res.ColorStateList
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
import org.fcitx.fcitx5.android.clipboardsync.SyncRuntimeStatus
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
    private var boundView: View? = null

    private var lastBadgeVisible: Boolean? = null
    private var lastErrorVisible: Boolean? = null
    private var lastActionsVisible: Boolean? = null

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
    ) {
        this.status = status
        this.profileLabel = profileLabel
        this.nowEpochMs = nowEpochMs
        val badgeVisible = status.transport != SyncTransportMode.NONE
        val errorVisible = shouldShowError(status)
        val actionsVisible = status.state != SyncConnectionState.DISABLED
        val layoutChanged = badgeVisible != lastBadgeVisible ||
            errorVisible != lastErrorVisible ||
            actionsVisible != lastActionsVisible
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

        val dotColorAttr = when (status.state) {
            SyncConnectionState.CONNECTED -> com.google.android.material.R.attr.colorPrimary
            SyncConnectionState.CONNECTING,
            SyncConnectionState.RECONNECTING -> com.google.android.material.R.attr.colorTertiary
            SyncConnectionState.UNREACHABLE -> com.google.android.material.R.attr.colorError
            SyncConnectionState.DISABLED,
            SyncConnectionState.IDLE_PAUSED -> com.google.android.material.R.attr.colorOutline
        }
        dot.background = roundedSurface(context.settingsColor(dotColorAttr), dp(5f))

        headline.text = context.getString(stateLabelRes(status.state))
        headline.setTextColor(context.settingsColor(com.google.android.material.R.attr.colorOnSurface))

        val badgeVisible = status.transport != SyncTransportMode.NONE
        lastBadgeVisible = badgeVisible
        if (badgeVisible) {
            badge.visibility = View.VISIBLE
            badge.text = context.getString(transportLabelRes(status.transport))
            badge.setTextColor(context.settingsColor(com.google.android.material.R.attr.colorOnSecondaryContainer))
            badge.background = roundedSurface(
                context.settingsColor(com.google.android.material.R.attr.colorSecondaryContainer),
                dp(12f),
            )
        } else {
            badge.visibility = View.GONE
        }

        val endpointText = if (status.endpointAddress.isBlank()) {
            context.getString(R.string.sync_status_endpoint_unset)
        } else {
            context.getString(R.string.sync_status_endpoint_line, profileLabel, status.endpointAddress)
        }
        endpoint.text = endpointText
        endpoint.setTextColor(context.settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))

        val metaParts = mutableListOf(formatLastSync(status.lastSyncAtEpochMs, nowEpochMs))
        if (status.pendingUploadCount > 0) {
            metaParts += context.getString(R.string.sync_status_pending_uploads, status.pendingUploadCount)
        }
        meta.text = metaParts.joinToString(" · ")
        meta.setTextColor(context.settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))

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
            reconnectButton.backgroundTintList = ColorStateList.valueOf(
                context.settingsColor(com.google.android.material.R.attr.colorSecondaryContainer)
            )
            reconnectButton.setTextColor(
                context.settingsColor(com.google.android.material.R.attr.colorOnSecondaryContainer)
            )
            reconnectButton.strokeWidth = 0
            reconnectButton.elevation = 0f
            reconnectButton.cornerRadius = dp(12f).toInt()
            reconnectButton.minHeight = dp(48f).toInt()
            reconnectButton.setOnClickListener { onReconnectClick?.invoke() }
        }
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

    private fun formatLastSync(lastSyncAtEpochMs: Long, nowMs: Long): String {
        if (lastSyncAtEpochMs <= 0L) {
            return context.getString(R.string.sync_status_last_sync_never)
        }
        val elapsedSec = ((nowMs - lastSyncAtEpochMs) / 1000L).coerceAtLeast(0L)
        return when {
            elapsedSec < 10L -> context.getString(R.string.sync_status_last_sync_just_now)
            elapsedSec < 60L -> context.getString(R.string.sync_status_last_sync_seconds, elapsedSec.toInt())
            elapsedSec < 3600L -> context.getString(R.string.sync_status_last_sync_minutes, (elapsedSec / 60L).toInt())
            else -> context.getString(R.string.sync_status_last_sync_hours, (elapsedSec / 3600L).toInt())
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
