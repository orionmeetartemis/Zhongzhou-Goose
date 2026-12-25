/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.im

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.data.RimeUserDictionaryFiles
import org.fcitx.fcitx5.android.data.RimeUserDictionaryOperation
import org.fcitx.fcitx5.android.data.RimeUserDictionaryState
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncWorker
import org.fcitx.fcitx5.android.ui.common.MaterialSpinner
import org.fcitx.fcitx5.android.ui.common.OperationStatusView
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity
import org.fcitx.fcitx5.android.ui.common.WrappingActionRow
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorUi
import org.fcitx.fcitx5.android.ui.main.settings.behavior.webdav.WebDavSyncActivity
import org.fcitx.fcitx5.android.utils.settingsColor

class RimeUserDictionariesActivity : SettingsUiActivity() {
    private data class Selection(
        val state: RimeUserDictionaryState,
        val dictionary: String,
        val filename: String = RimeUserDictionaryFiles.snapshotName(dictionary)
    )

    private lateinit var dictionaries: MaterialSpinner
    private lateinit var syncId: TextView
    private lateinit var syncDirectory: TextView
    private lateinit var rename: MaterialButton
    private lateinit var synchronize: MaterialButton
    private lateinit var status: OperationStatusView
    private val dictButtons = mutableListOf<MaterialButton>()
    private var state: RimeUserDictionaryState? = null
    private var pendingFile: Selection? = null
    private var busy = false
    private val connectionName = "rime-user-dictionaries-" + UUID.randomUUID()
    private val connection by lazy { FcitxDaemon.connect(connectionName) }

