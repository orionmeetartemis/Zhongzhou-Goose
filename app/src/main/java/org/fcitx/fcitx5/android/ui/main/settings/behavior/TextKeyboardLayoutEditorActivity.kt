/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior

import org.fcitx.fcitx5.android.ui.common.MaterialSpinner
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.Context
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.fcitx.fcitx5.android.ui.common.SettingsSlider as SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity
import com.google.android.material.appbar.MaterialToolbar as Toolbar
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.appcompat.widget.PopupMenu
import com.google.android.material.snackbar.Snackbar
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantPanel
import org.fcitx.fcitx5.android.ui.main.settings.assistant.layout.LayoutAssistantState
import org.fcitx.fcitx5.android.ui.main.settings.assistant.layout.LayoutAssistantWorkspace
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDocument
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutPurposeTemplates
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutClipboard
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutObjects
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutEditTarget
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutEditorHistoryModel
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.copyKeyData
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorUi
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorKeyPosition
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.GridDropZone
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardCanvasOverlay
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardEditorWorkspace
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardEditorChrome
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardKeyInspector
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.AuxBarInlineInspector
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.AUX_BAR_KEY_ROW
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.AUX_BAR_PROPERTIES
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.AUX_BAR_SYMBOLS_ROW
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.isAuxBarSelection
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridDialogs
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridOperations
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.KeyboardGridSettings
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.LayoutKeyOperations
import com.google.android.material.tabs.TabLayout
import android.text.InputType
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResult
import androidx.core.text.HtmlCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.editing.TextEditingLayoutResolver
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.config.ConfigProviders
import org.fcitx.fcitx5.android.input.config.ConfigProvider
import org.fcitx.fcitx5.android.input.config.SchemaKeyboardBindings
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.config.UserJsonConfigStore
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarT9Config
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.input.keyboard.LayoutVariant
import org.fcitx.fcitx5.android.input.keyboard.StickyModifier
import org.fcitx.fcitx5.android.input.keyboard.TextKeyboard
import org.fcitx.fcitx5.android.ui.main.settings.behavior.adapter.KeyboardLayoutAdapter
import org.fcitx.fcitx5.android.utils.AppUtil
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDataManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDraftStore
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutEditorResultStore
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.KeyEditorResultHost
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.KeyEditorActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.KeyEditorForm
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.AuxBarT9SymbolsDialog
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.KeyColorEditor
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.LayoutFileProfileInputActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.LayoutNameInputActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.manager.SubModeManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.preview.KeyboardPreviewManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.share.JsonFileQrShareManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.share.LayoutQrBitmapUtil
import org.fcitx.fcitx5.android.ui.main.settings.behavior.share.LayoutQrTransferCodec
import org.fcitx.fcitx5.android.ui.main.settings.behavior.share.QrChunkCollector
import org.fcitx.fcitx5.android.ui.main.settings.behavior.share.QrScanOptions
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeColorEditorActivity
import org.fcitx.fcitx5.android.utils.InputMethodUtil
import org.fcitx.fcitx5.android.utils.DeviceUtil
import org.fcitx.fcitx5.android.utils.serializable
import splitties.dimensions.dp
import org.fcitx.fcitx5.android.utils.settingsColor
import splitties.views.backgroundColor
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent
import timber.log.Timber
import java.io.File

/** The editor and assistant previews use the same metadata owner for split entries. */
internal fun resolveLayoutPreviewHeightPercent(
    entryKey: String,
    landscape: Boolean,
    heights: Map<String, Int>,
    landscapeHeights: Map<String, Int>
): Int? {
    val owner = LayoutJsonUtils.auxBarOwnerKey(entryKey)
    val base = LayoutJsonUtils.baseLayoutNameFromEntryKey(entryKey)
    return if (landscape) {
        landscapeHeights[owner] ?: landscapeHeights[base] ?: heights[owner] ?: heights[base]
    } else {
        heights[owner] ?: heights[base]
    }
}

class TextKeyboardLayoutEditorActivity : SettingsUiActivity() {

    private val toolbar by lazy {
        Toolbar(this).apply {
            backgroundColor = settingsColor(com.google.android.material.R.attr.colorSurfaceContainer)
            elevation = 0f
            setSubtitleTextAppearance(context, android.R.style.TextAppearance_Small)
            setSubtitleTextColor(settingsColor(android.R.attr.textColorSecondary))
        }
    }

    private val previewKeyboardContainer by lazy {
        FrameLayout(this).apply {
            backgroundColor = settingsColor(android.R.attr.colorButtonNormal)
        }
    }

    private var previewKeyboard: TextKeyboard? = null

