/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** A single immutable catalog for the current engine configuration. Both the settings
 * warmup and the resource page use it; callers revalidate the workspace on the owner. */
internal class RimeResourceCatalogCache {
    data class Key(val profile: String, val user: File, val shared: File, val revision: Long)

    private val mutex = Mutex()
    private var entry: Pair<Key, String>? = null

    suspend fun read(key: Key, refresh: Boolean = false, load: suspend () -> String): String =
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            if (!refresh) entry?.takeIf { it.first == key }?.let { return@withLock it.second }
            // A synchronous parser can return normally after its job was cancelled.
            // Do not publish that obsolete result; release the mutex for the new generation.
            val result = load()
            currentCoroutineContext().ensureActive()
            entry = key to result
            result
        }
}
