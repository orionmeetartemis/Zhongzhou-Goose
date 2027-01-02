/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.wanxiang

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.WanxiangPayload
import org.fcitx.fcitx5.android.data.WanxiangProtection
import org.fcitx.fcitx5.android.ui.main.update.DownloadFiles
import org.fcitx.fcitx5.android.ui.main.update.DownloadSpaceException
import org.fcitx.fcitx5.android.ui.main.update.RestartAssetDownload
import org.fcitx.fcitx5.android.ui.main.update.InvalidAssetDownload
import org.fcitx.fcitx5.android.ui.main.update.MissingAssetDownload
import org.fcitx.fcitx5.android.ui.main.update.ReleaseAsset
import org.fcitx.fcitx5.android.ui.main.update.ResumableAssetDownload
import org.fcitx.fcitx5.android.ui.main.update.foregroundStartDeferred
import org.fcitx.fcitx5.android.utils.FileUtil
import java.io.File
import java.io.IOException
import java.text.NumberFormat
import java.util.UUID

internal interface WanxiangUpdateHost {
    fun client(): OkHttpClient
    fun url(asset: WanxiangPackage): String = asset.url
    fun resolvedUrl(client: OkHttpClient, asset: WanxiangPackage): String = url(asset)
    suspend fun verify(target: WanxiangTarget)
    suspend fun install(target: WanxiangTarget, id: UUID)
    fun close()
}

private class EngineWanxiangUpdateHost(private val context: Context, id: UUID) : WanxiangUpdateHost {
    private val name = "WanxiangUpdate-$id"
    private val connection by lazy { FcitxDaemon.connect(name) }
    override fun client(): OkHttpClient = WanxiangGithub.client(context)
    override fun resolvedUrl(client: OkHttpClient, asset: WanxiangPackage) = WanxiangGithub.downloadUrl(client, asset)
    override suspend fun verify(target: WanxiangTarget) {
        val raw = connection.runOnReady { getAddonSubConfig("rime", "profile-manager") }
        require(WanxiangTarget.from(context, raw) == target) { context.getString(R.string.wanxiang_target_changed) }
    }
    override suspend fun install(target: WanxiangTarget, id: UUID) {
        connection.runOnReady {
            setAddonSubConfig("rime", "wanxiang-update", RawConfig(arrayOf(
                RawConfig("Profile", target.profile), RawConfig("Path", target.path), RawConfig("RequestId", id.toString())
            )))
        }
    }
    override fun close() = FcitxDaemon.disconnect(name)
}

