/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Parcel
import androidx.activity.result.ActivityResult
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class LayoutEditorResultStoreT9Test {
    private fun parcel(state: Bundle): Bundle {
        val p = Parcel.obtain()
        return try {
            p.writeBundle(state); p.setDataPosition(0)
            p.readBundle(javaClass.classLoader)!!
        } finally { p.recycle() }
    }

    private fun result(request: Intent) = ActivityResult(Activity.RESULT_OK,
        LayoutEditorResultStore.attachRequestToken(request, Intent().putExtra("action", "save")))

    @Test fun t9RoleSurvivesOutstandingAndPendingProcessStateWithoutChildRoleExtras() {
        var store = LayoutEditorResultStore()
        val request = Intent()
        store.begin(LayoutEditorResultStore.Channel.AUX, "original-profile", "rime", request, t9 = true)
        store = LayoutEditorResultStore().apply { restore(parcel(Bundle().also(store::save))) }
        store.receive(LayoutEditorResultStore.Channel.AUX, result(request))
        repeat(2) { store = LayoutEditorResultStore().apply { restore(parcel(Bundle().also(store::save))) } }
        val target = store.takeNext()!!.target!!
        assertTrue(target.t9)
        assertEquals("original-profile", target.profile)
        assertEquals("rime", target.entry)
        assertNull(store.takeNext())
    }

    @Test fun legacyTargetWithoutRoleDefaultsToOldKeys() {
        val state = Bundle().apply {
            putBundle("pending_layout_editor_results", Bundle().apply {
                putBundle("awaiting_AUX", Bundle().apply {
                    putString("profile", "profile"); putString("entry", "rime"); putString("token", "old-token")
                })
            })
        }
        val store = LayoutEditorResultStore().apply { restore(parcel(state)) }
        store.receive(LayoutEditorResultStore.Channel.AUX, ActivityResult(Activity.RESULT_OK,
            Intent().putExtra("layout_editor_request_token", "old-token")))
        assertFalse(store.takeNext()!!.target!!.t9)
    }

    @Test fun newRequestRoleCannotBeOverwrittenByLatePreviousRoleResult() {
        val store = LayoutEditorResultStore()
        val old = Intent(); val current = Intent()
        store.begin(LayoutEditorResultStore.Channel.AUX, "profile", "rime", old, t9 = true)
        store.begin(LayoutEditorResultStore.Channel.AUX, "profile", "rime", current)
        store.receive(LayoutEditorResultStore.Channel.AUX, result(old))
        assertNull(store.takeNext())
        store.receive(LayoutEditorResultStore.Channel.AUX, result(current))
        assertFalse(store.takeNext()!!.target!!.t9)
    }
}
