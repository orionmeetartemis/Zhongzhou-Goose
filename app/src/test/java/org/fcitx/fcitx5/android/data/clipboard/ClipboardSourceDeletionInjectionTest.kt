/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.clipboard

import android.app.Application
import android.content.ClipData
import android.content.Context
import android.os.Environment
import android.os.PersistableBundle
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.utils.ClipboardSourceDeletionTarget
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

/**
 * 源文件删除的信任边界回归测试。
 *
 * 剪贴板条目里被删的文件路径（`text` / `originalText`）和「根目录」（`originalRootUri`）都来自
 * 写入方：另一个 App 的 `ClipData` extras、同步服务端载荷、或插件调用。删除时
 * `ClipboardUriStore.deleteClipboardSourceFile` 用 `isClipboardSourceWithinRoot` 做包含性检查，
 * 而根目录同样来自写入方，于是把根填成目标文件的父目录就能通过——写入方自己证明了自己。
 *
 * 本用例沿产品链路取数：`ClipboardEntry.fromClipData`（`ClipboardManager.onPrimaryClipChanged`
 * 的实际入库映射）→ 按 `ClipboardManager.remoteMediaDeletionSource()` 的规则组装删除目标
 * → 真实的 `deleteClipboardSourceFile` 汇点。断言写入方指定的路径不构成删除用户文件的授权。
 *
 * 不依赖 Room：Robolectric 的原生 SQLite 运行时不支持 Linux aarch64，数据库层用例只能在
 * x86_64 CI 上跑；这里直接压删除汇点，任何位置的修复都必须让该汇点拒绝这次删除。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ClipboardSourceDeletionInjectionTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun producerSuppliedRootCannotAuthorizeDeletingAUserFile() {
        val (folder, file) = createVictimFile()
        try {
            // 1) 另一个 App 写入的剪贴板：文本是 file:// 路径，extras 声称远端、根目录是父目录。
            val claim = ClipData.newPlainText("", "file://${file.absolutePath}").apply {
                description.extras = PersistableBundle().apply {
                    putString(ClipboardMetadata.EXTRA_SOURCE, ClipboardMetadata.SOURCE_REMOTE)
                    putString(ClipboardMetadata.EXTRA_REMOTE_ROOT_URI, "file://${folder.absolutePath}")
                }
            }
            val entry = requireNotNull(ClipboardEntry.fromClipData(claim)) {
                "fixture 失效：ClipData 应能映射为剪贴板条目"
            }

            // 2) 产品的删除目标组装规则（ClipboardManager.remoteMediaDeletionSource）：
            //    远端条目的 originalText 作为被删路径，originalRootUri 作为授权根。
            val target = ClipboardSourceDeletionTarget(
                rawUri = entry.originalText.ifEmpty { entry.text },
                rootUri = entry.originalRootUri.ifEmpty { entry.text }
            )

            assertTrue("fixture 失效：被删文件必须先存在", file.exists())

            // 3) 真实的删除汇点。
            val deleted = ClipboardUriStore.deleteClipboardSourceFile(context, target)

            assertFalse(
                "剪贴板写入方不得通过自选根目录（${folder.absolutePath}）授权删除用户文件：删除汇点必须拒绝",
                deleted
            )
            assertTrue(
                "用户文件 ${file.absolutePath} 必须仍然存在（写入方指定的根目录不是删除授权）",
                file.exists()
            )
        } finally {
            folder.deleteRecursively()
        }
    }

    /** 应用私有目录之外、用户可见的目录，模拟从文件管理器复制进来的文件。 */
    private fun createVictimFile(): Pair<File, File> {
        val base = Environment.getExternalStorageDirectory()
        val folder = File(base, "clipboard-injection-${UUID.randomUUID()}").apply { mkdirs() }
        val file = File(folder, "user-document.txt").apply { writeText("do not delete") }
        check(folder.isDirectory && file.isFile) { "无法在 ${folder.absolutePath} 创建测试文件" }
        return folder to file
    }
}
