package org.fcitx.fcitx5.android.clipboardsync.network

import android.app.Application
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import org.fcitx.fcitx5.android.clipboardsync.MainService
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContentKey
import org.fcitx.fcitx5.android.data.clipboard.firstClipboardContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ClipboardUriTagRoutingTest {
    @Test fun oldSyncStateDefaultsToTextAndTaggedItemsRemainDistinct() {
        val context = RuntimeEnvironment.getApplication()
        val state = File(context.filesDir, "clipboardsync_state").apply { mkdirs() }
        val value = "content://media/external/images/media/42"
        val text = ClipboardContentKey(value)
        val media = text.copy(uriEntry = true)
        File(state, "last_synced_content.json").writeText(value)
        File(state, "pending_uploads.json").writeText(
            """[{"content":"$value","enqueuedAt":1},{"content":"$value","uriEntry":true}]"""
        )
        File(state, "suppressed_remote_items.json").writeText("""["$value"]""")
        val controller = Robolectric.buildService(MainService::class.java).create()
        try {
            val service = controller.get()
            assertEquals(text, ReflectionHelpers.getField<ClipboardContentKey>(service, "lastUploadedContent"))
            assertEquals(listOf(text, media), ReflectionHelpers.getField<List<ClipboardContentKey>>(service, "pendingUploads"))
            assertEquals(setOf(text), ReflectionHelpers.getField<Set<ClipboardContentKey>>(service, "suppressedRemoteClipboardContents"))
        } finally {
            controller.destroy()
        }
    }

    @Test fun systemAndManualCaptureOnlySendLocalMediaUrisAsFiles() {
        val address = "content://media/external/images/media/42"
        val clips = listOf(
            ClipData.newPlainText("text", address) to "text",
            ClipData.newRawUri("link", Uri.parse("https://example.com")) to "text",
            ClipData.newRawUri("file", Uri.parse(address)) to "file"
        )
        for ((clip, expectedType) in clips) {
            val item = requireNotNull(clip.firstClipboardContent(RuntimeEnvironment.getApplication()))
            val entry = MainService.syncEntry(clip, item)
            assertEquals(expectedType, entry.getValue("type").jsonPrimitive.content)
            assertEquals(expectedType == "file", item.uriEntry)
            assertEquals(item.uriEntry, entry.containsKey("uri"))
        }
    }

    @Test fun networkPayloadCannotSupplyALocalMediaUri() {
        val json = Json { ignoreUnknownKeys = true }
        val address = "content://media/external/images/media/42"
        val item = json.decodeFromString<ClipboardData>(
            """{"Type":"File","Text":"$address","localMediaUri":"$address"}"""
        )
        assertNull(item.localMediaUri)
        assertNull(MainService.remoteContent(item))
        val saved = item.copy(localMediaUri = Uri.parse(address))
        assertEquals(json.encodeToString(item), json.encodeToString(saved))
    }

    @Test fun remoteMediaRequiresALocallySavedUriAndTextAlwaysUsesThePayload() {
        val text = "content://media/external/images/media/42"
        val local = Uri.parse("content://fixture/staged/photo.png")
        val remote = ClipboardData(text = text)
        assertEquals(ClipboardContentKey(text), MainService.remoteContent(remote))
        assertEquals(ClipboardContentKey(text), MainService.remoteContent(remote.copy(localMediaUri = local)))
        assertNull(MainService.remoteContent(remote.copy(type = "File")))
        assertNull(MainService.remoteContent(remote.copy(type = "unknown")))
        assertEquals(
            ClipboardContentKey(local.toString(), uriEntry = true),
            MainService.remoteContent(remote.copy(type = "Image", localMediaUri = local))
        )
    }

    @Test fun explicitTagAloneControlsWhetherClipboardContentIsReadAsAFile() {
        val context = RuntimeEnvironment.getApplication()
        val authority = "test.clipboard.uri-tag"
        val file = File(context.cacheDir, "clipboard-uri-tag-${UUID.randomUUID()}.png")
        file.writeText("image-bytes")
        val provider = ReadableMediaProvider(file).apply {
            attachInfo(context, ProviderInfo().also { it.authority = authority })
        }
        ShadowContentResolver.registerProviderInternal(authority, provider)
        try {
            val uri = "content://$authority/media/external/images/media/42"
            val text = SyncClient.buildClipCascadeClipboardData(context, uri, uriEntry = false)
            assertEquals("text", text.type)
            assertEquals(uri, text.payload)
            assertEquals(0, provider.calls)

            val media = SyncClient.buildClipCascadeClipboardData(context, uri, uriEntry = true)
            assertEquals("image", media.type)
            assertNotNull(media.payload)
            assertTrue(provider.calls > 0)
        } finally {
            ShadowContentResolver.registerProviderInternal(authority, null)
            file.delete()
        }
    }

    @Test fun uploadUriRequiresBothTheTagAndASupportedScheme() {
        val content = "content://media/external/images/media/42"
        assertNull(SyncClient.uploadUriFor(content, uriEntry = false))
        assertEquals(Uri.parse(content), SyncClient.uploadUriFor(content, uriEntry = true))
        assertNull(SyncClient.uploadUriFor("android.resource://test", uriEntry = true))
    }

    private class ReadableMediaProvider(private val file: File) : ContentProvider() {
        var calls = 0

        override fun onCreate() = true
        override fun getType(uri: Uri): String {
            calls += 1
            return "image/png"
        }
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            calls += 1
            return MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any>("photo.png", file.length()))
            }
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            calls += 1
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("read-only fixture")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = error("read-only fixture")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = error("read-only fixture")
    }
}
