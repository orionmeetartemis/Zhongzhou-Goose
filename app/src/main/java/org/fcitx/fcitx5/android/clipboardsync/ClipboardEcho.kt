/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

import org.fcitx.fcitx5.android.data.clipboard.ClipboardContentKey

/** Match both newly normalized state and raw state persisted before host filtering existed. */
internal fun isClipboardEcho(
    raw: String,
    normalized: ClipboardContentKey,
    remote: ClipboardContentKey?,
    uploaded: ClipboardContentKey?,
    normalize: (String) -> String,
): Boolean = sequenceOf(remote, uploaded).filterNotNull().any {
    it.uriEntry == normalized.uriEntry &&
        (it.content == raw || it == normalized || normalize(it.content) == normalized.content)
}
