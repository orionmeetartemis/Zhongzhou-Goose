/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.webdav

import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.android.material.textfield.TextInputLayout
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.webdav.WebDavConfig
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncPreferences
import org.fcitx.fcitx5.android.testing.FcitxDaemonTestShadow
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class, FcitxDaemonTestShadow::class])
class WebDavSyncActivityTest {
    @Test fun pastedUrlKeepsItsPathAndPortHintThroughFocusChangeAndSave() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = WebDavSyncPreferences(context)
        prefs.save(WebDavConfig("https://old.example/dav/", "sync", "", ""))
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val controller = Robolectric.buildActivity(WebDavSyncActivity::class.java).setup()
        try {
            val activity = controller.get()
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            fun field(label: Int) = root.descendants.filterIsInstance<TextInputLayout>()
                .single { it.hint.toString() == activity.getString(label) }
            val server = requireNotNull(field(R.string.webdav_sync_server_label).editText)
            val port = field(R.string.webdav_sync_port)
            assertEquals("443", port.placeholderText.toString())
            server.setText("http://new.example/custom%20path/")
            assertEquals("80", port.placeholderText.toString())
            server.onFocusChangeListener.onFocusChange(server, false)
            assertEquals("new.example", server.text.toString())
            assertTrue(port.editText!!.text.isEmpty())
            val url = "http://new.example/custom%20path/sync/"
            assertTrue(root.descendants.filterIsInstance<TextView>().any { it.text.contains(url) })
            controller.pause()
            assertEquals(url, prefs.load()?.rootUrl)
        } finally {
            controller.stop().destroy()
            WorkManagerTestInitHelper.closeWorkDatabase()
        }
    }
}
