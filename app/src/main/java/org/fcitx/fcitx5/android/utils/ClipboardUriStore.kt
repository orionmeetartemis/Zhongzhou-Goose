/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.utils

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

data class ClipboardSharedContent(
    val uri: Uri,
    val mimeType: String
)

/**
 * 删除源文件的目标。两个字段都来自剪贴板条目内容，属于写入方可控的输入：只用来定位文件，
 * 不构成删除授权——是否允许删除由 [ClipboardUriStore.deleteClipboardSourceFile] 按应用
 * 自己持有的授权（staged 缓存 / SAF 持久授权目录）判定。
 */
data class ClipboardSourceDeletionTarget(
    val rawUri: String,
    val rootUri: String
)

data class ClipboardUriMetadata(
    val displayName: String,
    val sizeBytes: Long?
)

data class ClipboardUriFingerprint(
    val sizeBytes: Long,
    val sha256: String
)

object ClipboardUriStore {
    private const val CACHE_DIR = "clipboard_shared"
    private const val FILE_PROVIDER_SUFFIX = ".fileprovider"
    private const val DEFAULT_MIME_TYPE = "application/octet-stream"
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    /** 合法卷名：primary、1B0F-3C2A 这类；不允许路径分隔符与 `.`/`..`。 */
    private val EXTERNAL_STORAGE_VOLUME = Regex("[A-Za-z0-9_-]+")
    private const val OPEN_RETRY_COUNT = 5
    private const val OPEN_RETRY_DELAY_MS = 120L
    private const val MAX_FINGERPRINT_BYTES = 64L * 1024 * 1024
    private const val FINGERPRINT_BUFFER_SIZE = 8 * 1024
    private const val HEX_DIGITS = "0123456789abcdef"
    private const val DATA_COLUMN = "_data"

    /** How many staged clipboard files to keep. */
    private const val MAX_CACHED_FILES = 32

    /** Longest staged file name; keeps a peer-supplied name from dominating the cache entry. */
    private const val MAX_STAGED_NAME_CHARS = 96

    private const val FALLBACK_STAGED_NAME = "clipboard"

    fun String.toClipboardUriOrNull(): Uri? {
        return if (startsWith("content://") || startsWith("file://")) Uri.parse(this) else null
    }

    suspend fun stageForCommit(context: Context, raw: String): ClipboardSharedContent? {
        val uri = raw.toClipboardUriOrNull() ?: return null
        return stageForCommit(context, uri)
    }

