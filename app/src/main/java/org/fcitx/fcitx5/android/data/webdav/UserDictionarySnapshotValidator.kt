/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.fcitx.fcitx5.android.data.RimeUserDictionaryFiles

/** Check downloaded metadata before the atomic rename, without buffering dictionary entries. */
internal class UserDictionarySnapshotValidator(fileName: String) {
    private val legacy = fileName.endsWith(RimeUserDictionaryFiles.LEGACY_SNAPSHOT_SUFFIX)
    private val expected = fileName.removeSuffix(
        if (legacy) RimeUserDictionaryFiles.LEGACY_SNAPSHOT_SUFFIX else RimeUserDictionaryFiles.SNAPSHOT_SUFFIX
    )
    private val comment = ByteArrayOutputStream()
    private val metadata = mutableSetOf<String>()
    private var metadataBytes = 0
    private var commentsEnabled = true
    private var lineStart = true
    private var readingComment = false
    private var pendingCarriageReturn = false
    private var records = 0L
    private var declaredCount: String? = null

    fun accept(buffer: ByteArray, count: Int) {
        for (index in 0 until count) {
            val byte = buffer[index].toInt()
            if (byte == 0 || (pendingCarriageReturn && byte != '\n'.code)) invalid()
            pendingCarriageReturn = byte == '\r'.code
            if (pendingCarriageReturn) continue
            if (byte == '\n'.code) {
                if (readingComment) readComment()
                lineStart = true
                readingComment = false
                continue
            }
            if (lineStart) {
                lineStart = false
                readingComment = commentsEnabled && byte == '#'.code
                if (!readingComment) records++
            }
            if (readingComment) {
                if (comment.size() >= MAX_HEADER_BYTES) invalid()
                comment.write(byte)
            }
        }
    }

    private fun readComment() {
        val bytes = comment.size()
        val raw = comment.toByteArray().decodeToString(throwOnInvalidSequence = true)
        comment.reset()
        val line = if (legacy) raw.trimEnd(' ', '\t', '\u000B', '\u000C') else raw
        when {
            line.startsWith("# sync_complete") -> invalid()
            line == "# no comment" -> {
                // Legacy TsvReader treats every subsequent line, even a leading #@, as data.
                if (!legacy || !hasIdentity()) invalid()
                commentsEnabled = false
            }
            line.startsWith("#@") -> {
                // Bound the set of metadata keys even when a server sends many small lines.
                metadataBytes += bytes
                if (metadataBytes > MAX_HEADER_BYTES) invalid()
                readMetadata(line)
            }
        }
    }

    private fun readMetadata(line: String) {
        val tab = line.indexOf('\t')
        if (records > 0 || tab < 3 || tab != line.lastIndexOf('\t')) invalid()
        val key = line.substring(2, tab)
        val value = line.substring(tab + 1)
        if (!metadata.add(key) || '\r' in value) invalid()
        if (!legacy && (key == "/file_name" || !EVO_KEY.matches(key))) invalid()
        when (key) {
            "/db_name" -> {
                // UserDbHelper::GetDbName strips the last .userdb[.*] suffix on old snapshots.
                val name = if (legacy) value.substringBeforeLast(".userdb") else value
                if (name != expected || !RimeUserDictionaryFiles.validSyncId(value)) invalid()
            }
            "/db_type" -> if (value != "userdb") invalid()
            "/record_count" -> {
                if (value.length !in 1..20 || value.any { it !in '0'..'9' }) invalid()
                declaredCount = value
            }
        }
    }

    private fun hasIdentity() = "/db_name" in metadata && "/db_type" in metadata

    fun finish() {
        if (readingComment) readComment()
        if (!hasIdentity()) invalid()
        if ((!legacy || declaredCount != null) && declaredCount != records.toString()) invalid()
    }

    private fun invalid(): Nothing = throw IOException("用户词典快照格式或词典名与文件名不符")

    private companion object {
        const val MAX_HEADER_BYTES = 256 * 1024
        val EVO_KEY = Regex("/[a-z0-9_/]{0,128}")
    }
}
