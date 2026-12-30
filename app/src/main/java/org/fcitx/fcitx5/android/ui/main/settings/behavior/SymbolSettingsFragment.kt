/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.ui.main.settings.behavior

import android.content.res.ColorStateList
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.ImageViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceFragment
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.input.picker.SymbolCatalogType
import org.fcitx.fcitx5.android.input.picker.SymbolCatalogs
import org.fcitx.fcitx5.android.ui.common.WrappingActionRow
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.queryFileName
import org.fcitx.fcitx5.android.utils.settingsColor
import org.fcitx.fcitx5.android.utils.toast
import splitties.dimensions.dp
import timber.log.Timber
import java.io.IOException

/**
 * 「表情和符号」设置页。
 *
 * 在原有「隐藏不支持的 emoji / 默认肤色」之外，追加三项 catalog 数据源选择，
 * 对应 Foxy 输入法的「符号布局」设置（`foxy_symbol_catalogs`）：
 * 每类数据可以是 **APK 内置**，也可以是**用户自备的 JSON 文件**。
 *
 * 自备文件放在 `config/symbol_catalogs/<symbols|emoji|kaomoji>/<名>.json`。
 * 由于 Android 11+ 限制直接写入 `Android/data/`，这里提供「导入」按钮，
 * 走 SAF 选文件后由应用复制进去——这是普通用户唯一可行的落地方式。
 */
class SymbolSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().symbols) {

    private data class ExportSource(val type: SymbolCatalogType, val selection: String)

    /** 导入与导出回调只有一个，需记录发起操作的目标种类与来源。 */
    private var pendingImportType: SymbolCatalogType? = null
    private var pendingExportSource: ExportSource? = null

