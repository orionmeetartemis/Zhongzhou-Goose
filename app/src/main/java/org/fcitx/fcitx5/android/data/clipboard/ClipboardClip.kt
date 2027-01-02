/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import kotlinx.serialization.Serializable
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry

@Serializable
data class ClipboardContentKey(val content: String, val uriEntry: Boolean = false)

internal fun ClipData.firstClipboardContent(context: Context? = null): ClipboardContentKey? {
    if (itemCount == 0) return null
    val item = getItemAt(0) ?: return null
    val uri = item.uri
    if (uri != null && (uri.scheme == ContentResolver.SCHEME_CONTENT || uri.scheme == ContentResolver.SCHEME_FILE)) {
        return ClipboardContentKey(uri.toString(), uriEntry = true)
    }
    val text = item.text?.toString() ?: uri?.toString()
        ?: context?.let { runCatching { item.coerceToText(it)?.toString() }.getOrNull() }
        ?: return null
    return ClipboardContentKey(text)
}

/**
 * 构造写回系统剪贴板的纯文本 ClipData。
 *
 * 原本敏感的条目（验证码等）必须继续带 `IS_SENSITIVE` 标记：否则复制一次就把内容暴露给
 * 所有剪贴板监听应用，系统也不会再隐藏预览。API 24 之前没有 extras 通道，只能降级。
 */
internal fun plainTextClip(text: String, sensitive: Boolean): ClipData {
    val clip = ClipData.newPlainText("", text)
    if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipboardEntry.IS_SENSITIVE, true)
        }
    }
    return clip
}
