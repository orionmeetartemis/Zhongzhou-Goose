/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.utils.ClipboardUriStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Policy and ordering for the media path of `clipboardSync.clipboard.write`.
 *
 * The Android side is reduced to [JsClipboardSyncMediaPublish.Target], so these cases run on a
 * plain JVM: no ClipData, no ContentResolver, no cache directory. What is checked here is exactly
 * the part that can go wrong with an untrusted remote payload - size, type, name, where the URI
 * points, which extras the clip carries, and that no error message repeats the bytes.
 */
class JsClipboardSyncMediaPublishTest {
    private class RecordingTarget(
        private val stagedUri: String =
            "content://io.github.sandyyur.zhongzhougoose.fileprovider/clipboard_shared/1-photo.png",
        private val importedUri: String? = null,
        private val failOnStage: Boolean = false,
    ) : JsClipboardSyncMediaPublish.Target {
        val steps = mutableListOf<String>()
        var stagedName: String? = null
        var stagedMime: String? = null
        var publishedUri: String? = null
        var publishedTitle: String? = null
        var publishedSensitive: Boolean? = null

        override suspend fun stage(bytes: ByteArray, displayName: String, mimeType: String): String {
            steps += "stage"
            if (failOnStage) throw IllegalStateException("staging unavailable")
            stagedName = displayName
            stagedMime = mimeType
            return stagedUri
        }

        override suspend fun recordInHistory(
            uri: String,
            mimeType: String,
            local: Boolean,
            sensitive: Boolean,
        ): String? {
            steps += "history"
            return importedUri
        }

        override suspend fun setPrimaryClip(uri: String, title: String, sensitive: Boolean) {
            steps += "clip"
            publishedUri = uri
            publishedTitle = title
            publishedSensitive = sensitive
        }
    }

    private fun publish(
        target: RecordingTarget,
        bytes: ByteArray = "payload".toByteArray(),
        mimeType: String? = "image/png",
        displayName: String? = "photo.png",
        echoes: MutableList<String> = mutableListOf(),
    ): String = runBlocking {
        JsClipboardSyncMediaPublish.publish(
            target = target,
            bytes = bytes,
            mimeType = mimeType,
            displayName = displayName,
            sensitive = true,
            rememberEcho = { echoes += it },
        )
    }

    @Test
    fun payloadOverTwentyMebibytesIsRejectedBeforeAnythingIsWritten() {
        val target = RecordingTarget()
        val echoes = mutableListOf<String>()
        val failure = runCatching {
            publish(target, bytes = ByteArray(JsClipboardSyncMediaPublish.MAX_BYTES + 1), echoes = echoes)
        }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure is IllegalArgumentException)
        assertEquals("Clipboard media exceeds its 20 MiB limit", failure?.message)
        assertTrue(target.steps.isEmpty())
        assertTrue(echoes.isEmpty())

        // Exactly at the limit is accepted: the boundary itself is not the overflow.
        val accepted = RecordingTarget()
        publish(accepted, bytes = ByteArray(JsClipboardSyncMediaPublish.MAX_BYTES))
        assertEquals(listOf("stage", "history", "clip"), accepted.steps)

