/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.webdav

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import com.google.android.material.appbar.MaterialToolbar as Toolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.RimeUserDictionaryFiles
import org.fcitx.fcitx5.android.data.webdav.WebDavAddress
import org.fcitx.fcitx5.android.data.webdav.WebDavClient
import org.fcitx.fcitx5.android.data.webdav.LayoutSnapshot
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.data.webdav.WebDavConfig
import org.fcitx.fcitx5.android.data.webdav.WebDavRimeSync
import org.fcitx.fcitx5.android.data.webdav.scheduleAfterConfigChange
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncPreferences
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncScheduler
import org.fcitx.fcitx5.android.data.webdav.WebDavSyncWorker
import org.fcitx.fcitx5.android.ui.common.OperationStatusView
import org.fcitx.fcitx5.android.ui.common.MaterialSpinner
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity
import org.fcitx.fcitx5.android.ui.common.WrappingActionRow
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorUi
import org.fcitx.fcitx5.android.utils.settingsColor

/**
 * Settings page for mirroring the Rime `sync` directory with a WebDAV collection
 * (Nextcloud, Synology, ...). Scheduling lives on [WebDavScheduleActivity]; both the
 * manual and the scheduled sync run in [WebDavSyncWorker].
 */
class WebDavSyncActivity : SettingsUiActivity() {
    private var serverBasePath = ""
    private lateinit var serverField: TextInputEditText
    private lateinit var protocolField: MaterialSpinner
    private lateinit var portField: TextInputEditText
    private lateinit var portLayout: TextInputLayout
    private lateinit var remoteDirField: TextInputEditText
    private lateinit var remoteDirLayout: TextInputLayout
    private lateinit var urlPreview: TextView
    private lateinit var usernameField: TextInputEditText
    private lateinit var passwordField: TextInputEditText
    private lateinit var testButton: MaterialButton
    private lateinit var syncButton: MaterialButton
    private lateinit var layoutButton: MaterialButton
    private lateinit var scheduleSummary: TextView
    private lateinit var scheduleButton: MaterialButton
    private lateinit var directoryPath: TextView
    private lateinit var localInfo: TextView
    private lateinit var status: OperationStatusView

    private val preferences by lazy { WebDavSyncPreferences(this) }
    private var busy = false
    private var manualRequested = false
    private var manualRunning = false
    private var pendingManualStart = false

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (pendingManualStart) {
                pendingManualStart = false
                enqueueManualSync()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        preferences.load()?.let(::render)
        observeManualSync()
    }

