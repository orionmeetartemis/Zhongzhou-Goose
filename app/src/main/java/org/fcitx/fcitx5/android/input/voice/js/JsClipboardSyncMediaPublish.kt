/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.fcitx.fcitx5.android.data.clipboard.ClipboardManager as FcitxClipboardManager
import java.util.Locale

/**
 * Publishes media a clipboard-sync script received from its peer back to the system clipboard.
 *
 * The bytes arrive from the remote peer, so they are untrusted: the payload is size-checked,
 * the display name is reduced to a plain file name, and the type has to be an image or one of a
 * few explicitly allowed document types. The payload is staged into the same app-owned
 * cache directory the clipboard history uses, imported into that history first, and only then
 * published as a content:// URI - so the URI the system clipboard holds is the staged one and
 * [org.fcitx.fcitx5.android.data.clipboard.ClipboardManager] does not stage a second copy.
 *
 * The clip carries both [ClipboardMetadata.EXTRA_SOURCE] (remote) and
 * [ClipboardMetadata.EXTRA_ENTRY_ALREADY_IMPORTED], so the app's own clipboard listener ignores
 * the notification this call raises instead of re-importing or echoing the payload.
 */
internal object JsClipboardSyncMediaPublish {
    /** Upper bound for one published payload; matches the clipboard-sync media limit. */
    const val MAX_BYTES = JsClipboardSyncBindings.MEDIA_BYTES

    /** Staged payloads live here, under the app cache, next to the clipboard history snapshots. */
    const val CLIPBOARD_SHARED_DIR = "clipboard_shared"

    private const val MAX_NAME_CHARS = 96
    private const val FALLBACK_NAME_PREFIX = "clipboard"

    /** Non-image types that may still be published as a file. Everything else is refused. */
    private val ALLOWED_APPLICATION_MIME = setOf(
        "application/pdf",
        "application/zip",
        "application/gzip",
        "application/x-gzip",
        "application/octet-stream",
    )

    /** Extension per type, so a staged file stays openable by name alone. */
    private val MIME_EXTENSIONS = mapOf(
        "image/png" to "png",
        "image/jpeg" to "jpg",
        "image/gif" to "gif",
        "image/webp" to "webp",
        "image/bmp" to "bmp",
        "image/heic" to "heic",
        "image/heif" to "heif",
        "application/pdf" to "pdf",
        "application/zip" to "zip",
        "application/gzip" to "gz",
        "application/x-gzip" to "gz",
        "application/octet-stream" to "bin",
    )

    /** A validated publish request: normalized type plus a safe file name. */
    internal data class Plan(val mimeType: String, val displayName: String)

    /**
     * Platform work behind [publish]. Production uses [production]; tests substitute a fake so the
     * ordering, the size/type/name policy, and the extras can be checked without an Android runtime.
     */
    internal interface Target {
        /** Store [bytes] and return the content:// URI that now owns them. */
        suspend fun stage(bytes: ByteArray, displayName: String, mimeType: String): String

        /** Insert the staged URI into the clipboard history; returns the URI the entry settled on. */
        suspend fun recordInHistory(uri: String, mimeType: String, local: Boolean, sensitive: Boolean): String?

        /** Publish [uri] as the primary clip; must run on the main thread. */
        suspend fun setPrimaryClip(uri: String, title: String, sensitive: Boolean)
    }

    /**
     * Validate one payload and derive its file name. Rejections carry a fixed message and never
     * mention the payload, because messages reach logs and the script's error channel.
     */
    internal fun plan(bytes: ByteArray, mimeType: String?, displayName: String?): Plan {
        require(bytes.isNotEmpty()) { "Clipboard media payload is empty" }
        require(bytes.size <= MAX_BYTES) { "Clipboard media exceeds its 20 MiB limit" }
        val normalized = normalizeMimeType(mimeType)
        require(isAllowedMimeType(normalized)) { "Clipboard media type is not allowed" }
        return Plan(normalized, sanitizeDisplayName(displayName, normalized))
    }

    internal fun normalizeMimeType(mimeType: String?): String {
        val value = mimeType?.trim()?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (value.isEmpty()) throw IllegalArgumentException("Clipboard media type is required")
        val valid = value.length <= 128 &&
            value.count { it == '/' } == 1 &&
            value.substringAfter('/').isNotEmpty() &&
            // The reference host does not constrain the character set, and peers use image/*
            // as their generic image marker, so a wildcard subtype has to pass validation here.
            value.all { it in 'a'..'z' || it in '0'..'9' || it == '/' || it == '.' || it == '+' || it == '-' || it == '*' }
        if (!valid) throw IllegalArgumentException("Clipboard media type is invalid")
        return value
    }

    internal fun isAllowedMimeType(mimeType: String): Boolean =
        mimeType.startsWith("image/") || mimeType in ALLOWED_APPLICATION_MIME

    /** Reduce an untrusted name to [A-Za-z0-9._-], then give it an extension derived from the type. */
    internal fun sanitizeDisplayName(
        displayName: String?,
        mimeType: String,
        now: Long = System.currentTimeMillis(),
    ): String {
        val baseName = displayName
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
            ?.trim('.', '_', '-')
            ?.take(MAX_NAME_CHARS)
            ?.takeIf { it.isNotEmpty() }
            ?: (FALLBACK_NAME_PREFIX + "-" + now)
        return withExtension(baseName, mimeType)
    }

