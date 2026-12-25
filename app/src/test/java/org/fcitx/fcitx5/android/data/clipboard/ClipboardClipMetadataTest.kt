/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import android.app.Application
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 编辑后复制回系统剪贴板时，敏感标记不能丢。
 *
 * 丢了标记，原本被系统隐藏的验证码/密码会对所有剪贴板监听应用可见。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ClipboardClipMetadataTest {

    @Test
    fun sensitiveTextStaysMarkedWhenCopiedBack() {
        val clip = plainTextClip("123456", sensitive = true)
        assertEquals("123456", clip.getItemAt(0).text.toString())
        val extras = clip.description.extras
        assertTrue("敏感条目的复制必须带 IS_SENSITIVE 标记", extras?.getBoolean(ClipboardEntry.IS_SENSITIVE) == true)
    }

    @Test
    fun ordinaryTextIsNotMarkedSensitive() {
        val clip = plainTextClip("hello", sensitive = false)
        assertEquals("hello", clip.getItemAt(0).text.toString())
        assertNull("普通内容不应被误标为敏感", clip.description.extras)
    }
}