    /** Staging may retry opening the source, so this is suspend; call it from Dispatchers.IO. */
    suspend fun stageForCommit(context: Context, uri: Uri): ClipboardSharedContent? {
        val mimeType = resolveMimeType(context, uri)
        if (uri.authority == context.packageName + FILE_PROVIDER_SUFFIX) {
            return ClipboardSharedContent(uri, mimeType)
        }
        val displayName = resolveDisplayName(context, uri, mimeType)
        // Prefix a monotonic id: naming the cache file after the source file made two
        // different files with the same name (Download/IMG_001.jpg and
        // Pictures/IMG_001.jpg) collide, so the second copy silently overwrote the first
        // and both history entries pointed at the same content.
        val targetFile = File(cacheRoot(context), uniqueStagedName(displayName))
        return try {
            openInputStreamWithRetry(context, uri)?.use { input ->
                targetFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            pruneCache(targetFile)
            ClipboardSharedContent(
                uri = FileProvider.getUriForFile(
                    context,
                    context.packageName + FILE_PROVIDER_SUFFIX,
                    targetFile
                ),
                mimeType = mimeType
            )
        } catch (error: Exception) {
            Timber.w(error, "Failed to stage clipboard URI for commit: $uri")
            null
        }
    }

    /**
     * Stage bytes the app produced itself (a clipboard-sync payload) under the same cache
     * directory as [stageForCommit], so the published URI has exactly the same lifecycle.
     *
     * The caller owns the payload policy (size, type, name); this only keeps the write inside
     * the snapshot directory, prunes older snapshots, and fails loudly rather than returning a
     * half-written file. Call it from Dispatchers.IO.
     */
    suspend fun stageForCommitBytes(
        context: Context,
        bytes: ByteArray,
        displayName: String,
        mimeType: String
    ): ClipboardSharedContent {
        val targetFile = writeStagedBytes(cacheRoot(context), bytes, displayName, mimeType)
        pruneCache(targetFile)
        return ClipboardSharedContent(
            uri = FileProvider.getUriForFile(
                context,
                context.packageName + FILE_PROVIDER_SUFFIX,
                targetFile
            ),
            mimeType = mimeType
        )
    }

    /**
     * Write [bytes] under [root] with a sanitized name and return the file.
     *
     * Kept separate from the FileProvider call so the containment rule is testable without a
     * provider: the canonical parent check rejects anything that would land outside [root].
     */
    private fun writeStagedBytes(
        root: File,
        bytes: ByteArray,
        displayName: String,
        mimeType: String
    ): File {
        val cacheRoot = root.canonicalFile
        val targetFile = File(cacheRoot, uniqueStagedName(sanitizeStagedName(displayName, mimeType)))
        // The name is sanitized above, but the canonical check keeps the write inside the
        // cache even if that ever changes: these bytes came from a remote peer.
        check(targetFile.canonicalFile.parentFile == cacheRoot) { "Staged file escaped the cache" }
        targetFile.outputStream().use { output -> output.write(bytes) }
        return targetFile
    }

    /**
     * Reduce an untrusted file name to `[A-Za-z0-9._-]` and derive an extension from
     * [mimeType] when the name has none. The name crosses a module boundary (the JS
     * clipboard-sync host passes a peer-supplied name), so the store sanitizes it again
     * instead of trusting the caller.
     */
    internal fun sanitizeStagedName(displayName: String, mimeType: String): String {
        val baseName = displayName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.', '_', '-')
            .take(MAX_STAGED_NAME_CHARS)
            .takeIf { it.isNotEmpty() }
            ?: FALLBACK_STAGED_NAME
        val extension = baseName.substringAfterLast('.', "")
        if (extension.isNotEmpty() && extension != baseName) return baseName
        val derived = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            ?: mimeType.substringAfter('/', "").takeIf { subtype ->
                subtype.isNotEmpty() && subtype.all { it in 'a'..'z' || it in '0'..'9' }
            }
            ?: return baseName
        return "$baseName.$derived"
    }

    suspend fun normalizeClipboardText(context: Context, raw: String): String {
        return stageForCommit(context, raw)?.uri?.toString() ?: raw
    }

    /** Only our uniquely named, read-only shared snapshots have immutable URI identities. */
    internal fun isImmutableStagedUri(context: Context, uri: Uri): Boolean {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT ||
            uri.authority != context.packageName + FILE_PROVIDER_SUFFIX ||
            uri.pathSegments.size != 2 || uri.pathSegments.first() != CACHE_DIR) return false
        return runCatching {
            val root = File(context.cacheDir, CACHE_DIR).canonicalFile
            val file = File(root, uri.pathSegments.last())
            file.isFile && file.canonicalFile.parentFile == root
        }.getOrDefault(false)
    }

    /** Compare URI aliases that resolve to one canonical provider URI, document ID, or file path. */
    fun refersToSameFile(context: Context, first: Uri, second: Uri): Boolean {
        if (first.normalizeScheme() == second.normalizeScheme()) return true

        val firstCanonical = runCatching { context.contentResolver.canonicalize(first) }.getOrNull()
        val secondCanonical = runCatching { context.contentResolver.canonicalize(second) }.getOrNull()
        if (firstCanonical != null && secondCanonical != null && firstCanonical == secondCanonical) return true

        val firstDocument = documentIdentity(context, first)
        val secondDocument = documentIdentity(context, second)
        if (firstDocument != null && firstDocument == secondDocument) return true

        val firstPath = resolveUnderlyingFile(context, first)?.let { runCatching { it.canonicalPath }.getOrNull() }
        val secondPath = resolveUnderlyingFile(context, second)?.let { runCatching { it.canonicalPath }.getOrNull() }
        return firstPath != null && secondPath != null && firstPath == secondPath
    }

