/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RimeResourceCatalogCacheTest {
    private val key = RimeResourceCatalogCache.Key("default", File("/user"), File("/shared"), 1)

    @Test fun warmupAndPageShareTheSameLoad() = runBlocking<Unit> {
        val cache = RimeResourceCatalogCache()
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var loads = 0
        val warmup = async {
            cache.read(key) {
                loads++
                started.complete(Unit)
                finish.await()
                "catalog"
            }
        }
        started.await()
        val page = async(start = CoroutineStart.UNDISPATCHED) {
            cache.read(key) { error("Duplicate YAML scan") }
        }
        finish.complete(Unit)
        assertEquals("catalog", warmup.await())
        assertEquals("catalog", page.await())
        assertEquals(1, loads)
    }

    @Test fun revisionProfileAndExplicitRefreshInvalidateTheCatalog() = runBlocking<Unit> {
        val cache = RimeResourceCatalogCache()
        assertEquals("first", cache.read(key) { "first" })
        assertEquals("first", cache.read(key) { error("Unexpected reread") })
        val deployed = key.copy(revision = 2)
        assertEquals("deployed", cache.read(deployed) { "deployed" })
        val profile = deployed.copy(profile = "other", user = File("/other"))
        assertEquals("other", cache.read(profile) { "other" })
        assertEquals("refreshed", cache.read(profile, refresh = true) { "refreshed" })
        assertEquals("refreshed", cache.read(profile) { error("Unexpected reread") })
    }

    @Test fun failedAndCancelledLoadsAreNotCached() = runBlocking<Unit> {
        val cache = RimeResourceCatalogCache()
        assertTrue(runCatching { cache.read(key) { error("Invalid catalog") } }.isFailure)
        val wait = CompletableDeferred<String>()
        val job = async(start = CoroutineStart.UNDISPATCHED) {
            cache.read(key) { wait.await() }
        }
        job.cancelAndJoin()
        assertEquals("recovered", cache.read(key) { "recovered" })
    }

    @Test fun cancelledSynchronousResultCannotOverwriteTheCatalog() = runBlocking<Unit> {
        val cache = RimeResourceCatalogCache()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = async(start = CoroutineStart.UNDISPATCHED) {
            cache.read(key) {
                entered.complete(Unit)
                // Model a blocking parser that returns a value despite cancellation.
                withContext(NonCancellable) { release.await() }
                "obsolete"
            }
        }
        entered.await()
        old.cancel()
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            // Even a read of the old key must not receive the cancelled value.
            cache.read(key) { "current" }
        }
        release.complete(Unit)
        old.join()
        assertTrue(old.isCancelled)
        assertEquals("current", next.await())
        assertEquals("current", cache.read(key) { error("Duplicate load") })
        assertEquals("next generation", cache.read(key.copy(revision = 2)) { "next generation" })
    }

}