        // An empty payload never reaches the disk either.
        val empty = RecordingTarget()
        assertNotNull(runCatching { publish(empty, bytes = ByteArray(0)) }.exceptionOrNull())
        assertTrue(empty.steps.isEmpty())
    }

    @Test
    fun displayedNameIsReducedToAPlainFileName() {
        assertEquals(
            "pass_wd.png",
            JsClipboardSyncMediaPublish.sanitizeDisplayName("../../etc/pass wd.png", "image/png")
        )
        val hostile = JsClipboardSyncMediaPublish.sanitizeDisplayName(
            "..\\evil\\na\\me.jpe g.jpg",
            "image/jpeg"
        )
        assertFalse(hostile.contains('/'))
        assertFalse(hostile.contains('\\'))
        assertTrue(hostile.none { it.isISOControl() })
        assertTrue(hostile.all { it.isLetterOrDigit() || it == '.' || it == '_' || it == '-' })

        // No name at all: a stable, type-derived fallback instead of an empty file name.
        assertEquals("clipboard-42.png", JsClipboardSyncMediaPublish.sanitizeDisplayName(null, "image/png", 42L))
        assertEquals("clipboard-42.pdf", JsClipboardSyncMediaPublish.sanitizeDisplayName("  ", "application/pdf", 42L))
        // A missing extension is derived from the type; an existing one is kept verbatim.
        assertEquals("shot.jpg", JsClipboardSyncMediaPublish.sanitizeDisplayName("shot", "image/jpeg"))
        assertEquals("shot.png", JsClipboardSyncMediaPublish.sanitizeDisplayName("shot.png", "image/jpeg"))

        // The sanitized name and the normalized type are what the staging call receives.
        val target = RecordingTarget()
        publish(target, mimeType = " IMAGE/PNG; x=1 ", displayName = "../a b.PNG")
        assertEquals("a_b.PNG", target.stagedName)
        assertEquals("image/png", target.stagedMime)
        // The staging store sanitizes independently, because the name crosses a module boundary.
        assertEquals("y_z.png", ClipboardUriStore.sanitizeStagedName("../x/y z.png", "image/png"))
    }

    @Test
    fun onlyImageAndAllowedDocumentTypesArePublished() {
        for (allowed in listOf("image/png", "image/jpeg", "image/webp", "application/pdf", "application/zip")) {
            assertEquals(allowed, JsClipboardSyncMediaPublish.normalizeMimeType(allowed))
            assertTrue(JsClipboardSyncMediaPublish.isAllowedMimeType(allowed))
        }
        // Parameters and case are normalized, not rejected.
        assertEquals("image/png", JsClipboardSyncMediaPublish.normalizeMimeType(" IMAGE/PNG; charset=binary "))

        for (rejected in listOf(
            "text/html",
            "video/mp4",
            "audio/mpeg",
            "application/x-msdownload",
            "application/vnd.android.package-archive",
            "image",
            "image/",
            "image/png/extra",
            "",
            "  ",
            null,
        )) {
            val target = RecordingTarget()
            val failure = runCatching { publish(target, mimeType = rejected) }.exceptionOrNull()
            assertNotNull("mime must be refused: " + rejected, failure)
            assertTrue(failure is IllegalArgumentException)
            assertTrue(target.steps.isEmpty())
        }
    }

    @Test
    fun stagedUriStaysInTheClipboardSharedCache() {
        assertEquals("clipboard_shared", JsClipboardSyncMediaPublish.CLIPBOARD_SHARED_DIR)

        val target = RecordingTarget()
        val published = publish(target)
        assertEquals(published, target.publishedUri)
        assertTrue(target.publishedUri!!.contains("/clipboard_shared/"))
        assertFalse(target.publishedUri!!.contains("file://"))

        // The published item is a URI, never a text clip: the receiving app opens the file.
        assertTrue(published.startsWith("content://"))
        assertFalse(published.contains("/data/"))

        // Containment: only files inside the app's cache directory may be handed to the system.
        assertTrue(JsClipboardSyncMediaPublish.isClipboardCacheUri(published))
        assertTrue(
            JsClipboardSyncMediaPublish.isClipboardCacheUri(
                "content://pkg.fileprovider/clipboard_shared/2-photo.jpg"
            )
        )
        for (rejected in listOf(
            "content://pkg.fileprovider/private/secret.png",
            "content://pkg.fileprovider/clipboard_shared/",
            "content://pkg.fileprovider/clipboard_shared",
            "content://pkg.fileprovider/clipboard_shared/a/b.png",
            "content://pkg.fileprovider/clipboard_shared/..",
            "file:///data/data/pkg/cache/clipboard_shared/a.png",
            "https://example.com/a.png",
            "",
        )) {
            assertFalse("must stay inside clipboard_shared: " + rejected, JsClipboardSyncMediaPublish.isClipboardCacheUri(rejected))
        }
    }

    @Test
    fun publishedClipCarriesRemoteAndAlreadyImportedExtras() {
        val extras = JsClipboardSyncMediaPublish.clipExtras()
        assertEquals(2, extras.size)
        assertEquals(ClipboardMetadata.SOURCE_REMOTE, extras[ClipboardMetadata.EXTRA_SOURCE])
        assertEquals(true, extras[ClipboardMetadata.EXTRA_ENTRY_ALREADY_IMPORTED])
        // Both markers are needed: one tells consumers the content is remote, the other stops
        // this app's own clipboard listener from staging the payload a second time.
        assertTrue(ClipboardMetadata.EXTRA_SOURCE != ClipboardMetadata.EXTRA_ENTRY_ALREADY_IMPORTED)
        assertFalse(extras[ClipboardMetadata.EXTRA_SOURCE] == ClipboardMetadata.SOURCE_LOCAL)

        // The clip is built as a URI item, so the remote copy stays a file rather than text.
        assertEquals("clipboard_shared", JsClipboardSyncMediaPublish.CLIPBOARD_SHARED_DIR)
    }

    @Test
    fun echoIsRememberedBeforeTheClipIsPublishedAndHistoryUriWins() {
        val target = RecordingTarget(
            importedUri = "content://pkg.fileprovider/clipboard_shared/2-canonical.png"
        )
        val echoes = mutableListOf<String>()
        val published = publish(target, echoes = echoes)
        assertEquals(listOf("stage", "history", "clip"), target.steps)
        // The history may deduplicate onto an earlier identical entry; that URI is what gets
        // published, so the same payload is never staged twice.
        assertEquals("content://pkg.fileprovider/clipboard_shared/2-canonical.png", published)
        assertEquals(listOf(published), echoes)
        assertEquals(published, target.publishedUri)
        assertEquals(true, target.publishedSensitive)
        assertEquals("photo.png", target.publishedTitle)
    }

    @Test
    fun failuresNeverRepeatThePayload() {
        val secret = "SECRET-PAYLOAD-MARKER-0123456789"
        val target = RecordingTarget(failOnStage = true)
        val echoes = mutableListOf<String>()
        val failure = runCatching {
            publish(target, bytes = secret.toByteArray(), echoes = echoes)
        }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure is IllegalStateException)
        assertEquals("Clipboard media publish failed", failure?.message)
        assertFalse(failure?.message.orEmpty().contains("SECRET"))
        assertFalse(failure.toString().contains(secret))
        assertEquals("staging unavailable", failure?.cause?.message)
        assertTrue(echoes.isEmpty())
        assertEquals(listOf("stage"), target.steps)
        assertNull(target.publishedUri)
    }

    @Test
    fun wildcardImageTypeIsAcceptedAsGenericImageMarker() {
        // Peers mark images whose concrete type is unknown as image/*, and the reference host
        // does not constrain the type at all. The image/ prefix already allows every image
        // subtype, so accepting the wildcard widens nothing; other wildcards stay refused.
        assertEquals("image/*", JsClipboardSyncMediaPublish.normalizeMimeType("image/*"))
        assertTrue(JsClipboardSyncMediaPublish.isAllowedMimeType("image/*"))
        val target = RecordingTarget()
        publish(target, mimeType = "image/*", displayName = "screenshot.png")
        assertEquals("image/*", target.stagedMime)
        assertEquals("screenshot.png", target.stagedName)
        assertEquals(listOf("stage", "history", "clip"), target.steps)
        for (rejected in listOf("application/*", "text/*", "*/png", "*")) {
            val refused = RecordingTarget()
            val failure = runCatching { publish(refused, mimeType = rejected) }.exceptionOrNull()
            assertNotNull("mime must be refused: " + rejected, failure)
            assertTrue(failure is IllegalArgumentException)
            assertTrue(refused.steps.isEmpty())
        }
    }
}
