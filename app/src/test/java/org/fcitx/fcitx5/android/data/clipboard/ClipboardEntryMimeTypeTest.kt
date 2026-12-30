/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ClipboardEntryMimeTypeTest {
    private fun entryOf(vararg mimeTypes: String): ClipboardEntry {
        val description = ClipDescription("fixture", arrayOf(*mimeTypes))
        return requireNotNull(ClipboardEntry.fromClipData(ClipData(description, ClipData.Item("text"))))
    }

    @Test fun emptyMimeTypeListFallsBackToPlainText() {
        val entry = entryOf()
        assertEquals("text", entry.text)
        assertEquals(ClipDescription.MIMETYPE_TEXT_PLAIN, entry.type)
    }

    @Test fun firstDeclaredMimeTypeIsKept() {
        val entry = entryOf(ClipDescription.MIMETYPE_TEXT_HTML, ClipDescription.MIMETYPE_TEXT_PLAIN)
        assertEquals(ClipDescription.MIMETYPE_TEXT_HTML, entry.type)
    }
}