    override fun onResume() {
        super.onResume()
        updateScheduleSummary()
        updateLocalInfo()
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onPause() {
        super.onPause()
        if (::serverField.isInitialized) currentConfig()?.let(::saveConfig)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toolbar = Toolbar(this).apply {
            id = R.id.toolbar
            setTitle(R.string.webdav_sync_title)
            setNavigationIcon(R.drawable.ic_baseline_arrow_back_24)
            setNavigationContentDescription(androidx.appcompat.R.string.abc_action_bar_up_description)
        }
        root.addView(toolbar)

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        root.addView(ScrollView(this).apply { addView(page) }, LinearLayout.LayoutParams(-1, 0, 1f))

        val serverCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        serverCard.addView(sectionTitle(R.string.webdav_sync_section_server))
        serverCard.addView(
            TextView(this).apply {
                setText(R.string.webdav_sync_description)
                textSize = 14f
                setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        )
        val addressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        serverCard.addView(addressRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        protocolField = MaterialSpinner(this, cornerRadiusDp = 12).apply {
            contentDescription = getString(R.string.webdav_sync_protocol)
            minimumHeight = dp(56)
            adapter = ArrayAdapter(
                this@WebDavSyncActivity,
                android.R.layout.simple_spinner_item,
                listOf("https", "http")
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        addressRow.addView(protocolField, LinearLayout.LayoutParams(-2, -2))
        serverField = addField(
            addressRow,
            R.string.webdav_sync_server_label,
            0,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) }
        )
        serverCard.addView(TextView(this).apply {
            setText(R.string.webdav_sync_server_hint)
            textSize = 12f
            setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        portField = addField(
            serverCard,
            R.string.webdav_sync_port,
            0,
            InputType.TYPE_CLASS_NUMBER,
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) }
        ).apply { minimumWidth = dp(128) }
        remoteDirField = addField(
            serverCard,
            R.string.webdav_sync_remote_dir_label,
            R.string.webdav_sync_remote_dir_hint,
            InputType.TYPE_CLASS_TEXT
        )
        urlPreview = TextView(this).apply {
            textSize = 12f
            setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        serverCard.addView(urlPreview, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        usernameField = addField(
            serverCard,
            R.string.webdav_sync_username_label,
            R.string.webdav_sync_username_hint,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        )
        passwordField = addField(
            serverCard,
            R.string.webdav_sync_password_label,
            R.string.webdav_sync_password_hint,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )

        val actions = WrappingActionRow(this)
        testButton = MaterialButton(this).apply {
            setText(R.string.webdav_sync_test)
            isAllCaps = false
            textSize = 14f
            minHeight = dp(48)
            setOnClickListener { testConnection() }
        }
        syncButton = MaterialButton(this).apply {
            setText(R.string.webdav_sync_start)
            isAllCaps = false
            textSize = 14f
            minHeight = dp(48)
            setOnClickListener { startManualSync() }
        }
        actions.addView(testButton, ViewGroup.MarginLayoutParams(-2, -2))
        actions.addView(syncButton, ViewGroup.MarginLayoutParams(-2, -2))
        layoutButton = MaterialButton(this).apply {
            text = "手动同步布局…"
            minHeight = dp(48)
            setOnClickListener { chooseLayoutTransfer() }
        }
        actions.addView(layoutButton, ViewGroup.MarginLayoutParams(-2, -2))
        serverCard.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        status = OperationStatusView(this).apply { visibility = View.GONE }
        serverCard.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        page.addView(EditorUi.card(this, serverCard), LinearLayout.LayoutParams(-1, -2))

        val scheduleCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        scheduleCard.addView(sectionTitle(R.string.webdav_sync_schedule_title))
        scheduleSummary = TextView(this).apply {
            textSize = 16f
            setTextColor(settingsColor(androidx.appcompat.R.attr.colorPrimary))
        }
        scheduleCard.addView(
            scheduleSummary,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        )
        scheduleButton = MaterialButton(this).apply {
            setText(R.string.webdav_sync_schedule_open)
            isAllCaps = false
            textSize = 14f
            minHeight = dp(48)
            setOnClickListener {
                startActivity(Intent(this@WebDavSyncActivity, WebDavScheduleActivity::class.java))
            }
        }
        scheduleCard.addView(
            scheduleButton,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        )
        page.addView(
            EditorUi.card(this, scheduleCard),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
        )

        val directoryCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        directoryCard.addView(sectionTitle(R.string.webdav_sync_directory_title))
        directoryPath = TextView(this).apply {
            textSize = 14f
            setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurface))
            setTextIsSelectable(true)
            setText(R.string.webdav_sync_directory_loading)
        }
        directoryCard.addView(directoryPath, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        directoryCard.addView(
            TextView(this).apply {
                setText(R.string.webdav_sync_directory_description)
                textSize = 14f
                setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }
        )
        localInfo = TextView(this).apply {
            textSize = 13f
            setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        directoryCard.addView(localInfo, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        page.addView(
            EditorUi.card(this, directoryCard),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }
        )

        setContentView(root)
        setSupportActionBar(toolbar)
        listOf(serverField, portField, remoteDirField).forEach { field ->
            field.doAfterTextChanged { updateAddressPreview() }
        }
        serverField.setOnFocusChangeListener { _, focused ->
            if (!focused) currentAddress().resolve()?.let(::renderAddress)
        }
        protocolField.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateAddressPreview()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        updateAddressPreview()
    }

    private fun addField(
        parent: LinearLayout,
        labelRes: Int,
        hintRes: Int,
        inputType: Int,
        params: LinearLayout.LayoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
    ): TextInputEditText {
        val layout = TextInputLayout(this).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            hint = getString(labelRes)
            if (hintRes != 0) helperText = getString(hintRes)
        }
        val field = TextInputEditText(this).apply { this.inputType = inputType }
        layout.addView(field, LinearLayout.LayoutParams(-1, -2))
        parent.addView(layout, params)
        if (labelRes == R.string.webdav_sync_port) {
            portLayout = layout
            layout.isExpandedHintEnabled = false
        }
        if (labelRes == R.string.webdav_sync_remote_dir_label) remoteDirLayout = layout
        return field
    }

    private fun sectionTitle(res: Int): TextView = TextView(this).apply {
        setText(res)
        textSize = 16f
        setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurface))
    }

    private fun render(config: WebDavConfig) {
        val parsed = WebDavAddress.fromUrl(config.baseUrl)?.copy(directory = config.normalizedRemoteDir)
        parsed?.let(::renderAddress)
        usernameField.setText(config.username)
        passwordField.setText(config.password)
    }

    private fun currentAddress() = WebDavAddress(
        scheme = if (protocolField.selectedItemPosition == 1) "http" else "https",
        host = serverField.text?.toString().orEmpty(),
        port = portField.text?.toString().orEmpty(),
        directory = remoteDirField.text?.toString().orEmpty(),
        basePath = serverBasePath
    )

    private fun renderAddress(address: WebDavAddress) {
        // Splitting a pasted URL into the visible fields must retain its collection path.
        serverBasePath = address.basePath
        protocolField.setSelection(if (address.scheme == "http") 1 else 0)
        if (serverField.text?.toString() != address.host) serverField.setText(address.host)
        if (portField.text?.toString() != address.port) portField.setText(address.port)
        if (remoteDirField.text?.toString() != address.directory) remoteDirField.setText(address.directory)
        updateAddressPreview()
    }

    private fun updateAddressPreview() {
        val draft = currentAddress()
        val address = draft.resolve()
        val portHint = (address ?: draft).portHint
        if (portLayout.placeholderText != portHint) portLayout.placeholderText = portHint
        val directory = address?.relativeDirectory()
        val badDirectory = draft.directory.isNotBlank() && draft.relativeDirectory() == null
        remoteDirLayout.error = if (badDirectory) getString(R.string.webdav_sync_invalid_remote_dir) else null
        urlPreview.text = if (address != null && directory != null) {
            val preview = WebDavConfig(address.origin, directory, "", "").rootUrl
            getString(R.string.webdav_sync_url_preview, preview)
        } else {
            getString(R.string.webdav_sync_url_example)
        }
    }

    private fun currentConfig(): WebDavConfig? {
        val draft = currentAddress()
        val address = draft.resolve()
        val directory = address?.relativeDirectory()
        if (draft.host.isNotBlank() && directory == null) return null
        return WebDavConfig(
            baseUrl = address?.origin.orEmpty(),
            remoteDir = directory.orEmpty(),
            username = usernameField.text?.toString().orEmpty().trim(),
            password = passwordField.text?.toString().orEmpty()
        )
    }

    private fun collectConfig(): WebDavConfig? {
        val address = currentAddress().resolve()
        if (address == null) {
            showStatus(getString(R.string.webdav_sync_invalid_url), "", OperationStatusView.State.ERROR)
            return null
        }
        renderAddress(address)
        if (address.relativeDirectory() == null) {
            remoteDirLayout.error = getString(R.string.webdav_sync_invalid_remote_dir)
            return null
        }
        return currentConfig()
    }

    private fun updateScheduleSummary() {
        if (!::scheduleSummary.isInitialized) return
        scheduleSummary.text = WebDavScheduleText.nextSync(
            this,
            preferences.loadSchedule(),
            preferences.nextSyncAt
        )
    }

    private fun testConnection() {
        if (busy) return
        val config = collectConfig() ?: return
        saveConfig(config)
        setBusy(true)
        showStatus(getString(R.string.webdav_sync_testing), "", OperationStatusView.State.WORKING, 0)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { WebDavClient(config).checkConnection() }
                showStatus(
                    getString(R.string.webdav_sync_test_ok),
                    config.rootUrl,
                    OperationStatusView.State.SUCCESS
                )
            } catch (e: Exception) {
                showStatus(getString(R.string.webdav_sync_test_failed, describe(e)), "", OperationStatusView.State.ERROR)
            } finally {
                setBusy(false)
            }
        }
    }

