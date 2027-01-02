package org.fcitx.fcitx5.android.clipboardsync.ui

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import org.fcitx.fcitx5.android.clipboardsync.MainService
import org.fcitx.fcitx5.android.data.clipboard.firstClipboardContent
import org.fcitx.fcitx5.android.input.voice.js.JsClipboardSyncClipboardPolicy
import org.fcitx.fcitx5.android.R

class ClipboardCaptureActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = runCatching { clipboardManager.primaryClip }.getOrNull()?.takeIf {
            it.itemCount > 0 && JsClipboardSyncClipboardPolicy.allowsSyncRead(it)
        }
        val captured = clip?.firstClipboardContent(this)

        val messageRes = if (clip == null || captured == null || captured.content.isBlank()) {
            R.string.manual_capture_empty
        } else {
            MainService.submitCapturedClipboard(
                this,
                captured,
                "foreground-capture",
                MainService.syncEntry(clip, captured)
            )
            R.string.manual_capture_success
        }
        Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
        finish()
    }
}