    private val listContainer by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(16))
        }
    }

    private val rowsRecyclerView by lazy {
        RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@TextKeyboardLayoutEditorActivity)
            (itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            isNestedScrollingEnabled = false
        }
    }

    private val auxBarStructureTitle by lazy {
        TextView(this).apply {
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleSmall)
            setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { selectKey(AUX_BAR_PROPERTIES) }
        }
    }
    private val auxBarStructureKeys by lazy { FlowLayout(this) }
    private val auxBarStructureView by lazy {
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(auxBarStructureTitle, LinearLayout.LayoutParams(0, wrapContent, 1f))
            addView(EditorUi.icon(context, R.drawable.ic_baseline_plus_24,
                R.string.text_keyboard_layout_aux_bar_add_key) { openInlineAuxBarKeyEditor() })
            addView(EditorUi.icon(context, R.drawable.ic_baseline_more_horiz_24,
                R.string.text_keyboard_layout_aux_bar) { openAuxBarDialog() })
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(6))
            addView(header)
            addView(auxBarStructureKeys)
        }
        EditorUi.card(this, content).apply {
            layoutParams = LinearLayout.LayoutParams(matchParent, wrapContent).apply { bottomMargin = dp(12) }
            visibility = View.GONE
        }
    }

    private var auxBarDialogKeysAdapter: AuxBarKeysAdapter? = null
    private var auxBarDialogKeysRv: RecyclerView? = null
    private var auxBarDialogKeysEmptyHint: TextView? = null
    private var auxBarDialogLayoutKey: String? = null
    private var auxBarDialogT9 = false
    private var auxBarDialogKeysEnabled = true
    private var auxBarDialogConfigDraft: (() -> AuxBarConfig)? = null
    private var auxBarKeyConfigDraft: Bundle? = null
    private var pendingAuxBarSymbolsResult: Bundle? = null

    private val spinnerContainer by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
    }

    private val layoutSpinner by lazy {
        MaterialSpinner(this, cornerRadiusDp = 12).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                weight = 1f
                setMargins(0, 0, 0, 0)
            }
            minimumHeight = dp(40)
            setPaddingRelative(dp(12), 0, dp(40), 0)
            dropDownVerticalOffset = dp(4)
        }
    }

    private val subModeSpinner by lazy {
        MaterialSpinner(this, cornerRadiusDp = 12).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                weight = 1f
                marginStart = dp(8)
            }
            minimumHeight = dp(40)
            setPaddingRelative(dp(12), 0, dp(40), 0)
            dropDownVerticalOffset = dp(4)
        }
    }

    /** Compact, themed rows for the layout and submode selectors at the top of the editor. */
    private fun compactSelectorAdapter(items: List<String>): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                selectorTextView(getItem(position).orEmpty(), convertView, selected = true)

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                selectorTextView(getItem(position).orEmpty(), convertView, selected = false)
        }

    private fun selectorTextView(item: String, recycled: View?, selected: Boolean): TextView {
        val textView = (recycled as? TextView) ?: TextView(this)
        textView.apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            text = item
            textSize = 14f
            setTextColor(settingsColor(android.R.attr.textColorPrimary))
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            minimumHeight = dp(48)
            if (selected) {
                setPadding(0, 0, 0, 0)
                background = null
            } else {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setBackgroundResource(android.R.drawable.list_selector_background)
                setCompoundDrawablesRelative(null, null, null, null)
                compoundDrawablePadding = 0
            }
        }
        return textView
    }

    /**
     * Preview-only composition state. This does not change the edited layout data or the live IME.
     */
    private var previewComposing: Boolean = false

    private val composingPreviewCheckBox by lazy {
        com.google.android.material.checkbox.MaterialCheckBox(this).apply {
            text = getString(R.string.text_keyboard_layout_composing_preview)
            isChecked = previewComposing
            minHeight = dp(48)
            textSize = 12f
            setPadding(dp(4), dp(2), dp(4), dp(2))
            setOnCheckedChangeListener { _, isChecked -> onComposingPreviewToggled(isChecked) }
            setOnLongClickListener {
                showToast(getString(R.string.text_keyboard_layout_composing_preview_helper))
                true
            }
        }
    }

    /**
     * 「分体键盘布局」勾选框，紧跟在子布局下拉框下面。
     *
     * 勾上就进入**当前子布局**的分体布局编辑；该子布局还没有分体布局时，先弹一个
     * 确认框问是否从它当前的排列新建一份——不静默创建，因为"新建"是一次真实的未保存
     * 修改，用户可能只是想看看有没有。
     *
     * 没有做成下拉框里的第三个选项：分体布局不是"另一份子布局"，而是当前子布局的一个
     * 附加排列。做成下拉项会让"仓颉的分体布局"和"仓颉"看起来是并列的两份，用户很容易
     * 以为要先把下拉框切到某个选项才能改分体。
     */
    private val splitLayoutCheckBox by lazy {
        com.google.android.material.checkbox.MaterialCheckBox(this).apply {
            text = getString(R.string.layout_editor_split)
            minHeight = dp(48)
            textSize = 13f
            setPadding(dp(4), dp(2), dp(4), dp(2))
            setOnCheckedChangeListener { _, isChecked ->
                onSplitCheckBoxToggled(isChecked)
            }
            // 长按给一次完整解释：分体选项管的是"哪个子布局的分体布局"，光靠标签看不出来。
            // 用长按而不是常驻一行说明，是为了不把工具栏撑高。
            setOnLongClickListener {
                showToast(getString(R.string.text_keyboard_layout_split_layout_helper))
                true
            }
        }
    }

    /** 子布局下拉框下面的合成态预览与分体布局选项。 */
    private val subModeOptionsColumn by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(2))
            addView(
                composingPreviewCheckBox,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )
            addView(
                splitLayoutCheckBox,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT).apply { weight = 1f }
            )
            addView(
                splitLayoutStatusLabel,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )
        }
    }

    /** 勾选框右侧的状态说明：「已有独立的…」/「未单独设置…」。 */
    private val splitLayoutStatusLabel by lazy {
        TextView(this).apply {
            textSize = 12f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
            setPadding(dp(8), 0, dp(4), 0)
        }
    }

    private val addLayoutButton by lazy {
        EditorUi.button(this, R.string.layout_editor_add_menu) { showAddLayoutMenu() }
    }

    private val createDedicatedButton by lazy {
        EditorUi.button(this, R.string.layout_editor_new_schema) { addSubModeForCurrentSelection() }
    }

    private val saveStatus by lazy {
        TextView(this).apply {
            textSize = 12f
            setPadding(dp(16), 0, dp(8), 0)
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
    }

    private val historyModel: LayoutEditorHistoryModel by viewModels()
    private val editHistory get() = historyModel.history
    private var restoringHistory = false
    // An overfull strip is an editor draft. Keep the serialized layout valid until every key fits.
    private var pendingGrid: Pair<Int, KeyboardGridOperations.Grid>? = null
        set(value) {
            if (field == value) return
            field = value
            canvasOverlay.pendingRow = value?.first
            rowsAdapter?.pendingGrid = value
            deleteSnackbar?.dismiss()
            invalidateOptionsMenu()
        }
    private var deleteSnackbar: Snackbar? = null
    private var inlineTransactionActive = false
    private val undoButton by lazy {
        EditorUi.icon(this, R.drawable.ic_baseline_undo_24, R.string.layout_editor_undo) { restoreHistory(false) }
    }
    private val redoButton by lazy {
        EditorUi.icon(this, R.drawable.ic_baseline_redo_24, R.string.layout_editor_redo) { restoreHistory(true) }
    }

    private val contextContainer by lazy {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), 0)
            addView(spinnerContainer)
            addView(subModeOptionsColumn)
            addView(createDedicatedButton)
        }
    }

    private val inlineKeyResults = KeyEditorResultHost(this)
    private var selectedKey: EditorKeyPosition? = null
    private var pendingInlineKeyState: Bundle? = null
    private var pendingEditorSelection: Bundle? = null
    private var selectedLayoutKey: String? = null
    private enum class EditorPanel { KEY, STRUCTURE, ASSISTANT }
    private var editorPanel = EditorPanel.KEY
    private var restoreEditorPanel = EditorPanel.KEY
    private var applyingAssistantDocument = false
    private val layoutAssistantWorkspaceDelegate = lazy {
        LayoutAssistantWorkspace(
            this,
            finishEditing = ::finishInlineEdit,
            currentState = ::captureLayoutAssistantState,
            renderPreview = ::renderLayoutAssistantPreview,
            applyDocument = { _, document ->
                applyingAssistantDocument = true
                try {
                    document.restore(dataManager)
                    clearKeySelection()
                    buildRows()
                    previewManager.clear()
                    currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
                    updateSaveButtonState()
                } finally {
                    applyingAssistantDocument = false
                }
            },
        )
    }
    private val layoutAssistantWorkspace by layoutAssistantWorkspaceDelegate
    private var pendingAssistantUiState: Bundle? = null
    private val layoutAssistantPanelDelegate = lazy {
        AssistantPanel(this, lifecycleScope, layoutAssistantWorkspace, scrollingActions = true).also { panel ->
            panel.showKeyboardPreview = { workspace.showProposalPreview(it) }
            pendingAssistantUiState?.let(panel::restoreUiState)
            pendingAssistantUiState = null
            panel.setDraftUndo(stateLoaded && hasChanges() && (editHistory.canUndo || inlineTransactionActive)) {
                restoreHistory(false)
            }
        }
    }
    private val layoutAssistantPanel by layoutAssistantPanelDelegate

    private fun captureLayoutAssistantState(): LayoutAssistantState? {
        if (!stateLoaded || isFinishing || isDestroyed) return null
        val entry = currentEditingLayoutKey()?.takeIf { it in entries } ?: return null
        return LayoutAssistantState(
            currentLayoutProfile,
            entry,
            editTarget(),
            selectedKey?.takeIf { selectedLayoutKey == entry && !it.isAuxBarSelection() },
            if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) "landscape" else "portrait",
            previewComposing,
            LayoutDocument.capture(dataManager),
            textEditing = isTextEditingLayoutKey(entry),
        )
    }

    private fun invalidateLayoutAssistant(restoredHistory: Boolean = false) {
        if (applyingAssistantDocument || restoringHistory || !layoutAssistantWorkspaceDelegate.isInitialized()) return
        if (layoutAssistantWorkspace.invalidateIfChanged(restoredHistory) && layoutAssistantPanelDelegate.isInitialized()) {
            if (layoutAssistantWorkspace.hasCurrentTarget()) layoutAssistantPanel.refreshProposals()
            else layoutAssistantPanel.invalidateRequest()
        }
    }

    private fun renderLayoutAssistantPreview(source: LayoutAssistantState, document: LayoutDocument): View {
        val frame = FrameLayout(this)
        val renderer = KeyboardPreviewManager(
            this@TextKeyboardLayoutEditorActivity,
            frame,
            document.entries,
            layoutHeightPercentOverrideProvider = { key ->
                resolveLayoutPreviewHeightPercent(
                    key, source.orientation == "landscape",
                    document.heights, document.landscapeHeights
                )
            },
            layoutAuxBarConfigProvider = { key ->
                val owner = LayoutJsonUtils.auxBarOwnerKey(key)
                val base = LayoutJsonUtils.baseLayoutNameFromEntryKey(key)
                val config = if (owner in document.auxConfigs) document.auxConfigs[owner] else document.auxConfigs[base]
                config?.takeUnless { it.isDisabled }?.copy(
                    filterMode = document.filterModes[owner] ?: document.filterModes[base] ?: config.filterMode)
            },
            layoutAuxBarKeysProvider = { key ->
                val owner = LayoutJsonUtils.auxBarOwnerKey(key)
                val base = LayoutJsonUtils.baseLayoutNameFromEntryKey(key)
                document.auxKeys[if (owner in document.auxConfigs || owner in document.auxKeys) owner else base].orEmpty()
            },
            candidateFilterProvider = { key ->
                (document.filterModes[LayoutJsonUtils.auxBarOwnerKey(key)]
                    ?: document.filterModes[LayoutJsonUtils.baseLayoutNameFromEntryKey(key)])?.value
            },
            subModeNameToIdProvider = { subModeManager.nameToIdMap },
            forcedVariantProvider = { if (source.target.split) LayoutVariant.Split else LayoutVariant.Docked },
            composingPreviewProvider = { source.composing },
        )
        frame.tag = renderer
        // The snapshot has just been rechecked on Main, so this label still resolves to its entry.
        renderer.updatePreview(source.target.layout ?: LayoutJsonUtils.baseLayoutNameFromEntryKey(source.entryKey),
            resolvePreviewLabel(), fcitxConnection)
        return frame
    }

    private var pendingWorkspaceScroll: IntArray? = null
    private var imeVisible = false
    private val inspector: KeyboardKeyInspector by lazy {
        KeyboardKeyInspector(this).apply {
            resultHost = inlineKeyResults
            canEditStructure = { pendingGrid == null }
            onEditGeometry = { openSelectedGridGeometryEditor() }
            onDraft = { draft ->
                val position = selectedKey
                if (position?.row == AUX_BAR_KEY_ROW) {
                    applyAuxBarKeyDraft(position.key, draft)
                } else {
                    val rows = selectedLayoutKey?.let(entries::get)
                    if (position != null && rows != null && position.row in rows.indices && position.key in rows[position.row].indices) {
                        deleteSnackbar?.dismiss()
                        inlineTransactionActive = true
                        LayoutKeyOperations.replaceKey(rows[position.row], position.key, draft)
                        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
                        canvasOverlay.refresh()
                        updateSaveButtonState()
                    }
                }
            }
            onDone = { if (finishKeyDraft()) clearKeySelection() }
            onCancel = { cancelInlineEdit() }
            onCopy = { if (selectedKey?.isAuxBarSelection() == true) duplicateSelectedAuxBarKey() else duplicateSelectedKey() }
            canSwapSwipes = {
                selectedKeyData()?.let { LayoutKeyOperations.canSwapSwipeDirections(it, legacySwipeTargetsUp()) } == true
            }
            onSwapSwipes = { swapSelectedKeySwipes() }
            onDelete = { if (selectedKey?.isAuxBarSelection() == true) deleteSelectedAuxBarKey() else deleteSelectedKey() }
            onRowSettings = { if (selectedKey?.isAuxBarSelection() != true) selectedKey?.let { openRowSettings(it.row) } }
            onStepMove = { delta ->
                selectedKey?.let { source ->
                    val slot = source.key + if (delta > 0) 2 else -1
                    moveCanvasKey(source, EditorKeyPosition(source.row, slot))
                }
            }
        }
    }
    private val auxBarInspector: AuxBarInlineInspector by lazy {
        AuxBarInlineInspector(this).apply {
            onChange = ::applyAuxBarProperties
            onT9ConfigChange = ::applyAuxBarT9Config
            onEditColor = ::showAuxBarT9ColorOptions
            onDone = { if (finishInlineEdit()) clearKeySelection() }
            onCancel = ::cancelInlineEdit
        }
    }
    private val canvasOverlay: KeyboardCanvasOverlay by lazy {
        KeyboardCanvasOverlay(this).apply {
            boundsProvider = { previewManager.keyBounds(currentRowsRef, pendingGrid) }
            onSelect = { selectKey(it, reveal = false) }
            onShowInspector = ::revealKeyProperties
            onMove = { source, target -> moveCanvasKey(source, target) }
            onGridDrop = { source, column, row, zone ->
                if (moveGridKey(source, column, row, zone)) selectKey(source, reveal = false)
            }
        }
    }
    private val previewFrame by lazy {
        FrameLayout(this).apply {
            addView(previewKeyboardContainer, FrameLayout.LayoutParams(matchParent, wrapContent))
            addView(canvasOverlay, FrameLayout.LayoutParams(matchParent, matchParent))
            previewKeyboardContainer.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            previewKeyboardContainer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                canvasOverlay.refresh()
                post {
                    canvasHint.setText(if (previewManager.keyBounds(currentRowsRef).isEmpty())
                        R.string.layout_editor_canvas_unavailable else R.string.layout_editor_hint)
                }
            }
        }
    }
    private val canvasHint by lazy {
        TextView(this).apply {
            setText(R.string.layout_editor_hint)
            textSize = 12f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
    }
    private val viewTabs by lazy {
        TabLayout(this).apply {
            setBackgroundColor(settingsColor(com.google.android.material.R.attr.colorSurfaceContainer))
            setTabTextColors(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant),
                settingsColor(androidx.appcompat.R.attr.colorPrimary))
            layoutParams = LinearLayout.LayoutParams(matchParent, wrapContent).apply { bottomMargin = dp(12) }
            addTab(newTab().setText(R.string.layout_editor_canvas))
            addTab(newTab().setText(R.string.layout_editor_structure))
            addTab(newTab().setText(R.string.layout_assistant_tab))
            addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: TabLayout.Tab) {
                    val next = EditorPanel.entries.getOrElse(tab.position) { EditorPanel.KEY }
                    if ((next == EditorPanel.ASSISTANT && pendingGrid != null) || !finishKeyDraft()) {
                        post { getTabAt(editorPanel.ordinal)?.select() }
                        return
                    }
                    if (editorPanel == EditorPanel.ASSISTANT && next != editorPanel && layoutAssistantPanelDelegate.isInitialized()) {
                        layoutAssistantPanel.invalidateRequest()
                    }
                    editorPanel = next
                    updateEditorPanel()
                }
                override fun onTabUnselected(tab: TabLayout.Tab) {}
                override fun onTabReselected(tab: TabLayout.Tab) {}
            })
        }
    }
    private val actionStrip by lazy {
        LinearLayout(this).apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            gravity = Gravity.CENTER_VERTICAL
            addView(undoButton)
            addView(redoButton)
            addView(saveStatus, LinearLayout.LayoutParams(0, wrapContent, 1f))
            addView(addLayoutButton)
        }
    }
    private val workspace: KeyboardEditorWorkspace by lazy {
        KeyboardEditorWorkspace(this, contextContainer, actionStrip, previewFrame, listContainer, viewTabs, layoutAssistantPanel,
            layoutAssistantPanel.scrollingHeaderHost)
    }
    private val ui by lazy {
        KeyboardEditorChrome(this, toolbar, workspace).apply {
            setBackgroundColor(settingsColor(com.google.android.material.R.attr.colorSurfaceContainer))
        }
    }

    private fun updateEditorPanel() {
        rowsRecyclerView.visibility = if (editorPanel == EditorPanel.STRUCTURE) View.VISIBLE else View.GONE
        refreshAuxBarStructure()
        val auxSelected = selectedKey?.isAuxBarSelection() == true
        val keyVisible = !auxSelected || selectedKey?.row == AUX_BAR_KEY_ROW
        inspector.visibility = if (editorPanel == EditorPanel.KEY && keyVisible) View.VISIBLE else View.GONE
        auxBarInspector.visibility = if (editorPanel == EditorPanel.KEY && auxSelected) View.VISIBLE else View.GONE
        canvasHint.visibility = if (selectedKey == null && editorPanel == EditorPanel.KEY) View.VISIBLE else View.GONE
        canvasOverlay.visibility = if (editorPanel == EditorPanel.ASSISTANT) View.GONE else View.VISIBLE
        workspace.showAssistantPanel(editorPanel == EditorPanel.ASSISTANT)
        if (editorPanel == EditorPanel.ASSISTANT) layoutAssistantPanel.restorePendingProposal()
    }

    private fun AuxBarConfig.usesT9Keys() = pinLastKey &&
        (position == AuxBarPosition.Left || position == AuxBarPosition.Right)

    private fun currentFilterOwner() = LayoutJsonUtils.entryKeyOf(
        requireNotNull(currentLayout), currentSubLayoutLabel(), LayoutVariant.Docked
    )

    // Ordinary and split rows share metadata. Only a missing child bar inherits from the base.
    private fun auxBarConfigOwner(entry: String): String {
        val owner = LayoutJsonUtils.auxBarOwnerKey(entry)
        val base = LayoutJsonUtils.baseLayoutNameFromEntryKey(owner)
        return owner.takeIf { it in dataManager.layoutAuxBarConfigs } ?: base
    }

    private fun auxBarKeysOwner(entry: String): String {
        val owner = LayoutJsonUtils.auxBarOwnerKey(entry)
        val base = LayoutJsonUtils.baseLayoutNameFromEntryKey(owner)
        return owner.takeIf { it in dataManager.layoutAuxBarConfigs || it in dataManager.layoutAuxBarKeys } ?: base
    }

    private fun effectiveAuxBarConfig(entry: String): AuxBarConfig? =
        dataManager.getLayoutAuxBarConfig(auxBarConfigOwner(entry))?.copy(
            // A child layout may override only the candidate filter while inheriting
            // the bar geometry. Keep that local filter when exposing the effective form.
            filterMode = dataManager.getLayoutCandidateFilterMode(entry)
        )

    private fun effectiveAuxBarT9Config(entry: String): AuxBarT9Config =
        dataManager.getLayoutAuxBarT9Config(auxBarConfigOwner(entry))

    private fun effectiveAuxBarKeys(entry: String): List<Map<String, Any?>> =
        dataManager.getLayoutAuxBarKeys(auxBarKeysOwner(entry))

    /** Freeze inherited auxiliary-bar data in the currently edited owner before writing it. */
    private fun ensureAuxBarOwnerForEdit(entry: String): String {
        val owner = LayoutJsonUtils.auxBarOwnerKey(entry)
        if (owner in dataManager.layoutAuxBarConfigs) return owner
        // Resolve keys before setting the config, as that also switches their fallback owner.
        val inheritedKeys = effectiveAuxBarKeys(entry)
        dataManager.setLayoutAuxBarConfig(owner, effectiveAuxBarConfig(entry))
        if (owner !in dataManager.layoutAuxBarKeys && inheritedKeys.isNotEmpty()) {
            dataManager.setLayoutAuxBarKeys(owner, inheritedKeys)
        }
        return owner
    }

    private fun activeAuxBarKeys(entry: String, config: AuxBarConfig) =
        if (config.usesT9Keys()) effectiveAuxBarT9Config(entry).keys else effectiveAuxBarKeys(entry)

    /** The structure tab mirrors the layout-owned auxiliary keys without exposing runtime tabs. */
    private fun refreshAuxBarStructure() {
        val view = auxBarStructureView
        view.visibility = View.GONE
        if (editorPanel != EditorPanel.STRUCTURE) return
        val entry = currentEditingLayoutKey() ?: return
        val config = effectiveAuxBarConfig(entry) ?: return
        view.visibility = View.VISIBLE
        val positionLabel = AuxBarInlineInspector.positions.first { it.second == config.position }.first
        auxBarStructureTitle.text = getString(R.string.text_keyboard_layout_aux_bar_title, getString(positionLabel))
        auxBarStructureKeys.removeAllViews()
        if (config.usesT9Keys()) {
            val count = (config.t9 ?: AuxBarT9Config()).symbols.size
            addAuxBarStructureChip(getString(R.string.text_keyboard_layout_aux_bar_t9_symbols_count, count),
                EditorKeyPosition(AUX_BAR_SYMBOLS_ROW, 0))
        }
        activeAuxBarKeys(entry, config).forEachIndexed { index, key ->
            addAuxBarStructureChip(buildKeyLabelForEditor(key), EditorKeyPosition(AUX_BAR_KEY_ROW, index))
        }
    }

    private fun addAuxBarStructureChip(label: String, position: EditorKeyPosition) {
        val chip = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            isSelected = position == selectedKey
            EditorUi.tile(this, emphasized = isSelected)
            setOnClickListener { selectKey(position) }
        }
        auxBarStructureKeys.addView(chip, ViewGroup.MarginLayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            rightMargin = dp(6)
            bottomMargin = dp(6)
        })
    }

    private fun revealKeyProperties() {
        workspace.revealProperties(if (selectedKey?.isAuxBarSelection() == true) auxBarInspector else inspector)
    }

    private fun selectKey(position: EditorKeyPosition, reveal: Boolean = true, formState: Bundle? = null): Boolean {
        if (pendingGrid != null && pendingGrid?.first != position.row) return false
        val entry = currentEditingLayoutKey() ?: return false
        if (selectedKey != position || selectedLayoutKey != entry) {
            if (!finishKeyDraft()) return false
            val config = if (position.isAuxBarSelection()) effectiveAuxBarConfig(entry) ?: return false else null
            val key = when {
                config == null -> currentRowsRef.getOrNull(position.row)?.getOrNull(position.key) ?: return false
                position.row == AUX_BAR_KEY_ROW -> activeAuxBarKeys(entry, config).getOrNull(position.key) ?: return false
                position == AUX_BAR_PROPERTIES -> null
                position.row == AUX_BAR_SYMBOLS_ROW && config.usesT9Keys() -> null
                else -> return false
            }
            selectedKey = position
            selectedLayoutKey = entry
            invalidateLayoutAssistant()
            if (config == null) auxBarInspector.clear() else bindAuxBarInspector(config)
            if (key == null) inspector.clear() else bindKeyInspector(position, key, formState)
            canvasOverlay.selected = position
            updateEditingChrome()
            updateEditorPanel()
        }
        viewTabs.getTabAt(0)?.select()
        if (reveal) revealKeyProperties()
        return true
    }

    private fun bindAuxBarInspector(config: AuxBarConfig) {
        val entry = selectedLayoutKey ?: currentEditingLayoutKey() ?: return
        // A child can own just the filter while using its parent's keyboard rows.
        auxBarInspector.bind(config.copy(filterMode = dataManager.getLayoutCandidateFilterMode(currentFilterOwner())),
            t9Config = effectiveAuxBarT9Config(entry),
            keySelected = selectedKey?.row == AUX_BAR_KEY_ROW,
            symbolsSelected = selectedKey?.row == AUX_BAR_SYMBOLS_ROW)
    }

    private fun applyAuxBarProperties(config: AuxBarConfig?) {
        val entry = selectedLayoutKey ?: return
        val selection = selectedKey?.takeIf { it.isAuxBarSelection() } ?: return
        val previous = effectiveAuxBarConfig(entry) ?: return
        val switchesKeys = config == null || previous.usesT9Keys() != config.usesT9Keys()
        if (switchesKeys && !inspector.validate()) {
            bindAuxBarInspector(previous)
            return
        }
        deleteSnackbar?.dismiss()
        if (config == null) {
            dataManager.setLayoutAuxBarConfig(entry, null)
            inlineTransactionActive = false
            clearKeySelection()
            refreshAuxBarPreview()
            return
        }
        val filterOwner = currentFilterOwner()
        if (config.filterMode != dataManager.getLayoutCandidateFilterMode(filterOwner)) {
            dataManager.setLayoutCandidateFilterMode(filterOwner, config.filterMode)
        } else {
            // Keep the latest keys, symbols and colors, including edits since the form was bound.
            val owner = ensureAuxBarOwnerForEdit(entry)
            val latest = dataManager.getLayoutAuxBarConfig(owner) ?: return
            dataManager.setLayoutAuxBarConfig(owner, latest.copy(
                position = config.position, sizePercent = config.sizePercent,
                tabVisibleCount = config.tabVisibleCount, pinLastKey = config.pinLastKey
            ))
        }
        inlineTransactionActive = true
        if (switchesKeys) {
            val key = if (selection.row == AUX_BAR_KEY_ROW) activeAuxBarKeys(entry, config).getOrNull(selection.key) else null
            if (key != null) {
                bindKeyInspector(selection, key)
            } else {
                // There may be no corresponding key in the other list. Keep the bar draft editable.
                selectedKey = if (config.usesT9Keys()) EditorKeyPosition(AUX_BAR_SYMBOLS_ROW, 0) else AUX_BAR_PROPERTIES
                canvasOverlay.selected = selectedKey
                inspector.clear()
                bindAuxBarInspector(config)
                updateEditorPanel()
            }
        }
        refreshAuxBarPreview()
    }

    private fun refreshAuxBarPreview() {
        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        canvasOverlay.refresh()
        refreshAuxBarStructure()
        updateSaveButtonState()
    }

    private fun applyAuxBarT9Config(config: AuxBarT9Config) {
        val entry = selectedLayoutKey ?: return
        if (effectiveAuxBarConfig(entry)?.usesT9Keys() != true) return
        if (effectiveAuxBarT9Config(entry) == config) return
        deleteSnackbar?.dismiss()
        val owner = ensureAuxBarOwnerForEdit(entry)
        setAuxBarT9Config(owner, config)
        inlineTransactionActive = true
        refreshAuxBarPreview()
    }

    private fun showAuxBarT9ColorOptions(
        titleRes: Int,
        fieldName: String,
        customColor: Int?,
        colorRef: String?,
        fallbackColor: Int,
        onChange: (Int?, String?) -> Unit,
    ) {
        val entry = selectedLayoutKey ?: return
        KeyColorEditor.showOptions(
            context = this,
            titleRes = titleRes,
            fieldName = fieldName,
            customColor = customColor,
            colorRef = colorRef,
            fallbackColor = fallbackColor,
            launchColor = { input ->
                pendingInlineAuxBarColorEntry = entry
                auxBarInlineColorLauncher.launch(input)
            },
            onChange = onChange,
        )
    }

    private fun applyPendingInlineAuxBarColorResult() {
        if (!stateLoaded) return
        val result = pendingInlineAuxBarColorResult ?: return
        pendingInlineAuxBarColorResult = null
        val entry = pendingInlineAuxBarColorEntry ?: return
        pendingInlineAuxBarColorEntry = null
        if (entries.keys.none { LayoutJsonUtils.auxBarOwnerKey(it) == entry }) return
        val config = effectiveAuxBarConfig(entry)?.takeIf { it.usesT9Keys() } ?: return
        val t9 = effectiveAuxBarT9Config(entry)
        val updated = when (result.fieldName) {
            "aux_t9_text" -> t9.copy(textColor = result.color, textColorRef = null)
            "aux_t9_background" -> t9.copy(backgroundColor = result.color, backgroundColorRef = null)
            "aux_t9_shadow" -> t9.copy(shadowColor = result.color, shadowColorRef = null)
            else -> return
        }
        val owner = ensureAuxBarOwnerForEdit(entry)
        setAuxBarT9Config(owner, updated)
        inlineTransactionActive = true
        if (selectedLayoutKey == entry && selectedKey?.row == AUX_BAR_SYMBOLS_ROW) {
            bindAuxBarInspector(config)
        }
        refreshAuxBarPreview()
    }

    private fun bindKeyInspector(
        position: EditorKeyPosition,
        key: Map<String, Any?>,
        formState: Bundle? = null,
    ) {
        val options = Intent().apply {
            putExtra(KeyEditorActivity.EXTRA_LAYOUT_NAME, currentLayout)
            putExtra(KeyEditorActivity.EXTRA_IS_EDITING_SUBMODE_LAYOUT, selectedLayoutKey != currentLayout)
            putExtra(KeyEditorForm.EXTRA_IS_TEXT_EDITING_LAYOUT, isTextEditingLayoutKey(selectedLayoutKey))
            putExtra(KeyEditorForm.EXTRA_FOXY_OBJECT_ROW,
                currentRowsRef.getOrNull(position.row)?.let(LayoutJsonUtils::rowMetadata)?.get("objectForm") == true)
            putExtra(KeyEditorActivity.EXTRA_CURRENT_SUBMODE_LABEL, previewSubModeLabel)
            putExtra(KeyEditorActivity.EXTRA_HAS_MULTI_SUBMODE_SUPPORT,
                subModeManager.isCurrentLayoutRime(currentLayout.orEmpty()) || subModeSpinnerSelectionMap.size > 2)
            putStringArrayListExtra(KeyEditorActivity.EXTRA_AVAILABLE_LAYOUT_TARGETS, ArrayList(entries.keys.sorted()))
        }
        inspector.bind(position, key, options, formState)
    }

    private fun legacySwipeTargetsUp() = LayoutJsonUtils.legacySwipeTargetsUpFromSettings(
        AppPrefs.getInstance().keyboard.swipeSymbolDirection.getValue(), ThemeManager.prefs.punctuationPosition.getValue()
    )

    private fun selectedKeyData(): Map<String, Any?>? {
        val position = selectedKey ?: return null
        if (position.isAuxBarSelection()) {
            if (position.row != AUX_BAR_KEY_ROW) return null
            val entry = selectedLayoutKey ?: return null
            val config = effectiveAuxBarConfig(entry) ?: return null
            return activeAuxBarKeys(entry, config).getOrNull(position.key)
        }
        return selectedLayoutKey?.let(entries::get)?.getOrNull(position.row)?.getOrNull(position.key)
    }

    private fun swapSelectedKeySwipes() {
        val position = selectedKey ?: return
        val draft = selectedKeyData()?.let(::copyKeyData) ?: return
        if (!LayoutKeyOperations.swapSwipeDirections(draft, legacySwipeTargetsUp())) return
        inspector.onDraft(draft)
        bindKeyInspector(position, draft)
    }

    // A pending grid addresses keys by their original indices. Limit structural changes and
    // layout switches until it fits, while allowing edits to those keys between drags.
    private fun finishInlineEdit(): Boolean = pendingGrid == null && finishKeyDraft()

    private fun finishKeyDraft(): Boolean {
        if (!inspector.validate()) return false
        if (inlineTransactionActive) {
            inlineTransactionActive = false
            updateSaveButtonState()
            selectedKey?.takeIf { it.row >= 0 }?.let { rowsAdapter?.notifyRowChanged(it.row) }
        }
        return true
    }

    private fun clearKeySelection() {
        selectedKey = null
        selectedLayoutKey = null
        invalidateLayoutAssistant()
        inspector.clear()
        auxBarInspector.clear()
        canvasOverlay.selected = null
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.hideSoftInputFromWindow(ui.windowToken, 0)
        updateEditingChrome()
        updateEditorPanel()
    }

    private fun cancelInlineEdit() {
        val position = selectedKey
        val layout = selectedLayoutKey
        if (inlineTransactionActive && position?.isAuxBarSelection() == true) {
            editHistory.current?.document?.restoreAuxBarState(dataManager)
            inlineTransactionActive = false
            clearKeySelection()
            refreshAuxBarPreview()
            return
        }
        val previous = editHistory.current?.document?.entries?.get(layout)?.getOrNull(position?.row ?: -1)
            ?.getOrNull(position?.key ?: -1)
        if (inlineTransactionActive && position != null && layout != null && previous != null) {
            entries[layout]?.getOrNull(position.row)?.set(position.key, copyKeyData(previous))
        }
        inlineTransactionActive = false
        clearKeySelection()
        rowsAdapter?.updateRows(currentRowsRef)
        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        updateSaveButtonState()
    }

    private fun updateEditingChrome() {
        canvasHint.visibility = if (selectedKey == null && editorPanel == EditorPanel.KEY) View.VISIBLE else View.GONE
        // Selection must never remove the controls used to switch layout/schema/variant.
        spinnerContainer.visibility = View.VISIBLE
        subModeOptionsColumn.visibility = View.VISIBLE
        val supportsCompositionPreview = currentLayout != TEXT_EDITOR_LAYOUT_NAME
        if (!supportsCompositionPreview && previewComposing) {
            previewComposing = false
            composingPreviewCheckBox.setOnCheckedChangeListener(null)
            composingPreviewCheckBox.isChecked = false
            composingPreviewCheckBox.setOnCheckedChangeListener { _, isChecked ->
                onComposingPreviewToggled(isChecked)
            }
        }
        composingPreviewCheckBox.visibility = if (supportsCompositionPreview) View.VISIBLE else View.GONE
        createDedicatedButton.visibility = if (previewSubModeLabel != null && currentLayout?.let { resolveExistingSubModeKey(it) == null } == true && !editingSplit) View.VISIBLE else View.GONE
        // Undo/redo and the save state stay reachable while the soft keyboard is up: the whole
        // strip used to disappear exactly when the user is editing a field.
        addLayoutButton.visibility = if (imeVisible) View.GONE else View.VISIBLE
        exitBackCallback?.isEnabled = !stateLoaded || selectedKey != null || hasChanges()
    }

    private fun onComposingPreviewToggled(isChecked: Boolean) {
        if (previewComposing == isChecked) return
        previewComposing = isChecked
        invalidateLayoutAssistant()
        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        canvasOverlay.refresh()
    }

    private fun showRowWeightConflict() {
        showToast(getString(R.string.layout_editor_row_weight_conflict))
    }

    private fun moveCanvasKey(source: EditorKeyPosition, target: EditorKeyPosition) {
        if (source.isAuxBarSelection() || target.isAuxBarSelection()) return
        if (!finishInlineEdit()) return
        val moved = LayoutKeyOperations.move(currentRowsRef, source, target, ::showRowWeightConflict) ?: return
        clearKeySelection()
        rowsAdapter?.updateRows(currentRowsRef)
        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        updateSaveButtonState()
        selectKey(moved)
    }

    private fun duplicateSelectedKey() {
        val position = selectedKey ?: return
        if (!finishInlineEdit()) return
        val row = currentRowsRef.getOrNull(position.row) ?: return
        val key = row.getOrNull(position.key) ?: return
        if (LayoutJsonUtils.isGridRow(row)) {
            val settings = KeyboardGridSettings.from(key)
            val copy = settings?.copyIntoEmpty(row, position.key)
            if (copy == null) {
                showToast(getString(R.string.layout_editor_grid_no_space))
                return
            }
            row.add(copy)
            clearKeySelection()
            rowsAdapter?.notifyRowChanged(position.row)
            currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
            updateSaveButtonState()
            selectKey(EditorKeyPosition(position.row, row.lastIndex))
            return
        }
        val copy = copyKeyData(key).apply {
            remove("splitAfter")
            remove("splitRowDisabled")
            remove(LayoutJsonUtils.ROW_METADATA_FIELD)
        }
        val rowMetadata = LayoutJsonUtils.rowMetadata(row)
        row.add(position.key + 1, copy)
        LayoutJsonUtils.setRowMetadata(row, rowMetadata)
        clearKeySelection()
        rowsAdapter?.notifyRowChanged(position.row)
        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        updateSaveButtonState()
        selectKey(EditorKeyPosition(position.row, position.key + 1))
    }

    private fun auxBarKeysForEdit(entry: String, t9: Boolean): MutableList<MutableMap<String, Any?>> =
        if (t9) effectiveAuxBarT9Config(entry).keys.map(::copyKeyData).toMutableList()
        else effectiveAuxBarKeys(entry).map(::copyKeyData).toMutableList()

    private fun saveAuxBarKeys(entry: String, t9: Boolean, keys: List<MutableMap<String, Any?>>) {
        val owner = ensureAuxBarOwnerForEdit(entry)
        if (t9) {
            val config = dataManager.getLayoutAuxBarT9Config(owner)
            setAuxBarT9Config(owner, config.copy(keys = keys))
        } else {
            dataManager.setLayoutAuxBarKeys(owner, keys)
        }
    }

    private fun applyAuxBarKeyDraft(index: Int, draft: MutableMap<String, Any?>) {
        val entry = selectedLayoutKey ?: return
        val config = effectiveAuxBarConfig(entry) ?: return
        if (selectedKey?.row != AUX_BAR_KEY_ROW) return
        val t9 = config.usesT9Keys()
        val keys = auxBarKeysForEdit(entry, t9)
        if (index !in keys.indices) return
        deleteSnackbar?.dismiss()
        keys[index] = copyKeyData(draft)
        saveAuxBarKeys(entry, t9, keys)
        inlineTransactionActive = true
        refreshAuxBarPreview()
    }

    private fun duplicateSelectedAuxBarKey() {
        val position = selectedKey ?: return
        if (position.row != AUX_BAR_KEY_ROW || !finishInlineEdit()) return
        val entry = selectedLayoutKey ?: return
        val config = effectiveAuxBarConfig(entry) ?: return
        val t9 = config.usesT9Keys()
        val keys = auxBarKeysForEdit(entry, t9)
        val key = keys.getOrNull(position.key) ?: return
        keys.add(position.key + 1, copyKeyData(key).apply {
            remove("splitAfter")
            remove("splitRowDisabled")
        })
        saveAuxBarKeys(entry, t9, keys)
        clearKeySelection()
        refreshAuxBarPreview()
        selectKey(EditorKeyPosition(AUX_BAR_KEY_ROW, position.key + 1))
    }

    private fun deleteSelectedAuxBarKey() {
        val position = selectedKey ?: return
        if (position.row != AUX_BAR_KEY_ROW) return
        val entry = selectedLayoutKey ?: return
        val config = effectiveAuxBarConfig(entry) ?: return
        val t9 = config.usesT9Keys()
        val keys = auxBarKeysForEdit(entry, t9)
        if (position.key !in keys.indices) return
        keys.removeAt(position.key)
        saveAuxBarKeys(entry, t9, keys)
        inlineTransactionActive = false
        clearKeySelection()
        refreshAuxBarPreview()
        showDeleteUndo()
    }

    private fun deleteSelectedKey() {
        if (pendingGrid != null) return
        val position = selectedKey ?: return
        // Deleting also intentionally discards an unfinished field on this key.
        inlineTransactionActive = false
        val row = currentRowsRef.getOrNull(position.row) ?: return
        if (position.key !in row.indices) return
        if (LayoutJsonUtils.isGridRow(row) && row.size == 1) {
            confirmDeleteRow(position.row)
            return
        }
        LayoutKeyOperations.removeKey(row, position.key)
        clearKeySelection()
        rowsAdapter?.notifyRowChanged(position.row)
        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        updateSaveButtonState()
        showDeleteUndo()
    }

    private fun updateToolbarSubtitle() {
        toolbar.subtitle = currentEditingSubtitle()
    }

    private fun resolvePreviewLabel(): String? =
        previewSubModeLabel?.takeIf { it.isNotBlank() }

    private fun resolveExistingSubModeKey(layoutName: String): String? {
        val storedLabel = subModeManager.resolveStorageLabel(layoutName, previewSubModeLabel) ?: return null
        return LayoutJsonUtils.entryKeyOf(layoutName, storedLabel, LayoutVariant.Docked)
            .takeIf { entries.containsKey(it) }
    }

    private fun currentEditingSubtitle(): String? {
        val layout = currentLayout?.takeIf { it.isNotBlank() } ?: return null
        return listOf(
            displayProfile(currentLayoutProfile), layout,
            currentEditingLayoutKey()?.let { LayoutJsonUtils.subLayoutLabelFromEntryKey(it, layout) }
                ?: getString(R.string.default_),
            getString(if (editingSplit) R.string.layout_editor_split else R.string.layout_editor_normal)
        ).joinToString(" › ")
    }

    /**
     * 当前正在编辑的那个**子布局**的显示名：方案名，或「默认」。
     *
     * 分体排列挂在子布局上，提示文案要说清"是哪一份子布局的分体布局"，否则用户在
     * 「仓颉 + 分体」下看到一句"正在编辑分体布局"，无从判断改的是不是自己想的那个方案。
     */
    private fun splitLayoutTargetLabel(layoutName: String): String =
        previewSubModeLabel?.takeIf { it.isNotBlank() }
            ?: getString(R.string.default_)

    /**
     * 某个子模式选项实际编辑的条目键。
     *
     * 方案有专用布局时就是它自己；否则回落到基础布局。返回的 `"$layoutName:default"` 不是真实
     * 条目，只作为"正在编辑基础布局"的标记，与本文件既有约定一致。
     *
     * @param subModeLabel 下拉框选中的子模式标签；null 表示选中的是「默认」项
     */
    private fun editingTargetFor(layoutName: String, subModeLabel: String?): String {
        subModeManager.resolveStorageLabel(layoutName, subModeLabel)?.let { storedLabel ->
            LayoutJsonUtils.entryKeyOf(layoutName, storedLabel, LayoutVariant.Docked)
                .takeIf { entries.containsKey(it) }?.let { return it }
        }
        return "$layoutName:default"
    }

    /**
     * 按"实际会被编辑的条目"提示用户：方案有专用布局就报方案名，否则说明编辑的是默认（基础）布局。
     *
     * 提示只反映真实编辑目标，避免"下拉框停在某方案、实际改的却是基础布局"这种无声错位。
     */
    private fun showEditingTargetToast(layoutName: String, subModeLabel: String?) {
        if (editingSplitEntryKey() != null) {
            showToast(
                getString(
                    R.string.text_keyboard_layout_editing_split_layout,
                    splitLayoutTargetLabel(layoutName)
                )
            )
            return
        }
        if (subModeLabel != null && editingTargetFor(layoutName, subModeLabel) != "$layoutName:default") {
            showToast(getString(R.string.text_keyboard_layout_editing_submode, subModeLabel))
        } else {
            showToast(getString(R.string.text_keyboard_layout_editing_default, layoutName))
        }
    }

    /**
     * 在当前布局的候选子模式里挑一个"确实有专用布局"的标签。
     *
     * 没有这种标签时返回 null，表示应当停在「默认」项，也就是编辑基础布局。
     */
    private fun firstLabelWithDedicatedLayout(layoutName: String, labels: List<String>): String? =
        labels.firstOrNull { editingTargetFor(layoutName, it) != "$layoutName:default" }

    private val provider: ConfigProvider = ConfigProviders.provider
    private var layoutFile: File? = null
    private var currentLayoutProfile: String = UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE
    private val fcitxConnection: FcitxConnection by lazy {
        FcitxDaemon.connect(FCITX_CONNECTION_NAME)
    }

    // 数据管理器
    private val dataManager = LayoutDataManager(this)
    private val entries get() = dataManager.entries

    private val previewManager by lazy {
        KeyboardPreviewManager(
            this,
            previewKeyboardContainer,
            dataManager.entries,
            layoutHeightPercentOverrideProvider = { layoutKey ->
                resolveLayoutPreviewHeightPercent(
                    layoutKey, resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
                    dataManager.layoutHeightPercentOverrides, dataManager.layoutHeightPercentOverridesLandscape
                )
            },
            layoutAuxBarConfigProvider = ::effectiveAuxBarConfig,
            layoutAuxBarKeysProvider = ::effectiveAuxBarKeys,
            candidateFilterProvider = { dataManager.getLayoutCandidateFilterMode(it).value },
            subModeNameToIdProvider = {
                subModeManager.nameToIdMap
            },
            // 预览键盘宽度永远够不到分体阈值，不强制的话，用户编辑分体布局时看到的
            // 却是普通排列的渲染——"改了没生效"的经典误判。
            forcedVariantProvider = {
                if (editingSplit) LayoutVariant.Split else LayoutVariant.Docked
            },
            composingPreviewProvider = { previewComposing }

        )
    }
    
    private val pendingEditorResults = LayoutEditorResultStore()

    private val keyEditorLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            pendingEditorResults.receive(LayoutEditorResultStore.Channel.KEY, result)
            applyPendingEditorResults()
        }

    private val auxBarKeyEditorLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            pendingEditorResults.receive(LayoutEditorResultStore.Channel.AUX, result)
            applyPendingEditorResults()
            if (result.resultCode != RESULT_OK) auxBarKeyConfigDraft = null
        }

    private var pendingInlineAuxBarColorEntry: String? = null
    private var pendingInlineAuxBarColorResult: ThemeColorEditorActivity.EditorResult? = null
    private val auxBarInlineColorLauncher = registerForActivityResult(ThemeColorEditorActivity.Contract()) { result ->
        if (result == null) {
            pendingInlineAuxBarColorEntry = null
            pendingInlineAuxBarColorResult = null
        } else {
            pendingInlineAuxBarColorResult = result
            applyPendingEditorResults()
        }
    }

    private fun applyPendingEditorResults() {
        if (stateLoaded) {
            applyPendingAuxBarSymbolsResult()
            applyPendingInlineAuxBarColorResult()
        }
        while (stateLoaded) {
            val result = pendingEditorResults.takeNext() ?: return
            val target = result.target
            if (target != null && target.profile != currentLayoutProfile) {
                showToast(getString(R.string.text_keyboard_layout_save_failed))
                continue
            }
            when (result.channel) {
                LayoutEditorResultStore.Channel.KEY, LayoutEditorResultStore.Channel.AUX -> {
                    val entry = target?.entry ?: currentEditingLayoutKey() ?: continue
                    if (entry !in entries) {
                        showToast(getString(R.string.text_keyboard_layout_save_failed))
                        continue
                    }
                    if (result.channel == LayoutEditorResultStore.Channel.KEY) applyKeyEditorResult(result.data, entry)
                    else {
                        applyAuxBarKeyEditorResult(result.data, entry, target?.t9 == true)
                        auxBarKeyConfigDraft = null
                    }
                }
                LayoutEditorResultStore.Channel.PROFILE -> applyLayoutProfileResult(result.data)
                LayoutEditorResultStore.Channel.LAYOUT -> applyLayoutNameResult(result.data)
                LayoutEditorResultStore.Channel.IMAGE -> result.data.data?.let(::importFromQrLongImage)
                LayoutEditorResultStore.Channel.SCAN -> result.data.getStringExtra("scan_content")?.let(::addImportedChunkFromText)
            }
        }
    }

    private fun applyPendingAuxBarSymbolsResult() {
        val result = pendingAuxBarSymbolsResult ?: return
        pendingAuxBarSymbolsResult = null
        val entry = result.getString(AuxBarT9SymbolsDialog.ENTRY) ?: return
        // The dialog returns the shared owner, which may have only a split row entry.
        if (result.getString(AuxBarT9SymbolsDialog.PROFILE) != currentLayoutProfile ||
            entries.keys.none { LayoutJsonUtils.auxBarOwnerKey(it) == entry }) {
            showToast(getString(R.string.text_keyboard_layout_save_failed))
            return
        }
        val inline = selectedLayoutKey?.let(LayoutJsonUtils::auxBarOwnerKey) == entry &&
            selectedKey?.isAuxBarSelection() == true
        if (inline) ensureAuxBarOwnerForEdit(entry)
        // A newly created bar must keep the launch-time position/count while the color page is open.
        if (dataManager.getLayoutAuxBarConfig(entry) == null) {
            result.getBundle(AuxBarT9SymbolsDialog.BAR_DRAFT)?.let { saved ->
                dataManager.setLayoutAuxBarConfig(entry, AuxBarConfig(
                    AuxBarPosition.entries.firstOrNull { it.name == saved.getString("position") } ?: AuxBarPosition.Left,
                    saved.getFloat("size", 15f), saved.getFloat("count", AuxBarConfig.DEFAULT_TAB_VISIBLE_COUNT),
                    saved.getBoolean("pin", true), CandidateFilterMode.fromValue(saved.getString("filter"))))
            }
        }
        val latest = dataManager.getLayoutAuxBarT9Config(entry)
        setAuxBarT9Config(entry, latest.copy(
            symbols = result.getStringArrayList(AuxBarT9SymbolsDialog.SYMBOLS)?.toList() ?: latest.symbols,
            backgroundColor = if (result.containsKey(AuxBarT9SymbolsDialog.BACKGROUND_COLOR))
                result.getInt(AuxBarT9SymbolsDialog.BACKGROUND_COLOR) else null,
            backgroundColorRef = result.getString(AuxBarT9SymbolsDialog.BACKGROUND_REF),
            textColor = if (result.containsKey(AuxBarT9SymbolsDialog.TEXT_COLOR))
                result.getInt(AuxBarT9SymbolsDialog.TEXT_COLOR) else null,
            textColorRef = result.getString(AuxBarT9SymbolsDialog.TEXT_REF),
            shadowColor = if (result.containsKey(AuxBarT9SymbolsDialog.SHADOW_COLOR))
                result.getInt(AuxBarT9SymbolsDialog.SHADOW_COLOR) else null,
            shadowColorRef = result.getString(AuxBarT9SymbolsDialog.SHADOW_REF)))
        if (auxBarDialogLayoutKey == entry) refreshAuxBarKeysInDialog()
        if (inline) {
            inlineTransactionActive = true
            effectiveAuxBarConfig(entry)?.let(::bindAuxBarInspector)
        }
        refreshAuxBarPreview()
    }

    private fun applyKeyEditorResult(data: Intent, entry: String) {
        val action = data.getStringExtra(KeyEditorActivity.EXTRA_RESULT_ACTION) ?: return
        val rowIndex = data.getIntExtra(KeyEditorActivity.EXTRA_ROW_INDEX, -1)
        val keyIndex = if (data.hasExtra(KeyEditorActivity.EXTRA_KEY_INDEX)) {
            data.getIntExtra(KeyEditorActivity.EXTRA_KEY_INDEX, -1).takeIf { it >= 0 } ?: return
        } else null
        val rows = entries[entry] ?: return
        val addingGrid = keyIndex == null && rowIndex == rows.size
        val target = if (addingGrid) mutableListOf<MutableMap<String, Any?>>() else rows.getOrNull(rowIndex) ?: return
        if (keyIndex != null && keyIndex !in target.indices) return
        val visible = entry == currentEditingLayoutKey()
        when (action) {
            KeyEditorActivity.RESULT_ACTION_SAVE -> {
                val key = data.serializable<HashMap<String, Any?>>(KeyEditorActivity.EXTRA_RESULT_KEY_DATA)
                    ?.toMutableMap() ?: return
                // A returned edit may have outlived its target. Validate before publishing it
                // so a stale grid slot cannot turn an ordinary row into a partial grid.
                val grid = addingGrid || LayoutJsonUtils.isGridRow(target)
                if (grid != LayoutJsonUtils.hasGridDimensions(key)) return
                if (grid) {
                    val candidate = target.toMutableList()
                    if (keyIndex == null) candidate.add(key) else candidate[keyIndex] = key
                    if (runCatching { LayoutJsonUtils.layoutRowToJson(candidate) }.isFailure) {
                        if (visible) showToast(getString(R.string.layout_editor_grid_geometry_invalid))
                        return
                    }
                }
                if (visible) clearKeySelection()
                if (keyIndex == null) target.add(key) else LayoutKeyOperations.replaceKey(target, keyIndex, key)
                normalizeRowHeightPercent(target)
                if (addingGrid) rows.add(target)
            }
            KeyEditorActivity.RESULT_ACTION_DELETE -> {
                if (keyIndex == null) return
                if (target.size == 1 && LayoutJsonUtils.isGridRow(target)) {
                    if (visible) confirmDeleteRow(rowIndex)
                    return
                }
                if (visible) clearKeySelection()
                LayoutKeyOperations.removeKey(target, keyIndex)
            }
            else -> return
        }
        if (visible) {
            if (addingGrid) {
                rowsAdapter?.notifyRowInserted(rowIndex)
            } else {
                rowsAdapter?.notifyRowChanged(rowIndex)
            }
            currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        }
        updateSaveButtonState()
        if (action == KeyEditorActivity.RESULT_ACTION_DELETE) showDeleteUndo()
    }

    /** T9 edits are normal unsaved document edits, even before the parent dialog is confirmed. */
    private fun setAuxBarT9Config(entry: String, config: AuxBarT9Config) {
        if (dataManager.getLayoutAuxBarConfig(entry) == null) {
            val draft = auxBarDialogConfigDraft?.takeIf {
                auxBarDialogLayoutKey == LayoutJsonUtils.auxBarOwnerKey(entry)
            }?.invoke() ?: auxBarKeyConfigDraft?.takeIf {
                it.getString("profile") == currentLayoutProfile &&
                    it.getString("entry") == LayoutJsonUtils.auxBarOwnerKey(entry)
            }?.let { saved ->
                AuxBarConfig(
                    AuxBarPosition.entries.firstOrNull { it.name == saved.getString("position") } ?: AuxBarPosition.Left,
                    saved.getFloat("size", 15f), saved.getFloat("count", AuxBarConfig.DEFAULT_TAB_VISIBLE_COUNT),
                    saved.getBoolean("pin", true), CandidateFilterMode.fromValue(saved.getString("filter")))
            } ?: AuxBarConfig(AuxBarPosition.Left, 15f, pinLastKey = true,
                filterMode = dataManager.getLayoutCandidateFilterMode(entry))
            dataManager.setLayoutAuxBarConfig(entry, draft.copy(t9 = config))
        }
        dataManager.setLayoutAuxBarT9Config(entry, config)
    }

    private fun applyAuxBarKeyEditorResult(data: Intent, entry: String, t9: Boolean = false) {
        val action = data.getStringExtra(KeyEditorActivity.EXTRA_RESULT_ACTION) ?: return
        val keyIndex = if (data.hasExtra(KeyEditorActivity.EXTRA_KEY_INDEX)) {
            data.getIntExtra(KeyEditorActivity.EXTRA_KEY_INDEX, -1).takeIf { it >= 0 } ?: return
        } else null
        val t9Config = if (t9) dataManager.getLayoutAuxBarT9Config(entry) else null
        val keys = if (t9Config != null) t9Config.keys.map { it.toMutableMap() }.toMutableList()
            else dataManager.getLayoutAuxBarKeysRef(entry)
        if (keyIndex != null && keyIndex !in keys.indices) return
        when (action) {
            KeyEditorActivity.RESULT_ACTION_SAVE -> {
                val key = data.serializable<HashMap<String, Any?>>(KeyEditorActivity.EXTRA_RESULT_KEY_DATA)
                    ?.toMutableMap() ?: return
                if (keyIndex == null) keys.add(key) else keys[keyIndex] = key
            }
            KeyEditorActivity.RESULT_ACTION_DELETE -> {
                if (keyIndex == null) return
                keys.removeAt(keyIndex)
            }
            else -> return
        }
        if (t9Config != null) setAuxBarT9Config(entry, t9Config.copy(keys = keys))
        if (entry == currentEditingLayoutKey() ||
            LayoutJsonUtils.auxBarOwnerKey(entry) == auxBarDialogLayoutKey) {
            refreshAuxBarKeysInDialog()
            currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        }
        updateSaveButtonState()
    }

    private val layoutFileInputLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val fallback = LayoutFileProfileInputActivity.consumePendingResultPayload()
            val data = if (result.resultCode == RESULT_OK) result.data ?: fallback?.resultIntent
                ?: fallback?.let { Intent().apply {
                    putExtra(LayoutFileProfileInputActivity.EXTRA_ACTION, it.action)
                    putExtra(LayoutFileProfileInputActivity.EXTRA_RESULT_PROFILE, it.profile)
                    putExtra(LayoutFileProfileInputActivity.EXTRA_RESULT_COPY_CURRENT, it.copyCurrent)
                } } else result.data
            pendingEditorResults.receive(LayoutEditorResultStore.Channel.PROFILE, ActivityResult(result.resultCode, data))
            applyPendingEditorResults()
        }

    private fun applyLayoutProfileResult(data: Intent) {
        val action = data.getStringExtra(LayoutFileProfileInputActivity.EXTRA_ACTION)
        if (action.isNullOrBlank()) {
            showToast(getString(R.string.text_keyboard_layout_save_failed))
            return
        }
        val normalized = UserConfigFiles.normalizeTextKeyboardLayoutProfile(
            data.getStringExtra(LayoutFileProfileInputActivity.EXTRA_RESULT_PROFILE).orEmpty())
        if (normalized.isNullOrBlank()) {
            showToast(getString(R.string.text_keyboard_layout_file_name_invalid))
            return
        }
        when (action) {
            LayoutFileProfileInputActivity.ACTION_CREATE -> createLayoutProfileFromInput(normalized,
                data.getBooleanExtra(LayoutFileProfileInputActivity.EXTRA_RESULT_COPY_CURRENT, true))
            LayoutFileProfileInputActivity.ACTION_RENAME -> renameLayoutProfileFromInput(normalized)
        }
    }

    private val layoutNameInputLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            pendingEditorResults.receive(LayoutEditorResultStore.Channel.LAYOUT, result)
            applyPendingEditorResults()
        }

    private fun applyLayoutNameResult(data: Intent) {
        createGlobalSharedLayout(data.getStringExtra(LayoutNameInputActivity.EXTRA_RESULT_LAYOUT_NAME).orEmpty(),
            data.getStringExtra(LayoutNameInputActivity.EXTRA_RESULT_COPY_SOURCE))
    }

    // 子模式管理器
    private lateinit var subModeManager: SubModeManager

    // 当前状态（委托给 dataManager）
    private var currentLayout: String? = null
        set(value) {
            field = value
            updateToolbarSubtitle()
        }
    private var previewSubModeLabel: String? = null
        set(value) {
            field = value
            updateToolbarSubtitle()
        }

    /**
     * 是否正在编辑**当前子布局**的分体键盘布局。
     *
     * 与 [previewSubModeLabel]（选哪个方案）正交：两者一起决定编辑的是
     * `rime:倉頡五代:__variant__:split` 这样一个具体条目。勾选框就长在方案下拉框下面，
     * 所以"哪个子布局"永远是用户此刻在下拉框里选中的那个——不会出现"以为在改仓颉、
     * 实际改的是布局本体"这种错位。
     *
     * 它同时是预览键盘的形态强制源：预览容器不够宽、永远判定不出分体，不强制的话用户
     * 编辑分体布局时看到的仍是普通排列。
     */
    private var editingSplit: Boolean = false
        set(value) {
            field = value
            updateToolbarSubtitle()
        }

    /**
     * 子模式下拉框的「显示位置 → 子模式标签」映射，见 [SubModeManager.buildSpinnerSelectionMap]。
     * null（位置 0）是显式「默认」项，代表基础布局。
     *
     * 读下拉框选中的值时必须查这张表，不能读 `selectedItem` 文本：首项显示的是「默认」这类
     * 本地化文案，直接当标签用会去找 `entries["rime:默认"]` 这种不存在的键。
     */
    private var subModeSpinnerSelectionMap: List<String?> = emptyList()

    private var pendingManagerAction: String? = null
    private var lastEditingTarget: String? = null
    private var saveMenuItem: MenuItem? = null
    private val qrChunkCollector = QrChunkCollector()

    // 缓存 IMEs 用于 spinner 显示
    private var allImesFromJson: Array<InputMethodEntry> = emptyArray()
    private var layoutSpinnerNameMap: Map<String, String> = emptyMap()

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@registerForActivityResult
        pendingEditorResults.receive(LayoutEditorResultStore.Channel.IMAGE, ActivityResult(RESULT_OK, Intent().setData(uri)))
        applyPendingEditorResults()
    }

    private val cameraPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            cameraScanLauncher.launch(QrScanOptions.forPrompt(getString(R.string.text_keyboard_layout_qr_scan_prompt)))
        } else {
            showToast(getString(R.string.text_keyboard_layout_qr_camera_permission_denied))
        }
    }

    private val cameraScanLauncher = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { result ->
        val content = result?.contents ?: return@registerForActivityResult
        pendingEditorResults.receive(LayoutEditorResultStore.Channel.SCAN,
            ActivityResult(RESULT_OK, Intent().putExtra("scan_content", content)))
        applyPendingEditorResults()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingAssistantUiState = savedInstanceState?.getBundle(STATE_ASSISTANT_UI)
        restoreEditorPanel = EditorPanel.entries.getOrElse(savedInstanceState?.getInt(STATE_EDITOR_PANEL,
            if (savedInstanceState?.getBoolean(STATE_STRUCTURE_PANEL) == true) EditorPanel.STRUCTURE.ordinal else 0) ?: 0) { EditorPanel.KEY }
        pendingWorkspaceScroll = savedInstanceState?.getIntArray(STATE_WORKSPACE_SCROLL)
        previewComposing = savedInstanceState?.getBoolean(STATE_PREVIEW_COMPOSING, false) ?: false
        canvasOverlay.swapGridKeys = savedInstanceState?.getBoolean(STATE_GRID_SWAP) == true
        inlineKeyResults.restoreState(savedInstanceState)
        pendingEditorSelection = savedInstanceState?.let { state -> Bundle().apply {
            putString(STATE_CURRENT_LAYOUT, state.getString(STATE_CURRENT_LAYOUT))
            putString(STATE_PREVIEW_SUBMODE, state.getString(STATE_PREVIEW_SUBMODE))
            putBoolean(STATE_PREVIEW_SUBMODE_IS_DEFAULT_ITEM,
                state.getBoolean(STATE_PREVIEW_SUBMODE_IS_DEFAULT_ITEM, false))
            putBoolean(STATE_EDITING_SPLIT, state.getBoolean(STATE_EDITING_SPLIT, false))
            putBundle(STATE_GRID_DRAFT, state.getBundle(STATE_GRID_DRAFT))
            putBoolean(STATE_PREVIEW_COMPOSING,
                state.getBoolean(STATE_PREVIEW_COMPOSING, false))
        } }
        pendingInlineKeyState = savedInstanceState?.takeIf { it.containsKey("inline_key_row") }?.let { state ->
            Bundle().apply {
                putInt("inline_key_row", state.getInt("inline_key_row"))
                putInt("inline_key_index", state.getInt("inline_key_index"))
                putString("inline_key_layout", state.getString("inline_key_layout"))
                putBundle("inline_key_form", state.getBundle("inline_key_form"))
            }
        }
        setContentView(ui)
        ViewCompat.setOnApplyWindowInsetsListener(ui) { view, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()).top
            if (view.paddingTop != top) view.updatePadding(top = top)
            val shown = insets.isVisible(WindowInsetsCompat.Type.ime())
            if (imeVisible != shown) {
                imeVisible = shown
                updateEditingChrome()
            }
            WindowInsetsCompat.Builder(insets).setInsets(WindowInsetsCompat.Type.statusBars(), androidx.core.graphics.Insets.NONE).build()
        }
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setTitle(R.string.edit_text_keyboard_layout)

        // Intercept back before any state loads, so an unsaved exit is always caught.
        registerBackCallback()


        // 初始化子模式管理器（必须在 loadState 之前）
        subModeManager = SubModeManager(fcitxConnection, allImesFromJson, dataManager.entries, dataManager::ownerKeys)
        // A resumed editor owns its original file even if the active keyboard profile changed.
        currentLayoutProfile = savedInstanceState?.getString(STATE_LAYOUT_PROFILE)
            ?.let(UserConfigFiles::normalizeTextKeyboardLayoutProfile)
            ?: UserConfigFiles.normalizeTextKeyboardLayoutProfile(intent.getStringExtra(EXTRA_INITIAL_PROFILE).orEmpty())
            ?: currentActiveProfile()
        pendingEditorResults.restore(savedInstanceState)
        auxBarKeyConfigDraft = savedInstanceState?.getBundle("aux_bar_key_config_draft")
        pendingAuxBarSymbolsResult = savedInstanceState?.getBundle("pending_aux_bar_symbols_result")
        pendingInlineAuxBarColorEntry = savedInstanceState?.getString("inline_aux_bar_color_entry")
        if (savedInstanceState?.getBoolean("inline_aux_bar_color_result_pending") == true) {
            val color = if (savedInstanceState.getBoolean("inline_aux_bar_color_result_has_color"))
                savedInstanceState.getInt("inline_aux_bar_color_result_color") else null
            pendingInlineAuxBarColorResult = ThemeColorEditorActivity.EditorResult(
                savedInstanceState.getString("inline_aux_bar_color_result_field").orEmpty(), color
            )
        }
        supportFragmentManager.setFragmentResultListener(AuxBarT9SymbolsDialog.RESULT_KEY, this) { _, result ->
            pendingAuxBarSymbolsResult = Bundle(result)
            applyPendingEditorResults()
        }
        layoutFile = UserConfigFiles.textKeyboardLayoutJson(currentLayoutProfile)
        // Synchronous, because onSaveInstanceState may run before loadState() completes.
        savedInstanceState?.let(::captureDraftReference)

        pendingManagerAction = savedInstanceState?.getString(EXTRA_MANAGER_ACTION)
            ?: if (savedInstanceState == null) intent.getStringExtra(EXTRA_MANAGER_ACTION) else null

        // loadState() reads the layout file on IO, so the rest of setup runs after it.
        lifecycleScope.launch {
            loadState()
            if (isFinishing) return@launch
            // Restore an unsaved edit across a configuration change. loadState() has already
            // read the file, so the draft (if any) simply replaces the in-memory entries.
            savedInstanceState?.let { restoreDraftState(it) }
            pendingEditorSelection = null
            // Only now do the in-memory entries represent the user's data; see
            // onSaveInstanceState, which must not snapshot over the draft before this point.
            // Clearing the inline copy in the same non-suspending stretch keeps that handover
            // atomic: either the Bundle still carries it, or memory is authoritative.
            pendingInlineDraftJson = null
            stateLoaded = true
            initializeHistory()
            updateSaveButtonState()

            buildSpinner()
            buildSubModeSpinner()
            normalizeEditingSplit()
            buildRows()
            updateEditingChrome()
            pendingInlineKeyState?.let { state ->
                if (state.getString("inline_key_layout") == currentEditingLayoutKey()) {
                    selectKey(EditorKeyPosition(state.getInt("inline_key_row"), state.getInt("inline_key_index")),
                        reveal = false, formState = state.getBundle("inline_key_form"))
                }
            }
            pendingInlineKeyState = null
            viewTabs.getTabAt(restoreEditorPanel.ordinal)?.select()
            restoreEditorPanel = EditorPanel.KEY
            applyPendingEditorResults()
            run { val layoutName = currentLayout ?: return@run; previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection) }
            workspace.restoreScrollPositions(pendingWorkspaceScroll)
            pendingWorkspaceScroll = null
            if (pendingManagerAction != ACTION_CHOOSE_TEMPLATE) maybePromptSwitchToFcitxIme()

            // Show toast to indicate current editing layout
            // Only show submode-specific message if there's actually a dedicated submode layout
            currentLayout?.let { layoutName ->
                val subModeLabel = previewSubModeLabel
                val hasDedicatedSubModeLayout = resolveExistingSubModeKey(layoutName) != null

                if (hasDedicatedSubModeLayout) {
                    showToast(getString(R.string.text_keyboard_layout_editing_submode, subModeLabel))
                } else {
                    showToast(getString(R.string.text_keyboard_layout_editing_default, layoutName))
                }
            }

            // Housekeeping last, so it never delays the editor appearing: a process killed
            // outright leaves its draft snapshot behind, since onDestroy never ran.
            pruneStaleDraftSnapshots()
            val action = pendingManagerAction
            pendingManagerAction = null
            intent.removeExtra(EXTRA_MANAGER_ACTION)
            when (action) {
                ACTION_CHOOSE_TEMPLATE -> showTemplateChooser()
                ACTION_CREATE_PROFILE -> openCreateLayoutFileDialog()
                ACTION_RENAME_PROFILE -> openRenameLayoutFileDialog()
                ACTION_DELETE_PROFILE -> confirmDeleteCurrentLayoutFile()
                ACTION_SHARE_PROFILE -> exportLayoutAsQrLongImage()
                ACTION_IMPORT_PROFILE -> MaterialAlertDialogBuilder(this@TextKeyboardLayoutEditorActivity)
                    .setTitle(R.string.text_keyboard_layout_manage_title)
                    .setItems(arrayOf(getString(R.string.text_keyboard_layout_qr_import_scan), getString(R.string.text_keyboard_layout_qr_import_image))) { _, which ->
                        if (which == 0) startCameraScanImport() else pickImageLauncher.launch("image/*")
                    }.show()
            }
        }
    }

    /**
     * Re-render the preview after a rotation.
     *
     * The manifest declares configChanges for orientation, so the Activity is not recreated — but
     * the preview keyboard's height is computed once, in pixels, from the current orientation
     * (KeyboardPreviewManager reads displayMetrics and the landscape/portrait height override).
     * Without this hook it kept the height of the previous orientation. The row list itself is a
     * LinearLayoutManager over FlowLayouts and reflows on its own.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        invalidateLayoutAssistant()
        val layoutName = currentLayout ?: return
        // clear() also resets the short-circuit signature, which is required here: the layout
        // JSON is unchanged, so updatePreview alone would return early.
        previewManager.clear()
        previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        val assistantUiState = if (layoutAssistantPanelDelegate.isInitialized()) {
            layoutAssistantPanel.saveUiState()
        } else pendingAssistantUiState
        assistantUiState?.let { outState.putBundle(STATE_ASSISTANT_UI, it) }
        // A second recreation can happen before the first asynchronous restore finishes.
        // Keep both the selected form and any already-delivered nested result in that window.
        if (!stateLoaded) pendingInlineKeyState?.let(outState::putAll)
        inlineKeyResults.saveState(outState)
        selectedKey?.let {
            outState.putInt("inline_key_row", it.row)
            outState.putInt("inline_key_index", it.key)
            outState.putString("inline_key_layout", selectedLayoutKey)
            outState.putBundle("inline_key_form", inspector.saveState())
        }
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_MANAGER_ACTION, pendingManagerAction)
        outState.putString(STATE_CURRENT_LAYOUT, currentLayout)
        outState.putString(STATE_PREVIEW_SUBMODE, previewSubModeLabel)
        // previewSubModeLabel == null 是"选中了默认项"这一有效选择，与"Bundle 里没有这个键"
        // 无法用 putString 区分（两者读出来都是 null）。不额外标记的话，旋转后 loadState()
        // 会把选择顶回当前方案，用户的默认项选择被无声丢弃。
        outState.putBoolean(STATE_PREVIEW_SUBMODE_IS_DEFAULT_ITEM, previewSubModeLabel == null)
        // 分体勾选框同样要跨重建保留。勾选状态映射到具体的条目，重建后由
        // normalizeEditingSplit() 校验它是否仍然存在。
        outState.putBoolean(STATE_EDITING_SPLIT, editingSplit)
        outState.putBoolean(STATE_GRID_SWAP, canvasOverlay.swapGridKeys)
        outState.putBoolean(STATE_PREVIEW_COMPOSING, previewComposing)
        outState.putString(STATE_LAYOUT_PROFILE, currentLayoutProfile)
        outState.putInt(STATE_EDITOR_PANEL, (if (stateLoaded) editorPanel else restoreEditorPanel).ordinal)
        outState.putIntArray(STATE_WORKSPACE_SCROLL, pendingWorkspaceScroll ?: workspace.scrollPositions())
        pendingEditorResults.save(outState)
        auxBarKeyConfigDraft?.let { outState.putBundle("aux_bar_key_config_draft", it) }
        pendingAuxBarSymbolsResult?.let { outState.putBundle("pending_aux_bar_symbols_result", it) }
        pendingInlineAuxBarColorEntry?.let { outState.putString("inline_aux_bar_color_entry", it) }
        pendingInlineAuxBarColorResult?.let { result ->
            outState.putBoolean("inline_aux_bar_color_result_pending", true)
            outState.putString("inline_aux_bar_color_result_field", result.fieldName)
            outState.putBoolean("inline_aux_bar_color_result_has_color", result.color != null)
            outState.putInt("inline_aux_bar_color_result_color", result.color ?: 0)
        }
        if (!stateLoaded) {
            pendingEditorSelection?.let(outState::putAll)
            // Stopped before loadState() finished, so the in-memory entries are not the user's
            // data yet. Pass the incoming draft reference through untouched instead of
            // overwriting it with an empty layout or deleting it.
            draftStore.snapshotName?.let { outState.putString(STATE_DRAFT_SNAPSHOT, it) }
            pendingInlineDraftJson?.let { outState.putString(STATE_DRAFT_LAYOUT_JSON, it) }
            return
        }
        // Without a draft, a recreation re-ran loadState() and silently replaced the user's
        // unsaved edits with the on-disk file — and because originalEntries was refreshed at
        // the same time, hasChanges() then reported "no changes" and the discard prompt never
        // appeared either. With nothing unsaved the file on disk *is* the draft, so skip the
        // snapshot entirely — that covers most stops, including every one after a save.
        if (!hasChanges()) {
            historyModel.draftJson.clear()
            draftStore.delete()
            return
        }
        val json = historyModel.draftJson.valueFor(dataManager) ?: runCatching { dataManager.exportCurrentJsonCompact() }
            .onFailure { android.util.Log.w("LayoutEditor", "Failed to save draft layout", it) }
            .getOrNull()
        if (json == null) {
            draftStore.existingSnapshotName()?.let { outState.putString(STATE_DRAFT_SNAPSHOT, it) }
            return
        }
        // The draft itself must not go into the Bundle: it is parcelled to system_server on stop
        // and a large layout blows the Binder budget (see LayoutDraftStore). Opening the key
        // editor stops this Activity, so that used to crash on an ordinary key tap.
        val snapshot = draftStore.write(json)
        if (snapshot != null) {
            outState.putString(STATE_DRAFT_SNAPSHOT, snapshot)
        } else if (LayoutDraftStore.fitsInBundle(json)) {
            // No snapshot file (unwritable dir, no space): a small draft still parcels safely,
            // and keeping the edit beats dropping it.
            outState.putString(STATE_DRAFT_LAYOUT_JSON, json)
        } else {
            // Failed atomic replacement leaves the previous complete draft intact. Keep
            // its reference too, so a large write failure does not lose every prior edit.
            draftStore.existingSnapshotName()?.let { outState.putString(STATE_DRAFT_SNAPSHOT, it) }
            return
        }
        // Only pair coordinates with the exact document that was just saved.
        pendingGrid?.let { (section, grid) ->
            outState.putBundle(STATE_GRID_DRAFT, Bundle().apply {
                putString("entry", currentEditingLayoutKey())
                putInt("section", section)
                putIntArray("cells", grid.coordinates())
            })
        }
    }

    private fun restoreGridDraft(draft: Bundle) {
        val entry = currentEditingLayoutKey() ?: return
        if (draft.getString("entry") != entry) return
        val section = draft.getInt("section", -1)
        val keys = entries[entry]?.getOrNull(section) ?: return
        val original = KeyboardGridOperations.grid(keys) ?: return
        val coordinates = draft.getIntArray("cells") ?: return
        val restored = KeyboardGridOperations.restoreOverflow(original, coordinates) ?: return
        pendingGrid = editHistory.current?.pendingGrid?.takeIf {
            it.first == section && it.second.settings == original.settings && it.second.cells == restored.cells
        } ?: (section to restored)
    }

    private suspend fun restoreDraftState(state: Bundle) {
        // Only restore into the profile the draft was taken from. After a process death the
        // active profile may have been switched elsewhere, and applying the draft then would
        // write one profile's layout into another's file on the next save.
        val draftProfile = state.getString(STATE_LAYOUT_PROFILE)
        if (draftProfile != null && draftProfile != currentLayoutProfile) {
            android.util.Log.i(
                "LayoutEditor",
                "Discarding draft for profile $draftProfile; now editing $currentLayoutProfile"
            )
            discardPendingDraft()
            return
        }
        val restoredDraft = readPendingDraft()?.let { applyDraftLayout(it) } == true
        // The spinner selection is the user's explicit choice, so restore it even when there is
        // no draft to apply. A missing submode label is left to buildSubModeSpinner(), which
        // re-derives one from the IME.
        state.getString(STATE_CURRENT_LAYOUT)?.let { if (it in dataManager.layoutNames()) currentLayout = it }
        if (state.getBoolean(STATE_PREVIEW_SUBMODE_IS_DEFAULT_ITEM, false)) {
            previewSubModeLabel = null
        } else {
            state.getString(STATE_PREVIEW_SUBMODE)?.let { previewSubModeLabel = it }
        }
        editingSplit = state.getBoolean(STATE_EDITING_SPLIT, false)
        normalizeEditingSplit()
        if (restoredDraft) state.getBundle(STATE_GRID_DRAFT)?.let(::restoreGridDraft)
    }

    private suspend fun applyDraftLayout(json: String): Boolean {
        // Parsing a few hundred KB of JSON is IO-thread work, same as loadState() (see D7).
        val parsed = withContext(Dispatchers.IO) {
            runCatching {
                dataManager.parseJsonText(json, "saved-instance-state", fallbackToDefault = false)
            }.getOrNull()
        }
        // A snapshot truncated by a kill mid-write fails to parse; falling back to the on-disk
        // layout is the right answer then.
        if (parsed == null || !dataManager.hasParsedLayoutContent(parsed)) return false
        entries.clear()
        parsed.toSortedMap().forEach { (k, v) ->
            entries[k] = v.map { row -> row.map { key -> key.toMutableMap() }.toMutableList() }.toMutableList()
        }
        dataManager.layoutHeightPercentOverrides.clear()
        dataManager.layoutHeightPercentOverrides.putAll(dataManager.latestParsedLayoutHeightPercentOverrides())
        dataManager.layoutHeightPercentOverridesLandscape.clear()
        dataManager.layoutHeightPercentOverridesLandscape.putAll(
            dataManager.latestParsedLayoutHeightPercentOverridesLandscape()
        )
        // The draft JSON carries the aux bar too, and loadFromFile restores it the same way. Left
        // out, the aux bar silently fell back to the on-disk version while hasChanges() stayed
        // true, so the next save wrote that stale version over the user's edit.
        dataManager.layoutAuxBarConfigs.clear()
        dataManager.layoutAuxBarConfigs.putAll(dataManager.latestParsedLayoutAuxBarConfigs())
        dataManager.layoutCandidateFilterModes.clear()
        dataManager.layoutCandidateFilterModes.putAll(dataManager.latestParsedLayoutCandidateFilterModes())
        dataManager.layoutAuxBarKeys.clear()
        dataManager.layoutAuxBarKeys.putAll(
            dataManager.latestParsedLayoutAuxBarKeys().mapValues { (_, keys) ->
                keys.map { it.toMutableMap() }.toMutableList()
            }
        )
        // originalEntries stays as loaded from disk so hasChanges() still reflects reality.
        return true
    }

    /** Unsaved-draft storage; see [LayoutDraftStore] for why it is not in the Bundle. */
    private val draftStore by lazy {
        LayoutDraftStore(File(noBackupFilesDir, DRAFT_SNAPSHOT_DIR))
    }

    /** Draft that arrived inline in the Bundle (snapshot-file fallback), pending restore. */
    private var pendingInlineDraftJson: String? = null

    /** True once loadState() has populated the entries; see onSaveInstanceState. */
    private var stateLoaded = false

    /** True while a validated write is in flight; blocks a second save of the same file. */
    private var saving = false

    /**
     * Adopt the incoming Bundle's draft reference synchronously, before the async loadState().
     *
     * onSaveInstanceState can run before that coroutine finishes, and it needs to know which
     * snapshot this instance owns so it neither loses nor duplicates it.
     */
    private fun captureDraftReference(state: Bundle) {
        draftStore.adopt(state.getString(STATE_DRAFT_SNAPSHOT))
        pendingInlineDraftJson = state.getString(STATE_DRAFT_LAYOUT_JSON)
    }

    private suspend fun readPendingDraft(): String? {
        pendingInlineDraftJson?.let { return it }
        // A few hundred KB of file read belongs on IO, same as loadState() (see D7).
        return withContext(Dispatchers.IO) { draftStore.read() }
    }

    private fun discardPendingDraft() {
        pendingInlineDraftJson = null
        draftStore.delete()
    }

    /**
     * Delete snapshots nobody can claim any more.
     *
     * A process killed outright never runs onDestroy, so its snapshot would stay behind forever;
     * the Bundle that referenced it died with the task, which makes old ones unreachable.
     */
    private suspend fun pruneStaleDraftSnapshots() {
        withContext(Dispatchers.IO) { draftStore.pruneStale(LayoutDraftStore.MAX_AGE_MS) }
    }

    override fun onDestroy() {
        // A finishing editor's draft can never be restored, so do not leave the file behind.
        if (isFinishing) discardPendingDraft()
        if (layoutAssistantPanelDelegate.isInitialized()) layoutAssistantPanel.close()
        runCatching { FcitxDaemon.disconnect(FCITX_CONNECTION_NAME) }
        super.onDestroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        saveMenuItem = menu.add(Menu.NONE, MENU_SAVE_ID, Menu.NONE, getString(R.string.layout_editor_save))
        menu.add(Menu.NONE, MENU_GRID_SWAP_ID, Menu.NONE, R.string.layout_editor_grid_swap).isCheckable = true
        menu.add(Menu.NONE, MENU_ADD_ROW_ID, Menu.NONE, R.string.text_keyboard_layout_add_row)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_DELETE_ARRANGEMENT_ID, Menu.NONE, R.string.layout_editor_delete_layout)
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        saveMenuItem?.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
        menu.add(Menu.NONE, MENU_LAYOUT_FILE_SWITCH_ID, Menu.NONE, getString(R.string.text_keyboard_layout_file_switch))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_LAYOUT_FILE_CREATE_ID, Menu.NONE, getString(R.string.text_keyboard_layout_file_create))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_LAYOUT_FILE_RENAME_ID, Menu.NONE, getString(R.string.text_keyboard_layout_file_rename))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_LAYOUT_FILE_DELETE_ID, Menu.NONE, getString(R.string.text_keyboard_layout_file_delete))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_LAYOUT_HEIGHT_OVERRIDE_ID, Menu.NONE, getString(R.string.text_keyboard_layout_layout_height_override))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_LAYOUT_AUX_BAR_ID, Menu.NONE, getString(R.string.text_keyboard_layout_aux_bar))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_QR_EXPORT_ID, Menu.NONE, getString(R.string.text_keyboard_layout_qr_export))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_QR_IMPORT_SCAN_ID, Menu.NONE, getString(R.string.text_keyboard_layout_qr_import_scan))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        menu.add(Menu.NONE, MENU_QR_IMPORT_IMAGE_ID, Menu.NONE, getString(R.string.text_keyboard_layout_qr_import_image))
            .setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        updateSaveButtonState()
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        menu.findItem(MENU_GRID_SWAP_ID)?.apply {
            isVisible = currentRowsRef.any(LayoutJsonUtils::isGridRow)
            isChecked = canvasOverlay.swapGridKeys
        }
        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            if (item.itemId != MENU_SAVE_ID && item.itemId != MENU_GRID_SWAP_ID) item.isEnabled = pendingGrid == null
        }
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == MENU_GRID_SWAP_ID) {
            canvasOverlay.swapGridKeys = !canvasOverlay.swapGridKeys
            item.isChecked = canvasOverlay.swapGridKeys
            return true
        }
        if (item.itemId != android.R.id.home && !finishInlineEdit()) return true
        return when (item.itemId) {
        android.R.id.home -> {
            attemptExit()
            true
        }
        MENU_ADD_ROW_ID -> { addRow(); true }
        MENU_DELETE_ARRANGEMENT_ID -> {
            confirmDeleteCurrentEditingLayout()
            true
        }
        MENU_SAVE_ID -> {
            lifecycleScope.launch { saveLayout() }
            true
        }
        MENU_LAYOUT_FILE_SWITCH_ID -> {
            if (hasChanges()) {
                confirmSwitchLayoutFile()
            } else {
                openSwitchLayoutFileDialog()
            }
            true
        }
        MENU_LAYOUT_FILE_CREATE_ID -> {
            if (hasChanges()) {
                confirmCreateLayoutFile()
            } else {
                openCreateLayoutFileDialog()
            }
            true
        }
        MENU_LAYOUT_FILE_RENAME_ID -> {
            openRenameLayoutFileDialog()
            true
        }
        MENU_LAYOUT_FILE_DELETE_ID -> {
            confirmDeleteCurrentLayoutFile()
            true
        }
        MENU_LAYOUT_HEIGHT_OVERRIDE_ID -> {
            openLayoutHeightOverrideDialog()
            true
        }
        MENU_LAYOUT_AUX_BAR_ID -> {
            openAuxBarDialog()
            true
        }
        MENU_QR_EXPORT_ID -> {
            exportLayoutAsQrLongImage()
            true
        }
        MENU_QR_IMPORT_SCAN_ID -> {
            startCameraScanImport()
            true
        }
        MENU_QR_IMPORT_IMAGE_ID -> {
            pickImageLauncher.launch("image/*")
            true
        }
        else -> super.onOptionsItemSelected(item)
        }
    }

    /**
     * Intercept the system back gesture.
     *
     * Must go through [onBackPressedDispatcher], not an `onBackPressed()` override: the app
     * targets SDK 36, so predictive back is enabled and the system delivers back through
     * `OnBackInvokedDispatcher`. With no registered callback the dispatcher falls back to a
     * non-virtual `Activity.onBackPressed()` call, which bypasses any override — the override
     * therefore never ran, [attemptExit] was skipped entirely, and the editor closed without
     * ever prompting, silently dropping the user's unsaved edits.
     */
    private var exitBackCallback: androidx.activity.OnBackPressedCallback? = null

    private fun registerBackCallback() {
        exitBackCallback = onBackPressedDispatcher.addCallback(this) { attemptExit() }
    }

    private fun attemptExit() {
        if (!finishKeyDraft()) return
        if (selectedKey != null) { clearKeySelection(); return }
        // While a profile switch is still reading its file, the in-memory entries are not user
        // edits; prompting about them would be noise.
        if (!stateLoaded || !hasChanges()) {
            finish()
            return
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_discard_changes_title)
            .setMessage(R.string.text_keyboard_layout_discard_changes_message)
            .setPositiveButton(R.string.text_keyboard_layout_discard_changes_positive) { _, _ ->
                finish()
            }
            .setNegativeButton(R.string.text_keyboard_layout_discard_changes_negative, null)
            .create()
        dialog.setOnShowListener { styleDialogTypography(dialog) }
        dialog.show()
    }

    /** Suspend because the file read/parse happens on IO (see D7). */
    private suspend fun loadState() {
        val file = layoutFile

        // 获取 IMEs 用于 spinner 显示
        allImesFromJson = runCatching {
            fcitxConnection.runImmediately { arrayOf(inputMethodEntryCached) }
        }.getOrDefault(emptyArray())

        // 使用 dataManager 加载数据（IO 线程）
        dataManager.loadFromFileAsync(file)

        val requested = intent.getStringExtra(EXTRA_INITIAL_LAYOUT)
        val initialEntry = requested
            ?.takeIf { entries.containsKey(it) }
            ?.let(LayoutJsonUtils::parseEntryKey)
        if (initialEntry != null) currentLayout = initialEntry.layoutName

        // 初始化 currentLayout 和 previewSubModeLabel（基于当前 IME 状态）
        val (currentIme, fcitxLabels) = subModeManager.fetchCurrentImeAndSubModeLabels(currentLayout.orEmpty())
        val currentImeUniqueName = currentIme?.uniqueName
        val currentSubModeLabel = currentIme?.subMode?.label?.ifEmpty { currentIme.subMode.name }?.takeIf { it.isNotBlank() }

        // 查找与当前 IME 匹配的布局
        if (currentLayout == null && currentImeUniqueName != null) {
            val matchingLayoutKey = dataManager.layoutNames().find { key ->
                key == currentImeUniqueName ||
                key == currentIme.displayName ||
                (!key.contains(':') && allImesFromJson.any { ime ->
                    (ime.uniqueName == key || ime.displayName == key) &&
                    (ime.uniqueName == currentImeUniqueName || ime.displayName == currentImeUniqueName)
                })
            }
            currentLayout = matchingLayoutKey
        }

        // 默认选择第一个布局
        if (currentLayout == null) currentLayout = dataManager.layoutNames().firstOrNull()

        // 设置 previewSubModeLabel
        val layoutLabels = subModeManager.extractSubModeLabelsFromLayout(currentLayout.orEmpty())
        val allLabels = SubModeManager.mergeSubModeLabels(fcitxLabels, layoutLabels, subModeManager.nameToIdMap)

        // 只选中"当前方案且确有专用布局"的那一项；否则停在「默认」项（=基础布局），
        // 这正是该方案在运行时实际使用的布局。停在方案名上却编辑基础布局会造成无声错位。
        if (allLabels.isNotEmpty()) {
            val layoutNameForTarget = currentLayout.orEmpty()
            previewSubModeLabel = subModeManager.resolveSelectorLabel(currentSubModeLabel, allLabels)
                ?.takeIf { editingTargetFor(layoutNameForTarget, it) != "$layoutNameForTarget:default" }
        }

        // A manager entry targets an exact existing base/sub-layout/variant. Opening it
        // must not select the active schema instead, or activate a different profile.
        if (initialEntry != null) {
            previewSubModeLabel = initialEntry.subLayout
            editingSplit = initialEntry.isSplit
            intent.removeExtra(EXTRA_INITIAL_LAYOUT)
        }

        // 初始化 lastEditingTarget
        currentLayout?.let { layout ->
            val subModeKey = resolveExistingSubModeKey(layout)
            lastEditingTarget = if (subModeKey != null) {
                subModeKey
            } else {
                "$layout:default"
            }
        }
        updateToolbarSubtitle()
    }

    private fun readDefaultPresetFromTextKeyboardKt(): Map<String, List<List<Map<String, Any?>>>> {
        val defaultLayout = TextKeyboard.getDefaultLayout()
        val rows = defaultLayout.map { row ->
            row.map { keyDef ->
                LayoutJsonUtils.keyDefToJson(keyDef)
            }
        }
        return mapOf("default" to rows)
    }

    private fun buildSpinner() {
        spinnerContainer.removeAllViews()
        // Build display list showing both uniqueName and displayName
        val displayItems = mutableListOf<String>()
        val layoutNameMap = mutableMapOf<String, String>() // display -> actual key

        // Mode-only and split-only owners also have a top-level layout identity.
        val baseLayoutKeys = dataManager.layoutNames()

        // Ensure we have at least one layout to display
        if (baseLayoutKeys.isEmpty()) {
            // Fallback: add default
            displayItems.add("default")
            layoutNameMap["default"] = "default"
            currentLayout = "default"
        }

        baseLayoutKeys.forEach { layoutName ->
            // Find if this layoutName matches any IME's uniqueName or displayName
            val matchingIme = allImesFromJson.find {
                it.uniqueName == layoutName || it.displayName == layoutName
            }

            if (matchingIme != null) {
                // Show both names if they are different
                // Format: displayName (uniqueName)
                if (matchingIme.uniqueName != matchingIme.displayName) {
                    val displayItem = "${matchingIme.displayName} (${matchingIme.uniqueName})"
                    displayItems.add(displayItem)
                    layoutNameMap[displayItem] = layoutName
                } else {
                    displayItems.add(layoutName)
                    layoutNameMap[layoutName] = layoutName
                }
            } else {
                displayItems.add(layoutName)
                layoutNameMap[layoutName] = layoutName
            }
        }

        val adapter = compactSelectorAdapter(displayItems)
        layoutSpinner.adapter = adapter
        layoutSpinnerNameMap = layoutNameMap.toMap()

        // Set selection based on current layout
        currentLayout?.let {
            val displayPos = displayItems.indexOfFirst { item -> layoutNameMap[item] == it }
            if (displayPos >= 0) layoutSpinner.setSelection(displayPos)
        }

        layoutSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val displayItem = displayItems.getOrNull(position)
                val newLayout = displayItem?.let { layoutNameMap[it] }

                val oldLayout = currentLayout
                // Binding this spinner also delivers the already rendered selection.
                if (newLayout == oldLayout) return
                if (!finishInlineEdit()) {
                    val previous = displayItems.indexOfFirst { layoutNameMap[it] == oldLayout }
                    if (previous >= 0) layoutSpinner.setSelection(previous)
                    return
                }
                clearKeySelection()
                currentLayout = newLayout

                // Build submode spinner without forcing reset
                buildSubModeSpinner(forceResetSelection = false)
                // 新布局/新方案可能没有对应的分体布局；不清理会让编辑区与副标题对不上。
                normalizeEditingSplit()

                buildRows()
                updateEditingChrome()
                run { val layoutName = currentLayout ?: return@run; previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection) }

                updateSaveButtonState()
                // Show toast when switching IME/layout - only if editing target changed
                val layoutName = currentLayout ?: return@onItemSelected
                val subModeLabel = previewSubModeLabel
                val newEditingTarget = editingTargetFor(layoutName, subModeLabel)

                // Only show toast if the editing target changed
                if (newEditingTarget != lastEditingTarget) {
                    lastEditingTarget = newEditingTarget
                    showEditingTargetToast(layoutName, subModeLabel)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        
        // Build the fixed spinner container structure
        spinnerContainer.removeAllViews()
        spinnerContainer.addView(layoutSpinner)
        layoutSpinner.contentDescription = getString(R.string.layout_editor_layout_select)
        subModeSpinner.contentDescription = getString(R.string.layout_editor_schema_select)
        layoutSpinner.minimumHeight = dp(48)
        subModeSpinner.minimumHeight = dp(48)
        // Don't add to listContainer here - buildRows() will do it
    }

    private fun buildSubModeSpinner(forceResetSelection: Boolean = false) {
        val layoutName = currentLayout ?: return
        // A manager can target an existing layer that is not an installed input schema.
        // Include the explicit selection without inventing or renaming any storage keys.
        val requestedLabel = previewSubModeLabel?.takeIf { label ->
            entries.containsKey(LayoutJsonUtils.entryKeyOf(layoutName, label, LayoutVariant.Docked)) ||
                entries.containsKey(LayoutJsonUtils.entryKeyOf(layoutName, label, LayoutVariant.Split))
        }
        val layoutLabels = (subModeManager.extractSubModeLabelsFromLayout(layoutName) + listOfNotNull(requestedLabel)).distinct()
        val isRime = subModeManager.isCurrentLayoutRime(layoutName)
        val shouldShowForLayout = layoutLabels.isNotEmpty() || isRime
        if (!shouldShowForLayout) {
            hideSubModeSpinner()
            return
        }


        val subModeState = subModeManager.resolveSubModeState(layoutName, layoutLabels)
        val currentIme = subModeState.currentIme
        val labels = subModeState.labels
        // The selector uses existing storage keys, including schema IDs. Resolve an old
        // display-name selection to that same key before validating its position.
        previewSubModeLabel = subModeManager.resolveSelectorLabel(previewSubModeLabel, labels) ?: previewSubModeLabel

        if (labels.isEmpty()) {
            hideSubModeSpinner()
            return
        }

        val currentLabel = subModeManager.resolveSelectorLabel(
            currentIme?.subMode?.label?.ifEmpty { currentIme.subMode.name }, labels
        )

        // 只在确实需要时改动选择，避免顶掉用户的当前选择：
        // - forceResetSelection 是调用方明确要求回到当前方案；该方案没有专用布局时停到「默认」项，
        //   与运行时实际使用的布局保持一致；
        // - 否则仅在原选中方案已失效（换了布局文件、方案被删）时另选一个确有专用布局的方案；
        // - previewSubModeLabel == null 表示选中的是「默认」项（基础布局），是有效选择，
        //   不能再被自动顶成某个方案——正是这一点让基础布局此前无法编辑。
        if (forceResetSelection) {
            previewSubModeLabel = currentLabel
                ?.takeIf { it in labels }
                ?.takeIf { editingTargetFor(layoutName, it) != "$layoutName:default" }
        } else if (previewSubModeLabel != null && previewSubModeLabel !in labels) {
            previewSubModeLabel = firstLabelWithDedicatedLayout(layoutName, labels)
        }

        // Show submode spinner - add it after layoutSpinner, before buttons
        subModeSpinner.visibility = View.VISIBLE

        // Remove and re-add to ensure correct position
        (subModeSpinner.parent as? ViewGroup)?.removeView(subModeSpinner)
        spinnerContainer.addView(subModeSpinner, 1) // Add after layoutSpinner

        // Bind submode spinner data
        bindSubModeSpinner(labels)

        // 上面可能刚刚改过 previewSubModeLabel（换布局后原方案失效），勾选框指向的子布局
        // 随之变化：不校正就回填，会显示成"勾着、但那是上一个子布局的分体布局"。
        normalizeEditingSplit()
        syncSplitCheckBoxState()

        // Update button behavior for submode
        updateLayoutButtonBehavior()

    }

    private fun hideSubModeSpinner() {
        subModeSpinner.visibility = View.GONE

        // Remove submode spinner from container
        (subModeSpinner.parent as? ViewGroup)?.removeView(subModeSpinner)

        // Reset submode state to ensure consistency
        subModeSpinnerSelectionMap = emptyList()
        previewSubModeLabel = null
        // 勾选框本身保留：没有方案下拉框时它指的是布局本体（「默认」子布局）的分体布局，
        // 那是最常见的用法，不能跟着一起消失。先校正指向、再回填状态，顺序不能反——
        // 反了会有一瞬间显示成"勾着、但那份分体布局并不存在"。
        normalizeEditingSplit()
        syncSplitCheckBoxState()

        // Restore button behavior for base layout
        updateLayoutButtonBehavior()
    }

    private fun updateLayoutButtonBehavior() {
        val layout = currentLayout ?: return
        val inherited = previewSubModeLabel != null && resolveExistingSubModeKey(layout) == null && !editingSplit
        createDedicatedButton.visibility = if (inherited) View.VISIBLE else View.GONE
        createDedicatedButton.isEnabled = pendingGrid == null
        updateToolbarSubtitle()
    }

    private fun showAddLayoutMenu() {
        if (!finishInlineEdit()) return
        clearKeySelection()
        PopupMenu(this, addLayoutButton).apply {
            menu.add(R.string.layout_template_new).setOnMenuItemClickListener {
                showTemplateChooser(); true
            }
            menu.add(R.string.layout_editor_new_layout).setOnMenuItemClickListener {
                openGlobalLayoutNameInput(); true
            }
            menu.add(R.string.layout_editor_new_input_layout).setOnMenuItemClickListener {
                openLayoutEditor(null); true
            }
            menu.add(R.string.layout_editor_new_schema).apply {
                isEnabled = previewSubModeLabel != null && currentLayout?.let { resolveExistingSubModeKey(it) == null } == true
                setOnMenuItemClickListener { addSubModeForCurrentSelection(); true }
            }
            menu.add("重命名当前布局").apply {
                isEnabled = currentLayout != null
                setOnMenuItemClickListener { currentLayout?.let(::renameParent); true }
            }
            val selected = selectedOwner()
            menu.add("创建副本…").apply {
                isEnabled = selected != null
                setOnMenuItemClickListener { copyOwner(duplicate = true); true }
            }
            menu.add("复制当前布局或子布局").apply {
                isEnabled = selected != null
                setOnMenuItemClickListener { copyOwner(duplicate = false); true }
            }
            menu.add("粘贴布局到…").apply {
                isEnabled = historyModel.clipboard != null
                setOnMenuItemClickListener { historyModel.clipboard?.let { promptPaste(it, false) }; true }
            }
            menu.add(R.string.layout_editor_submode_rename).apply {
                isEnabled = selected?.contains(':') == true
                setOnMenuItemClickListener { openRenameSubModeDialog(); true }
            }
            menu.add(R.string.layout_editor_split_copy).apply {
                isEnabled = currentLayout?.let { !dataManager.hasSplitLayout(it, currentSubLayoutLabel()) } == true
                setOnMenuItemClickListener { onSplitCheckBoxToggled(true); true }
            }
        }.show()
    }

    /** Merely entering the manager or opening a missing entry never populates a draft. */
    private fun showTemplateChooser() {
        if (!stateLoaded || saving || !finishInlineEdit()) return
        val file = layoutFile
        if (file == null || dataManager.lastLoadWarning != null) {
            showToast(getString(R.string.layout_template_failed))
            return
        }
        val profile = currentLayoutProfile
        val existing = dataManager.layoutNames()
        val options = LayoutPurposeTemplates.purposes.entries.toList()
        val labels = options.map { (name, label) ->
            if (name in existing) getString(R.string.layout_template_exists, getString(label))
            else getString(label)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.layout_template_title, displayProfile(profile)))
            .setItems(labels.toTypedArray()) { _, which ->
                val target = options[which].key
                if (target in existing) {
                    showToast(getString(R.string.text_keyboard_layout_layout_name_exists))
                    return@setItems
                }
                lifecycleScope.launch {
                    val rows = try {
                        withContext(Dispatchers.IO) {
                            // The tolerant editor reader can skip a malformed owner. A name
                            // present on disk is still taken, even if it produced no rows.
                            if (file.exists()) {
                                val root = requireNotNull(UserJsonConfigStore.readJson<JsonObject>(
                                    file, stripLineComments = true
                                )).value
                                require(target !in root)
                            } else require(profile == UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE)
                            LayoutPurposeTemplates.rows(applicationContext, target).also { draft ->
                                require(draft.isNotEmpty() && draft.none { it.isEmpty() })
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        showToast(getString(R.string.layout_template_failed))
                        return@launch
                    }
                    if (!stateLoaded || saving || isFinishing || layoutFile != file || currentLayoutProfile != profile ||
                        dataManager.lastLoadWarning != null || !finishInlineEdit()) return@launch
                    editHistory.record(LayoutDocument.capture(dataManager), editTarget())
                    if (!LayoutPurposeTemplates.prepare(dataManager, target, rows)) {
                        showToast(getString(R.string.text_keyboard_layout_layout_name_exists))
                        return@launch
                    }
                    clearKeySelection()
                    editingSplit = false
                    previewManager.clear()
                    selectNewLayout(target)
                    showToast(getString(R.string.layout_template_created, target, displayProfile(profile)))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun openGlobalLayoutNameInput() {
        if (!stateLoaded) return
        val currentEditingLayoutKey = currentEditingLayoutKey()
        val copySourceOptions = entries.keys.sorted()
        val copySourceLabels = copySourceOptions.map {
            if (it == TEXT_EDITOR_LAYOUT_NAME) {
                getString(R.string.text_keyboard_layout_copy_source_text_editor)
            } else {
                it
            }
        }
        val intent = Intent(this, LayoutNameInputActivity::class.java).apply {
            putExtra(LayoutNameInputActivity.EXTRA_TITLE, getString(R.string.text_keyboard_layout_add_layout))
            putExtra(LayoutNameInputActivity.EXTRA_LABEL, getString(R.string.text_keyboard_layout_layout_name))
            putExtra(LayoutNameInputActivity.EXTRA_HINT, getString(R.string.text_keyboard_layout_layout_name_hint))
            putStringArrayListExtra(LayoutNameInputActivity.EXTRA_COPY_SOURCE_OPTIONS, ArrayList(copySourceOptions))
            putStringArrayListExtra(LayoutNameInputActivity.EXTRA_COPY_SOURCE_LABELS, ArrayList(copySourceLabels))
            putExtra(LayoutNameInputActivity.EXTRA_COPY_SOURCE_DEFAULT, currentEditingLayoutKey)
        }
        pendingEditorResults.begin(LayoutEditorResultStore.Channel.LAYOUT, currentLayoutProfile, currentEditingLayoutKey.orEmpty(), intent)
        layoutNameInputLauncher.launch(intent)
    }

    private fun createGlobalSharedLayout(rawName: String, copySourceKey: String? = null) {
        val newName = rawName.trim()
        if (newName.isEmpty()) {
            showToast(getString(R.string.text_keyboard_layout_name_empty))
            return
        }
        if (!LayoutObjects.validName(newName)) {
            showToast(getString(R.string.text_keyboard_layout_global_layout_name_invalid))
            return
        }
        val conflictsImeName = allImesFromJson.any { ime ->
            ime.uniqueName == newName || ime.displayName == newName
        }
        if (conflictsImeName) {
            showToast(getString(R.string.text_keyboard_layout_global_layout_name_invalid))
            return
        }
        if (newName in dataManager.layoutNames()) {
            showToast(getString(R.string.text_keyboard_layout_layout_name_exists))
            return
        }

        val sourceRows = copySourceKey
            ?.takeIf { it.isNotBlank() }
            ?.let { entries[it] }
            ?: currentRowsRef.takeIf { it.isNotEmpty() }
            ?: currentEditingLayoutKey()?.let { entries[it] }
            ?: mutableListOf()

        val selectedSource = copySourceKey?.takeIf { entries.containsKey(it) } ?: currentEditingLayoutKey()
        try {
            selectedSource?.let { dataManager.copyLayoutOwnerMetadata(it, newName) }
        } catch (error: IllegalArgumentException) {
            showToast(error.message.orEmpty())
            return
        }
        entries[newName] = dataManager.copyLayout(sourceRows)

        selectNewLayout(newName)
        showToast(getString(R.string.text_keyboard_layout_editing_default, newName))
    }

    private fun selectNewLayout(newName: String) {
        currentLayout = newName
        previewSubModeLabel = null
        lastEditingTarget = "$newName:default"
        buildSpinner()
        buildSubModeSpinner()
        buildRows()
        run { val layoutName = currentLayout ?: return@run; previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection) }
        updateSaveButtonState()
    }

    private fun bindSubModeSpinner(labels: List<String>) {
        // 位置 0 是显式「默认」项（基础布局），其后才是各方案。首项显示文本随系统语言变化，
        // 因此选中值一律按位置查 subModeSpinnerSelectionMap，绝不读 selectedItem 文本——
        // 否则会去找 entries["rime:默认"] 这种不存在的键。
        val selectionMap = SubModeManager.buildSpinnerSelectionMap(labels)
        subModeSpinnerSelectionMap = selectionMap
        val displayItems = selectionMap.map { label ->
            when {
                label == null -> getString(R.string.default_)
                // 层子布局在列表里用「层：数字」这种可读文本，但选中值仍是原始 __layer__: 标签。
                LayoutJsonUtils.isLayerSubModeLabel(label) -> getString(
                    R.string.layout_editor_layer_submode,
                    label.removePrefix(LayoutJsonUtils.LAYER_SUBMODE_PREFIX)
                )
                else -> label
            }
        }
        val adapter = compactSelectorAdapter(displayItems)
        subModeSpinner.adapter = adapter

        val selectedIndex = selectionMap.indexOf(previewSubModeLabel).takeIf { it >= 0 } ?: 0
        subModeSpinner.setSelection(selectedIndex)
        // 回写一次，保证内存状态与下拉框显示的是同一项（含"回落成默认项"的情形）
        previewSubModeLabel = selectionMap[selectedIndex]

        subModeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                // 位置 0 的「默认」项映射值**就是** null（表示基础布局），这是合法取值而非"取不到"。
                // 用 `getOrNull(position) ?: return` 会把这一项误判成越界而直接返回：下拉框视觉上
                // 已经切回「默认」，内存里的 previewSubModeLabel 却仍停在原方案、编辑区继续显示原方案的
                // 按键——这正是"选回默认 rime 布局却切不过去"的原因。必须按位置有效性判断。
                if (!SubModeManager.isValidSpinnerPosition(subModeSpinnerSelectionMap, position)) return
                val selected = subModeSpinnerSelectionMap[position]
                if (selected == previewSubModeLabel) return
                if (!finishInlineEdit()) {
                    subModeSpinner.setSelection(subModeSpinnerSelectionMap.indexOf(previewSubModeLabel).coerceAtLeast(0))
                    return
                }
                clearKeySelection()

                // Save state for potential rollback
                val oldSubModeLabel = previewSubModeLabel
                val oldLastEditingTarget = lastEditingTarget

                try {
                    previewSubModeLabel = selected
                    // Update preview and editor rows to show the selected submode layout
                    run { val layoutName = currentLayout ?: return@run; previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection) }
                    // 换了子布局，原来勾着的分体布局多半属于上一个子布局：先校验再重建行，
                    // 否则编辑区会显示新子布局的普通排列、副标题却还说"正在编辑分体布局"。
                    normalizeEditingSplit()
                    syncSplitCheckBoxState()
                    buildRows()
                    updateLayoutButtonBehavior()
                    updateSaveButtonState()

                    // Show toast only when switching between different editing targets
                    val layoutName = currentLayout ?: return
                    val newEditingTarget = editingTargetFor(layoutName, selected)
                    if (newEditingTarget != lastEditingTarget) {
                        lastEditingTarget = newEditingTarget
                        showEditingTargetToast(layoutName, selected)
                    }
                } catch (e: Exception) {
                    // Rollback state on failure
                    previewSubModeLabel = oldSubModeLabel
                    lastEditingTarget = oldLastEditingTarget
                    // selected 可能为 null：那表示用户选的是「默认」项（基础布局）。提示文本必须
                    // 换成「默认」的本地化文案，否则格式化出来的是 "null"。
                    android.util.Log.e(
                        "TextKeyboardLayoutEditor",
                        "Failed to switch submode to: ${selected ?: "default"}",
                        e
                    )
                    showToast(
                        getString(
                            R.string.text_keyboard_layout_switch_submode_failed,
                            selected ?: getString(R.string.default_)
                        )
                    )
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun selectedOwner(): String? {
        val base = currentLayout ?: return null
        val label = currentSubLayoutLabel() ?: return base
        val key = "$base:$label"
        return key.takeIf { it in dataManager.ownerKeys() }
    }

    private fun referenceNotice(owner: String): String {
        val affected = LayoutObjects.referring(LayoutDocument.capture(dataManager), owner)
        val parent = LayoutJsonUtils.baseLayoutNameFromEntryKey(owner)
        val child = LayoutJsonUtils.parseEntryKey(owner)?.subLayout
        val schemas = subModeManager.enabledSchemas.filter { (name, id) ->
            val profile = SchemaKeyboardBindings.profile(id) ?: AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.getValue()
            profile == currentLayoutProfile && (child == null && subModeManager.isCurrentLayoutRime(parent) || child == name || child == id)
        }
        return buildString {
            if (affected.isNotEmpty()) append("\n引用此布局：${affected.joinToString()}")
            if (schemas.isNotEmpty()) append("\n涉及方案：${schemas.joinToString { "${it.first} (${it.second})" }}")
        }
    }

    private fun copyOwner(duplicate: Boolean) {
        val selected = selectedOwner() ?: return
        val clip = try {
            LayoutClipboard.capture(displayProfile(currentLayoutProfile), LayoutDocument.capture(dataManager), selected)
        } catch (error: IllegalArgumentException) {
            showToast(error.message.orEmpty()); return
        }
        if (duplicate) promptPaste(clip, true) else {
            historyModel.clipboard = clip
            showToast("已复制：${clip.profile} › ${clip.root}")
        }
    }

    private fun renameParent(old: String) {
        val field = EditText(this).apply { setSingleLine(true); setText(old); selectAll() }
        val dialog = MaterialAlertDialogBuilder(this).setTitle("重命名布局：$old").setView(field)
            .setPositiveButton(android.R.string.ok, null).setNegativeButton(android.R.string.cancel, null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = field.text.toString().trim()
                if (applyStructure(field, name, currentSubLayoutLabel()) { d -> LayoutObjects.rename(d, old, name) })
                    dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun promptPaste(clip: LayoutClipboard, duplicate: Boolean) {
        if (duplicate) {
            promptPasteAt(clip, currentLayout ?: return, true)
            return
        }
        val parents = dataManager.layoutNames().filterNot { it == TEXT_EDITOR_LAYOUT_NAME }
            .sortedBy { it != currentLayout }
        val targets = buildList<String?> {
            if (!clip.child) add(null)
            addAll(parents)
        }
        if (targets.isEmpty()) {
            showToast("当前文件中没有可用的父布局")
            return
        }
        val options = targets.map { parent ->
            when {
                parent == null -> "文件顶层（完整布局）"
                parent == currentLayout -> "$parent › 新子布局（当前）"
                else -> "$parent › 新子布局"
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("粘贴到：${displayProfile(currentLayoutProfile)}")
            .setItems(options.toTypedArray()) { _, index ->
                val parent = targets[index]
                try {
                    if (parent == null) promptPasteAt(clip, "", false)
                    else promptPasteAt(clip.forChild(), parent, false)
                } catch (error: IllegalArgumentException) {
                    showToast(error.message.orEmpty())
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun promptPasteAt(clip: LayoutClipboard, parent: String, duplicate: Boolean) {
        val schemeChild = clip.child && !LayoutJsonUtils.isLayerSubModeLabel(clip.label(clip.name).orEmpty())
        val pendingSchema = currentSubLayoutLabel()?.takeIf {
            schemeChild && parent == currentLayout && LayoutObjects.validName(it) &&
                "$parent:$it" !in dataManager.ownerKeys()
        }
        val field = EditText(this).apply {
            setSingleLine(true)
            hint = if (schemeChild) "子布局名称或方案 ID" else "布局名称"
            setText(if (duplicate) "${clip.name} 副本" else pendingSchema ?: clip.name)
            selectAll()
        }
        val details = clip.describe(parent)
        val dest = displayProfile(currentLayoutProfile) + if (clip.child) " › $parent" else " › 顶层"
        val title = when {
            duplicate -> "创建副本"
            clip.child -> "粘贴为子布局"
            else -> "粘贴布局"
        }
        val builder = MaterialAlertDialogBuilder(this).setTitle(title)
            .setMessage("来源：${clip.profile} › ${clip.root}\n目标：$dest" + if (details.isEmpty()) "" else "\n$details")
            .setView(layoutNameInput(field, schemeChild)).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(if (details.isEmpty()) "确定" else "一并复制", null)
        if (details.isNotEmpty()) builder.setNeutralButton("关联已有项", null)
        val dialog = builder.create()
        fun paste(link: Boolean) {
            val name = field.text.toString().trim()
            if (applyStructure(field, if (clip.child) parent else name, clip.label(name)) { d ->
                    clip.paste(d, parent, name, link)
                }) dialog.dismiss()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { paste(false) }
            if (details.isNotEmpty()) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { paste(true) }
        }
        dialog.show()
    }

    private fun applyStructure(
        input: EditText, base: String, label: String?, operation: (LayoutDocument) -> LayoutDocument,
    ): Boolean {
        if (!stateLoaded || saving || !finishInlineEdit()) return false
        val before = LayoutDocument.capture(dataManager)
        val next = try {
            operation(before).also { result ->
                val names = LayoutObjects.owners(result).map(LayoutJsonUtils::baseLayoutNameFromEntryKey).toSet()
                require(allImesFromJson.none { it.uniqueName != it.displayName &&
                    it.uniqueName in names && it.displayName in names && base in listOf(it.displayName, it.uniqueName) }) {
                    "同一输入法已存在名称或 ID 对应的布局"
                }
                val probe = LayoutDataManager(this)
                result.restore(probe)
                val errors = probe.validateEntries() - dataManager.validateEntries().toSet()
                require(errors.isEmpty()) { errors.first() }
            }
        } catch (error: IllegalArgumentException) {
            input.error = error.message; return false
        }
        if (before == next) return true
        editHistory.record(before, editTarget())
        next.restore(dataManager)
        clearKeySelection()
        currentLayout = base
        previewSubModeLabel = label
        lastEditingTarget = editingTargetFor(base, label)
        normalizeEditingSplit()
        previewManager.clear()
        buildSpinner()
        buildSubModeSpinner()
        buildRows()
        updateSaveButtonState()
        historyModel.pendingStructuralEdit = editHistory.current?.document
        previewManager.updatePreview(base, resolvePreviewLabel(), fcitxConnection)
        return true
    }

    private fun layoutNameInput(input: EditText, showSchemas: Boolean): LinearLayout {
        val chooser = TextView(this).apply {
            text = getString(R.string.layout_editor_submode_choose_schema)
            isClickable = true
            setPadding(0, dp(12), 0, 0)
            setTextColor(settingsColor(androidx.appcompat.R.attr.colorPrimary))
            setOnClickListener {
                val schemas = subModeManager.enabledSchemas
                    .filter { it.first.isNotBlank() && it.second.isNotBlank() }
                    .sortedBy { it.first.lowercase() }
                if (schemas.isEmpty()) {
                    showToast(getString(R.string.layout_editor_submode_no_schemas))
                    return@setOnClickListener
                }
                MaterialAlertDialogBuilder(this@TextKeyboardLayoutEditorActivity)
                    .setTitle(R.string.layout_editor_submode_choose_title)
                    .setItems(schemas.map { "${it.first}  (${it.second})" }.toTypedArray()) { _, which ->
                        val schema = schemas[which]
                        input.setText(schema.second)
                        input.setSelection(schema.second.length)
                        MaterialAlertDialogBuilder(this@TextKeyboardLayoutEditorActivity)
                            .setTitle("使用方案 ID 还是名称？")
                            .setItems(arrayOf("ID：${schema.second}", "名称：${schema.first}")) { _, choice ->
                                input.setText(if (choice == 0) schema.second else schema.first)
                                input.setSelection(input.text.length)
                            }.show()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(input, LinearLayout.LayoutParams(matchParent, wrapContent))
            if (showSchemas) addView(chooser, LinearLayout.LayoutParams(matchParent, wrapContent))
        }
    }

    private fun openRenameSubModeDialog() {
        val layoutName = currentLayout ?: return
        val oldLabel = currentSubLayoutLabel() ?: return
        val isLayer = LayoutJsonUtils.isLayerSubModeLabel(oldLabel)
        val input = EditText(this).apply {
            setSingleLine(true)
            setText(LayoutJsonUtils.childNameFromLayerLabel(oldLabel))
            setSelection(text?.length ?: 0)
            hint = getString(R.string.layout_editor_submode_rename_label)
        }
        val container = layoutNameInput(input, !isLayer)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.layout_editor_submode_rename_title)
            .setView(container)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newLabel = input.text?.toString()?.trim().orEmpty()
                val reason = when {
                    newLabel.isEmpty() -> getString(R.string.layout_editor_submode_rename_empty)
                    newLabel == "default" || ':' in newLabel || LayoutJsonUtils.isReservedSubModeLabel(newLabel) ->
                        getString(R.string.layout_editor_submode_rename_invalid)
                    else -> null
                }
                if (reason != null) {
                    input.error = reason
                    return@setOnClickListener
                }
                if (!applyStructure(input, layoutName, LayoutObjects.childLabel(oldLabel, newLabel)) { document ->
                        LayoutObjects.rename(document, "$layoutName:$oldLabel", newLabel)
                    }) return@setOnClickListener
                showToast(getString(R.string.layout_editor_submode_renamed, newLabel))
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun addSubModeForCurrentSelection() {
        if (!finishInlineEdit()) return
        val layoutName = currentLayout ?: return
        val currentSubModeLabel = previewSubModeLabel?.takeIf { it.isNotBlank() }
        
        // If no submode selected, show message
        if (currentSubModeLabel == null) {
            showToast(getString(R.string.text_keyboard_layout_no_submode_selected))
            return
        }
        
        // Check if submode layout already exists
        if (resolveExistingSubModeKey(layoutName) != null) {
            // Submode layout already exists - show toast
            showToast(getString(R.string.text_keyboard_layout_submode_already_exists, currentSubModeLabel))
            return
        }
        
        // Submode layout doesn't exist - show confirmation dialog
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.text_keyboard_layout_add_submode))
            .setMessage(getString(R.string.text_keyboard_layout_add_submode_confirm, currentSubModeLabel))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                addSubModeLayout(layoutName, currentSubModeLabel)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDeleteCurrentEditingLayout() {
        if (!finishInlineEdit()) return
        val layoutName = currentLayout ?: return
        if (editingSplitEntryKey() != null) {
            val target = splitLayoutTargetLabel(layoutName)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.layout_editor_delete_layout)
                .setMessage(getString(R.string.text_keyboard_layout_split_layout_delete_confirm, target) +
                    selectedOwner()?.let(::referenceNotice).orEmpty())
                .setPositiveButton(R.string.delete) { _, _ ->
                    clearKeySelection()
                    dataManager.deleteVariantLayout(layoutName, currentSubLayoutLabel(), LayoutVariant.Split)
                    editingSplit = false
                    refreshAfterSplitChange()
                    showDeleteUndo()
                }.setNegativeButton(android.R.string.cancel, null).show()
            return
        }
        if (previewSubModeLabel != null) {
            if (selectedOwner() != null) confirmDeleteSubModeLayout(layoutName, previewSubModeLabel!!)
            else showToast(getString(R.string.text_keyboard_layout_submode_has_no_dedicated_layout, previewSubModeLabel))
            return
        }
        clearKeySelection()

        // Determine what to delete based on current previewSubModeLabel (what user is currently editing)
        val currentSubModeLabel = previewSubModeLabel?.takeIf { it.isNotBlank() }

        val editingLayoutKey = currentEditingLayoutKey()
        val keyToDelete = if (
            currentSubModeLabel != null &&
            currentSubModeLabel != "default" &&
            editingLayoutKey != null &&
            editingLayoutKey != layoutName
        ) editingLayoutKey else layoutName

        val displayName = if (keyToDelete != layoutName && currentSubModeLabel != null) {
            "$layoutName ($currentSubModeLabel)"
        } else {
            layoutName
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.text_keyboard_layout_delete_layout_confirm, displayName) + referenceNotice(keyToDelete))
            .setPositiveButton(R.string.delete) { _, _ ->
                // Manager owns deletion, metadata cleanup and child promotion for every entry point.
                dataManager.deleteLayout(keyToDelete)
                if (keyToDelete == layoutName) {
                    currentLayout = layoutName.takeIf { entries.containsKey(it) }
                        ?: entries.keys.firstOrNull { !it.contains(':') }
                    previewSubModeLabel = null
                    lastEditingTarget = currentLayout?.let { "$it:default" }
                    editingSplit = false
                } else {
                    // 删掉的是子模式布局：优先切到另一个确有专用布局的方案，否则停在「默认」项
                    val remainingLabels = subModeManager.extractSubModeLabelsFromLayout(layoutName)
                    previewSubModeLabel = firstLabelWithDedicatedLayout(layoutName, remainingLabels)
                    lastEditingTarget = previewSubModeLabel?.let { "$layoutName:$it" } ?: "$layoutName:default"
                }

                // Deletion already applied the legacy last-layout fallback in the manager.
                // Do not invent rows when the remaining layout only overrides filter metadata.
                val remainingLayouts = dataManager.layoutNames()
                if (currentLayout !in remainingLayouts) {
                    currentLayout = remainingLayouts.firstOrNull()
                    previewSubModeLabel = null
                    lastEditingTarget = currentLayout?.let { "$it:default" }
                }

                buildSpinner()
                buildSubModeSpinner(forceResetSelection = true)
                buildRows()
                run { val layoutName = currentLayout ?: return@run; previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection) }
                updateSaveButtonState()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Confirm and delete a submode-specific layout.
     */
    private fun confirmDeleteSubModeLayout(layoutName: String, subModeLabel: String) {
        val actualLabel = subModeManager.resolveStorageLabel(layoutName, subModeLabel) ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete)
            .setMessage(getString(R.string.text_keyboard_layout_delete_submode_layout_confirm, subModeLabel) + referenceNotice("$layoutName:$actualLabel"))
            .setPositiveButton(R.string.delete) { _, _ ->
                clearKeySelection()
                dataManager.deleteSubModeLayout(layoutName, actualLabel)

                // 删掉的是子模式布局：优先切到另一个确有专用布局的方案，否则停在「默认」项
                val remainingLabels = subModeManager.extractSubModeLabelsFromLayout(layoutName)
                previewSubModeLabel = firstLabelWithDedicatedLayout(layoutName, remainingLabels)
                lastEditingTarget = previewSubModeLabel?.let { "$layoutName:$it" } ?: "$layoutName:default"
                normalizeEditingSplit()

                buildSubModeSpinner(forceResetSelection = true)
                buildRows()
                run { val name = currentLayout ?: return@run; previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection) }
                updateSaveButtonState()
                showDeleteUndo()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun addSubModeLayout(layoutName: String, subModeLabel: String) {
        val actualLabel = subModeManager.resolveStorageLabel(layoutName, subModeLabel) ?: return
        val subModeKey = "$layoutName:$actualLabel"

        if (dataManager.addSubModeLayout(layoutName, actualLabel)) {
            currentLayout = layoutName
            previewSubModeLabel = subModeLabel
            lastEditingTarget = subModeKey

            buildRows()
            buildSubModeSpinner(forceResetSelection = false)
            run { val name = currentLayout ?: return@run; previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection) }
            updateSaveButtonState()
            showToast(getString(R.string.text_keyboard_layout_submode_added, actualLabel))
        } else {
            showToast(getString(R.string.text_keyboard_layout_submode_already_exists, actualLabel))
        }
    }

    private var rowsAdapter: KeyboardLayoutAdapter? = null
    private val editorThemeChangeListener = ThemeManager.OnThemeChangeListener {
        refreshEditorKeyColors()
    }

    private fun refreshEditorKeyColors() {
        rowsRecyclerView.post {
            rowsAdapter?.let { it.notifyItemRangeChanged(0, it.itemCount) }
            auxBarDialogKeysAdapter?.let { it.notifyItemRangeChanged(0, it.itemCount) }
        }
    }

    override fun onStart() {
        super.onStart()
        ThemeManager.addOnChangedListener(editorThemeChangeListener)
        refreshEditorKeyColors()
    }

    override fun onStop() {
        if (layoutAssistantPanelDelegate.isInitialized()) layoutAssistantPanel.invalidateRequest()
        ThemeManager.removeOnChangedListener(editorThemeChangeListener)
        super.onStop()
    }
    private var rowTouchHelper: ItemTouchHelper? = null
    private var currentRowsRef: MutableList<MutableList<MutableMap<String, Any?>>> = mutableListOf()

    private fun buildRows() {
        val layoutName = currentLayout ?: return

        // 勾选框指向的条目可能已经不存在（换了布局/方案、或另一处删掉了它）：
        // 不先校正就会静默编辑普通排列，而副标题仍说"正在编辑分体布局"。
        normalizeEditingSplit()

        // 编辑分体布局时直接编辑那份条目；否则按方案专用布局 → 基础布局回落（原有行为）。
        val key = currentEditingLayoutKey() ?: return

        val rows = entries[key]

        // If rows is null or empty, recover by finding a valid layout
        if (rows == null || rows.isEmpty()) {
            val validLayout = entries.keys.firstOrNull { !it.contains(':') }
            if (validLayout != null) {
                currentLayout = validLayout
                previewSubModeLabel = null
                editingSplit = false
                buildSubModeSpinner(forceResetSelection = true)
                currentRowsRef = entries[validLayout] ?: mutableListOf()
                rowsAdapter?.updateRows(currentRowsRef)
                run { val name = currentLayout ?: return@run; previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection) }
                updateSaveButtonState()
            } else {
                android.util.Log.e("TextKeyboardEditor", "No valid layout found in entries")
            }
            return
        }

        currentRowsRef = rows
        invalidateLayoutAssistant()

        // Setup views (only once)
        if (rowsAdapter == null) {
            // Clear and rebuild content
            listContainer.removeAllViews()

            listContainer.addView(canvasHint)
            listContainer.addView(auxBarStructureView)
            listContainer.addView(rowsRecyclerView)
            listContainer.addView(auxBarInspector)
            listContainer.addView(inspector, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            updateEditorPanel()

            // Create adapter with listener
            rowsAdapter = KeyboardLayoutAdapter(this, rows, object : KeyboardLayoutAdapter.Listener {
                override fun allowGrid(): Boolean = !isTextEditingLayoutKey(currentEditingLayoutKey())
                override fun swapGridKeys(): Boolean = canvasOverlay.swapGridKeys

                override fun onKeyClick(rowIndex: Int, keyIndex: Int) {
                    selectKey(EditorKeyPosition(rowIndex, keyIndex))
                }

                override fun onGridSlotClick(rowIndex: Int, column: Int, row: Int) {
                    val keys = currentRowsRef.getOrNull(rowIndex) ?: return
                    if (keys.size >= 512) {
                        showToast(getString(R.string.layout_editor_grid_full))
                        return
                    }
                    val settings = KeyboardGridSettings.fromRow(keys) ?: return
                    openKeyEditor(rowIndex, null, settings.keyAt(column, row))
                }

                override fun onGridDrop(rowIndex: Int, keyIndex: Int, column: Int, row: Int, zone: GridDropZone) {
                    moveGridKey(EditorKeyPosition(rowIndex, keyIndex), column, row, zone)
                }

                override fun onAddGridClick() {
                    openGridSettings()
                }

                override fun onAddKeyClick(rowIndex: Int) {
                    openKeyEditor(rowIndex, null)
                }

                override fun onDeleteRowClick(rowIndex: Int) {
                    confirmDeleteRow(rowIndex)
                }

                override fun onEditRowClick(rowIndex: Int) {
                    openRowSettings(rowIndex)
                }

                override fun onRowMenuClick(rowIndex: Int, anchor: View) {
                    showRowMenu(rowIndex, anchor)
                }

                override fun onMoveRowUpClick(rowIndex: Int) {
                    moveRowBy(rowIndex, -1)
                }

                override fun onMoveRowDownClick(rowIndex: Int) {
                    moveRowBy(rowIndex, 1)
                }

                override fun onAddRowClick() {
                    addRow()
                }

                override fun onRowPositionChanged(from: Int, to: Int) {
                    // Data already swapped in ItemTouchHelper.onMove, nothing to do here
                }

                override fun onRowDragEnded() {
                    clearKeySelection()
                    rowsRecyclerView.post {
                        // Row order changed but the row count did not, so rebind the range
                        // instead of the whole table: notifyDataSetChanged() also dropped the
                        // scroll position and any pressed state (see E7/E11).
                        rowsAdapter?.let { it.notifyItemRangeChanged(0, it.itemCount) }
                        currentLayout?.let { name ->
                            previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection)
                            updateSaveButtonState()
                        }
                    }
                }

                override fun onKeyPositionChanged(rowIndex: Int, from: Int, to: Int) {
                    // Use currentRowsRef to ensure we modify the correct layout (including submode-specific layouts)
                    if (rowIndex < 0 || rowIndex >= currentRowsRef.size) return
                    val currentRow = currentRowsRef[rowIndex]

                    if (from < 0 || from >= currentRow.size) return
                    // Clamp instead of dropping the move: the view order has already changed,
                    // so rejecting it here left views and data disagreeing until the next bind
                    // silently reverted the drag. `to == size` is legitimate — it means "move to
                    // the end" — and only becomes valid after the element is removed.
                    LayoutKeyOperations.move(
                        currentRowsRef,
                        EditorKeyPosition(rowIndex, from),
                        EditorKeyPosition(
                            rowIndex,
                            (to + (if (from < to) 1 else 0)).coerceIn(0, currentRow.size)
                        )
                    )
                }

                override fun onKeyDragEnded(rowIndex: Int) {
                    clearKeySelection()
                    // Refresh only the affected row after key drag ends
                    rowsRecyclerView.post {
                        if (rowIndex in currentRowsRef.indices) {
                            rowsAdapter?.notifyRowChanged(rowIndex)
                        }
                        currentLayout?.let { name ->
                            previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection)
                            updateSaveButtonState()
                        }
                    }
                }

                override fun onWeightConflict() = showRowWeightConflict()

                override fun onKeyMovedAcrossRows(fromRow: Int, fromIndex: Int, toRow: Int, toIndex: Int) {
                    rowsRecyclerView.post {
                        if (fromRow in currentRowsRef.indices) rowsAdapter?.notifyRowChanged(fromRow)
                        if (toRow in currentRowsRef.indices) rowsAdapter?.notifyRowChanged(toRow)
                    }
                }
            })
            rowsAdapter?.pendingGrid = pendingGrid
            rowsAdapter?.onGridOverflowPreview = { canvasOverlay.structureOverflow = it }
            rowsRecyclerView.adapter = rowsAdapter

            // Setup drag helper - uses currentRowsRef which is updated on each buildRows()
            rowTouchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP or ItemTouchHelper.DOWN,
                0
            ) {
                override fun onMove(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                    // Don't allow dragging if either viewHolder is AddRowViewHolder (footer)
                    if (viewHolder is KeyboardLayoutAdapter.AddRowViewHolder || target is KeyboardLayoutAdapter.AddRowViewHolder) {
                        return false
                    }

                    // Check if either the current or target ViewHolder contains a DraggableFlowLayout that is currently dragging
                    // Cast the ViewHolder to RowViewHolder to access the keysFlow field
                    if (viewHolder is KeyboardLayoutAdapter.RowViewHolder && target is KeyboardLayoutAdapter.RowViewHolder) {
                        val currentKeysFlow = viewHolder.keysFlow
                        val targetKeysFlow = target.keysFlow

                        if ((currentKeysFlow is DraggableFlowLayout && currentKeysFlow.isDragging) ||
                            (targetKeysFlow is DraggableFlowLayout && targetKeysFlow.isDragging)) {
                            // If either row has a flow layout that's currently dragging keys,
                            // don't allow row move to prevent conflicts
                            return false
                        }
                    }

                    val fromPosition = viewHolder.layoutPosition
                    val toPosition = target.layoutPosition
                    if (fromPosition < 0 || toPosition < 0 || fromPosition >= currentRowsRef.size || toPosition >= currentRowsRef.size) return false

                    // Swap rows in currentRowsRef (which is a reference to entries[layoutName])
                    val temp = currentRowsRef[fromPosition]
                    currentRowsRef[fromPosition] = currentRowsRef[toPosition]
                    currentRowsRef[toPosition] = temp

                    // Use partial refresh
                    rowsAdapter?.notifyRowMoved(fromPosition, toPosition)
                    return true
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

                override fun onSelectedChanged(
                    viewHolder: RecyclerView.ViewHolder?,
                    actionState: Int
                ) {
                    super.onSelectedChanged(viewHolder, actionState)
                    if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder is KeyboardLayoutAdapter.RowViewHolder) {
                        viewHolder.setDragging(true)
                    }
                }

                override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                    super.clearView(recyclerView, viewHolder)
                    (viewHolder as? KeyboardLayoutAdapter.RowViewHolder)?.setDragging(false)
                    rowsAdapter?.listener?.onRowDragEnded()
                }

                override fun canDropOver(
                    recyclerView: RecyclerView,
                    current: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder
                ): Boolean {
                    if (target is KeyboardLayoutAdapter.AddRowViewHolder) {
                        return false
                    }
                    if (target is KeyboardLayoutAdapter.RowViewHolder) {
                        val keysFlow = target.keysFlow
                        if (keysFlow is DraggableFlowLayout && keysFlow.isDragging) {
                            return false
                        }
                    }
                    return super.canDropOver(recyclerView, current, target)
                }

                override fun isLongPressDragEnabled(): Boolean {
                    return false
                }
            })
            rowTouchHelper?.attachToRecyclerView(rowsRecyclerView)

            // Setup row drag trigger in adapter
            rowsAdapter?.setupRowDragTrigger(rowsRecyclerView, rowTouchHelper)
        } else {
            rowsAdapter?.updateRows(rows)
        }
        refreshAuxBarStructure()
        syncSplitCheckBoxState()
        // Update button behavior based on current submode state
        updateLayoutButtonBehavior()
        canvasOverlay.refresh()
    }

    /**
     * Refresh the auxiliary bar keys editor inside the aux bar dialog.
     */
    private fun refreshAuxBarKeysInDialog() {
        refreshAuxBarStructure()
        val adapter = auxBarDialogKeysAdapter ?: return
        val rv = auxBarDialogKeysRv
        val editingKey = auxBarDialogLayoutKey ?: currentEditingLayoutKey()
        val keys = editingKey?.let {
            if (auxBarDialogT9) dataManager.getLayoutAuxBarT9Config(it).keys
            else dataManager.getLayoutAuxBarKeys(it)
        }.orEmpty()
        // Force a full layout pass so old chip views are not visible during dialog transitions
        rv?.adapter = null
        rv?.removeAllViewsInLayout()
        adapter.updateKeys(
            keys,
            symbolsCount = if (auxBarDialogT9) editingKey?.let {
                dataManager.getLayoutAuxBarT9Config(it).symbols.size
            } ?: 0 else null,
            enabled = auxBarDialogKeysEnabled
        )
        rv?.adapter = adapter
        // Synchronously measure and layout to avoid deferred frame rendering
        if (rv != null && rv.width > 0) {
            rv.measure(
                View.MeasureSpec.makeMeasureSpec(rv.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(rv.height, View.MeasureSpec.UNSPECIFIED)
            )
            rv.layout(rv.left, rv.top, rv.right, rv.bottom)
        }
        val empty = keys.isEmpty()
        auxBarDialogKeysEmptyHint?.visibility = if (empty) View.VISIBLE else View.GONE
        rv?.visibility = View.VISIBLE
    }

    /**
     * Open the key editor for an auxiliary bar key. Pass null to add a new key.
     */
    private fun openAuxBarKeyEditor(keyIndex: Int?) {
        if (!stateLoaded || !auxBarDialogKeysEnabled) return
        val editingLayoutKey = currentEditingLayoutKey() ?: return
        val t9 = auxBarDialogT9
        val keys = if (t9) dataManager.getLayoutAuxBarT9Config(editingLayoutKey).keys
            else dataManager.getLayoutAuxBarKeys(editingLayoutKey)
        val configDraft = if (t9 && dataManager.getLayoutAuxBarConfig(editingLayoutKey) == null) {
            auxBarDialogConfigDraft?.invoke()
        } else null
        launchAuxBarKeyEditor(editingLayoutKey, t9, keyIndex, keys, configDraft)
    }

    private fun openInlineAuxBarKeyEditor() {
        if (!stateLoaded || pendingGrid != null) return
        val entry = currentEditingLayoutKey() ?: return
        val config = effectiveAuxBarConfig(entry) ?: return
        val t9 = config.usesT9Keys()
        val configDraft = config.takeIf { t9 && dataManager.getLayoutAuxBarConfig(entry) == null }
        launchAuxBarKeyEditor(entry, t9, null, activeAuxBarKeys(entry, config), configDraft)
    }

    private fun launchAuxBarKeyEditor(
        editingLayoutKey: String,
        t9: Boolean,
        keyIndex: Int?,
        keys: List<Map<String, Any?>>,
        configDraft: AuxBarConfig?,
    ) {
        val layoutName = currentLayout ?: return
        if (keyIndex != null && keyIndex !in keys.indices) return
        val keyData = keyIndex?.let { keys.getOrNull(it) }?.toMutableMap() ?: mutableMapOf()
        val isEditingSubModeLayout = editingLayoutKey != layoutName

        val isRime = subModeManager.isCurrentLayoutRime(layoutName)
        val hasMultiSubmodeSupport = if (isRime) {
            true
        } else {
            val (currentIme, fcitxLabels) = subModeManager.fetchCurrentImeAndSubModeLabels(layoutName)
            fcitxLabels.size > 1
        }

        val launchIntent = Intent(this, KeyEditorActivity::class.java).apply {
            putExtra(KeyEditorActivity.EXTRA_KEY_DATA, KeyEditorActivity.toSerializableMap(keyData))
            putExtra(KeyEditorActivity.EXTRA_ROW_INDEX, -1)
            keyIndex?.let { putExtra(KeyEditorActivity.EXTRA_KEY_INDEX, it) }
            putExtra(KeyEditorActivity.EXTRA_IS_EDITING_SUBMODE_LAYOUT, isEditingSubModeLayout)
            putExtra(KeyEditorActivity.EXTRA_CURRENT_SUBMODE_LABEL, previewSubModeLabel)
            putExtra(KeyEditorActivity.EXTRA_HAS_MULTI_SUBMODE_SUPPORT, hasMultiSubmodeSupport)
            putStringArrayListExtra(
                KeyEditorActivity.EXTRA_AVAILABLE_LAYOUT_TARGETS,
                ArrayList(entries.keys.sorted())
            )
        }
        // Preserve a small launch-time draft without committing anything when the child opens.
        // A cancelled key editor must not create a previously absent bar.
        auxBarKeyConfigDraft = if (t9 && dataManager.getLayoutAuxBarConfig(editingLayoutKey) == null) {
            configDraft?.let { draft -> Bundle().apply {
                putString("profile", currentLayoutProfile)
                putString("entry", LayoutJsonUtils.auxBarOwnerKey(editingLayoutKey))
                putString("position", draft.position.name)
                putFloat("size", draft.sizePercent)
                putFloat("count", draft.tabVisibleCount)
                putBoolean("pin", draft.pinLastKey)
                putString("filter", draft.filterMode.value)
            } }
        } else null
        pendingEditorResults.begin(LayoutEditorResultStore.Channel.AUX, currentLayoutProfile, editingLayoutKey, launchIntent, t9 = t9)
        auxBarKeyEditorLauncher.launch(launchIntent)
    }

    private fun confirmDeleteAuxBarKey(keyIndex: Int) {
        if (!auxBarDialogKeysEnabled) return
        val editingLayoutKey = currentEditingLayoutKey() ?: return
        val t9 = auxBarDialogT9 // Capture before showing confirmation; never infer at return time.
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete)
            .setMessage(R.string.text_keyboard_layout_aux_bar_keys_delete_confirm)
            .setPositiveButton(R.string.delete) { _, _ ->
                val t9Config = if (t9) dataManager.getLayoutAuxBarT9Config(editingLayoutKey) else null
                val keys = if (t9Config != null) t9Config.keys.map { it.toMutableMap() }.toMutableList()
                    else dataManager.getLayoutAuxBarKeysRef(editingLayoutKey)
                if (keyIndex in keys.indices) {
                    keys.removeAt(keyIndex)
                    if (t9Config != null) setAuxBarT9Config(editingLayoutKey, t9Config.copy(keys = keys))
                    refreshAuxBarKeysInDialog()
                    currentLayout?.let { name ->
                        previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection)
                        updateSaveButtonState()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { styleDialogTypography(dialog) }
        dialog.show()
    }

    private fun openSelectedGridGeometryEditor() {
        if (!finishInlineEdit()) return
        val position = selectedKey ?: return
        val row = currentRowsRef.getOrNull(position.row) ?: return
        val key = row.getOrNull(position.key) ?: return
        KeyboardGridDialogs(this, ::styleDialogTypography).geometry(key) { replacement ->
            val candidate = row.toMutableList()
            candidate[position.key] = replacement
            applyGridChanges(position.row, candidate)
        }
    }

    private fun openGridSettings(rowIndex: Int? = null) {
        if (!finishInlineEdit() || isTextEditingLayoutKey(currentEditingLayoutKey())) return
        val row = rowIndex?.let { currentRowsRef.getOrNull(it) ?: return }
        val settings = row?.let { KeyboardGridSettings.fromRow(it) ?: return }
        val delete = rowIndex?.let { index -> { confirmDeleteRow(index) } }
        KeyboardGridDialogs(this, ::styleDialogTypography).settings(settings, delete) { next ->
            if (rowIndex == null || row == null) {
                // A section only enters the document after its first key is saved.
                openKeyEditor(currentRowsRef.size, null, next.keyAt(0, 0))
                true
            } else {
                applyGridChanges(rowIndex, row.map { it.toMutableMap().also(next::applyTo) })
            }
        }
    }

    private fun moveGridKey(source: EditorKeyPosition, column: Int, row: Int, zone: GridDropZone): Boolean {
        val pending = pendingGrid
        if (pending != null && pending.first != source.row) return false
        if (!finishKeyDraft()) return false
        val keys = currentRowsRef.getOrNull(source.row) ?: return false
        val grid = pending?.second ?: KeyboardGridOperations.grid(keys) ?: return false
        val moved = grid.moved(source.key, column, row, zone) ?: return false
        if (moved.overflow) {
            clearKeySelection()
            pendingGrid = source.row to moved
            rowsAdapter?.notifyRowChanged(source.row)
            updateSaveButtonState()
            return false
        }
        val planned = moved.applyTo(keys) ?: return false
        pendingGrid = null
        return applyGridChanges(source.row, planned)
    }

    private fun applyGridChanges(rowIndex: Int, candidate: List<MutableMap<String, Any?>>): Boolean {
        if (KeyboardGridOperations.owners(candidate) == null) return false
        val row = currentRowsRef.getOrNull(rowIndex) ?: return false
        row.clear()
        row.addAll(candidate)
        clearKeySelection()
        rowsAdapter?.notifyRowChanged(rowIndex)
        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        updateSaveButtonState()
        return true
    }

    private fun openKeyEditor(rowIndex: Int, keyIndex: Int?, initialKey: Map<String, Any?> = emptyMap()) {
        if (!stateLoaded) return
        if (!finishInlineEdit()) return
        val layoutName = currentLayout ?: return

        // Get the correct layout to edit (submode or default)
        val editingLayoutKey = currentEditingLayoutKey() ?: return
        val row = entries[editingLayoutKey] ?: return

        val appendingGridKey = keyIndex == null && rowIndex == row.size && LayoutJsonUtils.hasGridDimensions(initialKey)
        if (!appendingGridKey && (rowIndex !in row.indices || (keyIndex != null && keyIndex !in row[rowIndex].indices))) return

        val keyData = keyIndex?.let { row[rowIndex][keyIndex] }?.toMap() ?: initialKey.toMap()
        val isEditingSubModeLayout = editingLayoutKey != layoutName

        // Check if the current IME supports multiple submodes
        // Rime IME always supports multiple submodes (schemes)
        // For other IMEs, check if Fcitx status area menu has multiple submode labels
        val isRime = subModeManager.isCurrentLayoutRime(layoutName)
        val hasMultiSubmodeSupport = if (isRime) {
            true
        } else {
            val (currentIme, fcitxLabels) = subModeManager.fetchCurrentImeAndSubModeLabels(layoutName)
            fcitxLabels.size > 1
        }

        val launchIntent = Intent(this, KeyEditorActivity::class.java).apply {
            putExtra(KeyEditorActivity.EXTRA_LAYOUT_NAME, layoutName)
            putExtra(KeyEditorForm.EXTRA_IS_TEXT_EDITING_LAYOUT, isTextEditingLayoutKey(editingLayoutKey))
            putExtra(KeyEditorForm.EXTRA_FOXY_OBJECT_ROW,
                row.getOrNull(rowIndex)?.let { LayoutJsonUtils.rowMetadata(it) }?.get("objectForm") == true)
            putExtra(KeyEditorActivity.EXTRA_KEY_DATA, KeyEditorActivity.toSerializableMap(keyData.toMutableMap()))
            putExtra(KeyEditorActivity.EXTRA_ROW_INDEX, rowIndex)
            keyIndex?.let { putExtra(KeyEditorActivity.EXTRA_KEY_INDEX, it) }
            putExtra(KeyEditorActivity.EXTRA_IS_EDITING_SUBMODE_LAYOUT, isEditingSubModeLayout)
            putExtra(KeyEditorActivity.EXTRA_CURRENT_SUBMODE_LABEL, previewSubModeLabel)
            putExtra(KeyEditorActivity.EXTRA_HAS_MULTI_SUBMODE_SUPPORT, hasMultiSubmodeSupport)
            putStringArrayListExtra(
                KeyEditorActivity.EXTRA_AVAILABLE_LAYOUT_TARGETS,
                ArrayList(entries.keys.sorted())
            )
        }
        pendingEditorResults.begin(LayoutEditorResultStore.Channel.KEY, currentLayoutProfile, editingLayoutKey, launchIntent)
        keyEditorLauncher.launch(launchIntent)
    }

    private fun showRowMenu(rowIndex: Int, anchor: View) {
        val row = currentRowsRef.getOrNull(rowIndex) ?: return
        val layoutKey = currentEditingLayoutKey() ?: return
        fun currentIndex() = if (layoutKey == currentEditingLayoutKey()) currentRowsRef.indexOfFirst { it === row } else -1
        val targetsUp = legacySwipeTargetsUp()
        PopupMenu(this, anchor).apply {
            val settings = if (LayoutJsonUtils.isGridRow(row)) R.string.layout_editor_grid_settings else R.string.layout_editor_row_settings
            menu.add(Menu.NONE, settings, Menu.NONE, settings).setOnMenuItemClickListener {
                currentIndex().takeIf { it >= 0 }?.let(::openRowSettings)
                true
            }
            menu.add(Menu.NONE, R.string.layout_editor_swap_row_swipes, Menu.NONE, R.string.layout_editor_swap_row_swipes).apply {
                isEnabled = row.any { LayoutKeyOperations.canSwapSwipeDirections(it, targetsUp) }
                setOnMenuItemClickListener {
                    val index = currentIndex()
                    if (index >= 0 && finishInlineEdit() && LayoutKeyOperations.swapRowSwipeDirections(row, targetsUp)) {
                        clearKeySelection()
                        rowsAdapter?.notifyRowChanged(index)
                        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
                        canvasOverlay.refresh()
                        updateSaveButtonState()
                    }
                    true
                }
            }
        }.show()
    }

    private fun openRowSettings(rowIndex: Int) {
        if (!finishInlineEdit()) return
        val row = currentRowsRef.getOrNull(rowIndex) ?: return
        if (LayoutJsonUtils.isGridRow(row)) {
            openGridSettings(rowIndex)
            return
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        form.addView(TextView(this).apply { setText(R.string.text_keyboard_layout_key_row_height_percent) })
        val height = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            minHeight = dp(48)
            setSingleLine()
            hint = getString(R.string.layout_editor_split_auto)
            val existing = row.mapNotNull { it["rowHeightPercent"]?.toString()?.toFloatOrNull() }.maxOrNull()
            setText(existing?.toString().orEmpty())
            isEnabled = row.isNotEmpty()
        }
        form.addView(height)
        form.addView(TextView(this).apply {
            setText(R.string.layout_editor_row_height_hint)
            textSize = 13f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
        })
        val rowMetadata = LayoutJsonUtils.rowMetadata(row)
        val totalWeight = if (rowMetadata?.get("objectForm") == true) {
            form.addView(TextView(this).apply { setText(R.string.layout_editor_row_total_weight) })
            EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                minHeight = dp(48)
                setSingleLine()
                hint = getString(R.string.layout_editor_row_total_hint)
                setText(rowMetadata["totalWeight"]?.toString().orEmpty())
                form.addView(this)
            }
        } else null
        val keepSplitRowTogether = com.google.android.material.checkbox.MaterialCheckBox(this).apply {
            text = getString(R.string.layout_editor_split_row_keep_together)
            isChecked = LayoutKeyOperations.isSplitRowDisabled(row)
            isEnabled = row.isNotEmpty()
            visibility = if (editingSplit) View.VISIBLE else View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        form.addView(keepSplitRowTogether)
        val splitRowHint = TextView(this).apply {
            setText(R.string.layout_editor_split_row_keep_together_hint)
            textSize = 13f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
            visibility = if (editingSplit) View.VISIBLE else View.GONE
        }
        form.addView(splitRowHint)
        val splitBoundaryTitle = TextView(this).apply {
            setText(R.string.layout_editor_split_boundary)
            setPadding(0, dp(16), 0, 0)
        }
        form.addView(splitBoundaryTitle)
        val boundaries = listOf(getString(R.string.layout_editor_split_auto)) + row.dropLast(1).mapIndexed { index, key ->
            getString(R.string.layout_editor_split_after, index + 1, rowsAdapter?.buildKeyLabel(key).orEmpty())
        }
        val boundary = MaterialSpinner(this).apply {
            minimumHeight = dp(48)
            adapter = compactSelectorAdapter(boundaries)
            setSelection((row.indexOfLast { it["splitAfter"] == true } + 1).coerceIn(0, boundaries.lastIndex))
        }
        form.addView(boundary)
        if (editingSplit) {
            fun syncBoundaryEnabled() {
                val enabled = !keepSplitRowTogether.isChecked
                splitBoundaryTitle.isEnabled = enabled
                boundary.isEnabled = enabled
            }
            keepSplitRowTogether.setOnCheckedChangeListener { _, _ -> syncBoundaryEnabled() }
            syncBoundaryEnabled()
        }
        // Row operations are explicit, separate from key properties.
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.layout_editor_row_settings) + " · " + (rowIndex + 1))
            .setView(android.widget.ScrollView(this).apply {
                addView(form, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            })
            .setPositiveButton(R.string.layout_editor_done, null)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.text_keyboard_layout_add_key) { _, _ -> openKeyEditor(rowIndex, null) }
            .create()
        form.addView(EditorUi.button(this, R.string.layout_editor_delete_row) {
            dialog.dismiss()
            confirmDeleteRow(rowIndex)
        })
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val raw = height.text.toString().trim()
                val value = raw.toFloatOrNull()
                if (raw.isNotEmpty() && (value == null || !value.isFinite() || value !in 1f..100f)) {
                    height.error = getString(R.string.layout_editor_height_invalid)
                    return@setOnClickListener
                }
                if (totalWeight != null && !LayoutJsonUtils.updateRowTotalWeight(row, totalWeight.text.toString())) {
                    totalWeight.error = getString(R.string.layout_editor_row_total_invalid)
                    totalWeight.requestFocus()
                    return@setOnClickListener
                }
                row.forEach { key ->
                    key.remove("rowHeightPercent")
                    if (value != null) key["rowHeightPercent"] = value
                }
                if (editingSplit) {
                    LayoutKeyOperations.setSplitRowDisabled(row, keepSplitRowTogether.isChecked)
                }
                LayoutKeyOperations.setSplitBoundary(row, (boundary.selectedItemPosition - 1).takeIf { it >= 0 })
                clearKeySelection()
                rowsAdapter?.notifyRowChanged(rowIndex)
                currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
                updateSaveButtonState()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun confirmDeleteRow(rowIndex: Int) {
        if (!finishInlineEdit()) return
        val keys = currentRowsRef.getOrNull(rowIndex) ?: return
        val isGrid = LayoutJsonUtils.isGridRow(keys)
        val message = when {
            isGrid && keys.size == 1 -> getString(R.string.layout_editor_grid_last_key)
            isGrid -> getString(R.string.layout_editor_grid_delete_confirm, keys.size)
            else -> getString(R.string.text_keyboard_layout_delete_row_confirm, rowIndex + 1)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (isGrid) R.string.layout_editor_grid_delete else R.string.delete)
            .setMessage(message)
            .setPositiveButton(R.string.delete) { _, _ ->
                val layoutName = currentLayout ?: return@setPositiveButton

                // Get the correct layout to edit (submode or default)
                val editingLayoutKey = currentEditingLayoutKey() ?: return@setPositiveButton
                val row = entries[editingLayoutKey] ?: return@setPositiveButton

                if (rowIndex < row.size) {
                    clearKeySelection()
                    row.removeAt(rowIndex)
                    // Use partial refresh, only notify the deleted row
                    rowsAdapter?.notifyRowRemoved(rowIndex)
                    // Update preview
                    currentLayout?.let { name ->
                        previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection)
                        updateSaveButtonState()
                        showDeleteUndo()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { styleDialogTypography(dialog) }
        dialog.show()
    }


    private fun addRow() {
        if (!finishInlineEdit()) return
        clearKeySelection()
        viewTabs.getTabAt(1)?.select()
        val layoutName = currentLayout ?: return

        // Get the correct layout to edit (submode or default)
        val editingLayoutKey = currentEditingLayoutKey() ?: return
        val rows = entries[editingLayoutKey] ?: return

        rows.add(mutableListOf())
        val newPosition = rows.size - 1
        // Notify only the inserted row
        rowsAdapter?.notifyRowInserted(newPosition)
        // Scroll to the new row
        rowsRecyclerView.scrollToPosition(newPosition)
        // Update preview
        currentLayout?.let { name ->
            previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection)
            updateSaveButtonState()
        }
    }

    private fun moveRowBy(rowIndex: Int, offset: Int) {
        clearKeySelection()
        val targetIndex = rowIndex + offset
        if (rowIndex !in currentRowsRef.indices || targetIndex !in currentRowsRef.indices) return
        val row = currentRowsRef.removeAt(rowIndex)
        currentRowsRef.add(targetIndex, row)
        rowsAdapter?.notifyRowMoved(rowIndex, targetIndex)
        currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
        updateSaveButtonState()
    }

    private fun normalizeRowHeightPercent(row: MutableList<MutableMap<String, Any?>>) {
        row.forEach { key ->
            val parsed = when (val raw = key["rowHeightPercent"]) {
                is Number -> raw.toFloat()
                is String -> raw.trim().toFloatOrNull()
                else -> null
            }?.takeIf { it in 1f..100f }

            if (parsed == null) {
                key.remove("rowHeightPercent")
            } else {
                key["rowHeightPercent"] = parsed
            }
        }
    }

    private fun openLayoutEditor(originalLayoutName: String?, globalSharedOnly: Boolean = false) {
        val currentName = originalLayoutName.orEmpty()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(12)
            setPadding(pad, pad, pad, pad)
        }

        val nameLabel = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_layout_name)
            textSize = 13f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
        }

        val nameEdit = TextInputEditText(this).apply {
            setText(currentName)
            hint = getString(R.string.text_keyboard_layout_layout_name_hint)
        }

        // Get available layout names from JSON (uniqueName and displayName of active IMEs)
        // Use cached allImesFromJson
        val allImes = allImesFromJson

        // Build list of IME uniqueNames that are not yet added to editor
        // These are IMEs that don't have a layout defined in JSON or not yet added
        val availableImeNames = allImes.filter { ime: InputMethodEntry ->
            ime.uniqueName.isNotEmpty() &&
            ime.uniqueName != originalLayoutName &&
            !entries.containsKey(ime.uniqueName) &&
            !entries.containsKey(ime.displayName)
        }.map { ime: InputMethodEntry -> ime.uniqueName }.sorted().toTypedArray()

        if (!globalSharedOnly && availableImeNames.isNotEmpty()) {
            val imeAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, availableImeNames)
            imeAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            val imeSpinner = MaterialSpinner(this).apply {
                adapter = imeAdapter
                setPadding(0, dp(8), 0, 0)
            }

            // Add hint label
            val imeLabel = TextView(this).apply {
                text = getString(R.string.text_keyboard_layout_select_input_method_to_add)
                textSize = 12f
                setTextColor(settingsColor(android.R.attr.textColorSecondary))
                setPadding(0, dp(8), 0, dp(4))
            }

            container.addView(imeLabel)
            container.addView(imeSpinner)

            // Auto-fill the name from the picked input method, but never over a name the user
            // typed: onItemSelected also fires for the initial layout and whenever the spinner is
            // reopened, which used to wipe a hand-written name.
            var lastAutoFilled: String? = null
            imeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val candidate = availableImeNames[position]
                    val current = nameEdit.text?.toString().orEmpty()
                    if (current.isEmpty() || current == lastAutoFilled) {
                        nameEdit.setText(candidate)
                        lastAutoFilled = candidate
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        } else if (!globalSharedOnly) {
            // Show hint if no IMEs available
            val noImeHint = TextView(this).apply {
                text = getString(R.string.text_keyboard_layout_no_additional_input_methods)
                textSize = 12f
                setTextColor(settingsColor(android.R.attr.textColorSecondary))
                setPadding(0, dp(8), 0, dp(4))
            }
            container.addView(noImeHint)
        }

        val copyFromLabel = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_copy_from)
            textSize = 13f
            setPadding(0, dp(10), 0, 0)
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
        }

        container.addView(copyFromLabel)

        // Collect layout names from entries for copy-from (reflects real-time edits)
        // Also include "default" from TextKeyboard.kt if not in entries
        val displayItems = mutableListOf<String>()
        val nameToKeyMap = mutableMapOf<String, String>() // display -> actual key

        // Add existing layouts from entries (for copying)
        // Filter out submode keys (format: "layoutName:subModeLabel")
        entries.keys.filter { it != originalLayoutName && !it.contains(":") }.sorted().forEach { layoutName ->
            val matchingIme = allImes.find { ime: InputMethodEntry ->
                ime.uniqueName == layoutName || ime.displayName == layoutName
            }

            if (matchingIme != null && matchingIme.uniqueName != matchingIme.displayName) {
                val displayItem = "${matchingIme.displayName} (${matchingIme.uniqueName})"
                displayItems.add(displayItem)
                nameToKeyMap[displayItem] = layoutName
            } else {
                displayItems.add(layoutName)
                nameToKeyMap[layoutName] = layoutName
            }
        }

        // Always include "default" for copying (from entries or TextKeyboard.kt)
        if ("default" != originalLayoutName && "default" !in displayItems) {
            displayItems.add("default")
            nameToKeyMap["default"] = "default"
        }

        displayItems.sort()

        // Show selectable names in spinner
        val copyAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, displayItems.toTypedArray())
        copyAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        val copySpinner = MaterialSpinner(this)
        copySpinner.adapter = copyAdapter
        container.addView(copySpinner)

        // Auto-fill name when selecting (disabled for global-shared mode).
        if (!globalSharedOnly && displayItems.isNotEmpty()) {
            copySpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (nameEdit.text.isNullOrBlank()) {
                        val displayItem = displayItems[position]
                        nameEdit.setText(nameToKeyMap[displayItem])
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (originalLayoutName == null) R.string.text_keyboard_layout_add_layout else R.string.edit)
            .setView(container)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newName = nameEdit.text.toString().trim()
                if (newName.isEmpty()) {
                    showToast(getString(R.string.text_keyboard_layout_name_empty))
                    return@setOnClickListener
                }
                if (globalSharedOnly) {
                    if (newName.contains(":")) {
                        showToast(getString(R.string.text_keyboard_layout_global_layout_name_invalid))
                        return@setOnClickListener
                    }
                    val conflictsImeName = allImes.any { ime ->
                        ime.uniqueName == newName || ime.displayName == newName
                    }
                    if (conflictsImeName) {
                        showToast(getString(R.string.text_keyboard_layout_global_layout_name_invalid))
                        return@setOnClickListener
                    }
                }

                // Check for duplicates
                val isDuplicate = if (globalSharedOnly) {
                    entries.containsKey(newName)
                } else {
                    entries.any { (key, _) ->
                        key == newName ||
                            (allImes.any { ime ->
                                (ime.displayName == newName || ime.uniqueName == newName) &&
                                    (ime.displayName == key || ime.uniqueName == key)
                            })
                    }
                }

                if (isDuplicate && newName != originalLayoutName) {
                    showToast(
                        if (globalSharedOnly) {
                            getString(R.string.text_keyboard_layout_layout_name_exists)
                        } else {
                            getString(R.string.text_keyboard_layout_layout_exists_for_input_method)
                        }
                    )
                    return@setOnClickListener
                }

                val originalLayoutRows = if (originalLayoutName != null) {
                    entries[originalLayoutName]
                } else {
                    null
                }

                if (originalLayoutName != null && newName != originalLayoutName) {
                    if (!dataManager.renameLayout(originalLayoutName, newName)) {
                        showToast(getString(R.string.text_keyboard_layout_layout_name_exists))
                        return@setOnClickListener
                    }
                }

                // Copy from selected layout if adding new
                if (originalLayoutName == null && displayItems.isNotEmpty()) {
                    val selectedPos = copySpinner.selectedItemPosition
                    if (selectedPos >= 0 && selectedPos < displayItems.size) {
                        val selectedDisplay = displayItems[selectedPos]
                        val selectedKey = nameToKeyMap[selectedDisplay] ?: selectedDisplay

                        var sourceLayout: List<List<MutableMap<String, Any?>>>? = null

                        // Try to get from entries first
                        sourceLayout = entries[selectedKey]

                        // If copying "default" and not in entries, load from TextKeyboard.kt
                        if (sourceLayout == null && selectedKey == "default") {
                            sourceLayout = readDefaultPresetFromTextKeyboardKt()["default"]?.map { row ->
                                row.map { key -> key.toMutableMap() }.toMutableList()
                            }?.toMutableList()
                        }

                        if (sourceLayout != null) {
                            val copySource = selectedKey.takeIf { entries.containsKey(it) } ?: currentEditingLayoutKey()
                            try {
                                copySource?.let { dataManager.copyLayoutOwnerMetadata(it, newName) }
                            } catch (error: IllegalArgumentException) {
                                showToast(error.message.orEmpty())
                                return@setOnClickListener
                            }
                            // Publish rows only after every potentially rejecting metadata check.
                            entries[newName] = dataManager.copyLayout(sourceLayout)
                        } else {
                            // Create empty layout, will be loaded from JSON when saving
                            entries[newName] = mutableListOf()
                            dataManager.setLayoutHeightPercentOverride(newName, null)
                            dataManager.setLayoutHeightPercentOverrideLandscape(newName, null)
                            dataManager.setLayoutAuxBarConfig(newName, null)
                            dataManager.setLayoutAuxBarKeys(newName, emptyList())
                        }
                    }
                } else if (originalLayoutName != null) {
                    // The rename helper already moved all owners; a mode-only layout stays rowless.
                    originalLayoutRows?.let { entries[newName] = it }
                } else {
                    entries[newName] = mutableListOf()
                    dataManager.setLayoutHeightPercentOverride(newName, null)
                    dataManager.setLayoutHeightPercentOverrideLandscape(newName, null)
                    dataManager.setLayoutAuxBarConfig(newName, null)
                    dataManager.setLayoutAuxBarKeys(newName, emptyList())
                }

                currentLayout = newName
                previewSubModeLabel = null
                
                // Update lastEditingTarget for the new layout
                lastEditingTarget = "$newName:default"
                
                buildSpinner()
                buildSubModeSpinner()
                buildRows()
                run { val layoutName = currentLayout ?: return@run; previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection) }
                updateSaveButtonState() // Update save button state
                
                // Show toast for new IME layout
                showToast(getString(R.string.text_keyboard_layout_editing_default, newName))
                
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    /** Suspend because validation, backup, serialization and the write happen on IO (see D7). */
    private suspend fun saveLayout(): Boolean {
        // A profile switch clears [stateLoaded] while the new file is read on IO. In that window
        // the in-memory entries belong to neither profile, so writing them would overwrite the
        // target file with the previous profile's content.
        if (!stateLoaded) return false
        // A second tap while the first write is still running would validate, back up and write
        // the same file twice.
        if (saving) return false
        if (!finishInlineEdit()) return false
        val file = layoutFile ?: run {
            showToast(getString(R.string.cannot_resolve_text_keyboard_layout))
            return false
        }
        if (!hasChanges() && file.exists() && file.length() > 0) {
            return true
        }
        // The file exists but could not be parsed, so what is in memory is the built-in
        // preset rather than the user's layout. Saving would overwrite a file that is very
        // likely still repairable, so ask first instead of doing it silently.
        (dataManager.lastLoadWarning as? LayoutDataManager.LoadWarning.ParseFailed)?.let { warning ->
            confirmOverwriteCorruptLayout(warning)
            return false
        }

        // 验证数据
        val validationErrors = dataManager.validateEntries()
        if (validationErrors.isNotEmpty()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.text_keyboard_layout_validation_error)
                .setMessage(validationErrors.joinToString("\n\n"))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return false
        }

        // 使用 dataManager 保存（IO 线程）
        saving = true
        saveMenuItem?.isEnabled = false
        val structural = historyModel.pendingStructuralEdit?.takeIf { it == editHistory.current?.document }
        val saved = try {
            dataManager.saveToFileAsync(file)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // The snapshot and the acceptance run on the main thread and can throw. Without this
            // the exception would escape the page and the save item would stay disabled.
            Timber.w(error, "saveLayout failed for %s", file.name)
            false
        } finally {
            saving = false
        }
        if (!saved && pendingGrid == null && structural != null && structural == LayoutDocument.capture(dataManager) &&
            structural == editHistory.current?.document && !inlineTransactionActive) {
            restoreHistory(false)
        }
        if (saved) {
            if (historyModel.pendingStructuralEdit === structural) historyModel.pendingStructuralEdit = null
            // The saved file is now the source of truth; a draft of it is dead weight.
            if (!hasChanges()) discardPendingDraft()
            showToast(getString(R.string.text_keyboard_layout_file_saved, file.name))
            // 通知 provider watcher 文件已更改
            ConfigProviders.ensureWatching()
            refreshPreviewFromSpinnerSelection()
            lifecycleScope.launch {
                // File watcher may asynchronously refresh TextKeyboard with current IME.
                // Re-apply spinner-selected preview target after that refresh.
                delay(220)
                if (!isFinishing && !isDestroyed) {
                    refreshPreviewFromSpinnerSelection()
                }
            }
            updateSaveButtonState()
            return true
        } else {
            // 显示详细错误信息
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.text_keyboard_layout_validation_error)
                .setMessage(getString(R.string.text_keyboard_layout_save_failed))
                .setPositiveButton(android.R.string.ok, null)
                .show()
            updateSaveButtonState()
            return false
        }
    }

    private fun syncEditingTargetFromSpinnerSelection() {
        val selectedLayout = (layoutSpinner.selectedItem as? String)
            ?.let { layoutSpinnerNameMap[it] }
            ?.takeIf { entries.containsKey(it) }
        if (selectedLayout != null) {
            currentLayout = selectedLayout
        }
        val spinnerPosition = subModeSpinner.selectedItemPosition
        previewSubModeLabel = if (
            subModeSpinner.visibility == View.VISIBLE &&
            subModeSpinner.adapter != null &&
            SubModeManager.isValidSpinnerPosition(subModeSpinnerSelectionMap, spinnerPosition)
        ) {
            // 按位置查映射表，不读 selectedItem 文本：首项显示的是「默认」这类本地化文案。
            // 位置 0 命中「默认」项时这里正确地得到 null（=基础布局）。
            subModeSpinnerSelectionMap[spinnerPosition]
        } else {
            null
        }
    }

    private fun refreshPreviewFromSpinnerSelection() {
        syncEditingTargetFromSpinnerSelection()
        currentLayout?.let { layoutName ->
            previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection)
        }
    }

    private class HeightOverrideSection(
        val useGlobalSwitch: androidx.appcompat.widget.SwitchCompat,
        val percentSeek: SeekBar,
        val readCurrentPercent: () -> Int?
    )

    private fun buildHeightOverrideSection(
        container: LinearLayout,
        sectionTitle: String,
        currentOverride: Int?,
        globalPercent: Int
    ): HeightOverrideSection {
        val useGlobalInitially = currentOverride == null
        val initialPercent = currentOverride ?: globalPercent

        val header = TextView(this).apply {
            text = sectionTitle
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(2))
        }
        val useGlobalSwitch = MaterialSwitch(this).apply {
            text = getString(R.string.text_keyboard_layout_use_global_height)
            isChecked = useGlobalInitially
        }
        var customPercent = currentOverride ?: globalPercent
        val percentValue = TextView(this).apply {
            text = "$initialPercent%"
            textSize = 16f
            setPadding(0, dp(6), 0, dp(4))
        }
        val percentSeek = SeekBar(this).apply {
            max = 80 // 10..90
            progress = (initialPercent - 10).coerceIn(0, 80)
            isEnabled = !useGlobalInitially
            alpha = if (useGlobalInitially) 0.5f else 1f
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    val percent = progress + 10
                    if (!useGlobalSwitch.isChecked) {
                        customPercent = percent
                        percentValue.text = "$percent%"
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
            })
        }
        percentValue.alpha = if (useGlobalInitially) 0.5f else 1f
        useGlobalSwitch.setOnCheckedChangeListener { _, isChecked ->
            percentSeek.isEnabled = !isChecked
            if (isChecked) {
                percentSeek.progress = (globalPercent - 10).coerceIn(0, 80)
                percentValue.text = "$globalPercent%"
            } else {
                percentSeek.progress = (customPercent - 10).coerceIn(0, 80)
                percentValue.text = "$customPercent%"
            }
            val alpha = if (isChecked) 0.5f else 1f
            percentSeek.alpha = alpha
            percentValue.alpha = alpha
        }
        container.addView(header)
        container.addView(useGlobalSwitch)
        container.addView(percentValue)
        container.addView(percentSeek)

        return HeightOverrideSection(useGlobalSwitch, percentSeek) {
            if (useGlobalSwitch.isChecked) null else percentSeek.progress + 10
        }
    }

    private fun openLayoutHeightOverrideDialog() {
        val layoutName = currentEditingLayoutKey() ?: return
        val baseKey = LayoutJsonUtils.baseLayoutNameFromEntryKey(layoutName)
        val currentOverridePortrait = dataManager.getLayoutHeightPercentOverride(layoutName)
            ?: dataManager.getLayoutHeightPercentOverride(baseKey)
        val currentOverrideLandscape = dataManager.getLayoutHeightPercentOverrideLandscape(layoutName)
            ?: dataManager.getLayoutHeightPercentOverrideLandscape(baseKey)
        val keyboardPrefs = AppPrefs.getInstance().keyboard
        val globalPercentPortrait = keyboardPrefs.keyboardHeightPercent.getValue()
        val globalPercentLandscape = keyboardPrefs.keyboardHeightPercentLandscape.getValue()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(12)
            setPadding(pad, pad, pad, pad)
        }

        val portraitSection = buildHeightOverrideSection(
            container,
            getString(R.string.text_keyboard_layout_height_portrait),
            currentOverridePortrait,
            globalPercentPortrait
        )
        val landscapeSection = buildHeightOverrideSection(
            container,
            getString(R.string.text_keyboard_layout_height_landscape),
            currentOverrideLandscape,
            globalPercentLandscape
        )

        val helper = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_layout_height_percent_helper)
            textSize = DIALOG_LABEL_TEXT_SIZE_SP
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
            setPadding(0, dp(10), 0, 0)
        }
        container.addView(helper)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.text_keyboard_layout_layout_height_override_title, layoutName))
            .setView(android.widget.ScrollView(this).apply {
                addView(container, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dataManager.setLayoutHeightPercentOverride(layoutName, portraitSection.readCurrentPercent())
                dataManager.setLayoutHeightPercentOverrideLandscape(layoutName, landscapeSection.readCurrentPercent())
                currentLayout?.let { name ->
                    previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection)
                }
                updateSaveButtonState()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun openAuxBarDialog() {
        if (pendingGrid != null) return
        if (selectedKey?.isAuxBarSelection() == true) clearKeySelection()
        val layoutName = currentEditingLayoutKey()?.let(LayoutJsonUtils::auxBarOwnerKey) ?: return
        // Mode-only children keep their own setting without changing the existing aux-bar owner.
        val filterOwner = currentFilterOwner()
        val currentConfig = dataManager.getLayoutAuxBarConfig(layoutName)
        val currentFilterMode = dataManager.getLayoutCandidateFilterMode(filterOwner)
        auxBarDialogLayoutKey = layoutName

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(12)
            setPadding(pad, pad, pad, pad)
        }

        val positionLabel = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_aux_bar_position)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(4))
        }
        val positionSpinner = MaterialSpinner(this).apply { tag = "aux_bar_position" }
        val positions = AuxBarInlineInspector.positions
        val positionLabels = positions.map { getString(it.first) }
        positionSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, positionLabels)
        val initialPosIdx = if (currentConfig == null) 0 else
            positions.indexOfFirst { it.second == currentConfig.position }.coerceAtLeast(0)

        val filterModeLabel = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_candidate_filter_mode)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
        }
        val filterModes = AuxBarInlineInspector.filters.map { it.second }
        val filterModeSpinner = MaterialSpinner(this).apply {
            tag = "aux_bar_filter_mode"
            adapter = ArrayAdapter(this@TextKeyboardLayoutEditorActivity,
                android.R.layout.simple_spinner_dropdown_item,
                AuxBarInlineInspector.filters.map { getString(it.first) })
            setSelection(filterModes.indexOf(currentFilterMode))
        }
        val sizeLabel = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_aux_bar_size_percent)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
        }
        val sizeSeek = SeekBar(this).apply {
            max = 90 // 5..95
            progress = (currentConfig?.sizePercent?.takeIf { it > 0f }?.toInt()?.minus(5)?.coerceIn(0, 90)) ?: 10
        }
        val sizeValue = TextView(this).apply {
            val pct = currentConfig?.sizePercent?.takeIf { it > 0f }?.toInt() ?: 15
            text = "$pct%"
            textSize = 16f
        }
        val abovePreeditIdx = positions.indexOfFirst { it.second == AuxBarPosition.AbovePreedit }
        val showSize = initialPosIdx > 0 && initialPosIdx != abovePreeditIdx
        sizeSeek.isEnabled = showSize
        sizeSeek.alpha = if (showSize) 1f else 0.5f
        sizeValue.alpha = if (showSize) 1f else 0.5f
        sizeLabel.alpha = if (showSize) 1f else 0.5f
        sizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                sizeValue.text = "${progress + 5}%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        // 辅助栏显示数量（仅左/右纵向栏有效）：3.0 ~ 9.0，步长 0.5，默认 6.5。
        // T9 下符号和音节共用此值；笔画动作仍保持五类笔画原语义。
        val tabCountMinHalf = (AuxBarConfig.MIN_TAB_VISIBLE_COUNT * 2).toInt()
        val tabCountMaxHalf = (AuxBarConfig.MAX_TAB_VISIBLE_COUNT * 2).toInt()
        fun tabCountText(half: Int) = getString(
            R.string.text_keyboard_layout_aux_bar_tab_count_value,
            (half + tabCountMinHalf) / 2f
        )
        val tabCountLabel = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_aux_bar_tab_count)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
        }
        val tabCountSeek = SeekBar(this).apply {
            tag = "aux_bar_visible_count"
            max = tabCountMaxHalf - tabCountMinHalf
            progress = (AuxBarConfig.normalizeTabVisibleCount(currentConfig?.tabVisibleCount) * 2).toInt() - tabCountMinHalf
        }
        val tabCountValue = TextView(this).apply {
            text = tabCountText(tabCountSeek.progress)
            textSize = 16f
        }
        tabCountSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                tabCountValue.text = tabCountText(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        val pinLastKeySwitch = MaterialSwitch(this).apply {
            tag = "aux_bar_t9_switch"
            text = getString(R.string.text_keyboard_layout_aux_bar_pin_last_key)
            isChecked = currentConfig?.pinLastKey == true
        }
        fun editT9Symbols() {
            if (!auxBarDialogT9 || !auxBarDialogKeysEnabled) return
            AuxBarT9SymbolsDialog.show(this, dataManager.getLayoutAuxBarT9Config(layoutName),
                ThemeManager.activeTheme.keyBackgroundColor, layoutName, currentLayoutProfile,
                auxBarDialogConfigDraft?.invoke())
        }
        positionSpinner.setSelection(initialPosIdx)

        container.addView(positionLabel)
        container.addView(positionSpinner)
        container.addView(filterModeLabel)
        container.addView(filterModeSpinner)
        container.addView(sizeLabel)
        container.addView(sizeSeek)
        container.addView(sizeValue)
        container.addView(tabCountLabel)
        container.addView(tabCountSeek)
        container.addView(tabCountValue)
        container.addView(pinLastKeySwitch)
        // Reuse per-key add/edit/delete, but select a separate backing list in T9 mode.
        val keysTitle = TextView(this).apply {
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(12), 0, dp(2))
        }
        val keysHint = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_aux_bar_keys_hint)
            textSize = 12f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
            setPadding(0, 0, 0, dp(4))
        }
        val keysRv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@TextKeyboardLayoutEditorActivity, LinearLayoutManager.HORIZONTAL, false)
            itemAnimator = null
        }
        val keysEmpty = TextView(this).apply {
            textSize = 13f
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
        }
        auxBarDialogKeysRv = keysRv
        auxBarDialogKeysEmptyHint = keysEmpty
        auxBarDialogKeysAdapter = AuxBarKeysAdapter(this, object : AuxBarKeysAdapter.Listener {
            override fun onSymbolsClick() {
                editT9Symbols()
            }

            override fun onKeyClick(index: Int) {
                openAuxBarKeyEditor(index)
            }

            override fun onKeyLongClick(index: Int) {
                confirmDeleteAuxBarKey(index)
            }

            override fun onAddKeyClick() {
                openAuxBarKeyEditor(null)
            }
        })
        keysRv.adapter = auxBarDialogKeysAdapter
        container.addView(keysTitle)
        container.addView(keysHint)
        container.addView(
            keysRv,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        container.addView(
            keysEmpty,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val leftIdx = positions.indexOfFirst { it.second == AuxBarPosition.Left }
        val rightIdx = positions.indexOfFirst { it.second == AuxBarPosition.Right }
        fun updateVerticalOnlyControls(pos: Int, initial: Boolean = false) {
            val vertical = pos == leftIdx || pos == rightIdx
            val pinyin = filterModes.getOrNull(filterModeSpinner.selectedItemPosition)
                .let { it ?: currentFilterMode } == CandidateFilterMode.PINYIN
            val showCount = vertical && (pinyin || pinLastKeySwitch.isChecked)
            listOf(tabCountLabel, tabCountSeek, tabCountValue).forEach {
                it.visibility = if (showCount) View.VISIBLE else View.GONE
                it.isEnabled = showCount
            }
            // Disable rather than clear T9 when selecting a horizontal bar.
            pinLastKeySwitch.isEnabled = vertical
            pinLastKeySwitch.alpha = if (vertical) 1f else 0.5f
            // Keep the side-bar preference, but edit ordinary keys at all horizontal positions.
            // With no bar selected, retain the previous disabled T9 draft until a position is chosen.
            val editT9 = pinLastKeySwitch.isChecked && (vertical || pos == 0)
            val keysEnabled = !editT9 || vertical
            val changed = auxBarDialogT9 != editT9 || auxBarDialogKeysEnabled != keysEnabled
            auxBarDialogT9 = editT9
            auxBarDialogKeysEnabled = keysEnabled
            keysRv.alpha = if (keysEnabled) 1f else 0.5f
            keysTitle.setText(if (editT9) R.string.text_keyboard_layout_aux_bar_t9_keys_title
                else R.string.text_keyboard_layout_aux_bar_keys_title)
            keysEmpty.setText(if (editT9) R.string.text_keyboard_layout_aux_bar_t9_keys_empty
                else R.string.text_keyboard_layout_aux_bar_keys_empty)
            if (initial || changed) refreshAuxBarKeysInDialog()
        }
        filterModeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                updateVerticalOnlyControls(positionSpinner.selectedItemPosition.takeIf { it >= 0 } ?: initialPosIdx)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        positionSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val show = pos > 0 && pos != abovePreeditIdx
                sizeSeek.isEnabled = show
                sizeSeek.alpha = if (show) 1f else 0.5f
                sizeValue.alpha = if (show) 1f else 0.5f
                sizeLabel.alpha = if (show) 1f else 0.5f
                updateVerticalOnlyControls(pos)
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        pinLastKeySwitch.setOnCheckedChangeListener { _, _ ->
            updateVerticalOnlyControls(positionSpinner.selectedItemPosition.takeIf { it >= 0 } ?: initialPosIdx)
        }
        fun currentDialogConfig(): AuxBarConfig {
            val pos = positions.getOrNull(positionSpinner.selectedItemPosition)?.second
                ?: currentConfig?.position ?: AuxBarPosition.Left
            return AuxBarConfig(
                position = pos,
                sizePercent = if (pos == AuxBarPosition.AbovePreedit) currentConfig?.sizePercent ?: 15f
                    else (sizeSeek.progress + 5).toFloat(),
                tabVisibleCount = (tabCountSeek.progress + tabCountMinHalf) / 2f,
                // Keep the switch draft even while a nonvertical position disables its UI.
                pinLastKey = pinLastKeySwitch.isChecked,
                filterMode = if (layoutName == filterOwner)
                    filterModes.getOrNull(filterModeSpinner.selectedItemPosition) ?: currentFilterMode
                    else dataManager.getLayoutCandidateFilterMode(layoutName),
                // Read at commit time: never replace edits made by a nested symbol/key editor.
                t9 = dataManager.getLayoutAuxBarConfig(layoutName)?.t9
            )
        }
        auxBarDialogConfigDraft = ::currentDialogConfig
        updateVerticalOnlyControls(initialPosIdx, initial = true)

        val scrollView = android.widget.ScrollView(this).apply {
            addView(container, ViewGroup.LayoutParams(matchParent, wrapContent))
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.text_keyboard_layout_aux_bar_title, layoutName))
            .setView(scrollView)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnDismissListener {
            auxBarDialogKeysAdapter = null
            auxBarDialogKeysRv = null
            auxBarDialogKeysEmptyHint = null
            auxBarDialogLayoutKey = null
            auxBarDialogConfigDraft = null
            auxBarDialogT9 = false
            auxBarDialogKeysEnabled = true
            refreshAuxBarStructure()
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val selectedIdx = positionSpinner.selectedItemPosition
                val selectedMode = filterModes.getOrNull(filterModeSpinner.selectedItemPosition) ?: currentFilterMode
                val config = if (selectedIdx > 0) currentDialogConfig() else null
                // Keeping an already-disabled none object is not an instruction to discard its extensions.
                if (config != null || dataManager.layoutAuxBarConfigs[layoutName]?.isDisabled != true) {
                    dataManager.setLayoutAuxBarConfig(layoutName, config)
                }
                if (selectedMode != currentFilterMode) {
                    dataManager.setLayoutCandidateFilterMode(filterOwner, selectedMode)
                }
                currentLayout?.let { name ->
                    previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection)
                }
                updateSaveButtonState()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun isTextEditingLayoutKey(entryKey: String?): Boolean {
        if (entryKey == null) return false
        if (entryKey == TextEditingLayoutResolver.TEXT_EDITOR_LAYOUT) return true
        val layer = entryKey.substringBefore(":__variant__:").substringAfter(":", entryKey).substringAfterLast(":")
        if (TextEditingLayoutResolver.isEditorLayerLabel(layer)) return true
        val preference = AppPrefs.getInstance().textEditing.layoutOverride.getValue()
        return TextEditingLayoutResolver.resolve(
            textEditingLayoutJson(), preference, listOf("rime", "default")
        ) == entryKey
    }

    private fun textEditingLayoutJson(): JsonObject {
        // Reuse the canonical serializer so a split entry such as
        // `rime:倉頡五代:__variant__:split` is nested as
        // `rime -> 倉頡五代 -> __variant__:split`. A one-level substring map
        // would make the editor resolver look for the literal key
        // `倉頡五代:__variant__:split` and silently lose this layout.
        return LayoutJsonUtils.convertToSaveJson(entries)
    }

    private fun currentEditingLayoutKey(): String? {
        val base = currentLayout ?: return null
        // 编辑分体布局时，编辑目标就是那份分体条目（形如 `rime:倉頡五代:__variant__:split`），
        // 它和"方案专用布局"是并列的两条分支，不能混在一起回退。
        editingSplitEntryKey()?.let { return it }
        return resolveExistingSubModeKey(base) ?: base
    }

    /** 当前**子布局**标签；null 表示布局本体（「默认」子布局）。 */
    private fun currentSubLayoutLabel(): String? =
        currentLayout?.let { subModeManager.resolveStorageLabel(it, previewSubModeLabel) }

    /**
     * 当前子布局的分体布局条目键；不在编辑分体布局、或它还没建立时返回 null。
     *
     * 分体布局挂在**子布局**上：`仓颉 + 勾选分体` 得到 `rime:倉頡五代:__variant__:split`，
     * `默认 + 勾选分体` 得到 `rime:__variant__:split`。这就是"每个子布局都能各配一套
     * 分体键盘布局"的落点。
     */
    private fun editingSplitEntryKey(): String? {
        if (!editingSplit) return null
        val base = currentLayout ?: return null
        return dataManager.splitLayoutEntryKey(base, currentSubLayoutLabel())
    }

    /**
     * 切换子布局或换布局后，勾选框指向的条目可能根本不存在。
     *
     * 不清理的后果很隐蔽：编辑区会静默回落到普通排列（[editingSplitEntryKey] 返回 null），
     * 而副标题、预览仍在说"正在编辑分体布局"——用户改的其实是普通排列，之后切回键盘
     * 才发现分体布局没变。这里统一取消勾选并重画。
     */
    private fun normalizeEditingSplit() {
        if (editingSplit && editingSplitEntryKey() == null) {
            editingSplit = false
        }
    }

    /**
     * 勾选框被拨动：进入/退出分体布局编辑，必要时先问是否新建。
     *
     * 新建走确认框而不是静默创建：那是一次真实的未保存修改，用户可能只是想知道
     * "我到底配没配过"。
     */
    private fun onSplitCheckBoxToggled(isChecked: Boolean) {
        if (!finishInlineEdit()) { syncSplitCheckBoxState(); return }
        clearKeySelection()
        val layoutName = currentLayout ?: run {
            splitLayoutCheckBox.isChecked = false
            return
        }
        if (!isChecked) {
            editingSplit = false
            refreshAfterSplitChange()
            return
        }
        val subLayout = currentSubLayoutLabel()
        if (dataManager.hasSplitLayout(layoutName, subLayout)) {
            editingSplit = true
            refreshAfterSplitChange()
            return
        }
        val target = splitLayoutTargetLabel(layoutName)
        // 拨动过了才弹框，因此失败/取消时要把勾选框拨回去——不然界面显示"已勾选"、
        // 实际编辑的却还是普通排列。
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_split_layout_create_title)
            .setMessage(getString(R.string.text_keyboard_layout_split_layout_create_message, target))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val created = dataManager.addVariantLayout(layoutName, subLayout, LayoutVariant.Split)
                if (created == null) {
                    splitLayoutCheckBox.isChecked = false
                    showToast(getString(R.string.text_keyboard_layout_split_layout_unavailable))
                    return@setPositiveButton
                }
                editingSplit = true
                refreshAfterSplitChange()
                showToast(getString(R.string.text_keyboard_layout_split_layout_created, target))
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                splitLayoutCheckBox.isChecked = false
            }
            .setOnCancelListener {
                splitLayoutCheckBox.isChecked = false
            }
            .show()
    }

    /**
     * 分体勾选状态变化后统一刷新：行列表、预览、保存按钮、副标题、勾选框自身。
     *
     * 保存按钮必须一起刷新：新建/删除一份分体布局就是一次真实的未保存修改，否则用户会
     * 以为已经落盘而直接退出（脏检查漏掉这条路径是静默丢配置）。
     */
    private fun refreshAfterSplitChange() {
        syncSplitCheckBoxState()
        buildRows()
        updateLayoutButtonBehavior()
        currentLayout?.let { name ->
            previewManager.updatePreview(name, resolvePreviewLabel(), fcitxConnection)
        }
        updateSaveButtonState()
        updateToolbarSubtitle()
    }

    /**
     * 按当前子布局刷新勾选框的勾选状态与右侧说明文案。
     *
     * 勾选框**始终可见**：没有方案下拉框的布局（非 Rime、或还没配任何方案专用布局）
     * 同样能配分体布局——那正是"给这份布局的默认排列配一套分体键盘"最常见的情形。
     */
    private fun syncSplitCheckBoxState() {
        val layoutName = currentLayout
        val subLayout = currentSubLayoutLabel()
        val hasOwn = layoutName != null && dataManager.hasSplitLayout(layoutName, subLayout)
        // 先摘掉监听再改 isChecked：否则程序性地回填状态会再触发一次 onSplitCheckBoxToggled，
        // 在那里又弹一次"要不要新建"的确认框。
        splitLayoutCheckBox.setOnCheckedChangeListener(null)
        splitLayoutCheckBox.isChecked = editingSplit && hasOwn
        splitLayoutCheckBox.setOnCheckedChangeListener { _, isChecked -> onSplitCheckBoxToggled(isChecked) }
        splitLayoutStatusLabel.text = getString(
            if (hasOwn) R.string.text_keyboard_layout_split_layout_configured
            else R.string.text_keyboard_layout_split_layout_not_configured
        )
    }

    private fun currentActiveProfile(): String {
        return UserConfigFiles.normalizeTextKeyboardLayoutProfile(
            AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.getValue()
        ) ?: UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE
    }

    private fun switchToLayoutProfile(profile: String) {
        switchToLayoutProfile(profile, showSwitchToast = true)
    }

    private fun switchToLayoutProfile(profile: String, showSwitchToast: Boolean, activate: Boolean = true): kotlinx.coroutines.Job? {
        if (!stateLoaded || !finishInlineEdit()) return null
        clearKeySelection()
        val normalized = UserConfigFiles.normalizeTextKeyboardLayoutProfile(profile) ?: return null
        if (activate) {
            AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.setValue(normalized)
            ConfigProviders.refreshConfigTargets()
        }
        currentLayoutProfile = normalized
        currentLayout = null
        previewSubModeLabel = null
        editingSplit = false
        layoutFile = UserConfigFiles.textKeyboardLayoutJson(normalized)
        // Any pending draft belongs to the profile being left behind.
        discardPendingDraft()
        // The reload replaces every entry from IO; until it finishes the in-memory layout is not
        // anyone's data, so a stop in that window must not snapshot it (see onSaveInstanceState).
        stateLoaded = false
        // Take the save action off the menu for the duration of the read.
        updateSaveButtonState()
        return lifecycleScope.launch {
            loadState()
            stateLoaded = true
            initializeHistory()
            updateSaveButtonState()
            buildSpinner()
            buildSubModeSpinner(forceResetSelection = true)
            buildRows()
            applyPendingEditorResults()
            currentLayout?.let { layoutName ->
                previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection)
            }
            updateSaveButtonState()
            if (showSwitchToast) {
                showToast(
                    getString(
                        R.string.text_keyboard_layout_file_switched,
                        displayProfile(normalized)
                    )
                )
            }
        }
    }

    private fun confirmSwitchLayoutFile() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_discard_changes_title)
            .setMessage(R.string.text_keyboard_layout_switch_file_discard_message)
            .setPositiveButton(R.string.text_keyboard_layout_discard_changes_positive) { _, _ ->
                openSwitchLayoutFileDialog()
            }
            .setNegativeButton(R.string.text_keyboard_layout_discard_changes_negative, null)
            .show()
    }

    private fun openSwitchLayoutFileDialog() {
        val profiles = UserConfigFiles.listTextKeyboardLayoutProfiles().toMutableList()
        if (currentLayoutProfile !in profiles) profiles += currentLayoutProfile
        val sortedProfiles = profiles.distinct()
            .sortedWith(compareBy({ it != UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE }, { it }))
        val labels = sortedProfiles.map { displayProfile(it) }.toTypedArray()
        val selected = sortedProfiles.indexOf(currentLayoutProfile).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_file_switch)
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                val target = sortedProfiles.getOrNull(which) ?: return@setSingleChoiceItems
                if (target != currentLayoutProfile) {
                    switchToLayoutProfile(target)
                }
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDeleteCurrentLayoutFile() {
        val profile = currentLayoutProfile
        val file = layoutFile
        val label = displayProfile(profile)
        if (hasChanges()) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.text_keyboard_layout_discard_changes_title)
                .setMessage(R.string.text_keyboard_layout_delete_file_discard_message)
                .setPositiveButton(R.string.text_keyboard_layout_discard_changes_positive) { _, _ ->
                    deleteCurrentLayoutFile(file, profile, label)
                }
                .setNegativeButton(R.string.text_keyboard_layout_discard_changes_negative, null)
                .show()
            return
        }
        deleteCurrentLayoutFile(file, profile, label)
    }

    private fun deleteCurrentLayoutFile(file: File?, profile: String, label: String) {
        val targetFile = file ?: UserConfigFiles.textKeyboardLayoutJson(profile)
        if (targetFile == null) {
            showToast(getString(R.string.text_keyboard_layout_file_delete_failed))
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_file_delete)
            .setMessage(buildString {
                append(getString(R.string.text_keyboard_layout_file_delete_confirm, label))
                val affected = SchemaKeyboardBindings.usingProfile(profile)
                if (affected.isNotEmpty()) append("\n涉及方案：${affected.joinToString()}，删除后将跟随全局。")
                if (profile == currentActiveProfile()) append("\n此操作也会影响跟随全局的方案。")
            })
            .setPositiveButton(R.string.ok) { _, _ ->
                runCatching {
                    val parent = targetFile.parentFile ?: throw IllegalStateException("Missing parent dir")
                    val backups = parent.listFiles { candidate ->
                        candidate.isFile &&
                                candidate.name.startsWith("${targetFile.nameWithoutExtension}_backup_") &&
                                candidate.name.endsWith(".json")
                    }.orEmpty()
                    val trashDir = File(parent, ".trash-${targetFile.nameWithoutExtension}-${System.currentTimeMillis()}")
                    if (!trashDir.mkdirs()) throw IllegalStateException("Unable to create trash dir")
                    val moved = mutableListOf<Pair<File, File>>()
                    fun moveToTrash(source: File) {
                        val trash = File(trashDir, source.name)
                        if (!source.renameTo(trash)) {
                            throw IllegalStateException("Unable to stage ${source.name} for deletion")
                        }
                        moved += source to trash
                    }
                    if (targetFile.exists()) moveToTrash(targetFile)
                    backups.forEach(::moveToTrash)
                    moved.forEach { (_, trash) ->
                        if (!trash.delete()) {
                            throw IllegalStateException("Unable to delete staged file ${trash.name}")
                        }
                    }
                    trashDir.delete()
                    SchemaKeyboardBindings.replaceProfile(profile, null)
                    val fallbackProfile = UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE
                    switchToLayoutProfile(fallbackProfile, showSwitchToast = true, activate = profile == currentActiveProfile())
                    showToast(getString(R.string.text_keyboard_layout_file_deleted, label))
                }.onFailure {
                    showToast(getString(R.string.text_keyboard_layout_file_delete_failed))
                }
            }
            .setNegativeButton(R.string.text_keyboard_layout_discard_changes_negative, null)
            .show()
    }

    private fun openRenameLayoutFileDialog() {
        if (!stateLoaded) return
        if (DeviceUtil.isHMOS) {
            val intent = Intent(this, LayoutFileProfileInputActivity::class.java).apply {
                putExtra(LayoutFileProfileInputActivity.EXTRA_ACTION, LayoutFileProfileInputActivity.ACTION_RENAME)
                putExtra(LayoutFileProfileInputActivity.EXTRA_INITIAL_PROFILE, currentLayoutProfile)
                putExtra(LayoutFileProfileInputActivity.EXTRA_SHOW_COPY_SWITCH, false)
            }
            pendingEditorResults.begin(LayoutEditorResultStore.Channel.PROFILE, currentLayoutProfile, "", intent)
            layoutFileInputLauncher.launch(intent)
            return
        }
        val oldProfile = currentLayoutProfile
        val oldFile = layoutFile ?: UserConfigFiles.textKeyboardLayoutJson(oldProfile)
        if (oldFile == null) {
            showToast(getString(R.string.text_keyboard_layout_file_rename_failed))
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(12)
            setPadding(pad, pad, pad, pad)
        }
        val nameLabel = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_file_name)
            textSize = DIALOG_LABEL_TEXT_SIZE_SP
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
        }
        val nameEdit = TextInputEditText(this).apply {
            hint = getString(R.string.text_keyboard_layout_file_name_hint)
            setText(oldProfile)
            setSelection(text?.length ?: 0)
        }
        container.addView(nameLabel)
        container.addView(nameEdit)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_file_rename)
            .setView(container)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newProfile = UserConfigFiles.normalizeTextKeyboardLayoutProfile(nameEdit.text?.toString().orEmpty())
                if (newProfile == null) {
                    showToast(getString(R.string.text_keyboard_layout_file_name_invalid))
                    return@setOnClickListener
                }
                if (newProfile == oldProfile) {
                    dialog.dismiss()
                    return@setOnClickListener
                }
                val newFile = UserConfigFiles.textKeyboardLayoutJson(newProfile)
                if (newFile == null) {
                    showToast(getString(R.string.text_keyboard_layout_file_rename_failed))
                    return@setOnClickListener
                }
                if (newFile.exists()) {
                    showToast(getString(R.string.text_keyboard_layout_file_already_exists))
                    return@setOnClickListener
                }
                // saveLayout() suspends (the write is on IO, see D7), so the rename that
                // depends on it has to run in a coroutine too.
                lifecycleScope.launch {
                if (hasChanges() && !saveLayout()) {
                    showToast(getString(R.string.text_keyboard_layout_save_failed))
                    return@launch
                }
                runCatching {
                    oldFile.parentFile?.mkdirs()
                    val renameTargets = mutableListOf<Pair<File, File>>()
                    if (oldFile.exists()) {
                        renameTargets += oldFile to newFile
                    }
                    val oldPrefix = "${oldFile.nameWithoutExtension}_backup_"
                    val newPrefix = "${newFile.nameWithoutExtension}_backup_"
                    val backups = oldFile.parentFile?.listFiles { candidate ->
                        candidate.isFile &&
                                candidate.name.startsWith(oldPrefix) &&
                                candidate.name.endsWith(".json")
                    }.orEmpty()
                    backups.forEach { backup ->
                        val suffix = backup.name.removePrefix(oldPrefix)
                        renameTargets += backup to File(backup.parentFile, "$newPrefix$suffix")
                    }
                    renameTargets.forEach { (from, to) ->
                        if (!from.renameTo(to)) {
                            throw IllegalStateException("rename ${from.name} failed")
                        }
                    }
                }.onSuccess {
                    SchemaKeyboardBindings.replaceProfile(oldProfile, newProfile)
                    switchToLayoutProfile(newProfile, showSwitchToast = false, activate = oldProfile == currentActiveProfile())
                    showToast(
                        getString(
                            R.string.text_keyboard_layout_file_renamed,
                            displayProfile(oldProfile),
                            displayProfile(newProfile)
                        )
                    )
                    dialog.dismiss()
                }.onFailure {
                    showToast(getString(R.string.text_keyboard_layout_file_rename_failed))
                    runCatching {
                        val currentFile = UserConfigFiles.textKeyboardLayoutJson(newProfile)
                        val oldPrefix = "${oldFile.nameWithoutExtension}_backup_"
                        val newPrefix = "${newFile.nameWithoutExtension}_backup_"
                        if (currentFile?.exists() == true && !oldFile.exists()) {
                            currentFile.renameTo(oldFile)
                        }
                        oldFile.parentFile?.listFiles { candidate ->
                            candidate.isFile &&
                                    candidate.name.startsWith(newPrefix) &&
                                    candidate.name.endsWith(".json")
                        }.orEmpty().forEach { candidate ->
                            val suffix = candidate.name.removePrefix(newPrefix)
                            candidate.renameTo(File(candidate.parentFile, "$oldPrefix$suffix"))
                        }
                    }
                }
                }
            }
        }
        dialog.show()
    }

    private fun confirmCreateLayoutFile() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_discard_changes_title)
            .setMessage(R.string.text_keyboard_layout_create_file_discard_message)
            .setPositiveButton(R.string.text_keyboard_layout_discard_changes_positive) { _, _ ->
                openCreateLayoutFileDialog()
            }
            .setNegativeButton(R.string.text_keyboard_layout_discard_changes_negative, null)
            .show()
    }

    private fun openCreateLayoutFileDialog() {
        if (!stateLoaded) return
        if (DeviceUtil.isHMOS) {
            val intent = Intent(this, LayoutFileProfileInputActivity::class.java).apply {
                putExtra(LayoutFileProfileInputActivity.EXTRA_ACTION, LayoutFileProfileInputActivity.ACTION_CREATE)
                putExtra(LayoutFileProfileInputActivity.EXTRA_SHOW_COPY_SWITCH, true)
                putExtra(LayoutFileProfileInputActivity.EXTRA_COPY_CURRENT_DEFAULT, true)
            }
            pendingEditorResults.begin(LayoutEditorResultStore.Channel.PROFILE, currentLayoutProfile, "", intent)
            layoutFileInputLauncher.launch(intent)
            return
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(12)
            setPadding(pad, pad, pad, pad)
        }
        val nameLabel = TextView(this).apply {
            text = getString(R.string.text_keyboard_layout_file_name)
            textSize = DIALOG_LABEL_TEXT_SIZE_SP
            setTextColor(settingsColor(android.R.attr.textColorSecondary))
        }
        val nameEdit = TextInputEditText(this).apply {
            hint = getString(R.string.text_keyboard_layout_file_name_hint)
        }
        val copySwitch = MaterialSwitch(this).apply {
            text = getString(R.string.text_keyboard_layout_file_copy_current)
            isChecked = true
        }
        container.addView(nameLabel)
        container.addView(nameEdit)
        container.addView(copySwitch)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_file_create)
            .setView(container)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val normalized = UserConfigFiles.normalizeTextKeyboardLayoutProfile(nameEdit.text?.toString().orEmpty())
                if (normalized == null) {
                    showToast(getString(R.string.text_keyboard_layout_file_name_invalid))
                    return@setOnClickListener
                }
                val targetFile = UserConfigFiles.textKeyboardLayoutJson(normalized)
                if (targetFile == null) {
                    showToast(getString(R.string.cannot_resolve_text_keyboard_layout))
                    return@setOnClickListener
                }
                if (targetFile.exists()) {
                    showToast(getString(R.string.text_keyboard_layout_file_already_exists))
                    return@setOnClickListener
                }
                // File copy / template load / write are all disk work (see D7).
                lifecycleScope.launch {
                    val copyCurrent = copySwitch.isChecked
                    val json = if (copyCurrent) dataManager.exportCurrentJsonString() else null
                    withContext(Dispatchers.IO) {
                        runCatching {
                            targetFile.parentFile?.mkdirs()
                            if (copyCurrent) {
                                val source = layoutFile
                                if (source?.exists() == true) {
                                    source.copyTo(targetFile, overwrite = false)
                                } else {
                                    targetFile.writeText(json.orEmpty())
                                }
                            } else {
                                val templateManager = LayoutDataManager(this@TextKeyboardLayoutEditorActivity)
                                templateManager.loadFromFile(null)
                                targetFile.writeText(templateManager.exportCurrentJsonString())
                            }
                        }
                    }.onSuccess {
                        switchToLayoutProfile(normalized, showSwitchToast = !copyCurrent, activate = !copyCurrent)
                        dialog.dismiss()
                    }.onFailure {
                        showToast(getString(R.string.text_keyboard_layout_save_failed))
                    }
                }
            }
        }
        dialog.show()
    }

    private fun createLayoutProfileFromInput(normalized: String, copyCurrent: Boolean) {
        val targetFile = UserConfigFiles.textKeyboardLayoutJson(normalized)
        if (targetFile == null) {
            showToast(getString(R.string.cannot_resolve_text_keyboard_layout))
            return
        }
        if (targetFile.exists()) {
            showToast(getString(R.string.text_keyboard_layout_file_already_exists))
            return
        }
        // File copy / template load / write are all disk work (see D7).
        lifecycleScope.launch {
            val json = if (copyCurrent) dataManager.exportCurrentJsonString() else null
            withContext(Dispatchers.IO) {
                runCatching {
                    targetFile.parentFile?.mkdirs()
                    if (copyCurrent) {
                        val source = layoutFile
                        if (source?.exists() == true) {
                            source.copyTo(targetFile, overwrite = false)
                        } else {
                            targetFile.writeText(json.orEmpty())
                        }
                    } else {
                        val templateManager = LayoutDataManager(this@TextKeyboardLayoutEditorActivity)
                        templateManager.loadFromFile(null)
                        targetFile.writeText(templateManager.exportCurrentJsonString())
                    }
                }
            }.onSuccess {
                switchToLayoutProfile(normalized, showSwitchToast = !copyCurrent, activate = !copyCurrent)
            }.onFailure {
                showToast(getString(R.string.text_keyboard_layout_save_failed))
            }
        }
    }

    private fun renameLayoutProfileFromInput(newProfile: String) {
        // saveLayout() suspends (see D7); the rename depends on its result.
        lifecycleScope.launch { renameLayoutProfileFromInputSuspend(newProfile) }
    }

    private suspend fun renameLayoutProfileFromInputSuspend(newProfile: String) {
        val oldProfile = currentLayoutProfile
        val oldFile = layoutFile ?: UserConfigFiles.textKeyboardLayoutJson(oldProfile)
        if (oldFile == null) {
            showToast(getString(R.string.text_keyboard_layout_file_rename_failed))
            return
        }
        if (newProfile == oldProfile) return
        val newFile = UserConfigFiles.textKeyboardLayoutJson(newProfile)
        if (newFile == null) {
            showToast(getString(R.string.text_keyboard_layout_file_rename_failed))
            return
        }
        if (newFile.exists()) {
            showToast(getString(R.string.text_keyboard_layout_file_already_exists))
            return
        }
        if (hasChanges() && !saveLayout()) {
            showToast(getString(R.string.text_keyboard_layout_save_failed))
            return
        }
        runCatching {
            oldFile.parentFile?.mkdirs()
            val renameTargets = mutableListOf<Pair<File, File>>()
            if (oldFile.exists()) {
                renameTargets += oldFile to newFile
            }
            val oldPrefix = "${oldFile.nameWithoutExtension}_backup_"
            val newPrefix = "${newFile.nameWithoutExtension}_backup_"
            val backups = oldFile.parentFile?.listFiles { candidate ->
                candidate.isFile &&
                        candidate.name.startsWith(oldPrefix) &&
                        candidate.name.endsWith(".json")
            }.orEmpty()
            backups.forEach { backup ->
                val suffix = backup.name.removePrefix(oldPrefix)
                renameTargets += backup to File(backup.parentFile, "$newPrefix$suffix")
            }
            renameTargets.forEach { (from, to) ->
                if (!from.renameTo(to)) {
                    throw IllegalStateException("rename ${from.name} failed")
                }
            }
        }.onSuccess {
            SchemaKeyboardBindings.replaceProfile(oldProfile, newProfile)
            switchToLayoutProfile(newProfile, showSwitchToast = false, activate = oldProfile == currentActiveProfile())
            showToast(
                getString(
                    R.string.text_keyboard_layout_file_renamed,
                    displayProfile(oldProfile),
                    displayProfile(newProfile)
                )
            )
        }.onFailure {
            showToast(getString(R.string.text_keyboard_layout_file_rename_failed))
            runCatching {
                val currentFile = UserConfigFiles.textKeyboardLayoutJson(newProfile)
                val oldPrefix = "${oldFile.nameWithoutExtension}_backup_"
                val newPrefix = "${newFile.nameWithoutExtension}_backup_"
                if (currentFile?.exists() == true && !oldFile.exists()) {
                    currentFile.renameTo(oldFile)
                }
                oldFile.parentFile?.listFiles { candidate ->
                    candidate.isFile &&
                            candidate.name.startsWith(newPrefix) &&
                            candidate.name.endsWith(".json")
                }.orEmpty().forEach { candidate ->
                    val suffix = candidate.name.removePrefix(newPrefix)
                    candidate.renameTo(File(candidate.parentFile, "$oldPrefix$suffix"))
                }
            }
        }
    }

    /**
     * Warn before a save would replace a layout file that failed to parse (see B5). Choosing
     * to continue clears the warning so the next save goes through.
     */
    private fun confirmOverwriteCorruptLayout(warning: LayoutDataManager.LoadWarning.ParseFailed) {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_corrupt_title)
            .setMessage(
                getString(
                    R.string.text_keyboard_layout_corrupt_message,
                    warning.fileName,
                    warning.cause?.localizedMessage ?: warning.cause?.javaClass?.simpleName ?: ""
                )
            )
            .setPositiveButton(R.string.text_keyboard_layout_corrupt_overwrite) { _, _ ->
                dataManager.acknowledgeLoadWarning()
                lifecycleScope.launch { saveLayout() }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { styleDialogTypography(dialog) }
        dialog.show()
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun withImportPreparation(onReady: () -> Unit) {
        if (!hasChanges()) {
            onReady()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.text_keyboard_layout_discard_changes_title)
            .setMessage(R.string.text_keyboard_layout_import_unsaved_changes_message)
            .setPositiveButton(R.string.text_keyboard_layout_import_save_and_continue) { _, _ ->
                lifecycleScope.launch {
                    if (saveLayout()) {
                        onReady()
                    }
                }
            }
            .setNeutralButton(R.string.text_keyboard_layout_import_discard_and_continue) { _, _ ->
                onReady()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun displayProfile(profile: String): String {
        val normalized = UserConfigFiles.normalizeTextKeyboardLayoutProfile(profile)
            ?: UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE
        return if (normalized == UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE) {
            getString(R.string.default_)
        } else {
            normalized
        }
    }

    private fun maybePromptSwitchToFcitxIme() {
        if (InputMethodUtil.isSelected()) return

        val imeEnabled = InputMethodUtil.isEnabled()
        val appLabel = runCatching { applicationInfo.loadLabel(packageManager).toString() }
            .getOrDefault(AppUtil.appLabel(this))
        val appName = appLabel
        val messageRaw = if (imeEnabled) {
            getString(R.string.select_ime_hint, appName)
        } else {
            getString(R.string.enable_ime_hint, appName)
        }
        val message = HtmlCompat.fromHtml(messageRaw, HtmlCompat.FROM_HTML_MODE_LEGACY)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (imeEnabled) R.string.select_ime else R.string.enable_ime)
            .setMessage(message)
            .setPositiveButton(if (imeEnabled) R.string.select_ime else R.string.enable_ime) { _, _ ->
                if (imeEnabled) {
                    InputMethodUtil.showPicker()
                } else {
                    InputMethodUtil.startSettingsActivity(this)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { styleDialogTypography(dialog) }
        dialog.show()
    }

    private fun styleDialogTypography(dialog: AlertDialog) {
        dialog.findViewById<TextView>(android.R.id.message)?.textSize = DIALOG_CONTENT_TEXT_SIZE_SP
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.textSize = DIALOG_CONTENT_TEXT_SIZE_SP
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.textSize = DIALOG_CONTENT_TEXT_SIZE_SP
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.textSize = DIALOG_CONTENT_TEXT_SIZE_SP
    }

    private fun hasChanges(): Boolean = pendingGrid != null || dataManager.hasChanges()

    private fun editTarget() = LayoutEditTarget(currentLayout, previewSubModeLabel, editingSplit)

    private fun initializeHistory() {
        val document = LayoutDocument.capture(dataManager)
        if (historyModel.profile != currentLayoutProfile || editHistory.current == null) {
            historyModel.pendingStructuralEdit = null
            editHistory.reset(document, editTarget())
            if (pendingGrid != null) editHistory.record(document, editTarget(), pendingGrid)
        } else {
            // A valid inline draft may have been saved before its transaction was finished.
            // Keep earlier undo steps when restoring that draft after Activity recreation.
            editHistory.record(document, editTarget(), pendingGrid)
        }
        historyModel.profile = currentLayoutProfile
    }

    private fun updateSaveButtonState() {
        val dirty = stateLoaded && hasChanges()
        exitBackCallback?.isEnabled = !stateLoaded || selectedKey != null || dirty
        if (!stateLoaded) {
            // Nothing in memory is a valid layout yet: offering "save" here would write a
            // half-loaded file over the profile that is still being read.
            saveMenuItem?.isEnabled = false
            return
        }
        invalidateLayoutAssistant()
        if (!restoringHistory && !inlineTransactionActive) {
            val document = LayoutDocument.capture(dataManager)
            if (document != editHistory.current?.document) deleteSnackbar?.dismiss()
            editHistory.record(document, editTarget(), pendingGrid)
        }
        if (dirty && !inlineTransactionActive) {
            editHistory.current?.document?.let(historyModel.draftJson::prepare)
        } else if (!dirty) {
            historyModel.draftJson.clear()
        }
        saveMenuItem?.apply {
            isEnabled = dirty && !saving && pendingGrid == null
            title = getString(R.string.layout_editor_save)
        }
        saveStatus.setText(when {
            pendingGrid != null -> R.string.layout_editor_grid_overflow
            dirty -> R.string.layout_editor_dirty
            else -> R.string.layout_editor_saved
        })
        saveStatus.setTextColor(settingsColor(if (pendingGrid == null) android.R.attr.textColorSecondary else androidx.appcompat.R.attr.colorError))
        undoButton.isEnabled = editHistory.canUndo || inlineTransactionActive
        redoButton.isEnabled = editHistory.canRedo && !inlineTransactionActive
        if (layoutAssistantPanelDelegate.isInitialized()) {
            layoutAssistantPanel.setDraftUndo(dirty && undoButton.isEnabled) { restoreHistory(false) }
        }
        undoButton.alpha = if (undoButton.isEnabled) 1f else 0.35f
        redoButton.alpha = if (redoButton.isEnabled) 1f else 0.35f
        updateLayoutButtonBehavior()
        canvasOverlay.refresh()
    }

    private fun restoreHistory(redo: Boolean) {
        if (!finishKeyDraft()) return
        restoringHistory = true
        try {
            clearKeySelection()
            val entry = (if (redo) editHistory.redo() else editHistory.undo()) ?: return
            entry.document.restore(dataManager)
            pendingGrid = entry.pendingGrid
            val available = dataManager.layoutNames()
            currentLayout = entry.target.layout?.takeIf { it in available } ?: available.firstOrNull()
            previewSubModeLabel = entry.target.subMode
            editingSplit = entry.target.split
            buildSpinner()
            buildSubModeSpinner()
            normalizeEditingSplit()
            buildRows()
            previewManager.clear()
            currentLayout?.let { previewManager.updatePreview(it, resolvePreviewLabel(), fcitxConnection) }
            refreshAuxBarKeysInDialog()
            if (!redo && layoutAssistantWorkspaceDelegate.isInitialized() && layoutAssistantPanelDelegate.isInitialized() &&
                layoutAssistantPanel.hasAppliedProposal()) {
                layoutAssistantWorkspace.sourceForHistoryRestore()?.let { source ->
                    source.selectedKey?.let { position ->
                        currentRowsRef.getOrNull(position.row)?.getOrNull(position.key)?.let { key ->
                            selectedKey = position
                            selectedLayoutKey = source.entryKey
                            bindKeyInspector(position, key)
                            canvasOverlay.selected = position
                            updateEditingChrome()
                        }
                    }
                }
            }
            updateSaveButtonState()
        } finally {
            restoringHistory = false
            invalidateLayoutAssistant(restoredHistory = true)
            if (layoutAssistantPanelDelegate.isInitialized()) layoutAssistantPanel.refreshProposals()
        }
    }

    private fun showDeleteUndo() {
        val deletedState = editHistory.current?.document
        deleteSnackbar?.dismiss()
        deleteSnackbar = Snackbar.make(ui, R.string.layout_editor_deleted, Snackbar.LENGTH_LONG)
            .setAction(R.string.layout_editor_undo) {
                if (!inlineTransactionActive && editHistory.current?.document == deletedState) restoreHistory(false)
            }.also { it.show() }
    }

    private fun exportLayoutAsQrLongImage() {
        lifecycleScope.launch {
            val result = runCatching {
                val previewBitmap = captureLayoutPreviewForQrShare()
                if (!saveLayout()) {
                    if (previewBitmap != null && !previewBitmap.isRecycled) {
                        previewBitmap.recycle()
                    }
                    throw IllegalStateException(getString(R.string.text_keyboard_layout_save_failed))
                }
                val file = layoutFile ?: throw IllegalStateException(getString(R.string.cannot_resolve_text_keyboard_layout))
                
                // Generate QR codes
                val bundle: LayoutQrTransferCodec.ChunkBundle = withContext(Dispatchers.Default) {
                    LayoutQrTransferCodec.encodeJsonToChunks(
                        rawJson = file.readText(),
                        transferType = LayoutQrTransferCodec.TRANSFER_TYPE_LAYOUT,
                        transferProfile = currentLayoutProfile
                    )
                }
                
                // Compose final image with preview at the top
                val contents = bundle.chunks.map { it.encode() }
                val labels = JsonFileQrShareManager.buildChunkLabels(
                    bundle = bundle,
                    typeLabel = getString(R.string.qr_payload_type_layout),
                    nameLabel = displayProfile(currentLayoutProfile)
                )
                val finalImage: android.graphics.Bitmap = withContext(Dispatchers.Default) {
                    try {
                        LayoutQrBitmapUtil.composeLongImageStreamingWithPreview(contents, labels, previewBitmap)
                    } finally {
                        if (previewBitmap != null && !previewBitmap.isRecycled) {
                            previewBitmap.recycle()
                        }
                    }
                }
                finalImage
            }
            
            result.onSuccess { finalImage ->
                shareLongImageUri(
                    JsonFileQrShareManager.saveLongImageToShareCache(
                        this@TextKeyboardLayoutEditorActivity,
                        finalImage,
                        "text-keyboard-layout-qr"
                    )
                )
            }.onFailure {
                showToast(getString(R.string.text_keyboard_layout_qr_export_failed, it.localizedMessage ?: ""))
            }
        }
    }

    private suspend fun captureLayoutPreviewForQrShare(): android.graphics.Bitmap? = withContext(Dispatchers.Main) {
        val layoutName = currentLayout ?: return@withContext null
        // Ensure preview is refreshed to current editing target before capture.
        previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection)
        repeat(10) {
            previewKeyboardContainer.requestLayout()
            previewKeyboardContainer.invalidate()
            delay(16)
            previewManager.getPreviewBitmap()?.let { return@withContext it }
        }
        null
    }

    private fun shareLongImageUri(uri: Uri) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooserIntent = Intent.createChooser(sendIntent, getString(R.string.text_keyboard_layout_qr_share_title))
        val launched = runCatching {
            when {
                canHandleIntent(chooserIntent) -> startActivity(chooserIntent)
                canHandleIntent(sendIntent) -> startActivity(sendIntent)
                else -> return
            }
            true
        }.getOrElse {
            if (it is ActivityNotFoundException) false else throw it
        }
        if (launched) {
            showToast(getString(R.string.text_keyboard_layout_qr_exported))
        } else {
            showToast(getString(R.string.text_keyboard_layout_qr_share_no_handler))
        }
    }

    private fun canHandleIntent(intent: Intent): Boolean {
        return packageManager.queryIntentActivities(intent, 0).isNotEmpty()
    }

    private fun startCameraScanImport() {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            cameraScanLauncher.launch(QrScanOptions.forPrompt(getString(R.string.text_keyboard_layout_qr_scan_prompt)))
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun importFromQrLongImage(uri: Uri) {
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.Default) { JsonFileQrShareManager.decodeQrChunksFromImage(this@TextKeyboardLayoutEditorActivity, uri) }
            }.onSuccess { chunks ->
                if (chunks.isEmpty()) {
                    showToast(getString(R.string.text_keyboard_layout_qr_import_no_chunk))
                    return@onSuccess
                }
                tryAssembleAndImport(chunks)
            }.onFailure {
                showToast(getString(R.string.text_keyboard_layout_qr_import_failed, it.localizedMessage ?: ""))
            }
        }
    }

    private fun addImportedChunkFromText(raw: String) {
        val headerChunk = JsonFileQrShareManager.parseQrPayload(raw)
        val headerType = headerChunk?.let { LayoutQrTransferCodec.detectTransferType(it.transferId) }
        if (headerType != null && headerType != LayoutQrTransferCodec.TRANSFER_TYPE_LAYOUT) {
            showToast(
                getString(
                    R.string.text_keyboard_layout_qr_type_mismatch,
                    getString(R.string.qr_payload_type_layout),
                    when (headerType) {
                        LayoutQrTransferCodec.TRANSFER_TYPE_THEME -> getString(R.string.qr_payload_type_theme)
                        LayoutQrTransferCodec.TRANSFER_TYPE_POPUP -> getString(R.string.qr_payload_type_popup)
                        LayoutQrTransferCodec.TRANSFER_TYPE_LAYOUT -> getString(R.string.qr_payload_type_layout)
                        else -> getString(R.string.qr_payload_type_unknown)
                    }
                )
            )
            return
        }
        val progress = runCatching { qrChunkCollector.addAndMaybeAssemble(raw) }.getOrNull()
        if (progress == null) {
            showToast(getString(R.string.text_keyboard_layout_qr_invalid_payload))
            return
        }
        if (progress.duplicate) {
            showToast(getString(R.string.text_keyboard_layout_qr_duplicate_chunk))
        }
        showToast(getString(R.string.text_keyboard_layout_qr_scan_progress, progress.current, progress.total))
        progress.completedJson?.let { json ->
            val importedProfile = progress.transferId
                ?.let(LayoutQrTransferCodec::extractProfileFromTransferId)
                ?.let(UserConfigFiles::normalizeTextKeyboardLayoutProfile)
            tryAssembleAndImportJson(json, importedProfile)
            return
        }
        cameraScanLauncher.launch(QrScanOptions.forPrompt(getString(R.string.text_keyboard_layout_qr_scan_prompt)))
    }

    private fun tryAssembleAndImport(chunks: List<String>) {
        runCatching {
            val firstChunk = LayoutQrTransferCodec.parseChunk(chunks.first())
            val detectedType = LayoutQrTransferCodec.detectTransferType(firstChunk.transferId)
            if (detectedType != null && detectedType != LayoutQrTransferCodec.TRANSFER_TYPE_LAYOUT) {
                throw IllegalArgumentException("type_mismatch:$detectedType")
            }
            val json = JsonFileQrShareManager.decodeChunksToJson(chunks)
            val importedProfile = LayoutQrTransferCodec.extractProfileFromTransferId(firstChunk.transferId)
                ?.let(UserConfigFiles::normalizeTextKeyboardLayoutProfile)
            val parsed = dataManager.parseJsonText(json, "qr-import", fallbackToDefault = false, validateTransfer = true)
            if (!dataManager.hasParsedLayoutContent(parsed)) {
                throw IllegalArgumentException("No valid layout in QR payload")
            }
            ParsedImportResult(
                parsed, importedProfile,
                dataManager.latestParsedLayoutHeightPercentOverrides().toMap(),
                dataManager.latestParsedLayoutHeightPercentOverridesLandscape().toMap(),
                dataManager.latestParsedLayoutAuxBarConfigs().toMap(),
                dataManager.latestParsedLayoutCandidateFilterModes().toMap(),
                dataManager.latestParsedLayoutAuxBarKeys().mapValues { (_, keys) ->
                    keys.map { KeyEditorForm.toSerializableMap(it) }
                }
            )
        }.onSuccess { parsed ->
            applyImportedLayouts(parsed)
        }.onFailure {
            val message = it.message.orEmpty()
            if (message.startsWith("type_mismatch:")) {
                val type = message.removePrefix("type_mismatch:").firstOrNull()
                showToast(
                    getString(
                        R.string.text_keyboard_layout_qr_type_mismatch,
                        getString(R.string.qr_payload_type_layout),
                        when (type) {
                            LayoutQrTransferCodec.TRANSFER_TYPE_THEME -> getString(R.string.qr_payload_type_theme)
                            LayoutQrTransferCodec.TRANSFER_TYPE_POPUP -> getString(R.string.qr_payload_type_popup)
                            LayoutQrTransferCodec.TRANSFER_TYPE_LAYOUT -> getString(R.string.qr_payload_type_layout)
                            else -> getString(R.string.qr_payload_type_unknown)
                        }
                    )
                )
            } else {
                showToast(getString(R.string.text_keyboard_layout_qr_import_failed, it.localizedMessage ?: ""))
            }
        }
    }

    private fun tryAssembleAndImportJson(json: String, importedProfile: String? = null) {
        runCatching {
            val parsed = dataManager.parseJsonText(json, "qr-import", fallbackToDefault = false, validateTransfer = true)
            if (!dataManager.hasParsedLayoutContent(parsed)) {
                throw IllegalArgumentException("No valid layout in QR payload")
            }
            ParsedImportResult(
                parsed, importedProfile,
                dataManager.latestParsedLayoutHeightPercentOverrides().toMap(),
                dataManager.latestParsedLayoutHeightPercentOverridesLandscape().toMap(),
                dataManager.latestParsedLayoutAuxBarConfigs().toMap(),
                dataManager.latestParsedLayoutCandidateFilterModes().toMap(),
                dataManager.latestParsedLayoutAuxBarKeys().mapValues { (_, keys) ->
                    keys.map { KeyEditorForm.toSerializableMap(it) }
                }
            )
        }.onSuccess { parsed ->
            applyImportedLayouts(parsed)
        }.onFailure {
            showToast(getString(R.string.text_keyboard_layout_qr_import_failed, it.localizedMessage ?: ""))
        }
    }

    private fun applyImportedLayouts(imported: ParsedImportResult) {
        val parsed = imported.parsedLayouts
        withImportPreparation {
            val targetProfile = imported.profile ?: currentLayoutProfile
            val existingProfiles = UserConfigFiles.listTextKeyboardLayoutProfiles().toSet()
            val willCreateProfile = imported.profile != null && imported.profile !in existingProfiles

            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.text_keyboard_layout_qr_import_confirm_title)
                .setMessage(
                    getString(
                        R.string.text_keyboard_layout_qr_import_confirm_message_with_profile,
                        parsed.size,
                        displayProfile(targetProfile)
                    )
                )
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    lifecycleScope.launch {
                        if (targetProfile != currentLayoutProfile) {
                            val loading = switchToLayoutProfile(targetProfile, showSwitchToast = false)
                                ?: return@launch
                            loading.join()
                        }
                        if (!stateLoaded || currentLayoutProfile != targetProfile) return@launch
                        entries.clear()
                        parsed.toSortedMap().forEach { (k, v) ->
                            entries[k] = v.map { row -> row.map { key -> KeyEditorForm.toSerializableMap(key).toMutableMap() }.toMutableList() }.toMutableList()
                        }
                        dataManager.layoutHeightPercentOverrides.clear()
                        dataManager.layoutHeightPercentOverrides.putAll(imported.layoutHeightOverrides)
                        dataManager.layoutHeightPercentOverridesLandscape.clear()
                        dataManager.layoutHeightPercentOverridesLandscape.putAll(imported.layoutHeightOverridesLandscape)
                        dataManager.layoutAuxBarConfigs.clear()
                        dataManager.layoutAuxBarConfigs.putAll(imported.auxBarConfigs)
                        dataManager.layoutCandidateFilterModes.clear()
                        dataManager.layoutCandidateFilterModes.putAll(imported.candidateFilterModes)
                        dataManager.layoutAuxBarKeys.clear()
                        imported.auxBarKeys.forEach { (key, keys) ->
                            dataManager.layoutAuxBarKeys[key] = keys.map { KeyEditorForm.toSerializableMap(it).toMutableMap() }.toMutableList()
                        }
                        currentLayout = dataManager.layoutNames().firstOrNull()
                        previewSubModeLabel = null
                        buildSpinner()
                        buildSubModeSpinner(forceResetSelection = true)
                        buildRows()
                        currentLayout?.let { layoutName ->
                            previewManager.updatePreview(layoutName, resolvePreviewLabel(), fcitxConnection)
                        }
                        updateSaveButtonState()
                        val profileLabel = displayProfile(targetProfile)
                        showToast(
                            if (willCreateProfile) {
                                getString(R.string.text_keyboard_layout_qr_import_success_new_profile, profileLabel)
                            } else {
                                getString(R.string.text_keyboard_layout_qr_import_success_profile, profileLabel)
                            }
                        )
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    companion object {
        const val EXTRA_INITIAL_PROFILE = "text_keyboard_layout_initial_profile"
        const val EXTRA_MANAGER_ACTION = "text_keyboard_layout_manager_action"
        const val ACTION_CREATE_PROFILE = "create_profile"
        const val ACTION_RENAME_PROFILE = "rename_profile"
        const val ACTION_DELETE_PROFILE = "delete_profile"
        const val ACTION_IMPORT_PROFILE = "import_profile"
        const val ACTION_SHARE_PROFILE = "share_profile"
        const val EXTRA_INITIAL_LAYOUT = "text_keyboard_layout_initial_layout"
        internal const val ACTION_CHOOSE_TEMPLATE = "choose_layout_template"
        private const val TEXT_EDITOR_LAYOUT_NAME = "text_editor"
        private const val MENU_GRID_SWAP_ID = 3013
        private const val MENU_ADD_ROW_ID = 3012
        private const val MENU_DELETE_ARRANGEMENT_ID = 3011
        private const val MENU_SAVE_ID = 3001
        private const val MENU_LAYOUT_FILE_SWITCH_ID = 3002
        private const val MENU_LAYOUT_FILE_CREATE_ID = 3003
        private const val MENU_LAYOUT_FILE_RENAME_ID = 3004
        private const val MENU_LAYOUT_FILE_DELETE_ID = 3005
        private const val MENU_LAYOUT_HEIGHT_OVERRIDE_ID = 3006
        private const val MENU_LAYOUT_AUX_BAR_ID = 3010
        private const val MENU_QR_EXPORT_ID = 3007
        private const val MENU_QR_IMPORT_SCAN_ID = 3008
        private const val MENU_QR_IMPORT_IMAGE_ID = 3009
        private const val FCITX_CONNECTION_NAME = "TextKeyboardLayoutEditorActivity"

        /** Bundle keys for the unsaved draft (see onSaveInstanceState). */
        private const val STATE_GRID_DRAFT = "grid_draft"
        private const val STATE_GRID_SWAP = "grid_swap"
        private const val STATE_DRAFT_LAYOUT_JSON = "draft_layout_json"
        private const val STATE_DRAFT_SNAPSHOT = "draft_layout_snapshot"
        private const val STATE_CURRENT_LAYOUT = "current_layout"
        private const val STATE_PREVIEW_SUBMODE = "preview_submode"
        private const val STATE_PREVIEW_SUBMODE_IS_DEFAULT_ITEM = "preview_submode_is_default_item"
        private const val STATE_EDITING_SPLIT = "editing_split"
        private const val STATE_PREVIEW_COMPOSING = "preview_composing"
        private const val STATE_LAYOUT_PROFILE = "layout_profile"
        private const val STATE_STRUCTURE_PANEL = "layout_editor_structure_panel"
        private const val STATE_EDITOR_PANEL = "layout_editor_panel"
        private const val STATE_ASSISTANT_UI = "layout_assistant_ui"
        private const val STATE_WORKSPACE_SCROLL = "layout_editor_workspace_scroll"

        /** Draft snapshots live here, under noBackupFilesDir: transient, never worth backing up. */
        private const val DRAFT_SNAPSHOT_DIR = "layout-editor-drafts"

        private const val DIALOG_LABEL_TEXT_SIZE_SP = 13f
        private const val DIALOG_CONTENT_TEXT_SIZE_SP = 14f
    }

    private data class ParsedImportResult(
        val parsedLayouts: Map<String, List<List<Map<String, Any?>>>>,
        val profile: String?,
        val layoutHeightOverrides: Map<String, Int>,
        val layoutHeightOverridesLandscape: Map<String, Int>,
        val auxBarConfigs: Map<String, org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig?>,
        val candidateFilterModes: Map<String, CandidateFilterMode>,
        val auxBarKeys: Map<String, List<Map<String, Any?>>>
    )

    /**
     * Horizontal chip adapter for editing auxiliary bar keys.
     */
    private class AuxBarKeysAdapter(
        private val activity: TextKeyboardLayoutEditorActivity,
        private val listener: Listener
    ) : RecyclerView.Adapter<AuxBarKeysAdapter.ChipViewHolder>() {

        private var keys = listOf<Map<String, Any?>>()
        // The symbols entry is presentation-only, never an element of t9.keys.
        private var symbolsCount: Int? = null
        private var enabled = true
        private val keyOffset: Int get() = if (symbolsCount != null) 1 else 0
        private val keyColors = org.fcitx.fcitx5.android.ui.main.settings.behavior.adapter.LayoutKeyColors.forContext(activity)

        interface Listener {
            fun onSymbolsClick()
            fun onKeyClick(index: Int)
            fun onKeyLongClick(index: Int)
            fun onAddKeyClick()
        }

        /** Replace real keys plus the optional, independent symbols entry before them. */
        fun updateKeys(newKeys: List<Map<String, Any?>>, symbolsCount: Int?, enabled: Boolean) {
            val oldKeys = keys
            val rebindAll = oldKeys.size != newKeys.size || this.symbolsCount != symbolsCount || this.enabled != enabled
            keys = newKeys
            this.symbolsCount = symbolsCount
            this.enabled = enabled
            if (rebindAll) {
                notifyDataSetChanged()
                return
            }
            newKeys.forEachIndexed { index, key ->
                if (oldKeys[index] != key) {
                    notifyItemChanged(index + keyOffset)
                }
            }
        }

        override fun getItemCount() = keyOffset + keys.size + 1

        // Keep the compact symbols chip in its own recycling pool.
        override fun getItemViewType(position: Int) = if (symbolsCount != null && position == 0) 1 else 0

        private fun keyIndex(holder: ChipViewHolder): Int? {
            val position = holder.bindingAdapterPosition
            if (position == RecyclerView.NO_POSITION) return null
            return (position - keyOffset).takeIf { it in keys.indices }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChipViewHolder {
            val chip = TextView(activity).apply {
                textSize = 14f
                gravity = Gravity.CENTER
                minHeight = activity.dp(48)
                setSingleLine(true)
                ellipsize = android.text.TextUtils.TruncateAt.END
                if (viewType == 1) {
                    minWidth = activity.dp(112)
                    maxWidth = activity.dp(160)
                }
                setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8))
            }
            val lp = RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.WRAP_CONTENT,
                activity.dp(48) // Symbols, real function keys and "+" share one fixed height.
            ).apply { rightMargin = activity.dp(6) }
            chip.layoutParams = lp
            return ChipViewHolder(chip)
        }

        override fun onBindViewHolder(holder: ChipViewHolder, position: Int) {
            val chip = holder.chip
            val isSymbols = symbolsCount != null && position == 0
            val index = position - keyOffset
            chip.tag = if (isSymbols) "aux_t9_symbols_button" else null
            chip.isEnabled = enabled
            if (isSymbols || index == keys.size) {
                chip.text = if (isSymbols) activity.getString(
                    R.string.text_keyboard_layout_aux_bar_t9_symbols_count, symbolsCount
                ) else "+"
                chip.setTypeface(null, android.graphics.Typeface.BOLD)
                chip.background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(activity.settingsColor(com.google.android.material.R.attr.colorPrimaryContainer))
                    setStroke(activity.dp(1), activity.settingsColor(android.R.attr.colorControlNormal))
                    cornerRadius = activity.dp(4).toFloat()
                }
                chip.setTextColor(activity.settingsColor(com.google.android.material.R.attr.colorOnPrimaryContainer))
                chip.contentDescription = activity.getString(
                    if (isSymbols) R.string.text_keyboard_layout_aux_bar_t9_symbols_title
                    else R.string.text_keyboard_layout_aux_bar_add_key
                )
                chip.setOnClickListener {
                    if (!enabled) return@setOnClickListener
                    val current = holder.bindingAdapterPosition
                    if (isSymbols) {
                        if (symbolsCount != null && current == 0) listener.onSymbolsClick()
                    } else if (current == keyOffset + keys.size) {
                        listener.onAddKeyClick()
                    }
                }
                chip.setOnLongClickListener(null)
            } else {
                val key = keys[index]
                val type = key["type"] as? String ?: ""
                val isMacroKey = type == "MacroKey"
                chip.text = activity.buildKeyLabelForEditor(key)
                chip.setTypeface(null, android.graphics.Typeface.NORMAL)
                val theme = ThemeManager.activeTheme
                chip.background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(keyColors.background(key, theme))
                    setStroke(activity.dp(if (isMacroKey) 2 else 1), theme.dividerColor)
                    cornerRadius = activity.dp(4).toFloat()
                }
                chip.setTextColor(keyColors.foreground(key, theme))
                chip.contentDescription = activity.getString(
                    R.string.text_keyboard_layout_aux_bar_key_description,
                    chip.text
                )
                chip.setOnClickListener {
                    if (enabled) keyIndex(holder)?.let { listener.onKeyClick(it) }
                }
                chip.setOnLongClickListener {
                    if (!enabled) return@setOnLongClickListener false
                    val currentIndex = keyIndex(holder) ?: return@setOnLongClickListener false
                    listener.onKeyLongClick(currentIndex)
                    true
                }
            }
            chip.isClickable = enabled
            chip.isLongClickable = enabled && !isSymbols && index in keys.indices
            chip.isFocusable = enabled
        }

        class ChipViewHolder(val chip: TextView) : RecyclerView.ViewHolder(chip)
    }

    private fun buildKeyLabelForEditor(key: Map<String, Any?>): String {
        val type = key["type"] as? String ?: "?"
        return when (type) {
            "AlphabetKey" -> {
                val main = key["main"] as? String ?: ""
                // 与运行时渲染一致：显式设置的显示文本优先，**哪怕与主字符相同**（那就表示
                // 键面恒定显示该大小写）。只有「为空 / 缺失」才算未设置，回落到主字符。
                // 显示文本若按子模式分组，这里没有子模式上下文，取 "default" 项。
                val displayText = when (val raw = key["displayText"]) {
                    is String -> raw.takeIf { it.isNotEmpty() }
                    is Map<*, *> -> (raw["default"] as? String)?.takeIf { it.isNotEmpty() }
                    else -> null
                }
                (displayText ?: main).ifEmpty { "?" }
            }
            "CapsKey" -> getString(R.string.text_keyboard_layout_key_label_caps)
            "LayoutSwitchKey" -> key["label"] as? String ?: "?123"
            "CommaKey" -> ","
            "LanguageKey" -> getString(R.string.text_keyboard_layout_key_label_lang)
            "SpaceKey" -> getString(R.string.text_keyboard_layout_key_label_space)
            "SymbolKey" -> key["label"] as? String ?: "."
            "ReturnKey" -> getString(R.string.text_keyboard_layout_key_label_enter)
            "BackspaceKey" -> "⌫"
            "PlaceholderKey" -> {
                // 空白占位键在键列表里必须有个可见记号：它的键面本来就什么都不显示，
                // 列表里再留空，用户会以为这一格是"丢了一个键"或者没保存上。
                // 填了字符的就显示字符，没填的显示中点。
                val main = key["main"] as? String
                val alt = key["alt"] as? String
                listOfNotNull(main, alt).firstOrNull { !it.isNullOrEmpty() }
                    ?: getString(R.string.text_keyboard_layout_key_label_placeholder)
            }
            "StickyModifierKey" -> {
                (key["label"] as? String)?.takeIf { it.isNotEmpty() }
                    ?: StickyModifier.fromJson(key["modifier"] as? String)?.defaultLabel
                    ?: type
            }
            "MacroKey" -> {
                // 与运行时渲染一致：显式设置的 displayText 优先，未设置时回落到 label。
                // displayText 若是按子模式分组的 Map，这里没有子模式上下文，取 "default" 项。
                val label = key["label"] as? String ?: "M"
                val displayText = when (val raw = key["displayText"]) {
                    is String -> raw
                    is Map<*, *> -> raw["default"] as? String
                    else -> null
                }
                displayText?.takeIf { it.isNotEmpty() }
                    ?: label.ifEmpty { "M" }
            }
            else -> type
        }
    }
}
