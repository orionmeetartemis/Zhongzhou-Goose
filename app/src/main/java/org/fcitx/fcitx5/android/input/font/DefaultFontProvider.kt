/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 */
package org.fcitx.fcitx5.android.input.font

import android.graphics.Typeface
import android.os.Process
import android.os.SystemClock
import android.util.Log
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.config.DefaultConfigProvider
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.utils.LogTag
import org.fcitx.fcitx5.android.utils.Logx
import java.io.File
import java.util.concurrent.Executors

class DefaultFontProvider : FontProviderApi {
    private companion object {
        const val CONFIG_READ_RETRY_DELAY_MS = 1_000L
        const val MAX_CONFIG_READ_RETRIES = 5
        const val MAX_FONT_FILE_RETRIES = 3
    }

    private data class FontConfig(
        val paths: Map<String, List<String>>,
        val fontsDir: File,
        val profileDir: File
    )

    @Volatile
    private var cachedFontConfig: FontConfig? = null
    @Volatile
    private var fontConfigRead = false
    private var nextFontConfigReadAt = 0L

    // In-place config edits keep the current data until the next successful load.
    // A selection change instead replaces the entire set before any theme listeners run.
    @Volatile
    private var servedFontTypefaceMap: MutableMap<String, Typeface?> = mutableMapOf()
    // Reused views may pass their previously applied custom face as `current` after a switch.
    // Weak keys avoid keeping old font files mapped once those views are gone.
    private val previouslyServed = java.util.WeakHashMap<Typeface, Unit>()
    private val cachedTypefaceByPaths = mutableMapOf<List<String>, Typeface?>()
    private val retryableFontKeys = mutableMapOf<String, Int>()
    private var configReadRetriesLeft = MAX_CONFIG_READ_RETRIES
    @Volatile
    private var cachedFontSizeMap: MutableMap<String, Float>? = null
    private var loadingGeneration: Long? = null
    @Volatile private var cacheGeneration = 0L

