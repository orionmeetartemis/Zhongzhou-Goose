/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.serialization.Serializable

/** What we know about a file as of the last successful sync. */
@Serializable
data class SyncRecord(
    val localSize: Long,
    val localModified: Long,
    val remoteEtag: String? = null,
    val remoteModified: Long = 0L,
    /** SHA-256 of the local content at the last sync; `null` for records written by older builds. */
    val localSha256: String? = null,
    /** Older records and servers that omit getcontentlength have no size observation. */
    val remoteSize: Long? = null
)

data class LocalSnapshot(
    val size: Long,
    val lastModified: Long,
    /** SHA-256 of the local content, `null` when it could not be read. */
    val sha256: String? = null
)

data class RemoteSnapshot(val size: Long, val lastModified: Long, val etag: String?)

// If-Match requires one strong entity-tag, not a list of tags or a weak validator.
internal fun isStrongEtag(tag: String?): Boolean =
    tag != null && tag.length >= 2 && tag.first() == '"' && tag.last() == '"' &&
        (1 until tag.lastIndex).all { tag[it] == '!' || tag[it] in '#'..'~' || tag[it].code in 128..255 }

enum class SyncAction {
    /** Remote metadata cannot decide this transfer. Compare the actual bytes with the baseline. */
    VERIFY,

    /** Local file is newer than the last sync, remote did not change: push it. */
    UPLOAD,

    /** Remote file is newer than the last sync, local did not change: pull it. */
    DOWNLOAD,

    /** Both sides changed; local modification time is newer (or equal): push it. */
    CONFLICT_UPLOAD,

    /** Both sides changed; remote modification time is newer: pull it. */
    CONFLICT_DOWNLOAD
}

data class SyncPlanItem(val path: String, val action: SyncAction)

/**
 * Three-way merge between the local `sync` directory, the remote collection and the record of
 * the last successful sync. Pure so it can be unit tested without Android.
 *
 * Local changes are decided by content hash when both sides know it: Rime rewrites its
 * `*.userdb.tsv` and `*.userdb.txt` snapshots on every `sync_user_data`, which bumps the mtime even when nothing
 * was typed. Hashing keeps that from turning into a pointless upload on every run.
 */
object WebDavSyncPlanner {
    fun plan(
        local: Map<String, LocalSnapshot>,
        remote: Map<String, RemoteSnapshot>,
        synced: Map<String, SyncRecord>
    ): List<SyncPlanItem> {
        val paths = (local.keys + remote.keys).sorted()
        val items = mutableListOf<SyncPlanItem>()
        paths.forEach { path ->
            val localFile = local[path]
            val remoteFile = remote[path]
            val record = synced[path]
            val action = when {
                localFile != null && remoteFile != null -> {
                    val localChanged = when {
                        record == null -> true
                        localFile.sha256 != null && record.localSha256 != null ->
                            localFile.sha256 != record.localSha256

                        else -> localFile.size != record.localSize ||
                            localFile.lastModified != record.localModified
                    }
                    val remoteChanged = record == null ||
                        remoteFile.etag != record.remoteEtag ||
                        remoteFile.lastModified != record.remoteModified ||
                        (remoteFile.size >= 0 && remoteFile.size != (record.remoteSize ?: record.localSize))
                    val strong = isStrongEtag(remoteFile.etag)
                    when {
                        // Size or a weak tag alone can hide a same-length replacement. Also
                        // verify before relying on a second-resolution timestamp for a PUT.
                        !strong && remoteFile.lastModified <= 0 -> SyncAction.VERIFY
                        !strong && localChanged && !remoteChanged -> SyncAction.VERIFY
                        // An absent timestamp doesn't mean that the remote copy is older.
                        localChanged && remoteChanged && remoteFile.lastModified <= 0 -> SyncAction.VERIFY
                        localChanged && remoteChanged ->
                            if (localFile.lastModified >= remoteFile.lastModified) {
                                SyncAction.CONFLICT_UPLOAD
                            } else {
                                SyncAction.CONFLICT_DOWNLOAD
                            }

                        localChanged -> SyncAction.UPLOAD
                        remoteChanged -> SyncAction.DOWNLOAD
                        else -> null
                    }
                }

                localFile != null -> SyncAction.UPLOAD
                remoteFile != null -> SyncAction.DOWNLOAD
                else -> null
            }
            if (action != null) items.add(SyncPlanItem(path, action))
        }
        return items
    }
}
