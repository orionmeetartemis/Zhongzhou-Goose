/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync.ui

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.preference.PreferenceViewHolder
import com.google.android.material.button.MaterialButton
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.clipboardsync.SyncBackendKind
import org.fcitx.fcitx5.android.clipboardsync.SyncConnectionState
import org.fcitx.fcitx5.android.clipboardsync.SyncContentKind
import org.fcitx.fcitx5.android.clipboardsync.SyncDirection
import org.fcitx.fcitx5.android.clipboardsync.SyncReconnectReason
import org.fcitx.fcitx5.android.clipboardsync.SyncRuntimeModeKind
import org.fcitx.fcitx5.android.clipboardsync.SyncRuntimeStatus
import org.fcitx.fcitx5.android.clipboardsync.SyncTransportMode
import org.fcitx.fcitx5.android.data.prefs.SettingsUiPreferences
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "zh-rCN-w360dp-h800dp-mdpi",
    application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class],
)
class SyncStatusCardPreferenceTest {

    private val activities = mutableListOf<ActivityController<Activity>>()

    private fun host(dark: Boolean = false): Pair<Activity, Context> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().also(activities::add).get()
        val selection = SettingsUiPreferences.read(activity).copy(
            mode = if (dark) SettingsUiPreferences.MODE_DARK else SettingsUiPreferences.MODE_LIGHT,
            palette = SettingsUiPreferences.PALETTE_COMPAT,
            followKeyboardTheme = false,
        )
        return activity to SettingsUiPreferences.themedContext(activity, selection)
    }

    @After
    fun cleanUp() {
        activities.forEach { it.pause().stop().destroy() }
        RuntimeEnvironment.setFontScale(1f)
    }

    private fun bindAndMeasure(
        activity: Activity,
        context: Context,
        preference: SyncStatusCardPreference,
        width: Int = 360,
        rtl: Boolean = false,
    ): View {
        val root = LayoutInflater.from(context).inflate(preference.layoutResource, null) as ViewGroup
        root.layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        val holder = PreferenceViewHolder.createInstanceForTests(root)
        preference.onBindViewHolder(holder)
        activity.setContentView(root)
        shadowOf(Looper.getMainLooper()).idle()
        repeat(2) {
            root.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.AT_MOST),
            )
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        }
        return root
    }

    @Test
    fun disabledStateHidesBadgeErrorAndReconnectAction() {
        val (activity, context) = host(dark = false)
        val pref = SyncStatusCardPreference(context)
        pref.render(
            SyncRuntimeStatus(
                state = SyncConnectionState.DISABLED,
                transport = SyncTransportMode.NONE,
                endpointAddress = "",
            ),
            profileLabel = "SyncClipboard",
        )
        val root = bindAndMeasure(activity, context, pref)
        assertEquals("未开启", root.findViewById<TextView>(R.id.sync_status_headline).text.toString())
        assertEquals(View.GONE, root.findViewById<View>(R.id.sync_status_transport_badge).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.sync_status_error_box).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.sync_status_actions).visibility)
        assertEquals(View.GONE, root.findViewById<View>(R.id.sync_status_details_container).visibility)
    }

    @Test
    fun connectedSignalRCardShowsBadgePendingCountAndReachableReconnectInNarrowRtlLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        for ((dark, rtl) in listOf(false to false, true to true)) {
            val (activity, context) = host(dark = dark)
            val pref = SyncStatusCardPreference(context)
            var reconnects = 0
            pref.onReconnectClick = { reconnects += 1 }
            val now = 1_000_000L
            pref.render(
                SyncRuntimeStatus(
                    state = SyncConnectionState.CONNECTED,
                    transport = SyncTransportMode.SIGNALR,
                    backend = SyncBackendKind.SYNCCLIPBOARD,
                    endpointAddress = "https://sync.example.com:5033",
                    serviceActive = true,
                    lastSyncAtEpochMs = now - 3_000L,
                    lastSyncDirection = SyncDirection.RECEIVED,
                    lastSyncContentKind = SyncContentKind.TEXT,
                    lastContentSyncAtEpochMs = now - 3_000L,
                    pendingUploadCount = 2,
                ),
                profileLabel = "SyncClipboard",
                nowEpochMs = now,
            )
            val root = bindAndMeasure(activity, context, pref, width = 300, rtl = rtl)
            assertEquals("已连接", root.findViewById<TextView>(R.id.sync_status_headline).text.toString())
            val badge = root.findViewById<TextView>(R.id.sync_status_transport_badge)
            assertEquals(View.VISIBLE, badge.visibility)
            assertEquals("SignalR 实时推送", badge.text.toString())
            assertEquals(
                "SyncClipboard · https://sync.example.com:5033",
                root.findViewById<TextView>(R.id.sync_status_endpoint).text.toString(),
            )
            val meta = root.findViewById<TextView>(R.id.sync_status_meta).text.toString()
            assertTrue(meta.contains("刚刚"))
            assertTrue(meta.contains("接收文本"))
            assertTrue(meta.contains("待上传 2 条"))

            val button = root.findViewById<MaterialButton>(R.id.sync_status_reconnect_button)
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.sync_status_actions).visibility)
            val bounds = Rect(0, 0, button.width, button.height)
            (root as ViewGroup).offsetDescendantRectToMyCoords(button, bounds)
            assertTrue(bounds.left >= 0 && bounds.right <= root.width && bounds.bottom <= root.height)
            assertTrue(button.height >= 48)
            button.performClick()
            assertEquals(1, reconnects)
        }
    }

    @Test
    fun unreachableStateShowsErrorBannerAndTriggersReconnect() {
        val (activity, context) = host(dark = true)
        val pref = SyncStatusCardPreference(context)
        var clicked = false
        pref.onReconnectClick = { clicked = true }
        pref.render(
            SyncRuntimeStatus(
                state = SyncConnectionState.UNREACHABLE,
                transport = SyncTransportMode.SIGNALR,
                backend = SyncBackendKind.SYNCCLIPBOARD,
                endpointAddress = "https://sync.example.com",
                serviceActive = true,
                lastErrorSummary = "认证失败，请检查账号与密码 (HTTP 401)",
            ),
            profileLabel = "SyncClipboard",
        )
        val root = bindAndMeasure(activity, context, pref)
        assertEquals("服务器不可达", root.findViewById<TextView>(R.id.sync_status_headline).text.toString())
        assertEquals(View.VISIBLE, root.findViewById<View>(R.id.sync_status_error_box).visibility)
        assertEquals(
            "认证失败，请检查账号与密码 (HTTP 401)",
            root.findViewById<TextView>(R.id.sync_status_error_text).text.toString(),
        )
        root.findViewById<MaterialButton>(R.id.sync_status_reconnect_button).performClick()
        assertTrue(clicked)
    }

    @Test
    fun expandableDetailsPanelShowsFullMetricsAndTogglesCleanly() {
        RuntimeEnvironment.setFontScale(1.5f)
        val (activity, context) = host(dark = false)
        val pref = SyncStatusCardPreference(context)
        val now = 10_000_000L
        pref.render(
            SyncRuntimeStatus(
                state = SyncConnectionState.CONNECTED,
                transport = SyncTransportMode.SIGNALR,
                backend = SyncBackendKind.SYNCCLIPBOARD,
                endpointAddress = "https://sync.example.com",
                serviceActive = true,
                connectedSinceEpochMs = now - (12 * 60_000L + 34_000L),
                reconnectCount = 2,
                lastReconnectReason = SyncReconnectReason.NETWORK_CHANGE,
                uploadedCount = 3,
                receivedCount = 5,
                lastSyncDirection = SyncDirection.RECEIVED,
                lastSyncContentKind = SyncContentKind.TEXT,
                lastContentSyncAtEpochMs = now - 2 * 60_000L,
                pendingUploadCount = 1,
                runtimeMode = SyncRuntimeModeKind.IME_IDLE,
                recentErrorSummary = "连接中断，正在等待重试",
                recentErrorAtEpochMs = now - 8 * 60_000L,
            ),
            profileLabel = "SyncClipboard",
            nowEpochMs = now,
            lastHeartbeatAtEpochMs = now - 15_000L,
        )
        val root = bindAndMeasure(activity, context, pref, width = 300)
        val toggleButton = root.findViewById<MaterialButton>(R.id.sync_status_toggle_details_button)
        val detailsContainer = root.findViewById<View>(R.id.sync_status_details_container)

        assertEquals(View.GONE, detailsContainer.visibility)
        assertEquals("展开详情", toggleButton.text.toString())
        assertTrue(toggleButton.height >= 48)

        toggleButton.performClick()
        assertEquals(View.VISIBLE, detailsContainer.visibility)
        assertEquals("收起详情", toggleButton.text.toString())
        assertEquals("12 分 34 秒", root.findViewById<TextView>(R.id.sync_status_detail_uptime).text.toString())
        assertEquals("15 秒前", root.findViewById<TextView>(R.id.sync_status_detail_heartbeat).text.toString())
        assertEquals("2 次（网络切换）", root.findViewById<TextView>(R.id.sync_status_detail_reconnects).text.toString())
        assertEquals("上传 3 次 · 接收 5 次 · 待上传 1 条", root.findViewById<TextView>(R.id.sync_status_detail_counts).text.toString())
        assertEquals("接收文本 · 2 分钟前", root.findViewById<TextView>(R.id.sync_status_detail_last_data).text.toString())
        assertEquals("输入法空闲", root.findViewById<TextView>(R.id.sync_status_detail_mode).text.toString())
        assertEquals("SignalR 长连接", root.findViewById<TextView>(R.id.sync_status_detail_channel).text.toString())
        assertEquals("连接中断，正在等待重试（8 分钟前）", root.findViewById<TextView>(R.id.sync_status_detail_recent_error).text.toString())

        // Lightweight clock-only refresh updates duration/heartbeat in place without replacing drawables
        val dotBgBefore = root.findViewById<View>(R.id.sync_status_dot).background
        pref.refreshClockTexts(nowEpochMs = now + 5_000L, lastHeartbeatAtEpochMs = now - 15_000L)
        assertEquals("12 分 39 秒", root.findViewById<TextView>(R.id.sync_status_detail_uptime).text.toString())
        assertEquals("20 秒前", root.findViewById<TextView>(R.id.sync_status_detail_heartbeat).text.toString())
        assertTrue(root.findViewById<View>(R.id.sync_status_dot).background === dotBgBefore)

        toggleButton.performClick()
        assertEquals(View.GONE, detailsContainer.visibility)
        assertEquals("展开详情", toggleButton.text.toString())

        // Empty poll / catch-up check without real content sync must not claim "刚刚"
        pref.render(
            SyncRuntimeStatus(
                state = SyncConnectionState.CONNECTED,
                transport = SyncTransportMode.HTTP_POLLING,
                backend = SyncBackendKind.SYNCCLIPBOARD,
                endpointAddress = "https://sync.example.com",
                serviceActive = true,
                lastSyncAtEpochMs = now - 1_000L,
                lastContentSyncAtEpochMs = 0L,
            ),
            profileLabel = "SyncClipboard",
            nowEpochMs = now,
        )
        assertTrue(root.findViewById<TextView>(R.id.sync_status_meta).text.toString().contains("尚未同步"))
    }
}