    private val importDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val selection = pendingFile
        pendingFile = null
        if (uri != null && selection != null) {
            lifecycleScope.launch {
                val name = withContext(Dispatchers.IO) {
                    runCatching {
                        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null }
                    }.getOrNull()
                }
                confirmMerge(R.string.user_dictionaries_import, selection.dictionary, name ?: selection.filename) {
                    runOperation { importSnapshot(uri, selection) }
                }
            }
        }
    }

    private val exportDocument = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/tab-separated-values")
    ) { uri ->
        val selection = pendingFile
        pendingFile = null
        if (uri != null && selection != null) runOperation { exportSnapshot(uri, selection) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let { bundle ->
            val workspace = bundle.getString("workspace")
            val root = bundle.getString("syncRoot")
            val id = bundle.getString("syncId")
            val dictionary = bundle.getString("dictionary")
            if (workspace != null && root != null && id != null && dictionary != null)
                pendingFile = Selection(
                    RimeUserDictionaryState(File(workspace), File(root), id, emptyList()), dictionary,
                    bundle.getString("filename") ?: RimeUserDictionaryFiles.snapshotName(dictionary)
                )
        }
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        if (!busy) lifecycleScope.launch { refresh() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        pendingFile?.let {
            outState.putString("workspace", it.state.workspace.path)
            outState.putString("syncRoot", it.state.syncRoot.path)
            outState.putString("syncId", it.state.syncId)
            outState.putString("dictionary", it.dictionary)
            outState.putString("filename", it.filename)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        FcitxDaemon.disconnect(connectionName)
        super.onDestroy()
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toolbar = MaterialToolbar(this).apply {
            id = R.id.toolbar
            setTitle(R.string.user_dictionaries)
            setNavigationIcon(R.drawable.ic_baseline_arrow_back_24)
            setNavigationContentDescription(androidx.appcompat.R.string.abc_action_bar_up_description)
        }
        root.addView(toolbar)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        root.addView(ScrollView(this).apply { addView(page) }, LinearLayout.LayoutParams(-1, 0, 1f))

        val deviceCard = contentCard()
        deviceCard.addView(label(R.string.user_dictionaries_sync_id))
        syncId = TextView(this).apply { setTextIsSelectable(true) }
        deviceCard.addView(syncId)
        rename = EditorUi.button(this, R.string.user_dictionaries_change_id, tonal = true, action = ::editId)
        synchronize = EditorUi.button(this, R.string.user_dictionaries_sync, tonal = true) {
            runOperation {
                FcitxDaemon.controlPlaneLease().use {
                    connection.runOnReady { synchronizeUserDataAndGetDirectory() }
                        ?: error(getString(R.string.user_dictionaries_unavailable))
                }
                getString(R.string.rime_user_dictionary_sync_succeeded)
            }
        }
        deviceCard.addView(actions(rename, synchronize))
        deviceCard.addView(label(R.string.user_dictionaries_sync_directory))
        syncDirectory = TextView(this).apply { setTextIsSelectable(true); textSize = 13f }
        deviceCard.addView(syncDirectory)
        addCard(page, deviceCard)

        val dictionaryCard = contentCard()
        dictionaryCard.addView(label(R.string.user_dictionaries_select))
        dictionaries = MaterialSpinner(this, cornerRadiusDp = 12).apply {
            contentDescription = getString(R.string.user_dictionaries_select)
        }
        dictionaryCard.addView(dictionaries, LinearLayout.LayoutParams(-1, -2))
        listOf(
            R.string.user_dictionaries_backup to ::backup,
            R.string.user_dictionaries_restore to ::chooseRestore,
            R.string.user_dictionaries_export to ::chooseExport,
            R.string.user_dictionaries_import to ::chooseImport
        ).forEach { (text, action) ->
            dictButtons.add(EditorUi.button(this, text, tonal = true, action = action).apply {
                minWidth = dp(48)
                minimumWidth = dp(48)
                setPaddingRelative(dp(8), paddingTop, dp(8), paddingBottom)
            })
        }
        dictionaryCard.addView(actions(*dictButtons.toTypedArray(), equalWidth = true),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        addCard(page, dictionaryCard)

        status = OperationStatusView(this)
        page.addView(status)

        val webDavCard = contentCard()
        webDavCard.addView(EditorUi.button(this, R.string.webdav_sync_title, tonal = true) {
            startActivity(Intent(this, WebDavSyncActivity::class.java))
        })
        addCard(page, webDavCard)

        setContentView(root)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        render()
    }

    private fun label(text: Int) = TextView(this).apply {
        setText(text)
        textSize = 14f
        setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurface))
    }

    private fun contentCard() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun addCard(page: LinearLayout, content: LinearLayout) {
        page.addView(EditorUi.card(this, content), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
    }

    private fun actions(vararg buttons: MaterialButton, equalWidth: Boolean = false) = WrappingActionRow(this).apply {
        startAligned = true
        this.equalWidth = equalWidth
        buttons.forEach { addView(it, ViewGroup.MarginLayoutParams(-2, -2)) }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun selection(): Selection? {
        if (busy) return null
        val current = state ?: return null
        return current.dictionaries.getOrNull(dictionaries.selectedItemPosition)?.let { Selection(current, it) }
    }

    private fun render() {
        val selected = dictionaries.selectedItem?.toString()
        val current = state
        val names = current?.dictionaries.orEmpty()
        dictionaries.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item,
            names.ifEmpty { listOf(getString(R.string.user_dictionaries_empty)) }
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        dictionaries.setSelection(selected?.let(names::indexOf)?.coerceAtLeast(0) ?: 0)
        syncId.text = current?.syncId?.takeIf { it.isNotBlank() } ?: getString(R.string.user_dictionaries_unavailable)
        syncDirectory.text = current?.syncRoot?.path.orEmpty()
        dictionaries.isEnabled = !busy && names.isNotEmpty()
        rename.isEnabled = !busy && !current?.syncId.isNullOrBlank()
        synchronize.isEnabled = !busy && current != null
        dictButtons.forEach { it.isEnabled = !busy && names.isNotEmpty() }
    }

    private suspend fun refresh() {
        try {
            state = FcitxDaemon.controlPlaneLease().use {
                connection.runOnReady { userDictionaryState() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state = null
            status.show(getString(R.string.user_dictionaries_unavailable), e.localizedMessage.orEmpty(),
                OperationStatusView.State.ERROR)
        }
        render()
    }

    private fun runOperation(operation: suspend () -> String) {
        if (busy) return
        busy = true
        render()
        status.show(getString(R.string.user_dictionaries_working), "", OperationStatusView.State.WORKING)
        lifecycleScope.launch {
            try {
                val message = WebDavSyncWorker.syncMutex.withLock { operation() }
                status.show(message, "", OperationStatusView.State.SUCCESS)
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.show(getString(R.string.user_dictionaries_failed), e.localizedMessage.orEmpty(),
                    OperationStatusView.State.ERROR)
            } finally {
                busy = false
                render()
            }
        }
    }

    private fun editId() {
        val current = state ?: return
        val field = TextInputEditText(this).apply { setText(current.syncId); selectAll() }
        val editor = TextInputLayout(this).apply {
            hint = getString(R.string.user_dictionaries_sync_id)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            addView(field, LinearLayout.LayoutParams(-1, -2))
        }
        val body = LinearLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(editor, LinearLayout.LayoutParams(-1, -2))
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.user_dictionaries_change_id)
            .setView(body)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val id = field.text?.toString()?.trim().orEmpty()
                if (!RimeUserDictionaryFiles.validSyncId(id) ||
                    (id != current.syncId && id.equals(current.syncId, ignoreCase = true))
                ) {
                    editor.error = getString(R.string.user_dictionaries_invalid_id)
                    return@setOnClickListener
                }
                dialog.dismiss()
                if (id == current.syncId) return@setOnClickListener
                runOperation {
                    connection.runOnReady { changeUserDictionarySyncId(current, id) }
                    getString(R.string.user_dictionaries_id_saved, id)
                }
            }
        }
        dialog.show()
    }

    private fun backup() {
        val selection = selection() ?: return
        runOperation {
            execute(selection, RimeUserDictionaryOperation.BACKUP)
            val snapshot = RimeUserDictionaryFiles.snapshots(selection.state.syncRoot, selection.dictionary)
                .filter { it.parentFile?.name == selection.state.syncId }
                .maxByOrNull(File::lastModified)
            checkNotNull(snapshot) { getString(R.string.user_dictionaries_failed) }
            getString(R.string.user_dictionaries_backup_done, snapshot.path)
        }
    }

    private fun chooseRestore() {
        val selection = selection() ?: return
        lifecycleScope.launch {
            val snapshots = withContext(Dispatchers.IO) {
                RimeUserDictionaryFiles.snapshots(selection.state.syncRoot, selection.dictionary)
            }
            if (snapshots.isEmpty()) {
                status.show(getString(R.string.user_dictionaries_no_snapshots), "", OperationStatusView.State.ERROR)
                return@launch
            }
            MaterialAlertDialogBuilder(this@RimeUserDictionariesActivity)
                .setTitle(R.string.user_dictionaries_restore)
                .setItems(snapshots.map { it.parentFile?.name.orEmpty() + "/" + it.name }.toTypedArray()) { _, index ->
                    val snapshot = snapshots[index]
                    confirmMerge(R.string.user_dictionaries_restore, selection.dictionary, snapshot.path) {
                        runOperation {
                            execute(selection, RimeUserDictionaryOperation.RESTORE, snapshot)
                            getString(R.string.user_dictionaries_restore_done, selection.dictionary)
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun chooseImport() {
        val selection = selection() ?: return
        val current = RimeUserDictionaryFiles.snapshots(selection.state.syncRoot, selection.dictionary)
            .firstOrNull { it.parentFile?.name == selection.state.syncId }
        pendingFile = selection.copy(filename = current?.name ?: selection.filename)
        importDocument.launch(arrayOf("*/*"))
    }

    private fun chooseExport() {
        val selection = selection() ?: return
        val current = RimeUserDictionaryFiles.snapshots(selection.state.syncRoot, selection.dictionary)
            .firstOrNull { it.parentFile?.name == selection.state.syncId }
        pendingFile = selection.copy(filename = current?.name ?: selection.filename)
        exportDocument.launch(pendingFile!!.filename)
    }

    private fun confirmMerge(title: Int, dictionary: String, snapshot: String, action: () -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(getString(R.string.user_dictionaries_confirm_merge, dictionary, snapshot))
            .setPositiveButton(android.R.string.ok) { _, _ -> action() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private suspend fun execute(selection: Selection, operation: RimeUserDictionaryOperation, file: File? = null) =
        connection.runOnReady {
            userDictionaryOperation(selection.state, operation, selection.dictionary, file?.path.orEmpty())
        }

    private suspend fun importSnapshot(uri: Uri, selection: Selection): String = withContext(Dispatchers.IO) {
        // The document provider can rename files. Rime checks the database name in the snapshot.
        val staging = Files.createTempDirectory(cacheDir.toPath(), "userdb-import-").toFile()
        try {
            val snapshot = File(staging, selection.filename)
            val input = contentResolver.openInputStream(uri) ?: error(getString(R.string.user_dictionaries_failed))
            input.use { stream -> snapshot.outputStream().use { stream.copyTo(it) } }
            getString(R.string.user_dictionaries_import_done,
                execute(selection, RimeUserDictionaryOperation.IMPORT, snapshot))
        } finally {
            staging.deleteRecursively()
        }
    }

    private suspend fun exportSnapshot(uri: Uri, selection: Selection): String = withContext(Dispatchers.IO) {
        val staging = Files.createTempDirectory(cacheDir.toPath(), "userdb-export-").toFile()
        try {
            val snapshot = File(staging, selection.filename)
            val count = execute(selection, RimeUserDictionaryOperation.EXPORT, snapshot)
            val output = contentResolver.openOutputStream(uri)
                ?: error(getString(R.string.user_dictionaries_failed))
            output.use { stream -> snapshot.inputStream().use { it.copyTo(stream) } }
            getString(R.string.user_dictionaries_export_done, count)
        } catch (e: Exception) {
            // ACTION_CREATE_DOCUMENT always returns a newly created document.
            runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
            throw e
        } finally {
            staging.deleteRecursively()
        }
    }
}
