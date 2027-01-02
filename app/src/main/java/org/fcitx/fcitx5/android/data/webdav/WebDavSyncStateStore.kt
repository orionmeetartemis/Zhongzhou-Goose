/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import org.fcitx.fcitx5.android.utils.FileUtil

@Serializable
data class WebDavSyncState(
    val version: Int = 1,
    val files: Map<String, SyncRecord> = emptyMap(),
    val pendingMerge: Boolean = false
)

/** Persists what was synced last time, so the next run can tell "changed here" from "changed there". */
class WebDavSyncStateStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): WebDavSyncState {
        val parent = file.absoluteFile.parentFile
            ?: throw IOException("WebDAV sync history has no parent directory")
        if (!parent.isDirectory || !parent.canRead()) {
            throw IOException("WebDAV sync history directory is unavailable")
        }
        val entries = parent.list()
            ?: throw IOException("WebDAV sync history directory cannot be read")
        if (file.name !in entries) return WebDavSyncState()
        if (!file.isFile || !file.canRead()) {
            throw IOException("WebDAV sync history file cannot be read")
        }

        val text = try {
            file.readText(StandardCharsets.UTF_8)
        } catch (e: IOException) {
            throw IOException("WebDAV sync history file cannot be read", e)
        }
        return try {
            json.decodeFromString(WebDavSyncState.serializer(), text)
        } catch (e: SerializationException) {
            throw IOException("WebDAV sync history file is invalid", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("WebDAV sync history file is invalid", e)
        }
    }

    fun save(state: WebDavSyncState) {
        val text = json.encodeToString(WebDavSyncState.serializer(), state)
        val parent = file.absoluteFile.parentFile
        FileUtil.writeAtomically(file, parent) { output ->
            output.write(text.toByteArray(StandardCharsets.UTF_8))
        }
    }

    fun markMerged() {
        val current = load()
        if (current.pendingMerge) save(current.copy(pendingMerge = false))
    }

    companion object {
        // A remote-only history cannot prove which local profile wrote the last snapshot.
        // Re-establish that baseline after Rime's initial sync instead of trusting it on upgrade.
        fun fileForTarget(directory: File, config: WebDavConfig, target: WebDavRimeSync.Target): File {
            val identity = listOf(
                config.normalizedBaseUrl,
                config.normalizedRemoteDir,
                config.username.trim(),
                target.root.canonicalPath,
                target.syncId
            ).joinToString("\u0000")
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(identity.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return File(directory, "webdav-sync-state-$digest.json")
        }
    }
}
