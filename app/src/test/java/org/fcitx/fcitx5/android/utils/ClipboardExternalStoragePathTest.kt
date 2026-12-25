/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ExternalStorageProvider 文档 ID 的路径解析回归测试。
 *
 * 文档 ID 来自剪贴板内容 / 同步载荷，属于不可信输入。`..` 段会把地址带出卷根：
 * 暂存时读任意可读文件，删除时删到任意位置。解析必须逐段校验，异常一律拒绝。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ClipboardExternalStoragePathTest {

    @Test
    fun ordinaryDocumentIdsResolveToTheirAbsolutePath() {
        assertEquals(
            "/storage/emulated/0/Download/photo.png",
            ClipboardUriStore.externalStoragePathOrNull("primary:Download/photo.png")
        )
        assertEquals(
            "/storage/emulated/0",
            ClipboardUriStore.externalStoragePathOrNull("primary:")
        )
        assertEquals(
            "/storage/1B0F-3C2A/DCIM/photo.jpg",
            ClipboardUriStore.externalStoragePathOrNull("1B0F-3C2A:DCIM/photo.jpg")
        )
    }

    @Test
    fun pathTraversalSegmentsAreRejected() {
        assertNull(
            "`..` 段能读出卷根之外的文件",
            ClipboardUriStore.externalStoragePathOrNull("primary:../../../data/data/org.fcitx.fcitx5.android/files/x")
        )
        assertNull(ClipboardUriStore.externalStoragePathOrNull("primary:Download/../../secret"))
        assertNull(ClipboardUriStore.externalStoragePathOrNull("primary:.."))
        assertNull(ClipboardUriStore.externalStoragePathOrNull("primary:."))
    }

    @Test
    fun malformedVolumesAndSegmentsAreRejected() {
        assertNull(ClipboardUriStore.externalStoragePathOrNull("../x:y"))
        assertNull(ClipboardUriStore.externalStoragePathOrNull("a/b:y"))
        assertNull(ClipboardUriStore.externalStoragePathOrNull("..:y"))
        assertNull(ClipboardUriStore.externalStoragePathOrNull("primary:a:b"))
        assertNull(ClipboardUriStore.externalStoragePathOrNull("primary:a\\b"))
        assertNull(ClipboardUriStore.externalStoragePathOrNull("primary:a\u0000b"))
        assertNull(ClipboardUriStore.externalStoragePathOrNull("no-colon"))
    }
}
