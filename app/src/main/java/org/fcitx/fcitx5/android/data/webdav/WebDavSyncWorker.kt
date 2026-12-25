/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.RimeUserDataSyncDeferred
import timber.log.Timber

/**
 * WebDAV sync run by [WebDavSyncScheduler], either as the periodic background job or as a manual
 * one-shot that keeps running after the settings page is closed and shows its progress in a
 * foreground notification.
 */
class WebDavSyncWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    private var lastForegroundUpdate = 0L

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(0, 0, "")

    override suspend fun doWork(): Result = syncMutex.withLock {
        val preferences = WebDavSyncPreferences(applicationContext)
        val manual = inputData.getBoolean(MANUAL, false)
        var retryForInput = false
        try {
            if (manual) {
                runCatching { setForeground(foregroundInfo(0, 0, "")) }
            }
            runSync(preferences, manual)
        } catch (_: RimeUserDataSyncDeferred) {
            retryForInput = true
            Result.retry()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "WebDAV sync failed")
            val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            reportFailure(preferences, manual, message)
        } finally {
            if (!manual && !retryForInput) refreshNextSync(preferences)
        }
    }

    private suspend fun runSync(preferences: WebDavSyncPreferences, manual: Boolean): Result =
        coroutineScope {
            val context = applicationContext
            val config = preferences.load()
            if (config == null || !config.isValid()) {
                return@coroutineScope reportFailure(
                    preferences,
                    manual,
                    context.getString(R.string.webdav_sync_invalid_url)
                )
            }
            val schedule = preferences.loadSchedule()
            if (!schedule.enabled && !manual) return@coroutineScope Result.success()

            // Ask Rime for its actual sync root and keep the lease through the mirror and merge.
            runCatching { setProgress(workDataOf(PROGRESS_PHASE to PHASE_RIME)) }
            if (manual) runCatching { setForeground(rimeForegroundInfo()) }
            return@coroutineScope WebDavRimeSync.withSyncSession(
                whenIdle = true
            ) { syncDir, synchronizeAgain ->
                runCatching { setProgress(workDataOf(PROGRESS_PHASE to PHASE_MIRROR)) }
                if (manual) runCatching { setForeground(foregroundInfo(0, 0, "")) }

                if (syncDir == null || (!syncDir.isDirectory && !syncDir.mkdirs()) || !syncDir.isDirectory) {
                    return@withSyncSession reportFailure(
                        preferences,
                        manual,
                        context.getString(R.string.webdav_sync_no_local_dir)
                    )
                }

            // The engine reports progress from a plain callback; the channel serialises the
            // WorkManager calls (which are suspending) onto this coroutine.
            val progress = Channel<Progress>(Channel.CONFLATED)
            val pump = launch {
                for (event in progress) {
                    runCatching {
                        setProgress(
                            workDataOf(
                                PROGRESS_DONE to event.done,
                                PROGRESS_TOTAL to event.total,
                                PROGRESS_ITEM to event.path
                            )
                        )
                    }
                    if (!manual) continue
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastForegroundUpdate < FOREGROUND_UPDATE_INTERVAL_MS && event.done < event.total) {
                        continue
                    }
                    lastForegroundUpdate = now
                    runCatching { setForeground(foregroundInfo(event.done, event.total, event.path)) }
                }
            }

            try {
                val outcome = try {
                    val stateStore = WebDavSyncStateStore(
                        WebDavSyncStateStore.fileForTarget(context.filesDir, config)
                    )
                    val engine = WebDavSyncEngine(
                        config = config,
                        localDir = syncDir,
                        stateStore = stateStore
                    )
                    engine.run { done, total, path -> progress.trySend(Progress(done, total, path)) }
                        .also { outcome ->
                            if (stateStore.load().pendingMerge) {
                                runCatching { setProgress(workDataOf(PROGRESS_PHASE to PHASE_RIME)) }
                                if (manual) runCatching { setForeground(rimeForegroundInfo()) }
                                val mergedDirectory = synchronizeAgain(true)
                                check(mergedDirectory == syncDir) {
                                    context.getString(R.string.webdav_sync_merge_failed)
                                }
                                stateStore.markMerged()
                            }
                        }
                } finally {
                    progress.close()
                    pump.join()
                }
                Timber.d(
                    "WebDAV sync: %d uploaded, %d downloaded, %d conflicts, %d failures",
                    outcome.uploaded, outcome.downloaded, outcome.conflicts.size, outcome.failures.size
                )
                preferences.lastSyncAt = System.currentTimeMillis()
                val nothingToDo = outcome.uploaded == 0 && outcome.downloaded == 0 &&
                    outcome.failures.isEmpty()
                if (manual || preferences.notifyOnResult) {
                    val title: String
                    val text: String
                    if (outcome.failures.isEmpty()) {
                        title = context.getString(R.string.webdav_notify_result_title)
                        text = if (nothingToDo) {
                            context.getString(R.string.webdav_sync_nothing)
                        } else {
                            context.getString(
                                R.string.webdav_notify_result_text,
                                outcome.uploaded,
                                outcome.downloaded
                            )
                        }
                    } else {
                        title = context.getString(R.string.webdav_notify_partial_title)
                        text = context.getString(
                            R.string.webdav_notify_partial_text,
                            outcome.uploaded,
                            outcome.downloaded,
                            outcome.failures.size,
                            outcome.failures.take(MAX_ERROR_ITEMS).joinToString("\n")
                        )
                    }
                    WebDavNotifications.showResult(
                        context,
                        title,
                        text
                    )
                }
                if (outcome.failures.isEmpty()) {
                    Result.success(
                        workDataOf(
                            OUT_UPLOADED to outcome.uploaded,
                            OUT_DOWNLOADED to outcome.downloaded,
                            OUT_CONFLICTS to outcome.conflicts.size,
                            OUT_EMPTY to nothingToDo,
                            OUT_UNCHANGED to outcome.unchanged
                        )
                    )
                } else {
                    Result.failure(
                        workDataOf(
                            OUT_UPLOADED to outcome.uploaded,
                            OUT_DOWNLOADED to outcome.downloaded,
                            OUT_CONFLICTS to outcome.conflicts.size,
                            OUT_FAILED to outcome.failures.size,
                            OUT_ERROR to outcome.failures.take(MAX_ERROR_ITEMS).joinToString("\n")
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: RimeUserDataSyncDeferred) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "WebDAV sync failed")
                val message = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                if (manual || preferences.notifyOnResult) {
                    WebDavNotifications.showResult(
                        context,
                        context.getString(R.string.webdav_notify_failed_title),
                        message
                    )
                }
                Result.failure(workDataOf(OUT_ERROR to message))
                }
            }
        }

    private fun reportFailure(preferences: WebDavSyncPreferences, manual: Boolean, message: String): Result {
        if (manual || preferences.notifyOnResult) {
            WebDavNotifications.showResult(
                applicationContext,
                applicationContext.getString(R.string.webdav_notify_failed_title),
                message
            )
        }
        return Result.failure(workDataOf(OUT_ERROR to message))
    }

    private fun foregroundInfo(done: Int, total: Int, item: String): ForegroundInfo =
        wrapForeground(WebDavNotifications.progress(applicationContext, done, total, item))

    private fun rimeForegroundInfo(): ForegroundInfo =
        wrapForeground(
            WebDavNotifications.phase(
                applicationContext,
                applicationContext.getString(R.string.webdav_sync_rime_sync)
            )
        )

    private fun wrapForeground(notification: android.app.Notification): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                WebDavNotifications.PROGRESS_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(WebDavNotifications.PROGRESS_NOTIFICATION_ID, notification)
        }

    /** After a run the periodic job is due again one period later. */
    private fun refreshNextSync(preferences: WebDavSyncPreferences) {
        val schedule = preferences.loadSchedule()
        if (!schedule.enabled) {
            preferences.nextSyncAt = 0L
            return
        }
        val now = System.currentTimeMillis()
        preferences.nextSyncAt = if (schedule.mode == WebDavSchedule.Mode.DAILY) {
            now + WebDavSchedule.dailyInitialDelayMillis(
                now, schedule.hour, schedule.minute, TimeZone.getDefault()
            )
        } else {
            now + schedule.normalizedIntervalMinutes.toLong() * 60_000L
        }
    }

    private data class Progress(val done: Int, val total: Int, val path: String)

    companion object {
        const val MANUAL = "manual"
        const val PROGRESS_DONE = "done"
        const val PROGRESS_TOTAL = "total"
        const val PROGRESS_ITEM = "item"
        const val PROGRESS_PHASE = "phase"
        const val PHASE_RIME = "rime"
        const val PHASE_MIRROR = "mirror"
        const val OUT_UPLOADED = "uploaded"
        const val OUT_DOWNLOADED = "downloaded"
        const val OUT_CONFLICTS = "conflicts"
        const val OUT_FAILED = "failed"
        const val OUT_ERROR = "error"
        const val OUT_EMPTY = "empty"
        const val OUT_UNCHANGED = "unchanged"
        private const val FOREGROUND_UPDATE_INTERVAL_MS = 400L
        private const val MAX_ERROR_ITEMS = 3
        internal val syncMutex = Mutex()
    }
}