    private fun withExtension(baseName: String, mimeType: String): String {
        val trimmed = baseName.trimEnd('.')
        if (trimmed.isEmpty()) return FALLBACK_NAME_PREFIX + "-" + System.currentTimeMillis()
        val existing = trimmed.substringAfterLast('.', "")
        if (existing.isNotEmpty() && existing != trimmed) return trimmed
        val derived = MIME_EXTENSIONS[mimeType]
            ?: mimeType.substringAfter('/', "").takeIf { subtype ->
                subtype.isNotEmpty() && subtype.all { it in 'a'..'z' || it in '0'..'9' }
            }
        return if (derived == null) trimmed else trimmed + "." + derived
    }

    /**
     * True when [uri] names a file under the app's own `clipboard_shared` cache directory.
     *
     * Posing as a FileProvider URI is not enough: once this URI is on the clipboard, every app
     * that reads the clipboard may open it. Checking the path keeps the grant inside the cache
     * snapshots instead of whatever a future store change might hand back.
     */
    internal fun isClipboardCacheUri(uri: String): Boolean {
        if (!uri.startsWith("content://")) return false
        val path = uri.removePrefix("content://").substringAfter('/', "")
        val segments = path.split('/')
        return segments.size == 2 &&
            segments[0] == CLIPBOARD_SHARED_DIR &&
            segments[1].isNotEmpty() &&
            segments[1] != "." &&
            segments[1] != ".."
    }

    /**
     * Extras every published media clip carries; exported for the unit test. Only the two plain
     * JVM constants live here, so the policy is testable without loading the framework classes.
     */
    internal fun clipExtras(): Map<String, Any> = buildMap<String, Any> {
        put(ClipboardMetadata.EXTRA_SOURCE, ClipboardMetadata.SOURCE_REMOTE)
        put(ClipboardMetadata.EXTRA_ENTRY_ALREADY_IMPORTED, true)
    }

    /**
     * The single publish entry: validate, stage, import, remember the echo, then set the primary
     * clip. Returns the URI that was published. Failures surface as a fixed IllegalStateException
     * so no payload byte can leak through an error message.
     */
    suspend fun publish(
        target: Target,
        bytes: ByteArray,
        mimeType: String?,
        displayName: String?,
        sensitive: Boolean,
        local: Boolean = false,
        rememberEcho: (String) -> Unit = {},
    ): String {
        val request = plan(bytes, mimeType, displayName)
        try {
            val staged = target.stage(bytes, request.displayName, request.mimeType)
            val published = target.recordInHistory(staged, request.mimeType, local, sensitive) ?: staged
            // Register the echo before publishing: the app's clipboard listener runs at
            // setPrimaryClip and has to recognise this content as our own write.
            rememberEcho(published)
            target.setPrimaryClip(published, request.displayName, sensitive)
            return published
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            throw IllegalStateException("Clipboard media publish failed", error)
        }
    }

    /**
     * Production entry point: the owner hands over the remote payload and gets the published URI.
     * The system clipboard handle is injectable so a test can observe the clip without a service.
     */
    suspend fun publish(
        context: Context,
        bytes: ByteArray,
        mimeType: String?,
        displayName: String?,
        sensitive: Boolean,
        local: Boolean = false,
        rememberEcho: (String) -> Unit = {},
        clipboardManager: ClipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager,
    ): Uri = Uri.parse(
        publish(
            target = production(context, clipboardManager),
            bytes = bytes,
            mimeType = mimeType,
            displayName = displayName,
            sensitive = sensitive,
            local = local,
            rememberEcho = rememberEcho,
        )
    )

    /** Production [Target]: app cache staging, the shared history, and the system clipboard. */
    internal fun production(context: Context, clipboardManager: ClipboardManager): Target =
        object : Target {
            override suspend fun stage(bytes: ByteArray, displayName: String, mimeType: String): String =
                withContext(Dispatchers.IO) {
                    val uri = ClipboardUriStore
                        .stageForCommitBytes(context, bytes, displayName, mimeType).uri.toString()
                    // Refuse anything outside the app's own snapshot directory: the clipboard
                    // grants every reader access to whatever URI is published.
                    require(isClipboardCacheUri(uri)) {
                        "Staged media escaped the clipboard cache"
                    }
                    uri
                }

            override suspend fun recordInHistory(
                uri: String,
                mimeType: String,
                local: Boolean,
                sensitive: Boolean,
            ): String? = withContext(Dispatchers.IO) {
                // The entry is written here and the clip is set below, so the history listener is
                // notified exactly once, with a row that already exists (same pattern as the
                // screenshot watcher). notifyListeners=false would leave the suggestion bar
                // pointing at the previous entry even though this one just became the clipboard.
                val entry = if (local) {
                    FcitxClipboardManager.importLocalEntry(
                        text = uri,
                        type = mimeType,
                        sensitive = sensitive,
                        notifyListeners = true,
                        uriEntry = true,
                    )
                } else {
                    FcitxClipboardManager.importRemoteEntry(
                        text = uri,
                        type = mimeType,
                        sensitive = sensitive,
                        notifyListeners = true,
                        uriEntry = true,
                    )
                }
                entry?.text?.takeIf { it.isNotBlank() }
            }

            override suspend fun setPrimaryClip(uri: String, title: String, sensitive: Boolean) {
                withContext(Dispatchers.Main.immediate) {
                    val clip = ClipData.newUri(context.contentResolver, title, Uri.parse(uri))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        val extras = PersistableBundle()
                        for ((key, value) in clipExtras()) {
                            when (value) {
                                is Boolean -> extras.putBoolean(key, value)
                                is String -> extras.putString(key, value)
                                else -> Unit
                            }
                        }
                        // Same marker the plugin text path uses: arbitrary remote bytes must not
                        // be shown in an OS clipboard preview.
                        if (sensitive) extras.putBoolean(ClipboardEntry.IS_SENSITIVE, true)
                        clip.description.extras = extras
                    }
                    clipboardManager.setPrimaryClip(clip)
                }
            }
        }
}
