/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.utils.toast
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.FcitxDaemon

class MainViewModel : ViewModel() {
    enum class ButtonMode { NONE, EDIT, DELETE }

    val toolbarButton = MutableLiveData(ButtonMode.NONE)

    val fcitx: FcitxConnection = FcitxDaemon.connect(javaClass.name)

    internal enum class Maintenance(val path: String) {
        DEPLOY("deploy"), SYNC("sync"), CLEAN("clean-deploy")
    }

    private val running = MutableLiveData<Maintenance?>(null)
    internal val maintenance: LiveData<Maintenance?> get() = running

    internal fun maintain(context: Context, action: Maintenance, target: RawConfig = RawConfig()) {
        if (running.value != null) return
        val app = context.applicationContext
        running.value = action
        viewModelScope.launch {
            try {
                fcitx.runOnReady { setAddonSubConfig("rime", action.path, target) }
                app.toast(R.string.done)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                app.toast(error)
            } finally {
                running.value = null
            }
        }
    }

    internal data class PreeditState(val value: String? = null, val busy: Boolean = false, val failed: Boolean = false)
    private val preedit = MutableLiveData(PreeditState())
    internal val preeditState: LiveData<PreeditState> get() = preedit

    /** Keep rime.conf authoritative. Changing the input group must not create a separate preference. */
    internal fun requestPreeditMode(value: String? = null) {
        val previous = checkNotNull(preedit.value)
        if (previous.busy) return
        preedit.value = previous.copy(busy = true, failed = false)
        viewModelScope.launch {
            try {
                val actual = fcitx.runOnReady {
                    if (value != null) setImConfig("rime", RawConfig(arrayOf(RawConfig("PreeditMode", value))))
                    getImConfig("rime").findByName("cfg")?.findByName("PreeditMode")?.value
                }
                check(actual in PREEDIT_MODES) { "Invalid PreeditMode" }
                preedit.value = PreeditState(actual)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                timber.log.Timber.w(error, "Failed to access Rime preedit mode")
                preedit.value = previous.copy(busy = false, failed = true)
            }
        }
    }

    /**
     * 搜索跳转后需要滚动到的偏好键。
     *
     * 用 ViewModel 而不是 Nav 参数传递，原因有二：
     * 1. 目标页可能还没创建（导航是异步的），参数会丢失传递时机；
     * 2. 搜索结果点击后先存键再导航，目标页在自己的 `onViewCreated` 里取用，
     *    顺序天然正确，不需要额外的握手协议。
     *
     * 只保留一个待滚动键：用户不会同时点两条结果，后一次点击覆盖前一次即可。
     */
    private var pendingPreferenceScrollKey: String? = null

    /** [SystemClock.uptimeMillis] at the time of the last [requestPreferenceScroll]. */
    private var pendingPreferenceScrollRequestedAt = 0L

    /** 请求目标页滚动到指定偏好项。 */
    fun requestPreferenceScroll(key: String) {
        pendingPreferenceScrollKey = key
        pendingPreferenceScrollRequestedAt = SystemClock.uptimeMillis()
    }

    /**
     * 读取待滚动键但不消费。
     *
     * 超过 [PENDING_SCROLL_TIMEOUT_MS] 仍未被任何页面认领的键直接作废：主题页这类
     * 目的地从不消费它，留着会让之后进入的任意页面莫名滚动一段。
     */
    fun peekPendingPreferenceScrollKey(): String? {
        val key = pendingPreferenceScrollKey ?: return null
        if (SystemClock.uptimeMillis() - pendingPreferenceScrollRequestedAt > PENDING_SCROLL_TIMEOUT_MS) {
            pendingPreferenceScrollKey = null
            return null
        }
        return key
    }

    /**
     * 消费待滚动键。
     *
     * 只在键仍与 [key] 相同时清空——这样「A 页没有该项、B 页才有」的场景中，
     * A 页的失败尝试不会把 B 页该用的键清掉。
     */
    fun consumePendingPreferenceScrollKey(key: String) {
        if (pendingPreferenceScrollKey == key) pendingPreferenceScrollKey = null
    }

    fun disableToolbarEditButton() {
        toolbarButton.value = ButtonMode.NONE
    }

    override fun onCleared() {
        FcitxDaemon.disconnect(javaClass.name)
    }

    companion object {
        internal val PREEDIT_MODES = listOf("No", "ComposingText", "CommitPreview")
        /** Long enough for an engine-configured page to finish building its list. */
        private const val PENDING_SCROLL_TIMEOUT_MS = 10_000L
    }
}
