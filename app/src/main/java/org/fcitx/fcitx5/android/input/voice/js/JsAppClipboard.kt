/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.content.ClipData
import android.os.Build
import android.os.PersistableBundle
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry

internal const val JS_APP_CLIPBOARD_MAX_TEXT_UNITS = 64 * 1024
internal const val JS_APP_CLIPBOARD_WRITE_PERMISSION = "clipboard.write"

internal class JsAppClipboardWriter(
    private val sessionLock: Any,
    private val requirePermission: (String) -> Unit,
    private val ensureCurrent: () -> Unit,
    private val isCurrentSession: () -> Boolean,
    private val writePrimaryClip: (ClipData) -> Unit,
    private val publishMediaImpl: suspend (ByteArray, String?, String?) -> Unit = { _, _, _ ->
        error("Clipboard media publishing is unavailable")
    },
) {
    fun publishText(text: String) {
        val clip = jsAppClipboardTextClip(text)
        synchronized(sessionLock) {
            requirePermission(JS_APP_CLIPBOARD_WRITE_PERMISSION)
            ensureCurrent()
            check(isCurrentSession()) { "App session ended" }
            writePrimaryClip(clip)
        }
    }

    suspend fun publishMedia(bytes: ByteArray, mimeType: String?, displayName: String?) {
        synchronized(sessionLock) {
            requirePermission(JS_APP_CLIPBOARD_WRITE_PERMISSION)
            ensureCurrent()
            check(isCurrentSession()) { "App session ended" }
        }
        publishMediaImpl(bytes, mimeType, displayName)
    }
}

internal fun jsAppClipboardTextClip(text: String): ClipData {
    require(text.length <= JS_APP_CLIPBOARD_MAX_TEXT_UNITS) {
        "Clipboard text exceeds $JS_APP_CLIPBOARD_MAX_TEXT_UNITS UTF-16 code units"
    }
    val clip = ClipData.newPlainText("", text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        clip.description.extras = PersistableBundle().apply {
            // Tag plugin output so sync consumers can distinguish it from local clipboard edits.
            putString(ClipboardMetadata.EXTRA_SOURCE, ClipboardMetadata.SOURCE_REMOTE)
            // Arbitrary plugin output may contain secrets; mark every write sensitive to suppress OS previews.
            putBoolean(ClipboardEntry.IS_SENSITIVE, true)
        }
    }
    return clip
}