/** WorkManager retains downloads across page recreation and process restarts. */
class WanxiangUpdateWorker internal constructor(context: Context, parameters: WorkerParameters,
    private val testHost: WanxiangUpdateHost?) : CoroutineWorker(context, parameters) {
    constructor(context: Context, parameters: WorkerParameters) : this(context, parameters, null)
    private val notificationId = 0x57000000 or (id.hashCode() and 0x00ffffff)
    private val manager get() = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    override suspend fun getForegroundInfo() = foreground("", 0, 0, false)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        // A cancelled WorkInfo can be terminal before its writer/installer has unwound.
        DownloadFiles(WanxiangUpdates.root(applicationContext), id).locked { execute() }
    }

    private suspend fun execute(): Result = withContext(Dispatchers.IO) {
        val directory = WanxiangUpdates.directory(applicationContext, id)
        val payload = WanxiangPayload.child(directory, "payload")
        var host: WanxiangUpdateHost? = null
        var keepDownloads = false
        var installing = false
        var downloading = false
        val skipped = mutableListOf<WanxiangSkippedAsset>()
        fun outcome(noChanges: Boolean = false, error: String? = null, noAvailableAssets: Boolean = false) = WanxiangUpdateResult(
            target = inputData.getString(TARGET), noChanges = noChanges, skipped = skipped.toList(),
            error = error, noAvailableAssets = noAvailableAssets)
        fun complete(noChanges: Boolean): Result {
            val result = outcome(noChanges)
            val data = result.outputData(applicationContext)
            // The completion marker contains the entire result, including skipped assets.
            result.save(directory, completed = true)
            return Result.success(data)
        }
        fun failure(error: String, noAvailableAssets: Boolean = false): Result {
            val result = outcome(error = error, noAvailableAssets = noAvailableAssets)
            // A storage error must not replace the original failure or its bounded preview.
            runCatching { result.save(directory, completed = false) }
            return Result.failure(result.outputData(applicationContext))
        }
        try {
            require(directory.isDirectory || directory.mkdirs())
            WanxiangUpdateResult.read(directory, completed = true, legacyTarget = inputData.getString(TARGET))?.let {
                return@withContext Result.success(it.outputData(applicationContext))
            }
            val target = Json.decodeFromString<WanxiangTarget>(inputData.getString(TARGET) ?: error("Missing Rime target"))
            val selection = WanxiangUpdates.jobSelection(applicationContext, id, inputData.getString(SELECTION))
            FileUtil.writeAtomically(WanxiangPayload.child(directory, "selection.json"), Json.encodeToString(selection))
            val runtime = (testHost ?: EngineWanxiangUpdateHost(applicationContext, id)).also { host = it }
            phase("preparing", applicationContext.getString(R.string.wanxiang_preparing))
            runtime.verify(target)
            FileUtil.removeFile(payload).getOrThrow()
            require(payload.mkdirs())
            val packages = selection.packages()
            require(packages.isNotEmpty()) { "请先选择附加词库" }
            val client = runtime.client()
            val protection = WanxiangProtection(selection.protection)
            var preparedExtras = false
            var evoArchiveDownloaded = false
            var auxiliary = emptyMap<String, String>()
            for ((index, asset) in packages.withIndex()) {
                ensureActive()
                fun filesFor(source: WanxiangPackage): DownloadFiles {
                    val downloadId = UUID.nameUUIDFromBytes(source.downloadKey().toByteArray(Charsets.UTF_8))
                    return DownloadFiles(File(directory, "downloads"), downloadId)
                }
                val preferred = asset.downloadSources()
                // CNB is preferred for a new download. If an earlier attempt
                // already reached the mirror, continue its own checkpoint first.
                val sources = if (preferred.size > 1 &&
                    ResumableAssetDownload.hasResume(filesFor(preferred.last())))
                    preferred.reversed() else preferred
                for ((sourceIndex, source) in sources.withIndex()) {
                    ensureActive()
                    downloading = true
                    val files = filesFor(source)
                    try {
                        val complete = files.locked {
                            val title = applicationContext.getString(R.string.wanxiang_downloading,
                                applicationContext.getString(kindLabel(asset.kind)), index + 1, packages.size)
                            // Publish the new file before resolving metadata or waiting for HTTP headers.
                            phase("download", title, asset.name)
                            var pendingProgress: ListenableFuture<Void>? = null
                            try {
                                try {
                                    if (source.url != WanxiangSelection.EVO_ARCHIVE_URL || !evoArchiveDownloaded) {
                                        val url = WanxiangGithub.applyProxy(runtime.resolvedUrl(client, source), selection.githubProxyPrefix)
                                        ResumableAssetDownload.run(client, url,
                                            ReleaseAsset(source.name, source.url, 0, null), files) { progress ->
                                            pendingProgress = setProgressAsync(workDataOf(PHASE to "download", TITLE to title, NAME to asset.name,
                                                BYTES to progress.bytes, TOTAL to progress.total, SPEED to progress.speed, TARGET to inputData.getString(TARGET)))
                                            runCatching { manager.notify(notificationId, notification(title, progress.bytes, progress.total, false, asset.name)) }
                                        }
                                        if (source.url == WanxiangSelection.EVO_ARCHIVE_URL) evoArchiveDownloaded = true
                                    }
                                } finally {
                                    // Wait for all callbacks to close and the last progress update to finish
                                    // before changing phases or attempting another origin.
                                    withContext(NonCancellable) { pendingProgress?.get() }
                                }
                                if (asset.kind == WanxiangPackage.Kind.MODEL && selection.scheme == WanxiangSelection.Scheme.EVO) {
                                    try {
                                        WanxiangPayload.validateEvoModel(files.part)
                                    } catch (invalid: IOException) {
                                        // A verified transport checksum is not a valid DLM header.
                                        // Do not reuse an incompatible file on the next worker retry.
                                        files.removePrivateContent()
                                        throw InvalidAssetDownload(invalid.message ?: "Invalid EVO DLM model")
                                    }
                                }
                            } catch (error: IOException) {
                                if (sourceIndex == sources.lastIndex || error is DownloadSpaceException) throw error
                                ensureActive()
                                // Recover a transient interruption on the same origin before
                                // falling back. Keep distinct valid prefixes so a second network
                                // failure cannot destroy an already downloaded model.
                                val resumable = ResumableAssetDownload.hasResume(files)
                                if (error !is InvalidAssetDownload && (resumable || error is RestartAssetDownload) &&
                                    runAttemptCount < SAME_SOURCE_RETRIES) throw error
                                if (error is InvalidAssetDownload || !resumable)
                                    files.removePrivateContent()
                                return@locked false
                            }
                            downloading = false
                            phase("extract", applicationContext.getString(R.string.wanxiang_extracting), asset.name)
                            when (asset.kind) {
                                WanxiangPackage.Kind.MODEL -> if (selection.scheme == WanxiangSelection.Scheme.EVO)
                                    WanxiangPayload.evoModel(files.part, payload)
                                else WanxiangPayload.model(files.part, payload)
                                WanxiangPackage.Kind.EXTRA -> if (selection.scheme == WanxiangSelection.Scheme.EVO) {
                                    WanxiangExtraDictionaries.stageEvo(files.part, payload, asset) { ensureActive() }
                                } else {
                                    if (!preparedExtras) {
                                        protection.filter(payload, File(target.path))
                                        if (selection.scheme == WanxiangSelection.Scheme.PRO) auxiliary = WanxiangExtraDictionaries.prepareAuxiliary(directory, payload, File(target.path)) { ensureActive() }
                                        preparedExtras = true
                                    }
                                    WanxiangExtraDictionaries.stage(files.part, payload, asset, selection.scheme, auxiliary) { ensureActive() }
                                }
                                else -> if (selection.scheme == WanxiangSelection.Scheme.EVO)
                                    WanxiangPayload.extractEvo(files.part, payload, asset.kind == WanxiangPackage.Kind.DICTIONARY) { ensureActive() }
                                else WanxiangPayload.extract(files.part, payload, asset.kind == WanxiangPackage.Kind.DICTIONARY, allowOverrides = true) { ensureActive() }
                            }
                            true
                        }
                        if (complete) {
                            // No need to retain another origin after this asset was verified.
                            for (other in preferred.filter { it.url != source.url }) {
                                val unused = filesFor(other)
                                if (unused.directory.isDirectory)
                                    runCatching { unused.locked { unused.removePrivateContent() } }
                                ensureActive()
                            }
                            break
                        }
                    } catch (missing: MissingAssetDownload) {
                        skipped += WanxiangSkippedAsset(asset.kind, asset.name,
                            if (asset.kind == WanxiangPackage.Kind.EXTRA || source.url == WanxiangSelection.EVO_ARCHIVE_URL ||
                                source.url == WanxiangSelection.EVO_MODEL_FALLBACK_URL)
                                WanxiangSelection.Source.GITHUB else selection.source,
                            missing.message.orEmpty())
                        runCatching { files.locked { files.removePrivateContent() } }
                        break
                    }
                }
            }
            ensureActive()
            runtime.verify(target)
            protection.filter(payload, File(target.path))
            WanxiangExtraDictionaries.verifyAuxiliary(directory, payload, File(target.path)) { ensureActive() }
            if (skipped.isNotEmpty() && payload.walkTopDown().none { it.isFile }) {
                // Nothing installable is left; this is a failure with a readable reason,
                // never "no files needed updating".
                return@withContext failure(applicationContext.getString(R.string.wanxiang_no_available_assets), noAvailableAssets = true)
            }
            if (payload.walkTopDown().none { it.isFile }) {
                return@withContext complete(noChanges = true)
            }
            phase("install", applicationContext.getString(R.string.wanxiang_installing), installing = true)
            ensureActive()
            installing = true
            // Finishing or rolling back an installation must outlive cancellation of the worker.
            withContext(NonCancellable) {
                runtime.install(target, id)
                // Protection is checked again by the owner immediately before installation.
                complete(noChanges = payload.walkTopDown().none { it.isFile })
            }
        } catch (error: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) {
                // Constraint loss stops and reschedules a CoroutineWorker too. Only an explicit
                // cancellation is terminal; retain verified files and resumable partials otherwise.
                keepDownloads = !installing
                if (keepDownloads) runCatching { setProgress(phaseData("waiting", applicationContext.getString(R.string.wanxiang_waiting))) }
            }
            throw error
        }
        catch (error: Exception) {
            val temporaryDownloadFailure = !installing &&
                (foregroundStartDeferred(error) ||
                    (downloading && error is IOException && error !is InvalidAssetDownload))
            if (temporaryDownloadFailure && runAttemptCount < BACKGROUND_RETRIES) {
                keepDownloads = true
                // WorkManager retains this job and exponentially backs off. The
                // Activity is not needed, and a stopped foreground service must
                // not be restarted just to publish a waiting status.
                val title = applicationContext.getString(R.string.wanxiang_waiting)
                runCatching { setProgress(phaseData("waiting", title)) }
                ensureActive()
                runCatching { manager.notify(notificationId, notification(title, 0, 0, false)) }
                Result.retry()
            } else {
                // A manual retry of the same failed selection/target can adopt
                // these checkpoints even after the automatic retry budget ends.
                keepDownloads = temporaryDownloadFailure || (downloading && error is DownloadSpaceException)
                timber.log.Timber.e(error, "Wanxiang update failed (installing=%s)", installing)
                failure(if (installing) "下载完成，但安装或部署失败：${error.message ?: error.javaClass.simpleName}。请查看实时日志"
                    else (error.message ?: error.javaClass.simpleName))
            }
        } finally {
            runCatching { host?.close() }.onFailure { timber.log.Timber.w(it, "Could not close update host") }
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { FileUtil.removeFile(payload).getOrThrow() }
                if (keepDownloads) keepDownloads = runCatching {
                    WorkManager.getInstance(applicationContext).getWorkInfoById(id).get()?.state != WorkInfo.State.CANCELLED
                }.getOrDefault(true)
                if (!keepDownloads) runCatching { FileUtil.removeFile(WanxiangPayload.child(directory, "downloads")).getOrThrow() }
            }
        }
    }

    private fun phaseData(phase: String, title: String, name: String? = null) = workDataOf(
        PHASE to phase, TITLE to title, NAME to name, BYTES to 0L, TOTAL to 0L, SPEED to 0L,
        TARGET to inputData.getString(TARGET))

    private suspend fun phase(phase: String, title: String, name: String? = null, installing: Boolean = false) {
        setProgress(phaseData(phase, title, name))
        setForeground(foreground(title, 0, 0, installing, name.takeIf { phase == "download" }))
    }

    private fun notification(title: String, bytes: Long, total: Long, installing: Boolean, name: String? = null): Notification {
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(NotificationChannel(CHANNEL,
            applicationContext.getString(R.string.wanxiang_update), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(applicationContext, notificationId,
            Intent(applicationContext, WanxiangUpdateActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val percent = WanxiangDownloadProgress.percent(bytes, total)
        return NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(applicationContext.getString(R.string.wanxiang_update))
            .setContentText(title).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setSubText(name?.let { if (percent == null) it else applicationContext.getString(R.string.wanxiang_file_progress,
                it, NumberFormat.getPercentInstance().format(percent / 100.0)) })
            .setProgress(100, percent ?: 0, percent == null)
            .apply { if (!installing) addAction(android.R.drawable.ic_menu_close_clear_cancel,
                applicationContext.getString(android.R.string.cancel), WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)) }
            .build()
    }
    private fun foreground(title: String, bytes: Long, total: Long, installing: Boolean, name: String? = null): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(notificationId, notification(title, bytes, total, installing, name), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(notificationId, notification(title, bytes, total, installing, name))

    internal companion object {
        const val SELECTION = "selection"
        const val TARGET = "target"
        const val PHASE = "phase"
        const val TITLE = "title"
        const val NAME = "name"
        const val BYTES = "bytes"
        const val TOTAL = "total"
        const val SPEED = "speed"
        const val ERROR = "error"
        const val NO_CHANGES = "no_changes"
        const val NO_AVAILABLE_ASSETS = "no_available_assets"
        const val SKIPPED = "skipped"
        private const val CHANNEL = "wanxiang-updates"
        private const val SAME_SOURCE_RETRIES = 2
        private const val BACKGROUND_RETRIES = 5
        fun kindLabel(kind: WanxiangPackage.Kind) = when (kind) {
            WanxiangPackage.Kind.SCHEME -> R.string.wanxiang_scope_scheme
            WanxiangPackage.Kind.DICTIONARY -> R.string.wanxiang_scope_dictionary
            WanxiangPackage.Kind.MODEL -> R.string.wanxiang_scope_model
            WanxiangPackage.Kind.EXTRA -> R.string.wanxiang_extra
        }
    }
}
