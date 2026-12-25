/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

/** Main-thread feedback for the latest queued switch in the current input session. */
internal class RimeSchemaSwitchState {
    class Request(val inputSession: Long)
    private var pending: Request? = null

    fun begin(inputSession: Long) = Request(inputSession).also { pending = it }
    fun isPending(currentSession: () -> Long) = pending?.let { it.inputSession == currentSession() } ?: false
    fun finish(request: Request): Boolean {
        if (pending !== request) return false
        pending = null
        return true
    }
}
