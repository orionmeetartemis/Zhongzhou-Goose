/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.allViews
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.DirectRimeInputTypeOperations.RuntimeSetting
import org.fcitx.fcitx5.android.input.config.SchemaKeyboardBindings
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorUi
import org.fcitx.fcitx5.android.utils.settingsColor
import org.fcitx.fcitx5.android.utils.toast
import splitties.dimensions.dp

internal data class MultiItem(
    val selected: Boolean,
    val id: String,
    val label: String,
    val current: Boolean = false,
    val failed: Boolean = false,
)

/** Preserve the order of unknown groups and the values supplied by the engine. */
internal fun List<RuntimeSetting>.inSchemeDisplayOrder() = sortedBy {
    when (it.id) {
        "input_types" -> 0
        "page_size" -> 1
        "aux_types" -> 2
        "fuzzy_types" -> 3
        else -> 4
    }
}

internal fun RuntimeSetting.withChecked(id: String, checked: Boolean) =
    values.filter { if (it.id == id) checked else it.selected }.map { it.id }

/** Each list belongs to one deployment. Only expansion and scroll survive a new list. */
internal class SchemeSettingsList(
    private val context: Context,
    private val items: List<MultiItem>,
    private val minimum: Int,
    restored: State,
    private val onSelectionChanged: (List<MultiItem>) -> Unit,
    private val onLoad: (String) -> Unit,
    private val onChange: (String, RuntimeSetting, List<String>, Boolean) -> Unit,
    private val onChooseKeyboard: (String) -> Unit,
) {
    data class State(
        val schemas: Set<String> = emptySet(),
        val groups: Set<String> = emptySet(),
        val scroll: Int = 0,
    )

    private val expanded = restored.schemas.intersect(items.filter { it.selected && !it.failed }.map { it.id }).toMutableSet()
    private val openGroups = restored.groups.toMutableSet()
    private val secondary = context.settingsColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
    private val primary = context.settingsColor(androidx.appcompat.R.attr.colorPrimary)
    private val stacked = context.resources.configuration.let { it.screenWidthDp < 360 || it.fontScale > 1.2f }
    private var dialog: AlertDialog? = null
    private var deploying = false
    private val pending = mutableSetOf<Pair<String, String>>()
    private var closed = false
    private val content = column().apply { setPaddingRelative(context.dp(16), context.dp(8), context.dp(16), context.dp(16)) }
    val root = NestedScrollView(context).apply {
        isFillViewport = true
        clipToPadding = false
        addView(content, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            setPadding(0, 0, 0, insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }
    }
    private val cards = items.associate { it.id to SchemeCard(it) }
    private var restoreScroll: Int? = restored.scroll.takeIf { it > 0 }

    fun state() = State(expanded.toSet(), openGroups.toSet(), restoreScroll ?: root.scrollY)

    fun loadExpanded() {
        expanded.forEach(onLoad)
        restorePosition()
    }

    private fun restorePosition() {
        val scroll = restoreScroll ?: return
        if (expanded.any { cards[it]?.loaded == false }) return
        root.doOnLayout {
            root.scrollTo(0, scroll)
            restoreScroll = null
        }
    }

    fun showOptions(id: String, groups: List<RuntimeSetting>?, legacy: Boolean = false) {
        cards.getValue(id).showOptions(groups, legacy)
        restorePosition()
    }

    private fun keyboardName(profile: String?): String = when (profile) {
        null -> context.getString(R.string.rime_keyboard_follow_global)
        UserConfigFiles.DEFAULT_TEXT_KEYBOARD_LAYOUT_PROFILE -> context.getString(R.string.default_)
        else -> profile
    }

    fun showKeyboardChoices(schema: String, profiles: List<String>) {
        if (closed || deploying || dialog != null || schema !in expanded) return
        val selected = SchemaKeyboardBindings.profile(schema)
        val options = listOf(null) + profiles
        val labels = options.map(::keyboardName).toTypedArray()
        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.rime_schema_keyboard)
            .setSingleChoiceItems(labels, options.indexOf(selected)) { choice, index ->
                choice.dismiss()
                if (!closed && !deploying) {
                    SchemaKeyboardBindings.bind(schema, options[index])
                    cards.getValue(schema).refreshKeyboard()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { dialog = null }
            .show()
    }

    fun finishSaving(schema: String, group: String) {
        pending.remove(schema to group)
        cards.getValue(schema).showSaving(group, false)
        if (pending.isEmpty()) cards.values.forEach { it.refreshSelection() }
    }

    fun close() {
        closed = true
        dialog?.dismiss()
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun line() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun label(value: String, size: Float, tint: Int = context.settingsColor(com.google.android.material.R.attr.colorOnSurface)) =
        TextView(context).apply {
            text = value
            textSize = size
            setTextColor(tint)
        }
    private fun arrow() = ImageView(context).apply {
        setImageResource(R.drawable.ic_baseline_expand_more_24)
        imageTintList = ColorStateList.valueOf(secondary)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LayoutParams(context.dp(24), context.dp(24))
    }
    private fun View.clickSurface(action: () -> Unit) {
        val ripple = android.util.TypedValue()
        if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            setBackgroundResource(ripple.resourceId)
        }
        minimumHeight = context.dp(52)
        isFocusable = true
        setOnClickListener { if (isEnabled && !deploying && !closed) action() }
    }
    private fun View.showExpansion(icon: ImageView, open: Boolean) {
        icon.rotation = if (open) 180f else 0f
        ViewCompat.setStateDescription(this, context.getString(
            if (open) R.string.rime_scheme_expanded else R.string.rime_scheme_collapsed
        ))
    }

    private inner class SchemeCard(private val item: MultiItem) {
        private val expandable = item.selected && !item.failed
        private val savingIndicators = mutableMapOf<String, (Boolean) -> Unit>()
        private var keyboardSummary: TextView? = null
        private val check = MaterialCheckBox(context).apply {
            isChecked = item.selected
            contentDescription = item.label
            setOnClickListener { select(isChecked) }
        }
        private val icon = arrow().apply { isVisible = expandable }
        private val body = column().apply { setPaddingRelative(context.dp(if (stacked) 8 else 48), 0, context.dp(4), context.dp(4)) }
        var loaded = false
            private set
        private val title = line().apply {
            addView(column().apply {
                addView(label(item.label, 16f).apply { setTypeface(typeface, Typeface.BOLD) })
                if (item.current) addView(label(context.getString(R.string.rime_schema_current), 13f, primary))
                if (item.failed) addView(label(context.getString(R.string.rime_scheme_deploy_failed), 13f,
                    context.settingsColor(androidx.appcompat.R.attr.colorError)))
            }, LayoutParams(0, WRAP_CONTENT, 1f))
            addView(icon)
            if (expandable) clickSurface {
                if (!expanded.remove(item.id)) {
                    expanded.add(item.id)
                    if (!loaded && body.childCount == 0) onLoad(item.id)
                }
                refresh()
            }
        }

        init {
            val layout = column().apply {
                setPaddingRelative(context.dp(4), 0, context.dp(8), 0)
                addView(line().apply {
                    minimumHeight = context.dp(56)
                    addView(check, LayoutParams(context.dp(48), context.dp(48)))
                    addView(title, LayoutParams(0, WRAP_CONTENT, 1f))
                })
                addView(body)
            }
            val card = EditorUi.card(context, layout)
            if (item.current) card.setCardBackgroundColor(context.settingsColor(com.google.android.material.R.attr.colorSurfaceContainerHigh))
            content.addView(card, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = context.dp(8) })
            refresh()
        }

        private fun select(enabled: Boolean) {
            check.isChecked = item.selected
            if (deploying || pending.isNotEmpty() || closed || enabled == item.selected || (enabled && item.failed)) return
            if (!enabled && !item.failed && items.count { it.selected && !it.failed } <= minimum) {
                context.toast(context.getString(R.string.generic_multiselect_min, minimum))
                return
            }
            if (enabled) expanded.add(item.id) else expanded.remove(item.id)
            check.isChecked = enabled
            deploying = true
            cards.values.forEach { it.refresh() }
            onSelectionChanged(items.map { if (it.id == item.id) it.copy(selected = enabled) else it })
        }

        fun refreshSelection() {
            // A deployment replaces the workspace that all outstanding writes target.
            check.isEnabled = !deploying && !closed && pending.isEmpty() && (item.selected || !item.failed)
        }

        fun refresh() {
            val open = item.id in expanded
            refreshSelection()
            title.isEnabled = !deploying && !closed && expandable
            if (deploying) body.allViews.filter { it.isClickable }.forEach { it.isEnabled = false }
            if (expandable) title.showExpansion(icon, open)
            body.isVisible = open
            if (open && !loaded && body.childCount == 0) {
                body.addView(ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                    contentDescription = context.getString(R.string.rime_scheme_list_loading)
                }, LayoutParams(context.dp(24), context.dp(24)))
            }
        }

        fun showOptions(groups: List<RuntimeSetting>?, legacy: Boolean) {
            savingIndicators.clear()
            body.removeAllViews()
            loaded = true
            keyboardSummary = null
            if (groups == null) {
                body.addView(label(context.getString(R.string.rime_runtime_settings_retry), 14f, primary).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    clickSurface {
                        body.removeAllViews()
                        loaded = false
                        refresh()
                        onLoad(item.id)
                    }
                })
            } else {
                val ordered = groups.inSchemeDisplayOrder()
                val inputType = ordered.firstOrNull { it.id == "input_types" }
                if (inputType != null) addSetting(inputType, legacy)
                val (row, summary) = settingHeader(context.getString(R.string.rime_schema_keyboard), "")
                keyboardSummary = summary
                refreshKeyboard()
                row.addView(arrow())
                row.clickSurface { onChooseKeyboard(item.id) }
                ordered.filterNot { it === inputType }.forEach { addSetting(it, legacy) }
                if (groups.isEmpty()) {
                    body.addView(label(context.getString(R.string.rime_scheme_settings_empty), 14f, secondary))
                }
            }
            refresh()
        }

        fun refreshKeyboard() {
            keyboardSummary?.text = keyboardName(SchemaKeyboardBindings.profile(item.id))
        }

        private fun settingHeader(name: String, summary: String): Pair<LinearLayout, TextView> {
            val header = line()
            val labels = if (stacked) column() else line()
            fun weight() = if (stacked) LayoutParams(MATCH_PARENT, WRAP_CONTENT) else LayoutParams(0, WRAP_CONTENT, 1f)
            labels.addView(label(name, 15f), weight().apply { if (!stacked) marginEnd = context.dp(8) })
            val value = label(summary, 14f, secondary).apply { gravity = if (stacked) Gravity.START else Gravity.END }
            labels.addView(value, weight())
            header.addView(labels, LayoutParams(0, WRAP_CONTENT, 1f))
            header.minimumHeight = context.dp(52)
            body.addView(header)
            return header to value
        }

        private fun addSetting(setting: RuntimeSetting, legacy: Boolean) {
            val selected = setting.values.filter { it.selected }
            val value = when {
                selected.isEmpty() -> context.getString(R.string.none)
                setting.multiple && selected.size > 3 -> context.getString(R.string.rime_settings_selected_count, selected.size)
                else -> selected.joinToString("、") { it.label }
            }
            val summary = if (setting.fixed) context.getString(R.string.rime_setting_fixed_value, value) else value
            val (header, _) = settingHeader(setting.label, summary)
            if (setting.fixed) {
                if (legacy) body.addView(label(context.getString(R.string.rime_input_types_evo_only), 14f, secondary))
                return
            }
            val indicator = arrow()
            header.addView(indicator)
            val options = if (setting.multiple) column() else null
            if (options != null) {
                val key = item.id + "/" + setting.id
                body.addView(options)
                fun expand(open: Boolean) {
                    if (open && options.childCount == 0) addChecks(options, setting)
                    options.isVisible = open
                    header.showExpansion(indicator, open)
                }
                expand(key in openGroups)
                header.clickSurface {
                    if (!openGroups.remove(key)) openGroups.add(key)
                    expand(key in openGroups)
                }
            } else header.clickSurface {
                val current = setting.values.indexOfFirst { it.selected }
                dialog = MaterialAlertDialogBuilder(context)
                    .setTitle(setting.label)
                    .setSingleChoiceItems(setting.values.map { it.label }.toTypedArray(), current) { choice, index ->
                        choice.dismiss()
                        if (current != index) submit(setting, listOf(setting.values[index].id), legacy)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .setOnDismissListener { dialog = null }
                    .show().also { if (current >= 0) it.listView.setSelection(current) }
            }
            val progress = ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                contentDescription = context.getString(R.string.rime_scheme_settings_applying)
                isVisible = false
            }
            header.addView(progress, LayoutParams(context.dp(24), context.dp(24)))
            savingIndicators[setting.id] = { busy ->
                progress.isVisible = busy
                indicator.isVisible = !busy
                header.isEnabled = !busy
                options?.allViews?.filterIsInstance<MaterialCheckBox>()?.forEach { it.isEnabled = !busy }
            }
            if (item.id to setting.id in pending) showSaving(setting.id, true)
        }

        fun showSaving(group: String, busy: Boolean) {
            savingIndicators[group]?.invoke(busy)
        }

        private fun addChecks(options: LinearLayout, setting: RuntimeSetting) {
            val columns = if (context.resources.configuration.screenWidthDp >= 400 && !stacked) 2 else 1
            setting.values.chunked(columns).forEach { values ->
                val row = line()
                for (value in values) {
                    row.addView(MaterialCheckBox(context).apply {
                        text = value.label
                        textSize = 15f
                        minimumHeight = context.dp(52)
                        isChecked = value.selected
                        setOnClickListener {
                            val checked = isChecked
                            isChecked = value.selected
                            submit(setting, setting.withChecked(value.id, checked), legacy = false)
                        }
                    }, LayoutParams(0, WRAP_CONTENT, 1f))
                }
                if (values.size < columns) row.addView(View(context), LayoutParams(0, 0, 1f))
                options.addView(row)
            }
        }

        private fun submit(setting: RuntimeSetting, values: List<String>, legacy: Boolean) {
            if (deploying || closed || !pending.add(item.id to setting.id)) return
            showSaving(setting.id, true)
            if (pending.size == 1) cards.values.forEach { it.refreshSelection() }
            onChange(item.id, setting, values, legacy)
        }
    }
}
