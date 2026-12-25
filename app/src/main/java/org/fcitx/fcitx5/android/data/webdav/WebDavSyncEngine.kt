/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.data.RimeUserDictionaryFiles
import org.fcitx.fcitx5.android.utils.FilePathGuard
import java.io.File

/**
 * Mirrors user dictionary snapshots under the Rime `sync` directory against a WebDAV collection.
 *
 * Both directions are supported: files that only exist on one side are copied over, files that
 * changed on one side since the last sync are copied over, and files that changed on both sides
 * ("conflict") are resolved by modification time — the newer copy wins, the path is reported so
 * the user knows it happened.
 *
 * Deletions are never propagated: a file missing on one side is treated as "copy it back", which
 * matches how Rime's per-dictionary `.userdb.tsv` snapshots are meant to accumulate.
 */
class WebDavSyncEngine(
    private val config: WebDavConfig,
    private val localDir: File,
    private val stateStore: WebDavSyncStateStore,
    private val client: WebDavClient = WebDavClient(config)
) {
    data class Outcome(
        val uploaded: Int,
        val downloaded: Int,
        val conflicts: List<String>,
        val failures: List<String>,
        val unchanged: Int = 0
    ) {
        val total: Int get() = uploaded + downloaded
    }

    suspend fun run(
        onProgress: (done: Int, total: Int, path: String) -> Unit = { _, _, _ -> }
    ): Outcome = withContext(Dispatchers.IO) {
        check(localDir.isDirectory) { "local sync directory does not exist" }

        val local = RimeUserDictionaryFiles.syncSnapshots(localDir)
            .associate { file ->
                file.relativeTo(localDir).invariantSeparatorsPath to LocalSnapshot(
                    file.length(),
                    file.lastModified(),
                    sha256Of(file)
                )
            }
        val remote = client.listSnapshots()
            .associate { entry -> entry.path to RemoteSnapshot(entry.size, entry.lastModified, entry.etag) }

        val previousState = stateStore.load()
        val records = previousState.files.filterKeys(RimeUserDictionaryFiles::isSyncSnapshotPath).toMutableMap()
        var pendingMerge = previousState.pendingMerge
        // Rime rewrites the same snapshots with a fresh mtime on every dictionary sync; keep the
        // recorded metadata current for files whose content is unchanged so the fallback path
        // stays accurate, and report how many files were skipped for that reason.
        var unchanged = 0
        local.forEach { (path, snapshot) ->
            val record = records[path] ?: return@forEach
            if (snapshot.sha256 != null && record.localSha256 == snapshot.sha256) {
                records[path] = record.copy(
                    localSize = snapshot.size,
                    localModified = snapshot.lastModified
                )
                unchanged++
            }
        }
        val plan = WebDavSyncPlanner.plan(local, remote, records)
        var uploaded = 0
        var downloaded = 0
        val conflicts = mutableListOf<String>()
        val failures = mutableListOf<String>()

        plan.forEachIndexed { index, item ->
            val path = item.path
            try {
                when (item.action) {
                    SyncAction.UPLOAD, SyncAction.CONFLICT_UPLOAD -> {
                        if (item.action == SyncAction.CONFLICT_UPLOAD) conflicts.add(path)
                        val localFile = resolveLocalPath(path)
                        client.ensureDirectory(path.substringBeforeLast('/', ""))
                        val observedRemote = remote[path]
                        val precondition = if (observedRemote == null) {
                            UploadPrecondition(requireMissing = true)
                        } else {
                            UploadPrecondition(
                                expectedEtag = observedRemote.etag,
                                expectedLastModified = observedRemote.lastModified
                            )
                        }
                        client.upload(localFile, path, precondition)
                        val stat = client.stat(path)
                        records[path] = SyncRecord(
                            localSize = localFile.length(),
                            localModified = localFile.lastModified(),
                            remoteEtag = stat?.etag,
                            remoteModified = stat?.lastModified ?: 0L,
                            localSha256 = local[path]?.sha256 ?: sha256Of(localFile)
                        )
                        uploaded++
                    }

                    SyncAction.DOWNLOAD, SyncAction.CONFLICT_DOWNLOAD -> {
                        if (item.action == SyncAction.CONFLICT_DOWNLOAD) conflicts.add(path)
                        val target = resolveLocalPath(path)
                        client.download(path, target, localDir)
                        val entry = remote[path]
                        if (entry != null && entry.lastModified > 0) {
                            target.setLastModified(entry.lastModified)
                        }
                        records[path] = SyncRecord(
                            localSize = target.length(),
                            localModified = target.lastModified(),
                            remoteEtag = entry?.etag,
                            remoteModified = entry?.lastModified ?: 0L,
                            localSha256 = sha256Of(target)
                        )
                        downloaded++
                        pendingMerge = true
                    }
                }
            } catch (e: CancellationException) {
                stateStore.save(WebDavSyncState(files = records, pendingMerge = pendingMerge))
                throw e
            } catch (e: Exception) {
                failures.add("$path: ${e.message ?: e.javaClass.simpleName}")
            }
            onProgress(index + 1, plan.size, path)
        }

        stateStore.save(WebDavSyncState(files = records, pendingMerge = pendingMerge))
        Outcome(uploaded, downloaded, conflicts, failures, unchanged)
    }

    /** Resolve an item beneath the mirror root, rejecting traversal and symlink escapes. */
    private fun resolveLocalPath(path: String): File {
        require(RimeUserDictionaryFiles.isSyncSnapshotPath(path)) { "Invalid user dictionary snapshot path" }
        return FilePathGuard.resolveWritePath(File(localDir, path), localDir)
    }

    private fun sha256Of(file: File): String? = runCatching {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}
