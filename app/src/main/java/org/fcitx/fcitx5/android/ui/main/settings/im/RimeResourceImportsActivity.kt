/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.im

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.widget.AppCompatImageButton
import androidx.appcompat.widget.AppCompatImageView
import androidx.appcompat.widget.PopupMenu
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.MenuItemCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.RimeResourceImports.Action
import org.fcitx.fcitx5.android.data.RimeResourceImports.Asset
import org.fcitx.fcitx5.android.data.RimeResourceImports.Binding
import org.fcitx.fcitx5.android.data.RimeResourceImports.Catalog
import org.fcitx.fcitx5.android.data.RimeResourceImports.Kind
import org.fcitx.fcitx5.android.data.RimeResourceImports.Resource
import org.fcitx.fcitx5.android.data.RimeResourceImports.Scheme
import org.fcitx.fcitx5.android.data.RimeResourceImports.Target
import org.fcitx.fcitx5.android.ui.common.SettingsUiActivity
import org.fcitx.fcitx5.android.ui.main.LogActivity
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorUi
import org.fcitx.fcitx5.android.utils.settingsColor
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Scheme -> declared resource -> imported files. No resource identifiers are built in. */
class RimeResourceImportsActivity : SettingsUiActivity() {
    private val model: RimeResourceImportsViewModel by viewModels()
    private lateinit var progress: LinearProgressIndicator
    private lateinit var status: TextView
    private lateinit var errorActions: LinearLayout
    private val adapter = ResourceAdapter()
    private val expandedSchemes = mutableSetOf<String>()
    private val collapsedResources = mutableSetOf<String>()
    private var expansionInitialized = false
    private var current = RimeResourceImportsViewModel.State()
    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { model.picked(listOfNotNull(it)) }
    private val multiPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { model.picked(it) }

    private enum class Level { MESSAGE, SCHEME, RESOURCE, FILE }
    private data class Row(
        val key: String,
        val level: Level,
        val title: String,
        val summary: String = "",
        val scheme: Scheme? = null,
        val resource: Resource? = null,
        val binding: Binding? = null,
        val expanded: Boolean = false,
        val expandable: Boolean = false,
        val busy: Boolean = false,
        val warning: Boolean = false,
        val missing: Boolean = false,
        val orphanNotice: Boolean = false,
    )