    /** Cheap name/size lookup used to avoid hashing unrelated recent media entries. */
    fun queryMetadata(context: Context, uri: Uri): ClipboardUriMetadata? {
        var displayName: String? = null
        var sizeBytes: Long? = null
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex >= 0) displayName = cursor.getString(nameIndex)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        sizeBytes = cursor.getLong(sizeIndex).takeIf { it >= 0L }
                    }
                }
            }
        }
        val file = resolveUnderlyingFile(context, uri)
        val name = displayName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.takeIf { it.isNotBlank() }
            ?: file?.name
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: return null
        if (sizeBytes == null) sizeBytes = file?.takeIf { it.exists() }?.length()
        return ClipboardUriMetadata(name, sizeBytes)
    }

    /** Stream a bounded SHA-256 fingerprint when URI aliases cannot be resolved directly. */
    suspend fun fingerprint(context: Context, uri: Uri): ClipboardUriFingerprint? {
        queryMetadata(context, uri)?.sizeBytes?.let { size ->
            if (size > MAX_FINGERPRINT_BYTES) return null
        }
        val input = openInputStreamWithRetry(context, uri) ?: return null
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(FINGERPRINT_BUFFER_SIZE)
            var total = 0L
            input.use { stream ->
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_FINGERPRINT_BYTES) return null
                    digest.update(buffer, 0, read)
                }
            }
            ClipboardUriFingerprint(total, digest.digest().toHexString())
        } catch (_: Exception) {
            null
        }
    }

    fun normalizedDisplayName(name: String): String = name
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .replaceFirst(Regex("^\\d{10,}-"), "")
        .lowercase(Locale.ROOT)

    /**
     * 删除与剪贴板条目关联的源文件。
     *
     * 条目里的文件路径（`text` / `originalText`）和“根目录”（`originalRootUri`）都来自写入方：
     * 其他 App 的 `ClipData` extras、同步服务端载荷、或插件调用，都可以伪造。用写入方提供的
     * 根目录做包含性检查等于让写入方自己授权自己——把根目录填成目标文件的父目录就能通过。
     *
     * 所以删除授权只认应用自己持有的东西：
     * - `file://`：只删应用 staged 的剪贴板缓存快照（`cache/clipboard_shared` 下的文件）；
     * - `content://`：只删用户通过 SAF 持久授权给应用的目录（同步下载目录）内的文档。
     *
     * 其余目标一律拒绝；剪贴板内容、同步载荷和插件都无法凭空产生一条持久授权。
     */
    fun deleteClipboardSourceFile(context: Context, target: ClipboardSourceDeletionTarget): Boolean {
        val uri = target.rawUri.toClipboardUriOrNull() ?: return false
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            ContentResolver.SCHEME_CONTENT -> {
                if (!isAppGrantedDocumentRoot(context, target.rootUri)) return false
                if (!isClipboardSourceWithinRoot(context, target.rawUri, target.rootUri)) return false
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                    .recoverCatching { context.contentResolver.delete(uri, null, null) > 0 }
                    .getOrDefault(false)
            }

            ContentResolver.SCHEME_FILE -> deleteStagedClipboardFile(context, uri)

            else -> false
        }
    }

    /**
     * 只删除 cache/clipboard_shared 下的应用快照：canonical 路径必须正好落在该目录内。
     * 任意 `file://` 路径（用户文档、其他 App 的文件）都不是本应用创建的内容，不予删除。
     */
    private fun deleteStagedClipboardFile(context: Context, uri: Uri): Boolean {
        val path = uri.path ?: return false
        return runCatching {
            val root = File(context.cacheDir, CACHE_DIR).canonicalFile
            val file = File(path).canonicalFile
            file.parentFile == root && file.isFile && file.delete()
        }.getOrDefault(false)
    }

    /**
     * 根目录必须是用户通过 SAF 持久授权给本应用的 tree URI（例如设置里选择的同步下载目录）。
     *
     * 持久授权只会由系统在用户选择目录时写入 `persistedUriPermissions`，剪贴板内容、同步
     * 载荷和插件都无法添加，因此它可以作为删除授权依据。
     */
    private fun isAppGrantedDocumentRoot(context: Context, root: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val rootUri = root.toClipboardUriOrNull() ?: return false
        if (rootUri.scheme != ContentResolver.SCHEME_CONTENT) return false
        if (!runCatching { DocumentsContract.isTreeUri(rootUri) }.getOrDefault(false)) return false
        val normalizedRoot = rootUri.toString().trimEnd('/')
        return runCatching {
            context.contentResolver.persistedUriPermissions.any { permission ->
                (permission.isReadPermission || permission.isWritePermission) &&
                    permission.uri.toString().trimEnd('/') == normalizedRoot
            }
        }.getOrDefault(false)
    }

    fun isClipboardSourceWithinRoot(context: Context, raw: String, root: String): Boolean {
        val uri = raw.toClipboardUriOrNull() ?: return false
        val rootUri = root.toClipboardUriOrNull() ?: return false
        if (!uri.scheme.equals(rootUri.scheme, ignoreCase = true)) return false
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            ContentResolver.SCHEME_CONTENT -> isContentUriWithinRoot(context, uri, rootUri)
            ContentResolver.SCHEME_FILE -> isFileUriWithinRoot(uri, rootUri)
            else -> false
        }
    }

    private fun cacheRoot(context: Context): File {
        return File(context.cacheDir, CACHE_DIR).apply { mkdirs() }
    }

    private fun documentIdentity(context: Context, uri: Uri): String? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        return runCatching {
            if (DocumentsContract.isDocumentUri(context, uri)) {
                "${uri.authority}:${DocumentsContract.getDocumentId(uri)}"
            } else {
                null
            }
        }.getOrNull()
    }

    private fun resolveUnderlyingFile(context: Context, uri: Uri): File? {
        return when (uri.scheme?.lowercase(Locale.ROOT)) {
            ContentResolver.SCHEME_FILE -> uri.path?.let(::File)
            ContentResolver.SCHEME_CONTENT -> {
                when {
                    uri.authority == context.packageName + FILE_PROVIDER_SUFFIX &&
                        uri.pathSegments.firstOrNull() == CACHE_DIR -> {
                        uri.pathSegments.getOrNull(1)?.let { File(cacheRoot(context), it) }
                    }
                    uri.authority == EXTERNAL_STORAGE_AUTHORITY -> resolveExternalStorageFile(uri)
                    else -> runCatching {
                        context.contentResolver.query(
                            uri,
                            arrayOf(DATA_COLUMN),
                            null,
                            null,
                            null
                        )?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val index = cursor.getColumnIndex(DATA_COLUMN)
                                if (index >= 0) cursor.getString(index)?.takeIf { it.isNotBlank() }?.let(::File)
                                else null
                            } else {
                                null
                            }
                        }
                    }.getOrNull()
                }
            }
            else -> null
        }
    }

    private fun ByteArray.toHexString(): String {
        val chars = CharArray(size * 2)
        for (index in indices) {
            val value = this[index].toInt() and 0xFF
            chars[index * 2] = HEX_DIGITS[value ushr 4]
            chars[index * 2 + 1] = HEX_DIGITS[value and 0x0F]
        }
        return String(chars)
    }

    /**
     * Unique name for a staged copy: "<nanoTime>-<original name>". Keeping the original
     * name as a suffix means the file name shown to the receiving app is still meaningful.
     */
    internal fun uniqueStagedName(displayName: String): String =
        "${System.nanoTime()}-$displayName"

    /**
     * Set when [pruneCache] deletes staged files, so the clipboard database can drop the
     * entries that referenced them. Wired up by ClipboardManager; kept as a callback here to
     * avoid a dependency from utils into the data layer.
     */
    @Volatile
    var onStagedFilesEvicted: ((List<File>) -> Unit)? = null

    private fun pruneCache(latest: File) {
        val files = latest.parentFile?.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        val evicted = files.drop(MAX_CACHED_FILES).filter { it.delete() }
        if (evicted.isNotEmpty()) {
            // Deleting the file alone left history entries pointing at a dead FileProvider
            // URI: the thumbnail loader retried and gave up, and pasting produced nothing.
            onStagedFilesEvicted?.invoke(evicted)
        }
    }

    private fun openInputStream(context: Context, uri: Uri) = when (uri.scheme?.lowercase(Locale.ROOT)) {
        ContentResolver.SCHEME_CONTENT -> runCatching {
            context.contentResolver.openInputStream(uri)
        }.getOrNull() ?: resolveExternalStorageFile(uri)?.takeIf(File::exists)?.let(::FileInputStream)

        ContentResolver.SCHEME_FILE -> uri.path?.let { FileInputStream(it) }
        else -> null
    }

    private suspend fun openInputStreamWithRetry(context: Context, uri: Uri) =
        (0 until OPEN_RETRY_COUNT).firstNotNullOfOrNull { attempt ->
            val stream = runCatching { openInputStream(context, uri) }.getOrNull()
            if (stream == null && attempt < OPEN_RETRY_COUNT - 1) {
                // delay, not Thread.sleep: with the caller on Dispatchers.IO, sleeping blocks
                // a shared pool thread for up to 5 x 120ms per failed open.
                delay(OPEN_RETRY_DELAY_MS)
            }
            stream
        }

    private fun resolveDisplayName(context: Context, uri: Uri, mimeType: String): String {
        val sourceName = when (uri.scheme?.lowercase(Locale.ROOT)) {
            ContentResolver.SCHEME_CONTENT -> runCatching {
                context.contentResolver.queryFileName(uri)
            }.getOrNull() ?: resolveExternalStorageFile(uri)?.name

            ContentResolver.SCHEME_FILE -> uri.path?.let { File(it).name }
            else -> null
        }
        val baseName = sourceName
            ?.substringAfterLast('/')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "clipboard-${System.currentTimeMillis()}"
        val sanitized = baseName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (sanitized.contains('.')) return sanitized
        val extension = MimeTypeMap.getSingleton()
            .getExtensionFromMimeType(mimeType)
            ?.takeIf { it.isNotBlank() }
        return if (extension != null) "$sanitized.$extension" else sanitized
    }

    private fun resolveMimeType(context: Context, uri: Uri): String {
        return runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?: uri.path
                ?.substringAfterLast('.', "")
                ?.lowercase(Locale.ROOT)
                ?.takeIf { it.isNotBlank() }
                ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
            ?: resolveExternalStorageFile(uri)
                ?.extension
                ?.lowercase(Locale.ROOT)
                ?.takeIf { it.isNotBlank() }
                ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
            ?: DEFAULT_MIME_TYPE
    }

    private fun resolveExternalStorageFile(uri: Uri): File? {
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
        val documentPath = runCatching {
            DocumentsContract.getDocumentId(uri)
        }.getOrElse {
            runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
        } ?: return null
        return externalStoragePathOrNull(documentPath)?.let(::File)
    }

    /**
     * 把 ExternalStorageProvider 的文档 ID（`volume:relative/path`）解析成绝对路径。
     *
     * 文档 ID 来自剪贴板内容、同步载荷等不可信输入：`..` 段能把路径带出卷根（读到任意文件、
     * 或在删除时删到任意位置），非法卷名也能拼出 `/storage/../..`。所以这里逐段校验，
     * 任何异常一律返回 null。
     */
    internal fun externalStoragePathOrNull(documentId: String): String? {
        if (documentId.indexOf('\u0000') >= 0) return null
        val parts = documentId.split(":", limit = 2)
        if (parts.size != 2) return null
        val volume = parts[0]
        val relativePath = parts[1]
        if (!EXTERNAL_STORAGE_VOLUME.matches(volume)) return null
        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        if (segments.any { it == "." || it == ".." || ':' in it || '\\' in it }) return null
        val root = if (volume.equals("primary", ignoreCase = true)) {
            "/storage/emulated/0"
        } else {
            "/storage/$volume"
        }
        return if (segments.isEmpty()) root else "$root/${segments.joinToString("/")}"
    }

    private fun isContentUriWithinRoot(context: Context, uri: Uri, rootUri: Uri): Boolean {
        if (uri.authority != rootUri.authority) return false
        val childId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return false
        val rootId = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && DocumentsContract.isTreeUri(rootUri)) {
                DocumentsContract.getTreeDocumentId(rootUri)
            } else {
                DocumentsContract.getDocumentId(rootUri)
            }
        }.getOrNull() ?: return false
        return isDocumentIdWithinRoot(childId, rootId)
    }

    private fun isFileUriWithinRoot(uri: Uri, rootUri: Uri): Boolean {
        val childPath = uri.path?.let(::File)?.canonicalPath ?: return false
        val rootPath = rootUri.path?.let(::File)?.canonicalPath ?: return false
        return childPath == rootPath || childPath.startsWith(rootPath.trimEnd('/') + "/")
    }

    private fun isDocumentIdWithinRoot(childId: String, rootId: String): Boolean {
        if (childId == rootId) return true
        if (rootId.endsWith(":")) return childId.startsWith(rootId)
        return childId.startsWith("$rootId/")
    }
}
