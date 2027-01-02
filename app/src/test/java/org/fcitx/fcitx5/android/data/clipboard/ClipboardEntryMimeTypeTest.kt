/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.net.Uri
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun uriLookingPlainTextIsNotTaggedAsUri() {
        val values = listOf(
            "file://test",
            "android.resource://test",
            "content://test",
            "content://media/external/images/media/42"
        )
        for (value in values) {
            val entry = requireNotNull(ClipboardEntry.fromClipData(ClipData.newPlainText("fixture", value)))
            assertEquals(value, entry.text)
            assertFalse(value, entry.isUriEntry())
        }
    }

    @Test fun explicitWebLinkRemainsPasteableAsText() {
        val address = "https://example.com/page"
        val clip = ClipData.newRawUri("link", Uri.parse(address))
        val entry = requireNotNull(ClipboardEntry.fromClipData(clip))
        assertEquals(address, entry.text)
        assertFalse(entry.isUriEntry())
    }

    @Test fun explicitUriItemIsTaggedAndKeepsTheUriPayload() {
        val uri = Uri.parse("content://media/external/images/media/42")
        val clip = ClipData(
            ClipDescription("fixture", arrayOf("image/png")),
            ClipData.Item("title", null, uri)
        )
        val entry = requireNotNull(ClipboardEntry.fromClipData(clip))
        assertEquals(uri.toString(), entry.text)
        assertTrue(entry.isUriEntry())
    }

    @Test fun transformerReceivesTheExplicitUriTag() {
        val observed = mutableListOf<Boolean>()
        val plain = requireNotNull(ClipboardEntry.fromClipData(
            ClipData.newPlainText("fixture", "content://media/external/images/media/42")
        ) { text, uriEntry ->
            observed += uriEntry
            text
        })
        val uri = Uri.parse("content://media/external/images/media/42")
        val media = requireNotNull(ClipboardEntry.fromClipData(
            ClipData(ClipDescription("fixture", arrayOf("image/png")), ClipData.Item(uri))
        ) { text, uriEntry ->
            observed += uriEntry
            text
        })
        assertFalse(plain.isUriEntry())
        assertTrue(media.isUriEntry())
        assertEquals(listOf(false, true), observed)
    }
}
