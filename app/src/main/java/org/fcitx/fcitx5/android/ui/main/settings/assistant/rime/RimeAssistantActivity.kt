/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.rime

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.os.UserManagerCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textview.MaterialTextView
import kotlinx.coroutines.*
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.RimeAssistantFiles
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity
import org.fcitx.fcitx5.android.ui.common.WrappingActionRow
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantPanel
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantPageChrome
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorUi
import org.fcitx.fcitx5.android.ui.main.wanxiang.WanxiangTarget
import org.fcitx.fcitx5.android.utils.FileUtil
import java.io.File
import java.util.UUID

class RimeAssistantActivity : SettingsUiActivity() {
    private val connectionName = "RimeAssistant-${UUID.randomUUID()}"
    private val connection by lazy { FcitxDaemon.connect(connectionName) }
    private var workspace: RimeAssistantWorkspace? = null
    private var panel: AssistantPanel? = null
    private var panelUiState: Bundle? = null
    private var loading: Job? = null
    private var engineObservation: Job? = null
    private var currentEngineBuiltinEvo: Boolean? = null
    private var reloadAfterSave = false
    private var saving = false
    private lateinit var targetLabel: MaterialTextView
    private lateinit var body: LinearLayout
    private lateinit var panelHost: LinearLayout
    private lateinit var reload: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        panelUiState = savedInstanceState?.getBundle(STATE_PANEL)
        val toolbar = MaterialToolbar(this).apply {
            setTitle(R.string.rime_assistant_title)
            setNavigationIcon(R.drawable.ic_baseline_arrow_back_24)
            setNavigationContentDescription(androidx.appcompat.R.string.abc_action_bar_up_description)
            setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(12))
        }
        val notice = MaterialTextView(this).apply {
            setText(R.string.rime_assistant_scope)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        targetLabel = MaterialTextView(this).apply { setTextIsSelectable(true) }
        body.addView(targetLabel, block())
        reload = EditorUi.button(this, R.string.rime_assistant_reload, tonal = true) { load() }
        body.addView(WrappingActionRow(this).apply { addView(reload) }, block())
        body.addView(EditorUi.card(this, notice), block())
        panelHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val root = AssistantPageChrome(this, toolbar, panelHost)
        setContentView(root)
        setSupportActionBar(toolbar)
        // Status-bar protection stays fixed while the title independently collapses and returns.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(toolbar) { _, insets -> insets }
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            view.setPadding(0, insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.statusBars()).top, 0, 0)
            insets
        }
        toolbar.setNavigationOnClickListener { onBackPressedDispatcher.onBackPressed() }
        load()
    }

    private fun finishSave() {
        saving = false
        reload.isEnabled = true
        if (reloadAfterSave && !isDestroyed) {
            reloadAfterSave = false
            load()
        }
    }

    private fun load() {
        if (saving) {
            reloadAfterSave = true
            return
        }
        engineObservation?.cancel()
        loading?.cancel()
        workspace?.invalidate()
        panel?.let { panelUiState = it.saveUiState(); it.close() }
        (body.parent as? ViewGroup)?.removeView(body)
        panelHost.removeAllViews()
        panelHost.addView(ScrollView(this).apply { addView(body) }, LinearLayout.LayoutParams(-1, -1))
        panel = null
        workspace = null
        reload.isEnabled = false
        targetLabel.setText(R.string.rime_assistant_loading)
        loading = lifecycleScope.launch {
            try {
                check(UserManagerCompat.isUserUnlocked(this@RimeAssistantActivity)) { getString(R.string.rime_assistant_locked) }
                val engineIdentity = currentEngineIdentity()
                val target = currentTarget()
                // Fail before opening network settings when the selected directory cannot be captured safely.
                val snapshot = withContext(Dispatchers.IO) { RimeAssistantFiles.capture(target) }
                ensureActive()
                targetLabel.text = getString(R.string.rime_assistant_target, target.profile, target.path, snapshot.files.size)
                val engine = connection.runOnReady {
                    val flow = engineUsesBuiltinEvoFlow
                    (flow?.value ?: engineUsesBuiltinEvo) to flow
                }
                val usesBuiltinEvo = engine.first
                check(usesBuiltinEvo == target.evo) { getString(R.string.rime_assistant_stale) }
                observeEngineSelection(usesBuiltinEvo, engine.second)
                val skillRoot = if (usesBuiltinEvo) RimeAssistantKnowledge.EVO_ROOT else RimeAssistantKnowledge.GENERIC_ROOT
                check(currentTarget() == target && currentEngineIdentity() == engineIdentity) {
                    getString(R.string.rime_assistant_stale)
                }
                val next = RimeAssistantWorkspace(this@RimeAssistantActivity, target, ::currentTarget,
                    { source, changes -> save(source, changes, engineIdentity) },
                    { record -> undo(record, engineIdentity) },
                    skillRoot, engineIdentity, ::currentEngineIdentity)
                workspace = next
                (body.parent as? ViewGroup)?.removeView(body)
                panelHost.removeAllViews()
                panel = AssistantPanel(this@RimeAssistantActivity, lifecycleScope, next, leadingContent = body, scrollingActions = true).also { restored ->
                    restored.setUndoAction(next::canUndo, next::undoLastSave)
                    panelUiState?.let(restored::restoreUiState)
                    panelUiState = null
                    panelHost.addView(restored, LinearLayout.LayoutParams(-1, -1))
                }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { targetLabel.text = getString(R.string.rime_assistant_error, error.message.orEmpty()) }
            finally { reload.isEnabled = !saving }
        }
    }

    private fun observeEngineSelection(usesBuiltinEvo: Boolean, flow: kotlinx.coroutines.flow.StateFlow<Boolean>?) {
        currentEngineBuiltinEvo = usesBuiltinEvo
        engineObservation?.cancel()
        if (flow == null) return
        engineObservation = lifecycleScope.launch {
            flow.collect { current ->
                if (current == currentEngineBuiltinEvo) return@collect
                currentEngineBuiltinEvo = current
                panelUiState = null
                workspace?.invalidate()
                load()
            }
        }
    }

    /** Reuse the existing read-only owner target; never infer identity from an EVO flag. */
    private suspend fun currentEngineIdentity(): String = connection.runOnReady {
        getAddonSubConfig("rime", "clean-deploy-target")
            .findByName("Target")?.findByName("Engine")?.value
            ?.takeIf { it.isNotBlank() } ?: error(getString(R.string.rime_assistant_stale))
    }

    private suspend fun currentTarget(): RimeAssistantFiles.Target {
        check(UserManagerCompat.isUserUnlocked(this@RimeAssistantActivity)) { getString(R.string.rime_assistant_locked) }
        val (raw, evo) = connection.runOnReady {
            getAddonSubConfig("rime", "profile-manager") to engineUsesBuiltinEvo
        }
        return withContext(Dispatchers.IO) {
            val target = WanxiangTarget.from(this@RimeAssistantActivity, raw)
            RimeAssistantFiles.Target(target.profile, target.path, evo)
        }
    }

    private suspend fun save(snapshot: RimeAssistantFiles.Snapshot, changes: Map<String, String>, engineIdentity: String): RimeAssistantFiles.UndoRecord {
        check(!saving && currentTarget() == snapshot.target && currentEngineIdentity() == engineIdentity) { getString(R.string.rime_assistant_stale) }
        saving = true
        reload.isEnabled = false
        try {
            // A confirmed save owns a separate connection until commit/rollback and restart finish.
            return withContext(NonCancellable + Dispatchers.IO) {
                val name = "RimeAssistantSave-${UUID.randomUUID()}"
                val saveConnection = FcitxDaemon.connect(name)
                var directory: File? = null
                var requestId: UUID? = null
                try {
                    val id = RimeAssistantFiles.stage(File(noBackupFilesDir, RimeAssistantFiles.DIRECTORY), snapshot, changes)
                    requestId = id
                    directory = File(noBackupFilesDir, "${RimeAssistantFiles.DIRECTORY}/$id")
                    val receipt = RimeAssistantFiles.expectSave(id)
                    saveConnection.runOnReady {
                        check(getAddonSubConfig("rime", "clean-deploy-target")
                            .findByName("Target")?.findByName("Engine")?.value == engineIdentity) {
                            getString(R.string.rime_assistant_stale)
                        }
                        setAddonSubConfig("rime", "rime-assistant-save", RawConfig(arrayOf(RawConfig("RequestId", id.toString()))))
                    }
                    receipt.undoRecord()
                } finally {
                    requestId?.let(RimeAssistantFiles::forgetSave)
                    directory?.let { FileUtil.removeFile(it) }
                    FcitxDaemon.disconnect(name)
                }
            }
        } finally {
            finishSave()
        }
    }

    private suspend fun undo(record: RimeAssistantFiles.UndoRecord, engineIdentity: String) {
        check(!saving && currentTarget() == record.target && currentEngineIdentity() == engineIdentity) { getString(R.string.rime_assistant_stale) }
        saving = true
        reload.isEnabled = false
        try {
            withContext(NonCancellable + Dispatchers.IO) {
                val name = "RimeAssistantUndo-${UUID.randomUUID()}"
                val undoConnection = FcitxDaemon.connect(name)
                val id = RimeAssistantFiles.handoffUndo(record)
                try {
                    undoConnection.runOnReady {
                        check(getAddonSubConfig("rime", "clean-deploy-target")
                            .findByName("Target")?.findByName("Engine")?.value == engineIdentity) {
                            getString(R.string.rime_assistant_stale)
                        }
                        setAddonSubConfig("rime", "rime-assistant-undo", RawConfig(arrayOf(RawConfig("RequestId", id.toString()))))
                    }
                } finally {
                    RimeAssistantFiles.forgetUndo(id)
                    FileUtil.removeFile(File(noBackupFilesDir, "rime-assistant-undo/$id"))
                    FcitxDaemon.disconnect(name)
                }
            }
        } finally {
            finishSave()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        (panel?.saveUiState() ?: panelUiState)?.let { outState.putBundle(STATE_PANEL, it) }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        workspace?.invalidate()
        panel?.close()
        loading?.cancel()
        engineObservation?.cancel()
        FcitxDaemon.disconnect(connectionName)
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean { onBackPressedDispatcher.onBackPressed(); return true }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun block() = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }

    private companion object { const val STATE_PANEL = "assistant_panel" }
}
