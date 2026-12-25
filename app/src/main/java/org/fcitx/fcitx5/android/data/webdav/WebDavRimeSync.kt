/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.fcitx.fcitx5.android.core.RimeUserDataSyncDeferred
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import timber.log.Timber

/**
 * Runs the Rime user-dictionary sync (the engine's own "同步用户词典" action) before mirroring the
 * actual Rime sync directory, so a device that never synced its dictionaries still produces the files the
 * WebDAV mirror is supposed to upload.
 *
 * The engine does the work through [FcitxDaemon] and supplies its active sync root. Failures are
 * logged and reported as unavailable; callers must not guess a default path.
 */
object WebDavRimeSync {
    private const val CLIENT_PREFIX = "webdav-rime-sync"
    private const val TIMEOUT_MS = 120_000L

    /** Release the engine connection after the snapshot, but protect the files through mirroring. */
    suspend fun <T> withSyncDirectory(mirror: suspend (File?) -> T): T =
        withSyncDirectory(whenIdle = false, mirror = mirror)

    suspend fun <T> withSyncDirectory(whenIdle: Boolean, mirror: suspend (File?) -> T): T {
        val clientName = "$CLIENT_PREFIX-${UUID.randomUUID()}"
        val (connection, lease) = FcitxDaemon.connectForControlPlane(clientName)
        return lease.use {
            val directory = try {
                syncUserData(connection, whenIdle)
            } finally {
                runCatching { FcitxDaemon.disconnect(clientName) }
            }
            mirror(directory)
        }
    }

    /** Keep one control-plane lease and engine connection through mirroring and the post-download merge. */
    suspend fun <T> withSyncSession(
        whenIdle: Boolean,
        mirror: suspend (File?, synchronizeAgain: suspend (Boolean) -> File?) -> T
    ): T {
        val clientName = "$CLIENT_PREFIX-${UUID.randomUUID()}"
        val (connection, lease) = FcitxDaemon.connectForControlPlane(clientName)
        return lease.use {
            try {
                val directory = syncUserData(connection, whenIdle)
                mirror(directory) { waitForInputToFinish ->
                    syncUserData(connection, waitForInputToFinish)
                }
            } finally {
                runCatching { FcitxDaemon.disconnect(clientName) }
            }
        }
    }

    suspend fun syncUserData(whenIdle: Boolean): File? {
        val clientName = "$CLIENT_PREFIX-${UUID.randomUUID()}"
        val (connection, lease) = FcitxDaemon.connectForControlPlane(clientName)
        return lease.use {
            try { syncUserData(connection, whenIdle) }
            finally { runCatching { FcitxDaemon.disconnect(clientName) } }
        }
    }

    private suspend fun syncUserData(connection: FcitxConnection, whenIdle: Boolean): File? {
        return try {
            val directory = withTimeoutOrNull(TIMEOUT_MS) {
                connection.runOnReady { synchronizeUserDataAndGetDirectory(whenIdle) }
            }
            if (directory.isNullOrBlank()) {
                Timber.w("Rime user dictionary sync timed out")
            }
            directory?.takeIf { it.isNotBlank() }?.let { File(it).absoluteFile }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RimeUserDataSyncDeferred) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Rime user dictionary sync failed")
            null
        }
    }

    suspend fun currentSyncDirectory(): File? {
        val clientName = "$CLIENT_PREFIX-${UUID.randomUUID()}"
        val connection = try {
            FcitxDaemon.connect(clientName)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return try {
            withTimeoutOrNull(TIMEOUT_MS) {
                connection.runOnReady { userDataSyncDirectory() }
            }?.takeIf { it.isNotBlank() }?.let { File(it).absoluteFile }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Reading Rime sync directory failed")
            null
        } finally {
            runCatching { FcitxDaemon.disconnect(clientName) }
        }
    }
}
