/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.DirectRimeInputTypeOperations
import org.fcitx.fcitx5.android.core.DirectRimeInputTypeOperations.RuntimeSetting
import org.fcitx.fcitx5.android.core.DirectRimeInputTypeOperations.SettingValue
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.RawConfig
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.ui.common.BaseDynamicListUi
import org.fcitx.fcitx5.android.ui.common.OperationStatusView
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorUi
import org.fcitx.fcitx5.android.ui.common.withLoadingDialog
import org.fcitx.fcitx5.android.ui.main.MainViewModel
import org.fcitx.fcitx5.android.ui.main.SettingsPageFragment
import org.fcitx.fcitx5.android.ui.main.withSettingsPage
import org.fcitx.fcitx5.android.utils.lazyRoute
import org.fcitx.fcitx5.android.utils.toast
import timber.log.Timber

class GenericMultiSelectFragment : SettingsPageFragment() {
    private val args by lazyRoute<SettingsRoute.MultiSelect>()
    private val viewModel: MainViewModel by activityViewModels()

    private var containerView: FrameLayout? = null
    private var ui: BaseDynamicListUi<MultiItem>? = null
    private var listJob: Job? = null
    private val optionLoads = mutableMapOf<String, Job>()
    private var observedRevision: Long? = null
    private var deploying = false
    private var schemaListTarget: RawConfig? = null
    private var schemes: SchemeSettingsList? = null
    private var schemeState = SchemeSettingsList.State()
    private var dirty = false
    private var isLoading = true

    /** Guards the programmatic re-check that refuses a below-minimum selection. */
    private var revertingCheck = false