    private val catalogPreferences = linkedMapOf<SymbolCatalogType, Preference>()

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val type = pendingImportType
        pendingImportType = null
        if (uri == null || type == null) return@registerForActivityResult
        importCatalog(type, uri)
    }

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val source = pendingExportSource
        pendingExportSource = null
        if (uri != null && source != null) exportCatalog(source, uri)
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        pendingImportType = savedInstanceState?.getString(PENDING_IMPORT_TYPE)?.let { name ->
            SymbolCatalogType.entries.firstOrNull { it.name == name }
        }
        val exportType = savedInstanceState?.getString(PENDING_EXPORT_TYPE)?.let { name ->
            SymbolCatalogType.entries.firstOrNull { it.name == name }
        }
        val exportSelection = savedInstanceState?.getString(PENDING_EXPORT_SELECTION)
        if (exportType != null && exportSelection != null) {
            pendingExportSource = ExportSource(exportType, exportSelection)
        }
    }

    override fun onSaveInstanceState(outState: android.os.Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(PENDING_IMPORT_TYPE, pendingImportType?.name)
        outState.putString(PENDING_EXPORT_TYPE, pendingExportSource?.type?.name)
        outState.putString(PENDING_EXPORT_SELECTION, pendingExportSource?.selection)
    }

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val ctx = requireContext()
        SymbolCatalogType.entries.forEach { type ->
            val pref = Preference(ctx).apply {
                key = catalogPrefKey(type)
                setTitle(catalogTitleRes(type))
                setSummary(buildSummary(type))
                isSingleLineTitle = false
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    showCatalogDialog(type)
                    true
                }
            }
            screen.addPreference(pref)
            catalogPreferences[type] = pref
        }
    }

    override fun onResume() {
        super.onResume()
        catalogPreferences.forEach { (type, pref) -> pref.summary = buildSummary(type) }
    }

    // ---- 选择 ----

    private fun showCatalogDialog(type: SymbolCatalogType) {
        val ctx = requireContext()
        val builtin = getString(R.string.symbol_catalog_builtin)
        val files = SymbolCatalogs.availableFiles(type)
        val current = SymbolCatalogs.selectedName(type)

        // 内置固定为第 0 项；若当前选中的文件已被删掉，也补进列表以便用户看到真实状态
        val options = mutableListOf(UserConfigFiles.SYMBOL_CATALOG_BUILTIN)
        options += files
        if (current != UserConfigFiles.SYMBOL_CATALOG_BUILTIN && current !in options) {
            options += current
        }
        var dialog: AlertDialog? = null
        val rowRipple = TypedValue().also {
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        }.resourceId
        val iconRipple = TypedValue().also {
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true)
        }.resourceId

        val adapter = object : ArrayAdapter<String>(ctx, 0, options) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val option = options[position]
                val isBuiltin = option == UserConfigFiles.SYMBOL_CATALOG_BUILTIN
                val label = if (isBuiltin) builtin else option

                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = ctx.dp(48)
                    setPadding(ctx.dp(20), ctx.dp(4), ctx.dp(12), ctx.dp(4))
                    if (rowRipple != 0) setBackgroundResource(rowRipple)
                    setOnClickListener {
                        applySelection(type, option)
                        dialog?.dismiss()
                    }
                }
                val radio = RadioButton(ctx).apply {
                    isChecked = option == current
                    isClickable = false
                    isFocusable = false
                }
                val title = TextView(ctx).apply {
                    text = label
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
                    setTextColor(ctx.settingsColor(com.google.android.material.R.attr.colorOnSurface))
                    setPadding(ctx.dp(12), 0, ctx.dp(8), 0)
                }
                row.addView(radio, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ))
                row.addView(title, LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ))
                if (!isBuiltin) {
                    val deleteButton = ImageButton(ctx).apply {
                        setImageResource(R.drawable.ic_baseline_delete_24)
                        ImageViewCompat.setImageTintList(
                            this,
                            ColorStateList.valueOf(ctx.settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
                        )
                        if (iconRipple != 0) setBackgroundResource(iconRipple)
                        contentDescription = getString(R.string.symbol_catalog_delete_item, option)
                        setOnClickListener {
                            confirmDeleteCatalog(type, option, dialog)
                        }
                    }
                    row.addView(deleteButton, LinearLayout.LayoutParams(ctx.dp(48), ctx.dp(48)))
                }
                return row
            }
        }

        val builder = MaterialAlertDialogBuilder(ctx)
            .setTitle(catalogTitleRes(type))
            .setAdapter(adapter, null)
            .setNeutralButton(R.string.symbol_catalog_import) { _, _ ->
                dialog?.dismiss()
                pendingImportType = type
                importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (current != UserConfigFiles.SYMBOL_CATALOG_BUILTIN) {
            builder.setPositiveButton(R.string.symbol_catalog_restore_builtin) { _, _ ->
                applySelection(type, UserConfigFiles.SYMBOL_CATALOG_BUILTIN)
            }
        }
        dialog = builder.create()
        val dirPath = UserConfigFiles.symbolCatalogDir(type.subDir)?.absolutePath.orEmpty()
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(24), ctx.dp(12), ctx.dp(24), ctx.dp(8))
        }
        if (dirPath.isNotEmpty()) {
            footer.addView(TextView(ctx).apply {
                text = getString(R.string.symbol_catalog_dir_hint, dirPath)
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                setTextColor(ctx.settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            })
        }
        footer.addView(TextView(ctx).apply {
            text = getString(R.string.symbol_catalog_format_hint)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setTextColor(ctx.settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = ctx.dp(4) })
        val exportActions = WrappingActionRow(ctx).apply {
            startAligned = true
            equalWidth = true
            addView(exportButton(R.string.symbol_catalog_export_template) {
                requestExport(type, UserConfigFiles.SYMBOL_CATALOG_BUILTIN)
            })
            if (current != UserConfigFiles.SYMBOL_CATALOG_BUILTIN) {
                addView(exportButton(R.string.symbol_catalog_export_current) {
                    requestExport(type, current)
                })
            }
        }
        footer.addView(exportActions, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = ctx.dp(8) })
        dialog.listView?.addFooterView(footer, null, false)
        dialog.show()
    }

    private fun exportButton(labelRes: Int, action: () -> Unit) =
        MaterialButton(
            requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            setText(labelRes)
            isAllCaps = false
            minHeight = requireContext().dp(48)
            minimumHeight = requireContext().dp(48)
            setOnClickListener { action() }
        }

    private fun confirmDeleteCatalog(
        type: SymbolCatalogType,
        name: String,
        parentDialog: AlertDialog?
    ) {
        if (name == UserConfigFiles.SYMBOL_CATALOG_BUILTIN) return
        val ctx = requireContext()
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.symbol_catalog_delete_title)
            .setMessage(getString(R.string.symbol_catalog_delete_message, name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ ->
                deleteCatalog(type, name, parentDialog)
            }
            .show()
    }

    private fun deleteCatalog(
        type: SymbolCatalogType,
        name: String,
        parentDialog: AlertDialog?
    ) {
        if (name == UserConfigFiles.SYMBOL_CATALOG_BUILTIN) return
        lifecycleScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val file = UserConfigFiles.symbolCatalogFile(type.subDir, name) ?: return@withContext false
                !file.exists() || file.delete()
            }
            if (deleted) {
                if (SymbolCatalogs.selectedName(type) == name) {
                    applySelection(type, UserConfigFiles.SYMBOL_CATALOG_BUILTIN)
                } else {
                    SymbolCatalogs.invalidate()
                    catalogPreferences[type]?.summary = buildSummary(type)
                }
                runCatching {
                    requireContext().toast(getString(R.string.symbol_catalog_delete_ok, name))
                }
                parentDialog?.dismiss()
                if (isAdded) {
                    showCatalogDialog(type)
                }
            } else {
                runCatching {
                    requireContext().toast(getString(R.string.symbol_catalog_delete_failed, name))
                }
            }
        }
    }

    private fun applySelection(type: SymbolCatalogType, selected: String) {
        AppPrefs.getInstance().symbols.catalogPreference(type).setValue(selected)
        // 换了数据源必须让缓存失效，否则面板还会读旧内容
        SymbolCatalogs.invalidate()
        catalogPreferences[type]?.summary = buildSummary(type)
    }

    // ---- 导入与导出 ----

    private fun importCatalog(type: SymbolCatalogType, uri: Uri) {
        val resolver = appContext.contentResolver
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = runCatching { resolver.queryFileName(uri) }.getOrNull()
                    resolver.openInputStream(uri)?.use {
                        SymbolCatalogs.importDocument(type, displayName, it)
                    } ?: throw IOException("Could not open catalog")
                }
            }
            result.onSuccess { name ->
                applySelection(type, name)
                runCatching {
                    requireContext().toast(getString(R.string.symbol_catalog_import_ok, name))
                }
            }.onFailure {
                Timber.w(it, "Failed to import symbol catalog")
                runCatching {
                    requireContext().toast(getString(R.string.symbol_catalog_import_failed))
                }
            }
        }
    }

    private fun requestExport(type: SymbolCatalogType, selection: String) {
        pendingExportSource = ExportSource(type, selection)
        exportLauncher.launch(
            if (selection == UserConfigFiles.SYMBOL_CATALOG_BUILTIN) {
                "${type.subDir}.json"
            } else {
                selection
            }
        )
    }

    private fun exportCatalog(source: ExportSource, uri: Uri) {
        val resolver = appContext.contentResolver
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    SymbolCatalogs.openDocument(source.type, source.selection).use { input ->
                        val output = resolver.openOutputStream(uri, "wt")
                            ?: throw IOException("Could not open export destination")
                        output.use { input.copyTo(it) }
                    }
                }
            }
            result.onSuccess {
                runCatching {
                    requireContext().toast(R.string.symbol_catalog_export_ok)
                }
            }.onFailure {
                Timber.w(it, "Failed to export symbol catalog")
                runCatching {
                    requireContext().toast(R.string.symbol_catalog_export_failed)
                }
            }
        }
    }

    // ---- 摘要 ----

    private fun buildSummary(type: SymbolCatalogType): String {
        val current = SymbolCatalogs.selectedName(type)
        return if (current == UserConfigFiles.SYMBOL_CATALOG_BUILTIN) {
            getString(R.string.symbol_catalog_summary_builtin)
        } else {
            val exists = UserConfigFiles.symbolCatalogFile(type.subDir, current)?.exists() == true
            if (exists) {
                getString(R.string.symbol_catalog_summary_custom, current)
            } else {
                // 选中的文件已被删除：如实说明，加载时会回退内置
                getString(R.string.symbol_catalog_summary_missing, current)
            }
        }
    }

    private fun catalogPrefKey(type: SymbolCatalogType) = "symbol_catalog_${type.subDir}"

    private fun catalogTitleRes(type: SymbolCatalogType): Int = when (type) {
        SymbolCatalogType.Symbols -> R.string.symbol_catalog_symbols_title
        SymbolCatalogType.Emoji -> R.string.symbol_catalog_emoji_title
        SymbolCatalogType.Kaomoji -> R.string.symbol_catalog_kaomoji_title
    }

    private companion object {
        const val PENDING_IMPORT_TYPE = "pending_symbol_catalog_type"
        const val PENDING_EXPORT_TYPE = "pending_symbol_catalog_export_type"
        const val PENDING_EXPORT_SELECTION = "pending_symbol_catalog_export_selection"
    }
}
