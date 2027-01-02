/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

import org.fcitx.fcitx5.android.data.clipboard.ClipboardContentKey
import org.junit.Assert.*
import org.junit.Test

class ClipboardEchoTest {
    private val raw = ClipboardContentKey("https://example.test/?keep=1&utm_source=old-server")
    private val clean = ClipboardContentKey("https://example.test/?keep=1")
    private val normalize: (String) -> String = { if (it == raw.content) clean.content else it }

    @Test fun rawRemoteStateFromBeforeTheUpgradeCannotEchoBackAfterFiltering() {
        assertTrue(isClipboardEcho(clean.content, clean, raw, null, normalize))
    }
    @Test fun rawUploadedStateFromBeforeTheUpgradeCannotEchoBackAfterFiltering() {
        assertTrue(isClipboardEcho(clean.content, clean, null, raw, normalize))
    }
    @Test fun aSystemNotificationOfTheRawRemoteClipIsAlsoAnEcho() {
        assertTrue(isClipboardEcho(raw.content, clean, raw, null) { error("Exact matches need no second filtering") })
    }
    @Test fun anAlreadyNormalizedRemoteClipNeedsNoSecondFiltering() {
        assertTrue(isClipboardEcho(raw.content, clean, clean, null) { error("Canonical matches need no second filtering") })
    }
    @Test fun unrelatedLocalContentIsRetained() {
        val incoming = ClipboardContentKey("new local clip")
        assertFalse(isClipboardEcho(incoming.content, incoming, raw, ClipboardContentKey("older"), normalize))
    }
    @Test fun absentRemoteAndUploadedStateCannotHideALocalCopy() {
        assertFalse(isClipboardEcho(raw.content, clean, null, null) { error("No state needs no filtering") })
    }

    @Test fun identicalTextAndMediaAreDistinctForLocalAndRemoteEchoes() {
        val text = ClipboardContentKey("content://media/external/images/media/42")
        val media = text.copy(uriEntry = true)
        assertFalse(isClipboardEcho(text.content, text, media, media, normalize))
        assertFalse(isClipboardEcho(media.content, media, text, text, normalize))
        assertTrue(isClipboardEcho(media.content, media, text, media, normalize))
        assertTrue(isClipboardEcho(text.content, text, text, media, normalize))
    }
}
