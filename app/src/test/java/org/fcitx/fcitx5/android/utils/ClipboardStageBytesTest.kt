/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import android.app.Application
import android.net.Uri
import android.content.ClipboardManager
import org.fcitx.fcitx5.android.input.voice.js.JsClipboardSyncMediaPublish
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.data.clipboard.ClipboardFileProviderTestShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * 同步载荷字节写回暂存目录的回归测试。
 *
 * 这些字节来自远端对端，文件名同样不可信：即便调用方已经净化过，暂存层也必须
 * 再净化一次，并且只往 clipboard_shared 里写，读回来的内容要与写入完全一致。
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [30],
    application = Application::class,
    shadows = [ClipboardFileProviderTestShadow::class],
    instrumentedPackages = ["androidx.core.content.FileProvider"],
)
class ClipboardStageBytesTest {

    private val context get() = RuntimeEnvironment.getApplication() as Application

    @Test fun syncProductionTargetReturnsThePublishedContentUri() = runBlocking {
        val manager = requireNotNull(context.getSystemService(ClipboardManager::class.java))
        val target = JsClipboardSyncMediaPublish.production(context, manager)
        val uri = target.stage(byteArrayOf(1, 2, 3), "test.png", "image/png")
        assertTrue(JsClipboardSyncMediaPublish.isClipboardCacheUri(uri))
        assertEquals("content", Uri.parse(uri).scheme)
    }

    @Test
    fun sanitizedNamesKeepOnlySafeCharactersAndDeriveAnExtension() {
        assertEquals("pass_wd.png", ClipboardUriStore.sanitizeStagedName("../../etc/pass wd.png", "image/png"))
        assertEquals("y_z.png", ClipboardUriStore.sanitizeStagedName("../x/y z.png", "image/png"))
        // An existing extension is kept verbatim, a missing one comes from the type.
        assertEquals("shot.jpg", ClipboardUriStore.sanitizeStagedName("shot.jpg", "image/png"))
        assertEquals("shot.png", ClipboardUriStore.sanitizeStagedName("shot", "image/png"))
        // Hostile input never keeps a separator, a control character, or an empty name.
        val hostile = ClipboardUriStore.sanitizeStagedName("..\\evil\\na\u0000me.pdf", "application/pdf")
        assertFalse(hostile.contains('/'))
        assertFalse(hostile.contains('\\'))
        assertTrue(hostile.none { it.isISOControl() })
        assertEquals("clipboard.pdf", ClipboardUriStore.sanitizeStagedName("", "application/pdf"))
    }

    @Test
    fun stagedBytesLandInsideTheClipboardCacheAndReadBackUnchanged() = runBlocking {
        val payload = ByteArray(4096) { (it % 251).toByte() }
        val staged = ClipboardUriStore.stageForCommitBytes(context, payload, "photo", "image/png")

        assertEquals("image/png", staged.mimeType)
        assertEquals("content", staged.uri.scheme)
        assertTrue(staged.uri.toString().contains("/clipboard_shared/"))
        // The file, not just the URI, has to sit in the snapshot directory: the clipboard
        // grants every reader whatever this URI names.
        val root = File(context.cacheDir, "clipboard_shared").canonicalFile
        val name = staged.uri.lastPathSegment!!
        assertTrue(name.endsWith(".png"))
        val file = File(root, name)
        assertEquals(root, file.canonicalFile.parentFile)
        assertTrue(payload.contentEquals(file.readBytes()))
        assertTrue(ClipboardUriStore.isImmutableStagedUri(context, staged.uri))
        // Every call gets its own snapshot; two payloads never share a file name.
        val second = ClipboardUriStore.stageForCommitBytes(context, payload, "photo", "image/png")
        assertFalse(staged.uri.toString() == second.uri.toString())
        assertEquals(payload.size.toLong(), file.length())
        assertEquals(Uri.parse(staged.uri.toString()), staged.uri)
    }
}