    // Revision of the served font data: **typefaces and sizes**. It only changes when the
    // served content actually changes (a publish with different content, e.g. after a fontset
    // edit or when a previously missing font file becomes available), so consumers can refresh
    // exactly once per real change instead of on every preload retry tick. A size-only edit
    // never changes the typeface map, so the publish step compares the size map as well;
    // otherwise a size change would be invisible to every revision-gated consumer.
    @Volatile
    private var fontGeneration = 0L
    private val preloadCallbacks = mutableListOf<(MutableMap<String, Typeface?>) -> Unit>()
    // One background worker reused across preloads; fontset edits and retry ticks can
    // otherwise spawn several short-lived threads in a row.
    private val preloadExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "FcitxFontPreload").apply { isDaemon = true }
    }

    override val fontDataVersion: Long
        get() = fontGeneration

    override fun clearCache() {
        synchronized(this) {
            cacheGeneration++
            cachedFontConfig = null
            fontConfigRead = false
            nextFontConfigReadAt = 0L
            cachedTypefaceByPaths.clear()
            retryableFontKeys.clear()
            configReadRetriesLeft = MAX_CONFIG_READ_RETRIES
            // servedFontTypefaceMap and cachedFontSizeMap are intentionally kept: they
            // keep serving the previous custom fonts until the reload publishes their
            // replacement, so a fontset change never renders the system default font as
            // an intermediate state. The in-flight worker observes the generation change
            // before publishing.
        }
    }

    /** FontSets already resolved this profile. Never merge with the previous role maps. */
    internal fun applySelection(snapshot: FontSets.Snapshot) {
        val callbacks = synchronized(this) {
            clearCache()
            loadingGeneration = null
            val faces = mutableMapOf<String, Typeface?>().apply { putAll(snapshot.typefaces) }
            val sizes = snapshot.config.sizes.mapKeysTo(mutableMapOf()) { (key, _) -> "${key}_size" }
            publishLocked(faces, sizes)
            fontConfigRead = true
            preloadCallbacks.toList().also { preloadCallbacks.clear() } to faces.toMutableMap()
        }
        callbacks.first.forEach { it(callbacks.second) }
    }

    private fun publishLocked(fresh: MutableMap<String, Typeface?>, freshSizes: MutableMap<String, Float>) {
        val fontsChanged = servedFontTypefaceMap != fresh
        val sizesChanged = cachedFontSizeMap.orEmpty() != freshSizes
        if (cachedFontSizeMap == null || sizesChanged) cachedFontSizeMap = freshSizes
        if (fontsChanged || sizesChanged) {
            // Swap before bumping the revision: a reader that sees the
            // new revision must never be able to rebuild rows from the
            // previous data and cache them under the new revision.
            if (fontsChanged) {
                servedFontTypefaceMap.values.forEach { if (it != null) previouslyServed[it] = Unit }
                fresh.values.forEach { if (it != null) previouslyServed.remove(it) }
                servedFontTypefaceMap = fresh
            }
            fontGeneration++
        }
    }

    /** Preload fonts asynchronously without blocking view creation. */
    fun preloadFontsAsync(onComplete: ((MutableMap<String, Typeface?>) -> Unit)? = null) {
        var settledSnapshot: MutableMap<String, Typeface?>? = null
        val generationOrNull: Long? = synchronized(this) {
            if (loadingGeneration != null) {
                onComplete?.let(preloadCallbacks::add)
                null
            } else if (SystemClock.elapsedRealtime() < nextFontConfigReadAt) {
                null
            } else if (fontConfigRead && retryableFontKeys.isEmpty()) {
                // Already settled: hand the current map to the caller synchronously so a
                // refresh requester never waits on a load that will never start. The
                // callback is invoked outside the lock below.
                settledSnapshot = servedFontTypefaceMap.toMutableMap()
                null
            } else {
                onComplete?.let(preloadCallbacks::add)
                loadingGeneration = cacheGeneration
                cacheGeneration
            }
        }
        val generation = generationOrNull ?: run {
            settledSnapshot?.let { snapshot -> onComplete?.invoke(snapshot) }
            return
        }

        preloadExecutor.execute {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            val startedAt = SystemClock.elapsedRealtime()
            try {
                val (activeGeneration, read) = fontConfigSnapshot()
                if (activeGeneration != generation) return@execute
                val config = read.getOrNull()
                val keys = config?.paths?.keys?.filterNot { it.endsWith("_size") }.orEmpty()
                // Sizes are resolved here but only published together with the typefaces
                // below: a reader that observes the new revision must never see the new
                // typefaces with the previous sizes (or a size that no revision accounts for).
                val freshSizes = config?.let(::resolveFontSizes) ?: mutableMapOf()
                // Build the replacement map in isolation; the currently served map stays
                // untouched so concurrent view creation keeps seeing the old fonts.
                val fresh = mutableMapOf<String, Typeface?>()
                config?.let { fontConfig ->
                    keys.forEach { key ->
                        // clearCache() during a load must stop the remaining file I/O:
                        // the publish step below would discard the result anyway.
                        if (cacheGeneration != activeGeneration) return@execute
                        loadTypeface(key, fontConfig, activeGeneration, fresh)
                    }
                }
                val published: Pair<List<(MutableMap<String, Typeface?>) -> Unit>, MutableMap<String, Typeface?>>? =
                    synchronized(this) {
                        if (cacheGeneration != generation) {
                            null
                        } else {
                            // A missing fontset.json is a valid empty default set. Publish BOTH
                            // empty maps on a switch to it. Only an actual read/decode failure
                            // retains the previously served data while retries are pending.
                            if (read.isSuccess) {
                                publishLocked(fresh, freshSizes)
                            }
                            // Settle before handing off callbacks. A late subscriber now
                            // sees the settled map rather than waiting for a nonexistent load.
                            loadingGeneration = null
                            preloadCallbacks.toList().also { preloadCallbacks.clear() } to
                                servedFontTypefaceMap.toMutableMap()
                        }
                    }
                if (published != null) {
                    val (callbacks, fonts) = published
                    Logx.i(LogTag.ColdStart,
                        "font preload keys=${keys.size} duration=${SystemClock.elapsedRealtime() - startedAt}ms"
                    )
                    callbacks.forEach { it(fonts) }
                }
            } finally {
                val retry = synchronized(this) {
                    if (loadingGeneration == generation) {
                        loadingGeneration = null
                        cacheGeneration != generation
                    } else false
                }
                if (retry) preloadFontsAsync()
            }
        }
    }

    override val fontTypefaceMap: MutableMap<String, Typeface?>
        get() {
            requestPreloadIfNeeded()
            return synchronized(this) { servedFontTypefaceMap.toMutableMap() }
        }

    override fun resolveTypeface(key: String, current: Typeface?): Typeface {
        val fallback = synchronized(this) {
            servedFontTypefaceMap[key]?.let { return it }
            servedFontTypefaceMap["font"]?.let { return it }
            current?.takeUnless { previouslyServed.containsKey(it) } ?: Typeface.DEFAULT
        }
        requestPreloadIfNeeded()
        return fallback
    }

    private fun requestPreloadIfNeeded() {
        val needsPreload = synchronized(this) {
            (!fontConfigRead || retryableFontKeys.isNotEmpty()) &&
                loadingGeneration == null && SystemClock.elapsedRealtime() >= nextFontConfigReadAt
        }
        if (needsPreload) preloadFontsAsync()
    }

    private fun fontConfigSnapshot(): Pair<Long, Result<FontConfig?>> {
        val generation = synchronized(this) {
            cachedFontConfig?.let { return cacheGeneration to Result.success(it) }
            cacheGeneration
        }
        val loaded = readFontConfig()
        return synchronized(this) {
            if (cacheGeneration != generation) {
                cacheGeneration to Result.success(null)
            } else {
                if (loaded.isSuccess) {
                    cachedFontConfig = loaded.getOrNull()
                    fontConfigRead = true
                    nextFontConfigReadAt = 0L
                } else if (configReadRetriesLeft > 0) {
                    // The file exists but could not be read (transient I/O or decode
                    // failure): retry a bounded number of times.
                    configReadRetriesLeft--
                    fontConfigRead = false
                    nextFontConfigReadAt = SystemClock.elapsedRealtime() + CONFIG_READ_RETRY_DELAY_MS
                } else {
                    // Give up until the next clearCache() instead of retrying forever.
                    fontConfigRead = true
                    nextFontConfigReadAt = 0L
                }
                generation to loaded
            }
        }
    }

    private fun readFontConfig(): Result<FontConfig?> =
        ConfigProviders.readFontsetPathMapSnapshot().mapCatching { snapshot ->
            if (snapshot == null) return@mapCatching null
            val sourceDir = requireNotNull(snapshot.file?.parentFile)
            // Named sets and theme-bound profiles keep their JSON in subdirectories, while
            // imported font files remain in the shared app-owned fonts directory.
            val fontsDir = if (ConfigProviders.provider === DefaultConfigProvider) {
                UserConfigFiles.fontsDir() ?: sourceDir
            } else {
                sourceDir
            }
            FontConfig(snapshot.value, fontsDir, sourceDir)
        }

    private fun loadTypeface(
        key: String,
        config: FontConfig,
        generation: Long,
        target: MutableMap<String, Typeface?>
    ): Typeface? {
        val configuredPaths = config.paths[key].orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val validPaths = configuredPaths
            .map { File(config.profileDir, it).takeIf(File::isFile) ?: File(config.fontsDir, it) }
            .filter(File::exists)
            .map(File::getAbsolutePath)

        if (configuredPaths.isNotEmpty() && validPaths.isEmpty()) {
            synchronized(this) {
                if (cacheGeneration == generation) {
                    val retriesLeft = retryableFontKeys[key] ?: MAX_FONT_FILE_RETRIES
                    if (retriesLeft > 0) {
                        retryableFontKeys[key] = retriesLeft - 1
                        nextFontConfigReadAt = SystemClock.elapsedRealtime() + CONFIG_READ_RETRY_DELAY_MS
                    } else {
                        // Give up on this key until the next clearCache(); a missing
                        // custom font file is not transient enough to poll forever.
                        retryableFontKeys.remove(key)
                    }
                }
            }
            return null
        }

        synchronized(this) {
            if (cacheGeneration != generation) return null
            if (target.containsKey(key)) return target[key]
            if (cachedTypefaceByPaths.containsKey(validPaths)) {
                val cached = cachedTypefaceByPaths[validPaths]
                target[key] = cached
                return cached
            }
        }

        val startedAt = SystemClock.elapsedRealtime()
        val loaded = runCatching {
            when {
                validPaths.isEmpty() -> null
                validPaths.size == 1 || android.os.Build.VERSION.SDK_INT < 29 ->
                    Typeface.createFromFile(validPaths.first())
                else -> buildCustomFallbackTypeface(validPaths)
            }
        }.getOrNull()

        synchronized(this) {
            if (cacheGeneration != generation) return null
            cachedTypefaceByPaths[validPaths] = loaded
            target[key] = loaded
            retryableFontKeys.remove(key)
            if (retryableFontKeys.isEmpty()) nextFontConfigReadAt = 0L
        }
        if (validPaths.isNotEmpty()) {
            Logx.i(LogTag.ColdStart,
                "font key=$key files=${validPaths.size} loaded=${loaded != null} " +
                    "duration=${SystemClock.elapsedRealtime() - startedAt}ms"
            )
        }
        return loaded
    }

    @androidx.annotation.RequiresApi(29)
    private fun buildCustomFallbackTypeface(
        validPaths: List<String>
    ): Typeface {
        val firstFamily = android.graphics.fonts.FontFamily.Builder(
            android.graphics.fonts.Font.Builder(File(validPaths[0])).build()
        ).build()
        val builder = android.graphics.Typeface.CustomFallbackBuilder(firstFamily)
        for (i in 1 until validPaths.size) {
            val family = android.graphics.fonts.FontFamily.Builder(
                android.graphics.fonts.Font.Builder(File(validPaths[i])).build()
            ).build()
            builder.addCustomFallback(family)
        }
        return builder.build()
    }

    override val fontSizeMap: MutableMap<String, Float>
        get() {
            cachedFontSizeMap?.let { return it }
            requestPreloadIfNeeded()
            return mutableMapOf()
        }

    /**
     * Parse the configured font sizes out of a resolved config.
     *
     * Resolution is kept separate from publication: the worker resolves sizes up front and
     * hands them to the publish block, which swaps them in together with the typefaces and
     * bumps the revision. Assigning here would let the new sizes become visible under the
     * previous revision, and a reader that cached that combination would never be told to
     * rebuild once the revision finally moved.
     *
     * A config that could not be resolved yields an empty map; the caller must keep the
     * previous size map in that case, because an empty map would make every size fall back
     * to its default until the next successful reload.
     */
    private fun resolveFontSizes(config: FontConfig): MutableMap<String, Float> =
        config.paths
            .filterKeys { it.endsWith("_size") }
            .mapValues { (_, values) ->
                FontProviders.parseConfiguredSize(values.firstOrNull())
            }
            .filterValues { it != null }
            .mapValues { it.value!! }
            .toMutableMap()
}
