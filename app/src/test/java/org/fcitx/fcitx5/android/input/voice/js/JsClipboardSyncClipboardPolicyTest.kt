/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.app.Application
import android.content.ClipData
import android.os.Build
import android.os.PersistableBundle
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class JsClipboardSyncClipboardPolicyTest {
    @Test fun permitsOrdinaryLocalClip() {
        assertTrue(JsClipboardSyncClipboardPolicy.allowsSyncRead(ClipData.newPlainText("", "local")))
    }

    @Test fun rejectsRemoteAndSensitiveClipsIndependently() {
        val remote = ClipData.newPlainText("", "remote")
        remote.description.extras = PersistableBundle().apply {
            putString(ClipboardMetadata.EXTRA_SOURCE, ClipboardMetadata.SOURCE_REMOTE)
        }
        assertFalse(JsClipboardSyncClipboardPolicy.allowsSyncRead(remote))

        val sensitive = ClipData.newPlainText("", "secret")
        sensitive.description.extras = PersistableBundle().apply {
            putBoolean(ClipboardEntry.IS_SENSITIVE, true)
        }
        assertFalse(JsClipboardSyncClipboardPolicy.allowsSyncRead(sensitive))
    }
}
