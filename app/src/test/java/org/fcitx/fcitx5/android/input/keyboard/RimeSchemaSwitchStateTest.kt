/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RimeSchemaSwitchStateTest {
    @Test fun lateCompletionCannotClearANewerSwitchOrShowItsHintInAnotherEditor() {
        val state = RimeSchemaSwitchState()
        assertFalse(state.isPending { error("Idle labels must not access the engine") })
        val first = state.begin(7)
        val second = state.begin(7)
        assertFalse(state.finish(first))
        assertTrue(state.isPending { 7 })
        assertFalse(state.isPending { 8 })
        val nextEditor = state.begin(8)
        assertFalse(state.finish(second))
        assertTrue(state.isPending { 8 })
        assertTrue(state.finish(nextEditor))
        assertFalse(state.isPending { 8 })
    }
}