    private val isSchemaSelector: Boolean
        get() = args.addon == ADDON_RIME && args.path == PATH_SCHEMA_SELECTOR &&
                args.option == OPTION_SCHEMA_ITEMS

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = FrameLayout(requireContext())
        containerView = root
        return withSettingsPage(root)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        if (savedInstanceState != null && isSchemaSelector) {
            schemeState = SchemeSettingsList.State(
                savedInstanceState.getStringArrayList("schemas").orEmpty().toSet(),
                savedInstanceState.getStringArrayList("groups").orEmpty().toSet(),
                savedInstanceState.getInt("scroll"),
            )
        }
        loadList()
        if (isSchemaSelector) viewLifecycleOwner.lifecycleScope.launch {
            viewModel.fcitx.runOnReady { schemeConfigurationRevision }?.collect { revision ->
                val previous = observedRevision
                observedRevision = revision
                val shown = schemaListTarget?.findByName("ConfigurationRevision")?.value?.toLongOrNull()
                val stale = if (shown != null) shown != revision else previous != null && previous != revision
                if (!deploying && stale) loadList()
            }
        }
    }

    private fun showListStatus(error: String? = null) {
        val root = containerView ?: return
        val ctx = root.context
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(OperationStatusView(ctx).apply {
                if (error == null) show(ctx.getString(R.string.rime_scheme_list_loading), state = OperationStatusView.State.WORKING)
                else show(error, state = OperationStatusView.State.ERROR)
            })
            if (error != null) addView(EditorUi.button(ctx, R.string.ui_retry) { loadList() })
        }
        root.removeAllViews()
        root.addView(panel)
    }

    private fun loadList() {
        listJob?.cancel()
        if (isSchemaSelector) {
            detachSchemes()
            showListStatus()
        }
        listJob = viewLifecycleOwner.lifecycleScope.launch {
            val (loaded, target) = try {
                viewModel.fcitx.runOnReady {
                    val raw = getAddonSubConfig(args.addon, args.path)
                    val cfg = raw.findByName("cfg") ?: raw
                    cfg.findByName("Error")?.value?.takeIf { it.isNotBlank() }?.let { error(it) }
                    val payload = cfg.findByName(args.option)?.value.orEmpty()
                    val current = cfg.findByName("Schema")?.value
                    Timber.i("GenericMultiSelect load addon=%s path=%s option=%s payloadLen=%d",
                        args.addon, args.path, args.option, payload.length)
                    val entries = parseItems(payload).map { it.copy(current = isSchemaSelector && it.id == current) }
                    val target = cfg.findByName("Target")
                    if (isSchemaSelector && (target == null || entries.isEmpty())) {
                        error(getString(R.string.rime_engine_preparing_or_unavailable))
                    }
                    entries to target
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Failed to load scheme list")
                showListStatus(error.localizedMessage ?: getString(R.string.rime_engine_preparing_or_unavailable))
                return@launch
            }
            viewModel.disableToolbarEditButton()
            dirty = false
            if (isSchemaSelector) {
                schemaListTarget = target
                val list = SchemeSettingsList(requireContext(), loaded, args.min, schemeState,
                    onSelectionChanged = ::deploySelection, onLoad = ::loadOptions, onChange = ::saveOption,
                    onChooseKeyboard = ::chooseKeyboard)
                schemes = list
                containerView?.removeAllViews()
                containerView?.addView(list.root)
                list.loadExpanded()
                return@launch
            }
            var uiRef: BaseDynamicListUi<MultiItem>? = null
            val listUi = object : BaseDynamicListUi<MultiItem>(
                requireContext(),
                Mode.Custom(),
                loaded,
                enableOrder = false,
                initCheckBox = { item ->
                    visibility = View.VISIBLE
                    // Do not set text, checkbox width is only dp(30), text will overflow
                    // nameText already displays the item label
                    contentDescription = item.label
                    setOnCheckedChangeListener(null)
                    isChecked = item.selected
                    setOnCheckedChangeListener { button, checked ->
                        if (isLoading || revertingCheck) return@setOnCheckedChangeListener
                        val idx = uiRef?.entries?.indexOfFirst { it.id == item.id } ?: -1
                        if (idx < 0) return@setOnCheckedChangeListener
                        // Refuse to drop below the required selection instead of accepting the
                        // edit and throwing it away silently when the page is left.
                        if (!checked && args.min > 0 &&
                            (uiRef?.entries?.count { it.selected } ?: 0) <= args.min
                        ) {
                            requireContext().toast(getString(R.string.generic_multiselect_min, args.min))
                            revertingCheck = true
                            button.isChecked = true
                            revertingCheck = false
                            return@setOnCheckedChangeListener
                        }
                        uiRef?.updateItem(idx, item.copy(selected = checked))
                        dirty = true
                    }
                }
            ) {
                override fun showEntry(x: MultiItem): String = x.label
            }
            uiRef = listUi
            ui = listUi
            containerView?.removeAllViews()
            containerView?.addView(listUi.root)
            isLoading = false
        }
    }

    /** A schema selection changes the deployed set. Only the next owner snapshot is authoritative. */
    private fun deploySelection(items: List<MultiItem>) {
        val list = schemes ?: return
        val target = schemaListTarget ?: return
        val config = RawConfig(arrayOf(RawConfig(args.option, encodeItems(items)), target))
        val ctx = requireContext()
        deploying = true
        viewLifecycleOwner.lifecycleScope.withLoadingDialog(ctx, R.string.rime_scheme_deploying) {
            try {
                withContext(NonCancellable) {
                    val name = "scheme-selection-${System.nanoTime()}"
                    try {
                        FcitxDaemon.connect(name).runOnReady { setAddonSubConfig(ADDON_RIME, PATH_SCHEMA_SELECTOR, config) }
                    } finally {
                        FcitxDaemon.disconnect(name)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Failed to deploy selected schemes")
                ctx.toast(error.localizedMessage ?: ctx.getString(R.string.rime_scheme_deploy_failed))
            } finally {
                if (schemes === list) {
                    deploying = false
                    loadList()
                }
            }
        }
    }

    private fun chooseKeyboard(schema: String) {
        val list = schemes ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val profiles = withContext(Dispatchers.IO) {
                    UserConfigFiles.listTextKeyboardLayoutProfiles().filter {
                        UserConfigFiles.textKeyboardLayoutJson(it)?.isFile == true
                    }
                }
                if (schemes === list) list.showKeyboardChoices(schema, profiles)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                context?.toast(error)
            }
        }
    }

    private fun loadOptions(schema: String) {
        val list = schemes ?: return
        val target = schemaListTarget ?: return
        optionLoads[schema] = viewLifecycleOwner.lifecycleScope.launch {
            readOptions(list, schema, target)
        }
    }

    /** Keep the two protocols distinct. Both supply the same workspace target as the selection. */
    private suspend fun FcitxAPI.schemeOptions(schema: String, target: RawConfig): Pair<List<RuntimeSetting>, Boolean> {
        val runtime = getAddonSubConfig(ADDON_RIME, "runtime-settings/$schema")
        val groups = DirectRimeInputTypeOperations.decodeRuntimeSettings(runtime)
        val runtimeTarget = runtime.findByName("Target")
        check(runtimeTarget == target || (runtimeTarget == null && groups.isEmpty())) {
            getString(R.string.rime_scheme_settings_changed)
        }
        if (groups.isNotEmpty()) return groups to false
        val legacy = getAddonSubConfig(ADDON_RIME, "input-types/$schema")
        val types = DirectRimeInputTypeOperations.decode(legacy) ?: return emptyList<RuntimeSetting>() to false
        check(legacy.findByName("Target") == target && types.schemaId == schema) {
            getString(R.string.rime_scheme_settings_changed)
        }
        val fixed = legacy.findByName("Editable")?.value != "True"
        val choices = if (fixed) types.types else types.selectableTypes
        val current = types.current?.option
        val setting = RuntimeSetting("input_types", getString(R.string.rime_input_types), false, fixed,
            choices.map { SettingValue(it.option, it.label, it.option == current) })
        return listOf(setting) to true
    }

    private suspend fun readOptions(list: SchemeSettingsList, schema: String, target: RawConfig) {
        try {
            val (groups, legacy) = viewModel.fcitx.runOnReady { schemeOptions(schema, target) }
            if (schemes === list) list.showOptions(schema, groups, legacy)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "Failed to read options for scheme %s", schema)
            if (schemes === list) {
                list.showOptions(schema, null)
                context?.toast(error.localizedMessage ?: getString(R.string.rime_scheme_settings_failed))
            }
        }
    }

    private fun saveOption(schema: String, setting: RuntimeSetting, values: List<String>, legacy: Boolean) {
        val list = schemes ?: return
        val target = schemaListTarget ?: return
        val ctx = requireContext()
        val path = if (legacy) "input-type" else "runtime-setting"
        val command = RawConfig(arrayOf(RawConfig("Schema", schema), target) + if (legacy) {
            arrayOf(RawConfig("Option", values.single()))
        } else {
            arrayOf(RawConfig("Group", setting.id), RawConfig("Values", values.map { RawConfig(it, "") }.toTypedArray()))
        })
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                viewModel.fcitx.runOnReady { setAddonSubConfig(ADDON_RIME, path, command) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Failed to update scheme setting %s", setting.id)
                if (schemes === list) ctx.toast(error.localizedMessage ?: ctx.getString(R.string.rime_scheme_settings_failed))
            }
            // A failed write may already have changed other options in this scheme.
            if (schemes === list) {
                readOptions(list, schema, target)
                if (schemes === list) list.finishSaving(schema, setting.id)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (isSchemaSelector) {
            val state = schemes?.state() ?: schemeState
            outState.putStringArrayList("schemas", ArrayList(state.schemas))
            outState.putStringArrayList("groups", ArrayList(state.groups))
            outState.putInt("scroll", state.scroll)
        }
    }

    private fun detachSchemes() {
        optionLoads.values.forEach { it.cancel() }
        optionLoads.clear()
        schemes?.let {
            schemeState = it.state()
            it.close()
        }
        schemes = null
        schemaListTarget = null
    }

    override fun onStop() {
        super.onStop()
        val listUi = ui ?: return
        if (!dirty) return
        val selectedCount = listUi.entries.count { it.selected }
        if (selectedCount < args.min) {
            requireContext().toast(getString(R.string.generic_multiselect_min, args.min))
            return
        }

        val payload = encodeItems(listUi.entries)
        val ctx = requireContext().applicationContext
        lifecycleScope.launch(NonCancellable) {
            Timber.i(
                "GenericMultiSelect save addon=%s path=%s option=%s rows=%d payloadLen=%d",
                args.addon,
                args.path,
                args.option,
                listUi.entries.size,
                payload.length
            )
            val config = RawConfig(arrayOf(RawConfig(args.option, payload)))
            try {
                viewModel.fcitx.runOnReady { setAddonSubConfig(args.addon, args.path, config) }
                if (ui === listUi && payload == encodeItems(listUi.entries)) dirty = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.w(error, "Failed to save scheme selection")
                ctx.toast(error.localizedMessage ?: ctx.getString(R.string.rime_scheme_settings_failed))
            }
        }
    }

    override fun onDestroyView() {
        detachSchemes()
        observedRevision = null
        deploying = false
        containerView = null
        ui = null
        isLoading = true
        super.onDestroyView()
    }

    private fun parseItems(text: String): List<MultiItem> {
        if (text.isBlank()) return emptyList()
        return text.lineSequence().mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val parts = line.split('\t', limit = 3)
            if (parts.size < 3) return@mapNotNull null
            MultiItem(
                selected = parts[0] == "1" || (isSchemaSelector && parts[0] == "2"),
                failed = isSchemaSelector && (parts[0] == "2" || parts[0] == "3"),
                id = parts[1],
                label = sanitizeLabel(parts[2])
            )
        }.toList()
    }

    private fun sanitizeLabel(raw: String): String {
        val cleaned = raw.replace('\t', ' ').replace('|', ' ').trim()
        return cleaned.ifEmpty { raw.trim() }
    }

    private fun encodeItems(items: List<MultiItem>): String =
        items.joinToString("\n") { "${if (it.selected) "1" else "0"}\t${it.id}\t${it.label}" }

    companion object {
        private const val ADDON_RIME = "rime"
        private const val PATH_SCHEMA_SELECTOR = "schema-selector"
        private const val OPTION_SCHEMA_ITEMS = "Items"
    }
}