    private fun chooseLayoutTransfer() {
        if (busy) return
        val config = collectConfig() ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle("手动同步布局")
            .setMessage("只传输布局文件、全局与方案选择、数字及文本编辑布局偏好。文件含按键宏和自定义文本，请仅使用可信服务器。此操作不加入词库自动同步。\n\n${config.fileUrl(LayoutSnapshot.REMOTE)}")
            .setPositiveButton("上传…") { _, _ -> prepareLayoutTransfer(config, upload = true) }
            .setNeutralButton("下载…") { _, _ -> prepareLayoutTransfer(config, upload = false) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun prepareLayoutTransfer(config: WebDavConfig, upload: Boolean) {
        val client = WebDavClient(config)
        layoutTask("正在检查布局…") {
            val (snapshot, previous) = withContext(Dispatchers.IO) {
                if (upload) LayoutSnapshot.capture() to client.stat(LayoutSnapshot.REMOTE)
                else LayoutSnapshot.download(client) to null
            }
            status.visibility = View.GONE
            val impact = when {
                !upload -> "应用后将替换全局布局、方案选择及用途偏好，未绑定的方案跟随全局。同名且内容不同的文件另存为副本，本机原文件保留。"
                previous != null -> "将覆盖该服务器已有的布局快照。若其他设备已更新快照，本次上传会中止。"
                else -> "将在服务器新建布局快照。"
            }
            MaterialAlertDialogBuilder(this@WebDavSyncActivity)
                .setTitle(if (upload) "上传布局快照？" else "应用下载的布局？")
                .setMessage("当前布局：${snapshot.global}\n套装：${snapshot.profiles.size} 个，方案绑定：${snapshot.bindings.size} 个\n${snapshot.profiles.keys.joinToString()}\n\n$impact")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(if (upload) "确认上传" else "应用到本机") { _, _ ->
                    layoutTask("正在同步布局…") {
                        val message = withContext(Dispatchers.IO) {
                            if (upload) {
                                client.ensureDirectory("")
                                snapshot.upload(client, previous)
                                "已上传 ${snapshot.profiles.size} 套布局"
                            } else {
                                val installed = snapshot.install()
                                "当前布局：${installed.getValue(snapshot.global)}，另存副本 ${installed.count { it.key != it.value }} 套"
                            }
                        }
                        showStatus("布局同步完成", message, OperationStatusView.State.SUCCESS)
                    }
                }.show()
        }
    }

    private fun layoutTask(title: String, action: suspend () -> Unit) {
        if (busy) return
        setBusy(true)
        showStatus(title, "", OperationStatusView.State.WORKING, 0)
        lifecycleScope.launch {
            try {
                action()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showStatus("布局同步失败", describe(error), OperationStatusView.State.ERROR)
            } finally {
                setBusy(false)
            }
        }
    }

    private fun startManualSync() {
        if (busy) return
        val config = collectConfig() ?: return
        saveConfig(config)
        manualRequested = true
        if (needsNotificationPermission()) {
            pendingManualStart = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            enqueueManualSync()
        }
    }

    private fun enqueueManualSync() {
        manualRequested = true
        manualRunning = true
        setBusy(true)
        showStatus(getString(R.string.webdav_sync_syncing), "", OperationStatusView.State.WORKING, 0)
        WebDavSyncScheduler.enqueueManual(this)
    }

    private fun needsNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED

    private fun observeManualSync() {
        lifecycleScope.launch {
            WebDavSyncScheduler.manualWorkFlow(this@WebDavSyncActivity).collect { infos ->
                val info = infos.lastOrNull() ?: return@collect
                if (!manualRequested && !manualRunning && info.state != WorkInfo.State.RUNNING) {
                    return@collect
                }
                when (info.state) {
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                        manualRunning = true
                        setBusy(true)
                        showStatus(
                            getString(R.string.webdav_sync_syncing),
                            getString(
                                if (info.runAttemptCount > 0) R.string.webdav_sync_waiting_for_input
                                else R.string.webdav_sync_manual_queued
                            ),
                            OperationStatusView.State.WORKING,
                            0
                        )
                    }

                    WorkInfo.State.RUNNING -> {
                        manualRunning = true
                        setBusy(true)
                        val phase = info.progress.getString(WebDavSyncWorker.PROGRESS_PHASE).orEmpty()
                        val done = info.progress.getInt(WebDavSyncWorker.PROGRESS_DONE, 0)
                        val total = info.progress.getInt(WebDavSyncWorker.PROGRESS_TOTAL, 0)
                        val item = info.progress.getString(WebDavSyncWorker.PROGRESS_ITEM).orEmpty()
                        val percent = if (total > 0) done * 100 / total else 0
                        showStatus(
                            getString(R.string.webdav_sync_syncing),
                            when {
                                phase == WebDavSyncWorker.PHASE_RIME ->
                                    getString(R.string.webdav_sync_rime_sync)
                                item.isBlank() -> ""
                                else -> getString(R.string.webdav_sync_progress, done, total, item)
                            },
                            OperationStatusView.State.WORKING,
                            if (total > 0) percent else null
                        )
                    }

                    WorkInfo.State.SUCCEEDED -> {
                        manualRequested = false
                        manualRunning = false
                        setBusy(false)
                        val uploaded = info.outputData.getInt(WebDavSyncWorker.OUT_UPLOADED, 0)
                        val downloaded = info.outputData.getInt(WebDavSyncWorker.OUT_DOWNLOADED, 0)
                        val conflicts = info.outputData.getInt(WebDavSyncWorker.OUT_CONFLICTS, 0)
                        val empty = info.outputData.getBoolean(WebDavSyncWorker.OUT_EMPTY, false)
                        val details = if (conflicts > 0) {
                            getString(R.string.webdav_sync_conflicts, conflicts)
                        } else {
                            ""
                        }
                        val unchanged = info.outputData.getInt(WebDavSyncWorker.OUT_UNCHANGED, 0)
                        showStatus(
                            when {
                                empty && unchanged > 0 ->
                                    getString(R.string.webdav_sync_nothing_unchanged, unchanged)
                                empty -> getString(R.string.webdav_sync_nothing)
                                else -> getString(R.string.webdav_sync_done, uploaded, downloaded)
                            },
                            details,
                            OperationStatusView.State.SUCCESS
                        )
                        updateLocalInfo()
                    }

                    WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
                        manualRequested = false
                        manualRunning = false
                        setBusy(false)
                        val error = info.outputData.getString(WebDavSyncWorker.OUT_ERROR).orEmpty()
                        showStatus(
                            if (error.isBlank()) getString(R.string.webdav_sync_failed_unknown)
                            else getString(R.string.webdav_sync_failed, error),
                            "",
                            OperationStatusView.State.ERROR
                        )
                        updateLocalInfo()
                    }
                }
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        testButton.isEnabled = !value
        syncButton.isEnabled = !value
        layoutButton.isEnabled = !value
        scheduleButton.isEnabled = !value
        serverField.isEnabled = !value
        protocolField.isEnabled = !value
        portField.isEnabled = !value
        remoteDirField.isEnabled = !value
        usernameField.isEnabled = !value
        passwordField.isEnabled = !value
    }

    private fun updateLocalInfo() {
        val lastSync = preferences.lastSyncAt
        val lastText = if (lastSync > 0) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(lastSync))
        } else {
            getString(R.string.webdav_sync_never)
        }
        lifecycleScope.launch {
            val (directory, count) = withContext(Dispatchers.IO) {
                val dir = WebDavRimeSync.currentSyncDirectory()
                val files = dir?.let { RimeUserDictionaryFiles.syncSnapshots(it).size } ?: 0
                dir to files
            }
            directoryPath.text = directory?.absolutePath ?: getString(R.string.webdav_sync_directory_unavailable)
            localInfo.text = getString(
                R.string.webdav_sync_local_info,
                count,
                lastText
            )
        }
    }