    private fun categoryTitle(kind: Kind): Int = when (kind) {
        Kind.DICTIONARY -> R.string.resource_import_dictionary
        Kind.REWRITE -> R.string.resource_import_rewrite
        Kind.AUXILIARY -> R.string.resource_import_auxiliary
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        expandedSchemes += savedInstanceState?.getStringArrayList("expandedSchemes").orEmpty()
        collapsedResources += savedInstanceState?.getStringArrayList("collapsedResources").orEmpty()
        expansionInitialized = savedInstanceState?.getBoolean("expansionInitialized") == true
        val toolbar = MaterialToolbar(this)
        progress = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        status = label("").apply {
            textSize = 13f
            setPadding(dp(20), dp(8), dp(20), dp(8))
            visibility = View.GONE
        }
        errorActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(16), 0, dp(16), dp(4))
            addView(EditorUi.button(this@RimeResourceImportsActivity, R.string.resource_import_view_logs) {
                openLogs()
            }, LinearLayout.LayoutParams(-2, -2))
            addView(EditorUi.button(this@RimeResourceImportsActivity, R.string.resource_import_retry, tonal = true) {
                model.reload()
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            visibility = View.GONE
        }
        val list = RecyclerView(this).apply {
            id = View.generateViewId()
            layoutManager = LinearLayoutManager(this@RimeResourceImportsActivity)
            adapter = this@RimeResourceImportsActivity.adapter
            clipToPadding = false
            setPadding(0, dp(4), 0, dp(16))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toolbar, LinearLayout.LayoutParams(-1, -2))
            addView(progress, LinearLayout.LayoutParams(-1, -2))
            addView(status, LinearLayout.LayoutParams(-1, -2))
            addView(errorActions, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)
        setSupportActionBar(toolbar)
        supportActionBar?.setTitle(R.string.rime_resource_imports)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationContentDescription(androidx.appcompat.R.string.abc_action_bar_up_description)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.state.collect { current = it; render() }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList("expandedSchemes", ArrayList(expandedSchemes))
        outState.putStringArrayList("collapsedResources", ArrayList(collapsedResources))
        outState.putBoolean("expansionInitialized", expansionInitialized)
        super.onSaveInstanceState(outState)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val libraryTitle = getString(R.string.resource_import_library)
        menu.add(Menu.NONE, MENU_LIBRARY, 0, libraryTitle).apply {
            icon = getDrawable(R.drawable.ic_baseline_library_books_24)?.mutate()?.apply {
                setTint(this@RimeResourceImportsActivity.settingsColor(com.google.android.material.R.attr.colorOnSurface))
            }
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            MenuItemCompat.setContentDescription(this, libraryTitle)
            MenuItemCompat.setTooltipText(this, libraryTitle)
        }
        val addTitle = getString(R.string.resource_import_add)
        menu.add(Menu.NONE, MENU_IMPORT, 200, addTitle).apply {
            icon = getDrawable(R.drawable.ic_resource_import_add)?.mutate()?.apply {
                setTint(this@RimeResourceImportsActivity.settingsColor(com.google.android.material.R.attr.colorOnSurface))
            }
            setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            MenuItemCompat.setContentDescription(this, addTitle)
            MenuItemCompat.setTooltipText(this, addTitle)
        }
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        super.onPrepareOptionsMenu(menu)
        menu.findItem(MENU_LIBRARY)?.isEnabled = !current.busy && current.catalog != null
        menu.findItem(MENU_IMPORT)?.isEnabled = !current.busy &&
            current.catalog?.schemes.orEmpty().any { s -> s.resources.any { it.importable } }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> { onBackPressedDispatcher.onBackPressed(); true }
        MENU_IMPORT -> { chooseScheme(); true }
        MENU_LIBRARY -> { showLibrary(); true }
        else -> super.onOptionsItemSelected(item)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun label(value: CharSequence) = TextView(this).apply {
        text = value
        setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurface))
    }

    private fun openLogs() {
        startActivity(Intent(this, LogActivity::class.java))
    }

    private fun groupKey(scheme: Scheme, resource: Resource) =
        "${scheme.id}/${resource.kind.type}/${resource.symbol}"

    private fun target(scheme: Scheme, resource: Resource): Target {
        val catalog = requireNotNull(current.catalog)
        return Target(catalog.profile, catalog.path, scheme.id, resource.symbol, resource.kind, catalog.revision)
    }

    private fun ownerCount(resource: Resource) = current.catalog?.schemes.orEmpty().count { scheme ->
        scheme.resources.any { it.kind == resource.kind && it.symbol == resource.symbol }
    }

    private fun render() {
        val state = current
        progress.visibility = if (state.busy) View.VISIBLE else View.GONE
        status.text = when {
            state.applying -> getString(R.string.resource_import_applying)
            state.busy -> getString(R.string.resource_import_loading)
            state.error == RimeResourceImportsViewModel.Failure.LOAD -> getString(R.string.resource_import_load_failed)
            state.error == RimeResourceImportsViewModel.Failure.APPLY -> getString(R.string.resource_import_apply_failed)
            else -> ""
        }
        status.visibility = if (status.text.isEmpty()) View.GONE else View.VISIBLE
        status.setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        errorActions.visibility = if (!state.busy && state.error != null) View.VISIBLE else View.GONE
        invalidateOptionsMenu()
        val catalog = state.catalog
        if (catalog == null) {
            adapter.submitList(emptyList())
            return
        }
        val bindings = catalog.manifest.bindings.groupBy { it.kind to it.symbol }
        val assets = catalog.manifest.assets.associateBy { it.kind to it.file }
        val missing = catalog.missingAssets.mapTo(hashSetOf()) { it.kind to it.file }
        val owners = catalog.schemes.flatMap { it.resources }.groupingBy { it.kind to it.symbol }.eachCount()
        fun attached(resource: Resource) = bindings[resource.kind to resource.symbol].orEmpty()
        if (!expansionInitialized) {
            catalog.schemes.firstOrNull { scheme -> scheme.resources.any { attached(it).isNotEmpty() } }
                ?.let { expandedSchemes += it.id }
            expansionInitialized = true
        }
        val rows = buildList {
            if (catalog.orphanedBindings.isNotEmpty()) {
                add(Row("orphans", Level.SCHEME, getString(R.string.resource_import_orphan_section),
                    getString(R.string.resource_import_orphan_summary, catalog.orphanedBindings.size),
                    busy = state.busy, warning = true, orphanNotice = true))
            }
            if (catalog.schemes.isEmpty()) {
                add(Row("empty", Level.MESSAGE, getString(R.string.resource_import_no_schemes)))
            }
            for (scheme in catalog.schemes) {
                val groups = scheme.resources.filter { attached(it).isNotEmpty() }
                val count = groups.sumOf { attached(it).size }
                val expanded = scheme.id in expandedSchemes
                val summary = when {
                    scheme.error.isNotBlank() -> getString(R.string.resource_import_scheme_failed)
                    scheme.resources.isEmpty() -> getString(R.string.resource_import_no_resources)
                    count == 0 -> getString(R.string.resource_import_empty)
                    else -> getString(R.string.resource_import_attachment_count, count)
                }
                add(Row("scheme/${scheme.id}", Level.SCHEME, scheme.name, summary,
                    scheme = scheme, expanded = expanded, expandable = groups.isNotEmpty(),
                    busy = state.busy, warning = scheme.error.isNotBlank()))
                if (!expanded) continue
                for (resource in groups) {
                    val key = groupKey(scheme, resource)
                    val open = key !in collapsedResources
                    val shared = owners[resource.kind to resource.symbol] ?: 1
                    val entries = attached(resource)
                    val subtitle = buildList {
                        add(getString(R.string.resource_import_attachment_count, entries.size))
                        if (shared > 1) add(getString(R.string.resource_import_shared_short, shared))
                        if (resource.warning.isNotBlank()) add(resource.warning)
                    }.joinToString(" · ")
                    add(Row("group/$key", Level.RESOURCE, resource.label, subtitle,
                        scheme, resource, expanded = open, expandable = true,
                        busy = state.busy, warning = resource.warning.isNotBlank()))
                    if (!open) continue
                    entries.forEach { binding ->
                        val asset = assets[binding.kind to binding.file]
                        val absent = (binding.kind to binding.file) in missing
                        val name = asset?.name ?: binding.file
                        val details = buildList {
                            if (name != binding.file) add(binding.file)
                            if (asset?.downloaded == true) add(getString(R.string.resource_import_official_extra))
                            if (absent) add(getString(R.string.resource_import_missing))
                        }.joinToString(" · ")
                        add(Row("file/$key/${binding.file}", Level.FILE, name, details,
                            scheme, resource, binding, busy = state.busy, warning = absent, missing = absent))
                    }
                }
            }
        }
        adapter.submitList(rows)
    }

    private inner class ResourceAdapter : ListAdapter<Row, ResourceHolder>(
        object : DiffUtil.ItemCallback<Row>() {
            override fun areItemsTheSame(oldItem: Row, newItem: Row) = oldItem.key == newItem.key
            override fun areContentsTheSame(oldItem: Row, newItem: Row) = oldItem == newItem
        }
    ) {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = ResourceHolder()
        override fun onBindViewHolder(holder: ResourceHolder, position: Int) = holder.bind(getItem(position))
    }

    /** One reusable, native Material row for all three levels. List changes preserve scroll position. */
    private inner class ResourceHolder : RecyclerView.ViewHolder(LinearLayout(this@RimeResourceImportsActivity)) {
        private val row = itemView as LinearLayout
        private val disclosure = AppCompatImageView(this@RimeResourceImportsActivity)
        private val title = label("")
        private val detail = label("")
        private val names = LinearLayout(this@RimeResourceImportsActivity)
        private val toggle = MaterialSwitch(this@RimeResourceImportsActivity)
        private val action = AppCompatImageButton(this@RimeResourceImportsActivity)
        init {
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER_VERTICAL
            row.layoutParams = RecyclerView.LayoutParams(-1, -2)
            disclosure.imageTintList = ColorStateList.valueOf(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            disclosure.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            names.orientation = LinearLayout.VERTICAL
            names.setPadding(0, dp(10), dp(8), dp(10))
            title.maxLines = 2
            title.ellipsize = TextUtils.TruncateAt.END
            detail.textSize = 12f
            detail.setPadding(0, dp(3), 0, 0)
            detail.maxLines = 4
            detail.ellipsize = TextUtils.TruncateAt.END
            names.addView(title)
            names.addView(detail)
            row.addView(disclosure, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
            row.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(toggle, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
            row.addView(action, LinearLayout.LayoutParams(dp(48), dp(48)))
            action.scaleType = android.widget.ImageView.ScaleType.CENTER
            val ripple = TypedValue()
            if (theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true))
                action.setBackgroundResource(ripple.resourceId)
            action.imageTintList = ColorStateList.valueOf(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }

        fun bind(entry: Row) {
            // Remove listeners before setting recycled controls.
            toggle.setOnCheckedChangeListener(null)
            action.setOnClickListener(null)
            row.setOnClickListener(null)
            names.setOnClickListener(null)
            row.isClickable = false
            row.isFocusable = false
            val level = entry.level
            val indent = when (level) {
                Level.MESSAGE, Level.SCHEME -> 16
                Level.RESOURCE -> 32
                Level.FILE -> 56
            }
            row.setPaddingRelative(dp(indent), 0, dp(8), 0)
            row.minimumHeight = dp(if (level == Level.SCHEME) 64 else 52)
            row.setBackgroundColor(settingsColor(if (level == Level.SCHEME)
                com.google.android.material.R.attr.colorSurfaceContainerLow else com.google.android.material.R.attr.colorSurface))
            title.text = entry.title
            title.textSize = if (level == Level.SCHEME) 17f else if (level == Level.FILE) 15f else 16f
            title.setTypeface(null, if (level == Level.SCHEME || level == Level.RESOURCE) Typeface.BOLD else Typeface.NORMAL)
            detail.text = entry.summary
            detail.visibility = if (entry.summary.isBlank()) View.GONE else View.VISIBLE
            detail.setTextColor(settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
            disclosure.visibility = when {
                entry.expandable -> View.VISIBLE
                level == Level.SCHEME -> View.INVISIBLE
                else -> View.GONE
            }
            if (entry.expandable) {
                disclosure.setImageResource(if (entry.expanded) R.drawable.ic_baseline_expand_more_24
                    else R.drawable.ic_baseline_keyboard_arrow_right_24)
                row.setOnClickListener {
                    if (entry.level == Level.SCHEME) {
                        val id = requireNotNull(entry.scheme).id
                        if (!expandedSchemes.add(id)) expandedSchemes.remove(id)
                    } else {
                        val key = groupKey(requireNotNull(entry.scheme), requireNotNull(entry.resource))
                        if (!collapsedResources.add(key)) collapsedResources.remove(key)
                    }
                    render()
                }
                row.isFocusable = true
            }
            toggle.visibility = View.GONE
            action.visibility = View.GONE
            if (entry.orphanNotice) {
                val description = getString(R.string.resource_import_library)
                action.visibility = View.VISIBLE
                action.setImageResource(R.drawable.ic_baseline_library_books_24)
                action.contentDescription = description
                TooltipCompat.setTooltipText(action, description)
                action.isEnabled = !entry.busy
                if (!entry.busy) {
                    action.setOnClickListener { showLibrary() }
                    row.setOnClickListener { showLibrary() }
                    row.isFocusable = true
                }
            } else if (level == Level.SCHEME && entry.scheme?.error?.isNotBlank() == true) {
                val description = getString(R.string.resource_import_view_logs)
                action.visibility = View.VISIBLE
                action.setImageResource(R.drawable.ic_settings_chevron)
                action.contentDescription = description
                TooltipCompat.setTooltipText(action, description)
                action.isEnabled = true
                action.setOnClickListener { openLogs() }
                row.setOnClickListener { openLogs() }
                row.isFocusable = true
            } else if (level == Level.SCHEME || level == Level.RESOURCE) {
                action.visibility = View.VISIBLE
                action.setImageResource(R.drawable.ic_resource_import_add)
                val description = getString(R.string.resource_import_add)
                action.contentDescription = description
                TooltipCompat.setTooltipText(action, description)
                action.isEnabled = !entry.busy && if (level == Level.SCHEME)
                    entry.scheme?.resources.orEmpty().any { it.importable } else entry.resource?.importable == true
                action.setOnClickListener {
                    val scheme = requireNotNull(entry.scheme)
                    if (level == Level.SCHEME) chooseCategory(scheme) else showImport(scheme, requireNotNull(entry.resource))
                }
            } else if (level == Level.FILE) {
                val binding = requireNotNull(entry.binding)
                val resource = requireNotNull(entry.resource)
                val scheme = requireNotNull(entry.scheme)
                val selected = target(scheme, resource)
                toggle.visibility = View.VISIBLE
                toggle.isChecked = binding.enabled
                toggle.isEnabled = !entry.busy && (binding.enabled || resource.importable && !entry.missing)
                toggle.contentDescription = getString(R.string.resource_import_enabled, entry.title)
                toggle.setOnCheckedChangeListener { _, checked ->
                    if (!current.busy) model.change(selected, if (checked) Action.ENABLE else Action.DISABLE, binding.file)
                }
                action.visibility = View.VISIBLE
                action.setImageResource(R.drawable.ic_baseline_more_horiz_24)
                action.isEnabled = !entry.busy
                action.contentDescription = getString(R.string.resource_import_options)
                TooltipCompat.setTooltipText(action, action.contentDescription)
                action.setOnClickListener { anchor ->
                    if (current.busy) return@setOnClickListener
                    PopupMenu(this@RimeResourceImportsActivity, anchor).apply {
                        menu.add(0, 1, 0, R.string.resource_import_reimport).isEnabled = resource.importable
                        if (binding.enabled && resource.warning.isNotBlank() && resource.importable && !entry.missing)
                            menu.add(0, 3, 1, R.string.resource_import_repair_attachment)
                        menu.add(0, 2, 2, R.string.resource_import_remove_binding)
                        setOnMenuItemClickListener {
                            when (it.itemId) {
                                1 -> launchFile(selected, binding.file)
                                2 -> confirmRemoveBinding(selected, binding, entry.title)
                                3 -> model.change(selected, Action.ENABLE, binding.file)
                            }
                            true
                        }
                        show()
                    }
                }
            }
            action.alpha = if (action.isEnabled) 1f else 0.38f
        }
    }

    private fun showLibrary() {
        if (current.busy) return
        val catalog = current.catalog ?: return
        val bindings = catalog.manifest.bindings.groupBy { it.kind to it.file }
        val assets = catalog.manifest.assets.sortedWith(compareBy<Asset> { it.kind.ordinal }.thenBy { it.name }.thenBy { it.file })
        if (assets.isEmpty()) {
            MaterialAlertDialogBuilder(this).setTitle(R.string.resource_import_library)
                .setMessage(R.string.resource_import_library_empty).setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val names = assets.map { asset ->
            val count = bindings[asset.kind to asset.file].orEmpty().size
            val status = if (asset in catalog.missingAssets) getString(R.string.resource_import_missing)
                else getString(R.string.resource_import_library_usage, count)
            "${asset.name}\n${asset.file} · $status"
        }.toTypedArray()
        MaterialAlertDialogBuilder(this).setTitle(R.string.resource_import_library)
            .setItems(names) { _, index -> showAsset(assets[index]) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showAsset(asset: Asset) {
        if (current.busy) return
        val catalog = current.catalog ?: return
        val bound = catalog.manifest.bindings.filter { it.kind == asset.kind && it.file == asset.file }
        val orphans = catalog.orphanedBindings.filter { it.kind == asset.kind && it.file == asset.file }
        val orphanSymbols = orphans.mapTo(hashSetOf()) { it.symbol }
        val message = buildString {
            append(asset.file)
            if (asset in catalog.missingAssets) append("\n\n").append(getString(R.string.resource_import_missing))
            append("\n\n").append(getString(R.string.resource_import_library_usage, bound.size))
            for (binding in bound) {
                if (binding.symbol in orphanSymbols) {
                    append("\n").append(getString(R.string.resource_import_orphan_label, binding.symbol))
                    continue
                }
                val names = catalog.schemes.flatMap { scheme ->
                    scheme.resources.filter { it.kind == binding.kind && it.symbol == binding.symbol }
                        .map { "${scheme.name} / ${it.label}" }
                }
                append("\n").append(names.joinToString("\n").ifBlank { binding.symbol })
            }
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(asset.name).setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
        when {
            orphans.isNotEmpty() -> dialog.setPositiveButton(R.string.resource_import_detach_orphan) { _, _ ->
                if (orphans.size == 1) confirmOrphanDetach(catalog, asset, orphans.single())
                else MaterialAlertDialogBuilder(this).setTitle(R.string.resource_import_detach_orphan)
                    .setItems(orphans.map { it.symbol }.toTypedArray()) { _, index ->
                        confirmOrphanDetach(catalog, asset, orphans[index])
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
            bound.isEmpty() -> dialog.setPositiveButton(R.string.resource_import_delete) { _, _ ->
                MaterialAlertDialogBuilder(this).setTitle(R.string.resource_import_delete)
                    .setMessage(getString(R.string.resource_import_delete_unused, asset.name))
                    .setPositiveButton(R.string.resource_import_delete) { _, _ ->
                        model.change(Target(catalog.profile, catalog.path, "", "", asset.kind, catalog.revision), Action.DELETE_ASSET, asset.file)
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
        }
        dialog.show()
    }

    private fun confirmOrphanDetach(catalog: Catalog, asset: Asset, binding: Binding) {
        val target = Target(catalog.profile, catalog.path, "", binding.symbol, binding.kind, catalog.revision)
        MaterialAlertDialogBuilder(this).setTitle(R.string.resource_import_detach_orphan)
            .setMessage(getString(if (binding.kind == Kind.AUXILIARY && binding.enabled)
                R.string.resource_import_detach_orphan_auxiliary else R.string.resource_import_detach_orphan_confirm,
                asset.name, binding.symbol))
            .setPositiveButton(R.string.resource_import_detach_orphan) { _, _ ->
                model.change(target, Action.DETACH_ORPHAN, asset.file)
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseScheme() {
        if (current.busy) return
        val schemes = current.catalog?.schemes.orEmpty().filter { s -> s.resources.any { it.importable } }
        if (schemes.size == 1) { chooseCategory(schemes.first()); return }
        if (schemes.isEmpty()) return
        MaterialAlertDialogBuilder(this).setTitle(R.string.resource_import_choose_scheme)
            .setItems(schemes.map { it.name }.toTypedArray()) { _, index -> chooseCategory(schemes[index]) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseCategory(scheme: Scheme) {
        if (current.busy) return
        val categories = Kind.entries.filter { kind -> scheme.resources.any { it.kind == kind } }
        if (categories.isEmpty()) return
        MaterialAlertDialogBuilder(this).setTitle(scheme.name)
            .setItems(categories.map { getString(categoryTitle(it)) }.toTypedArray()) { _, index ->
                chooseResource(scheme, scheme.resources.filter { it.kind == categories[index] })
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun chooseResource(scheme: Scheme, resources: List<Resource>) {
        if (resources.size == 1) { showImport(scheme, resources.first()); return }
        MaterialAlertDialogBuilder(this).setTitle(R.string.resource_import_choose_resource)
            .setItems(resources.map { if (it.label == it.symbol) it.label else "${it.label}  (${it.symbol})" }.toTypedArray()) {
                _, index -> showImport(scheme, resources[index])
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun showImport(scheme: Scheme, resource: Resource) {
        if (current.busy) return
        if (!resource.importable) {
            MaterialAlertDialogBuilder(this).setTitle(resource.label).setMessage(resource.reason)
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val format = when (resource.kind) {
            Kind.DICTIONARY -> R.string.resource_import_dictionary_format
            Kind.REWRITE -> R.string.resource_import_rewrite_format
            Kind.AUXILIARY -> R.string.resource_import_auxiliary_format
        }
        val message = buildString {
            append(getString(format))
            append("\n\n").append(getString(R.string.resource_import_filename_rule))
            if (resource.kind != Kind.AUXILIARY)
                append("\n\n").append(getString(R.string.resource_import_batch_hint))
            val count = ownerCount(resource)
            if (count > 1) append("\n\n").append(getString(R.string.resource_import_shared, count))
        }
        expandedSchemes += scheme.id
        collapsedResources -= groupKey(scheme, resource)
        val selection = target(scheme, resource)
        val catalog = current.catalog
        val available = catalog?.manifest?.assets.orEmpty().filter {
            it.kind == resource.kind && it !in catalog?.missingAssets.orEmpty()
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(resource.label)
            .setMessage(message)
            .setPositiveButton(R.string.resource_import_file) { _, _ -> launchFile(selection) }
            .setNegativeButton(android.R.string.cancel, null)
        if (available.isNotEmpty()) dialog.setNeutralButton(R.string.resource_import_existing) { _, _ ->
            MaterialAlertDialogBuilder(this).setTitle(R.string.resource_import_existing)
                .setItems(available.map { "${it.name}\n${it.file}" }.toTypedArray()) { _, index ->
                    model.change(selection, Action.ATTACH, available[index].file)
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        dialog.show()
    }

    private fun launchFile(target: Target, replacement: String? = null) {
        if (current.busy) return
        model.chooseFile(target, replacement)
        if (target.kind == Kind.AUXILIARY || replacement != null) picker.launch(arrayOf("*/*"))
        else multiPicker.launch(arrayOf("*/*"))
    }

    private fun confirmRemoveBinding(target: Target, binding: Binding, name: String) {
        MaterialAlertDialogBuilder(this).setTitle(R.string.resource_import_remove_binding)
            .setMessage(buildString {
                append(getString(R.string.resource_import_remove_binding_confirm, name))
                val count = current.catalog?.schemes.orEmpty().count { scheme ->
                    scheme.resources.any { it.kind == binding.kind && it.symbol == binding.symbol }
                }
                if (count > 1) append("\n\n").append(getString(R.string.resource_import_shared, count))
            })
            .setPositiveButton(R.string.resource_import_remove_binding) { _, _ ->
                model.change(target, Action.DELETE, binding.file)
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }
    private companion object {
        const val MENU_LIBRARY = 0x524901
        const val MENU_IMPORT = 0x524902
    }
}
