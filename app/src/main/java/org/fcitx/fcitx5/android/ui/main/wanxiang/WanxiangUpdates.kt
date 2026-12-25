/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.wanxiang

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.data.RimeDataDirectoryState
import org.fcitx.fcitx5.android.data.WanxiangPayload
import org.fcitx.fcitx5.android.ui.main.update.DownloadFiles
import org.fcitx.fcitx5.android.utils.FileUtil
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@Serializable
internal data class WanxiangTarget(val profile: String, val path: String) {
    companion object {
        fun from(context: Context, raw: RawConfig): WanxiangTarget {
            require(raw.findByName("Error")?.value.isNullOrBlank()) { raw.findByName("Error")!!.value }
            val state = RimeDataDirectoryState.fromConfig(raw, File(context.getExternalFilesDir(null) ?: context.filesDir, "data"))
            val directory = File(state.paths.getValue(state.current)).canonicalFile
            require(directory.isDirectory && directory.canRead() && directory.canWrite()) { "Cannot access the current Rime directory" }
            return WanxiangTarget(state.current, directory.path)
        }
    }
}

internal object WanxiangUpdates {
    const val WORK = "wanxiang-update"
    private val commands get() = org.fcitx.fcitx5.android.data.RimeUpdateCoordinator.commands
    fun root(context: Context) = File(context.noBackupFilesDir, "wanxiang-updates")
    fun directory(context: Context, id: UUID) = org.fcitx.fcitx5.android.data.WanxiangPayload.child(root(context).canonicalFile, id.toString())
    fun observe(context: Context) = WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(WORK)

    suspend fun enqueue(context: Context, selection: WanxiangSelection, target: WanxiangTarget) = commands.withLock {
        withContext(Dispatchers.IO) {
            org.fcitx.fcitx5.android.data.RimeUpdateCoordinator.requireOtherIdle(context, WORK)
            require(selection.packages().isNotEmpty()) { "请至少选择一个更新项目" }
            val manager = WorkManager.getInstance(context)
            val old = manager.getWorkInfosForUniqueWork(WORK).get()
            if (old.any { !it.state.isFinished }) return@withContext
            val targetJson = Json.encodeToString(target)
            val request = OneTimeWorkRequestBuilder<WanxiangUpdateWorker>()
                .setInputData(workDataOf(WanxiangUpdateWorker.TARGET to targetJson))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            val next = directory(context, request.id)
            FileUtil.writeAtomically(WanxiangPayload.child(next, "selection.json"), Json.encodeToString(selection))
            val downloads = WanxiangPayload.child(next, "downloads")
            // Reuse only a failed task with the exact immutable selection and
            // target. A cancelled or successful job must never seed a new update.
            var adoptedFrom: File? = null
            for (info in old.filter { it.state == WorkInfo.State.FAILED }) {
                adoptedFrom = runCatching {
                    adoptFailedDownloads(context, info.id, selection, targetJson, downloads)
                }.getOrNull()
                if (adoptedFrom != null) break
            }
            try {
                manager.enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request).result.get()
            } catch (error: Exception) {
                adoptedFrom?.let { downloads.renameTo(it) }
                throw error
            }
            old.forEach { info -> runCatching {
                val files = DownloadFiles(root(context), info.id)
                if (files.tryLocked {
                    listOf("payload", "downloads", "completed", "completed.tmp", "failure.json", "failure.json.tmp",
                        "selection.json", "selection.json.tmp").forEach {
                        FileUtil.removeFile(WanxiangPayload.child(files.directory, it)).getOrThrow()
                    }
                }) files.removeEmptyDirectory()
            } }
        }
    }

    /** Caller has checked the old WorkInfo is FAILED and holds the scheduling lock. */
    internal fun adoptFailedDownloads(context: Context, oldId: UUID, selection: WanxiangSelection,
                                      targetJson: String, destination: File): File? {
        val files = DownloadFiles(root(context), oldId)
        var adopted: File? = null
        files.tryLocked {
            val result = WanxiangUpdateResult.read(files.directory, completed = false)
            val source = WanxiangPayload.child(files.directory, "downloads")
            if (result?.target == targetJson && source.isDirectory &&
                jobSelection(context, oldId) == selection && !destination.exists() &&
                source.renameTo(destination)) adopted = source
        }
        return adopted
    }

    fun preferences(context: Context) = context.getSharedPreferences(WORK, Context.MODE_PRIVATE)
    fun jobSelection(context: Context, id: UUID, legacy: String? = null): WanxiangSelection {
        val text = legacy ?: WanxiangPayload.child(directory(context, id), "selection.json").let {
            require(it.isFile && it.length() <= 64 * 1024) { "万象更新任务配置缺失或过大，请重新开始更新" }
            it.readText()
        }
        return Json.decodeFromString<WanxiangSelection>(text).also { it.packages() }
    }
    fun selection(context: Context): WanxiangSelection = runCatching {
        Json.decodeFromString<WanxiangSelection>(preferences(context).getString("selection", "")!!).also { it.packages() }
    }.getOrElse {
        WanxiangSelection(scheme = WanxiangSelection.Scheme.EVO,
            evoComponents = WanxiangSelection.DEFAULT_EVO_COMPONENTS, autoMountExtras = true)
    }
}