    private fun describe(e: Exception): String =
        e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName

    private fun showStatus(
        title: CharSequence,
        message: CharSequence,
        state: OperationStatusView.State,
        percent: Int? = null
    ) {
        status.visibility = View.VISIBLE
        status.show(title, message, state, percent)
    }

    private fun saveConfig(config: WebDavConfig) {
        val previous = preferences.load()
        val candidate = WebDavAddress.fromUrl(config.baseUrl)
        val oldAddress = previous?.let { WebDavAddress.fromUrl(it.baseUrl) }
        val sameBase = candidate != null && oldAddress != null && candidate.scheme == oldAddress.scheme &&
            candidate.host.equals(oldAddress.host, ignoreCase = true) && candidate.port == oldAddress.port &&
            candidate.basePath == oldAddress.basePath
        val effective = if (previous != null && oldAddress != null) config.copy(
            baseUrl = if (sameBase) previous.baseUrl else config.baseUrl,
            remoteDir = if (previous.normalizedRemoteDir == config.remoteDir) previous.remoteDir else config.remoteDir
        ) else config
        if (previous == effective) return
        preferences.save(effective)

        val schedule = preferences.loadSchedule()
        // Editing credentials or the destination must not reset the existing periodic request.
        val nextSchedule = scheduleAfterConfigChange(schedule, previous, effective) ?: return
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                WebDavSyncScheduler.apply(applicationContext, nextSchedule)
            }
            updateScheduleSummary()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
