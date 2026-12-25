/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.im

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.RimeResourceImports
import org.fcitx.fcitx5.android.data.RimeResourceImports.Action
import org.fcitx.fcitx5.android.data.RimeResourceImports.Target
import org.fcitx.fcitx5.android.data.RimeResourceImports.Request
import org.fcitx.fcitx5.android.data.WanxiangPayload
import org.fcitx.fcitx5.android.utils.FileUtil
import org.fcitx.fcitx5.android.utils.LogTag
import org.fcitx.fcitx5.android.utils.Logx
import java.io.File
import java.util.UUID

internal class RimeResourceImportsViewModel(
    application: Application, private val saved: SavedStateHandle,
) : AndroidViewModel(application) {
    enum class Failure { LOAD, APPLY }

    data class State(
        val catalog: RimeResourceImports.Catalog? = null,
        val busy: Boolean = true, val applying: Boolean = false,
        val error: Failure? = null,
    )

    private val context get() = getApplication<Application>()
    private val connectionName = "RimeResourceImports-${UUID.randomUUID()}"
    private val connection = FcitxDaemon.connect(connectionName)
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val revisions = connection.runOnReady { schemeConfigurationRevision }
                if (revisions == null) reload()
                else revisions.collect { reload() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                Logx.e(LogTag.Settings, "resource_revision_observation_failed", error)
                mutable.value = mutable.value.copy(busy = false, error = Failure.LOAD)
            }
        }
    }

    private suspend fun readCatalog(): RimeResourceImports.Catalog {
        val response = connection.runOnReady {
            getAddonSubConfig("rime", "resource-imports")
        }
        return withContext(Dispatchers.IO) {
            Json.decodeFromString<RimeResourceImports.Catalog>(
                requireNotNull(response.findByName("Catalog")) { "当前引擎不支持构建资源管理" }.value
            )
        }
    }

    fun reload() {
        if (mutable.value.applying) return
        // A newer deployment supersedes any outstanding read of the prior generation.
        loadJob?.cancel()
        mutable.value = mutable.value.copy(busy = true, error = null)
        loadJob = viewModelScope.launch {
            try { mutable.value = State(readCatalog(), busy = false) }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                Logx.e(LogTag.Settings, "resource_catalog_load_failed", error)
                mutable.value = mutable.value.copy(busy = false, error = Failure.LOAD)
            }
        }
    }

    fun chooseFile(target: Target, replacement: String? = null) {
        saved["resourceImportTarget"] = Json.encodeToString(Target.serializer(), target)
        saved["resourceImportReplacement"] = replacement
    }

    fun picked(uris: List<Uri>) {
        val encoded = saved.get<String>("resourceImportTarget")
        val replacement = saved.get<String>("resourceImportReplacement")
        saved.remove<String>("resourceImportTarget")
        saved.remove<String>("resourceImportReplacement")
        if (uris.isEmpty() || encoded == null || mutable.value.applying) return
        val target = Json.decodeFromString<Target>(encoded)
        execute(target, Action.IMPORT, replacement, uris)
    }

    fun change(target: Target, action: Action, file: String) {
        if (!mutable.value.busy) execute(target, action, file, emptyList())
    }

    private fun displayName(uri: Uri): String =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: error("无法获取文件名，请使用系统文件选择器")

    private fun execute(target: Target, action: Action, file: String?, uris: List<Uri>) {
        if (mutable.value.applying) return
        loadJob?.cancel()
        loadJob = null
        mutable.value = mutable.value.copy(busy = true, applying = true, error = null)
        viewModelScope.launch {
            try {
                // File I/O and the engine transaction must not depend on an Activity instance.
                // Once handed to the engine owner, closing the settings page cannot interrupt it.
                withContext(NonCancellable + Dispatchers.IO) {
                    val name = "RimeResourceImport-${UUID.randomUUID()}"
                    val worker = FcitxDaemon.connect(name)
                    val root = File(context.noBackupFilesDir, "resource-import-jobs")
                    val id = UUID.randomUUID()
                    val job = RimeResourceImports.job(root, id)
                    try {
                        check(job.mkdirs())
                        val files = if (action == Action.IMPORT) {
                            require(uris.size in 1..RimeResourceImports.MAX_IMPORT_FILES) { "一次最多导入 128 个文件" }
                            uris.map(::displayName)
                        } else listOf(requireNotNull(file))
                        RimeResourceImports.validateSelection(target.kind, files)
                        if (action == Action.IMPORT && file != null)
                            require(files.singleOrNull() == file) { "重新导入请选择原文件名" }
                        val batch = files.size > 1
                        if (action == Action.IMPORT) {
                            val buffer = ByteArray(64 * 1024)
                            for ((index, uri) in uris.withIndex()) {
                                FileUtil.writeAtomically(RimeResourceImports.importInput(job, index, batch)) { output ->
                                    requireNotNull(context.contentResolver.openInputStream(uri)) {
                                        "无法读取所选文件：${files[index]}"
                                    }.use { input ->
                                        var total = 0L
                                        while (true) {
                                            val n = input.read(buffer)
                                            if (n < 0) break
                                            total += n
                                            require(total <= RimeResourceImports.MAX_IMPORT_BYTES) { "文件超过 512 MiB：${files[index]}" }
                                            output.write(buffer, 0, n)
                                        }
                                        require(total > 0) { "文件为空：${files[index]}" }
                                    }
                                }
                            }
                        }
                        val request = Request(target, action, files.first(), if (batch) files else emptyList())
                        FileUtil.writeAtomically(WanxiangPayload.child(job, "request.json"),
                            Json.encodeToString(Request.serializer(), request))
                        worker.runOnReady {
                            setAddonSubConfig("rime", "resource-imports-apply",
                                RawConfig(arrayOf(RawConfig("RequestId", id.toString()))))
                        }
                    } finally {
                        FileUtil.removeFile(job)
                        FcitxDaemon.disconnect(name)
                    }
                }
                mutable.value = State(readCatalog(), busy = false)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                Logx.e(LogTag.Settings,
                    "resource_operation_failed action=$action scheme=${target.scheme} resource=${target.symbol}", error)
                val latest = try { readCatalog() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (reloadError: Exception) {
                    Logx.w(LogTag.Settings, "resource_catalog_reload_failed", reloadError)
                    mutable.value.catalog
                }
                mutable.value = State(latest, busy = false, error = Failure.APPLY)
            }
        }
    }

    override fun onCleared() {
        FcitxDaemon.disconnect(connectionName)
        super.onCleared()
    }
}
