/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.clipboard

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

/**
 * Clipboard URI label resolution while binding list items.
 *
 * Crash report: opening the clipboard panel crashed in
 * ClipboardAdapter.onBindViewHolder -> queryFileName when a history entry pointed at another
 * app's unexported FileProvider (SecurityException on the main thread).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ClipboardAdapterUriLabelTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun resetQueryCount() {
        DenyingFileProvider.queryCount = 0
    }

    @After
    fun unregisterProviders() {
        ShadowContentResolver.registerProviderInternal(DENYING_AUTHORITY, null)
        ShadowContentResolver.registerProviderInternal(NAMED_AUTHORITY, null)
    }

    private fun register(provider: ContentProvider, authority: String) {
        provider.attachInfo(context, ProviderInfo().also { it.authority = authority })
        ShadowContentResolver.registerProviderInternal(authority, provider)
    }

    @Test
    fun foreignProviderSecurityExceptionFallsBackToPathSegment() {
        register(DenyingFileProvider(), DENYING_AUTHORITY)
        val uri = Uri.parse("content://$DENYING_AUTHORITY/cache/photo.png")
        assertEquals("photo.png", ClipboardAdapter.resolveUriFileName(context, uri))

        val document = ClipboardEntry(
            text = "content://$DENYING_AUTHORITY/cache/report.pdf",
            type = "application/pdf",
            uriEntry = true
        )
        assertEquals(
            context.getString(R.string.clipboard_entry_file_named, "report.pdf"),
            ClipboardAdapter.compactUriLabel(context, document)
        )
    }

    @Test
    fun imageEntryKeepsBlankLabelWithoutQueryingProvider() {
        register(DenyingFileProvider(), DENYING_AUTHORITY)
        val image = ClipboardEntry(
            text = "content://$DENYING_AUTHORITY/cache/photo.png",
            type = "image/png",
            uriEntry = true
        )
        assertEquals("", ClipboardAdapter.compactUriLabel(context, image))
        assertEquals(0, DenyingFileProvider.queryCount)
    }

    @Test
    fun readableProviderStillProvidesDisplayName() {
        register(DisplayNameProvider(), NAMED_AUTHORITY)
        val uri = Uri.parse("content://$NAMED_AUTHORITY/document/42")
        assertEquals("季度报告.pdf", ClipboardAdapter.resolveUriFileName(context, uri))
        assertEquals(
            context.getString(R.string.clipboard_entry_file_named, "季度报告.pdf"),
            ClipboardAdapter.compactUriLabel(
                context,
                ClipboardEntry(text = uri.toString(), type = "application/pdf", uriEntry = true)
            )
        )
    }

    @Test
    fun opaqueUriWithoutPathUsesGenericFileLabel() {
        register(DenyingFileProvider(), DENYING_AUTHORITY)
        val entry = ClipboardEntry(
            text = "content://$DENYING_AUTHORITY",
            type = "application/octet-stream",
            uriEntry = true
        )
        assertEquals(
            context.getString(R.string.clipboard_entry_file),
            ClipboardAdapter.compactUriLabel(context, entry)
        )
    }

    class DenyingFileProvider : ContentProvider() {
        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            queryCount++
            throw SecurityException(
                "Permission Denial: opening provider androidx.core.content.FileProvider from " +
                    "ProcessRecord{...} (pid=..., uid=10045) that is not exported from UID 11004"
            )
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ) = 0

        companion object {
            var queryCount = 0
        }
    }

    class DisplayNameProvider : ContentProvider() {
        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME)
            return MatrixCursor(columns).apply { addRow(arrayOf("季度报告.pdf")) }
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ) = 0
    }

    companion object {
        private const val DENYING_AUTHORITY = "com.example.otherapp.fileprovider"
        private const val NAMED_AUTHORITY = "com.example.documents.provider"
    }
}
