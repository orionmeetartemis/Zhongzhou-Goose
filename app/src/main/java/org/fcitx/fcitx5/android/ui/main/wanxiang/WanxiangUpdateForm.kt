/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.wanxiang

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textview.MaterialTextView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.WanxiangProtection
import org.fcitx.fcitx5.android.ui.common.MaterialSpinner
import org.fcitx.fcitx5.android.ui.common.OperationStatusView
import org.fcitx.fcitx5.android.ui.common.WrappingActionRow
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorUi
import org.fcitx.fcitx5.android.utils.settingsColor

/** Options scroll independently; the current operation stays within reach. */
internal class WanxiangUpdateForm(context: Context, initial: WanxiangSelection) : LinearLayout(context) {
    val content = column().apply { setPadding(dp(16), dp(8), dp(16), dp(8)) }
    val scroll = ScrollView(context).apply { isFillViewport = true; addView(content) }
    val target = text(R.string.wanxiang_loading_directory).apply { setTextIsSelectable(true) }
    private val profile = text(R.string.wanxiang_loading_directory, title = true).apply { textSize = 14f }
    val status = OperationStatusView(context)
    val update = MaterialButton(context).apply {
        setText(R.string.wanxiang_start)
        isAllCaps = false
        minHeight = dp(48)
        minimumHeight = dp(48)
    }
    val cancel: MaterialButton = EditorUi.button(context, android.R.string.cancel, tonal = true) {}
    val retryDirectory = EditorUi.button(context, R.string.wanxiang_retry_directory, tonal = true) {}
    private val footer = column().apply { setPadding(dp(16), dp(4), dp(16), dp(8)) }
    private val controls = box()
    private val actions = WrappingActionRow(context).apply { addView(update); addView(cancel); addView(retryDirectory) }
    private val pathBody = column().apply {
        addView(target)
        addView(text(R.string.wanxiang_directory_hint), gap())
    }
    private val directoryToggle = settingRow(R.string.wanxiang_show_directory) { showPath(!pathExpanded) }
    var pathExpanded = false
        private set
    private val scheme: MaterialSpinner
    private val scope: MaterialSpinner
    private val scopeRow: View
    private val auxiliary: MaterialSpinner
    private val auxiliaryRow: View
    private val channel: MaterialSpinner
    private val channelRow: View
    private val source: MaterialSpinner
    private val sourceRow: View
    private val channelHint = text(R.string.wanxiang_channel_hint)
    private val scopeHint = text(R.string.wanxiang_scope_all_hint)
    private val extrasSection = column()
    private val extrasHint = text(R.string.wanxiang_extra_hint)
    private val evoComponents = linkedMapOf(
        WanxiangPackage.Kind.SCHEME to R.string.wanxiang_scope_scheme,
        WanxiangPackage.Kind.DICTIONARY to R.string.wanxiang_scope_dictionary,
        WanxiangPackage.Kind.MODEL to R.string.wanxiang_evo_component_model,
    ).mapValues { (kind, label) -> MaterialCheckBox(context).apply {
        setText(label)
        minimumHeight = dp(48)
        isChecked = if (initial.scheme == WanxiangSelection.Scheme.EVO) kind in initial.selectedEvoComponents()
            else kind in WanxiangSelection.DEFAULT_EVO_COMPONENTS
    } }
    private val evoOptions = WrappingActionRow(context).apply {
        gravity = Gravity.START
        evoComponents.values.forEach { addView(it) }
    }
    var onSelectionChanged: (WanxiangSelection) -> Unit = {}
    var onProtection: () -> Unit = {}
    var onGithubProxy: () -> Unit = {}
    var onToken: () -> Unit = {}
    var onGithubCheck: () -> Unit = {}
    var onExtra: () -> Unit = {}
    private var protection = initial.protection
    private var githubProxyPrefix = initial.githubProxyPrefix
    private var extras = initial.extraDictionaries
    private val autoMountExtras = MaterialSwitch(context).apply {
        setText(R.string.wanxiang_extra_auto_mount)
        isChecked = initial.autoMountExtras ?: true
        minimumHeight = dp(48)
        setPaddingRelative(dp(2), 0, dp(2), 0)
    }
    private val protectionButton = EditorUi.button(context, R.string.wanxiang_protection_edit, tonal = true) { onProtection() }
    private val proxyButton = EditorUi.button(context, R.string.wanxiang_github_proxy, tonal = true) { onGithubProxy() }
    private val proxySummary = text(R.string.wanxiang_proxy_direct).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        if (githubProxyPrefix.isNotEmpty()) text = githubProxyPrefix
    }
    private val tokenButton = EditorUi.button(context, R.string.wanxiang_token, tonal = true) { onToken() }
    private val checkButton = EditorUi.button(context, R.string.wanxiang_github_check, tonal = true) { onGithubCheck() }
    private val extraButton = EditorUi.button(context, R.string.wanxiang_extra_choose, tonal = true) { onExtra() }
    private val extraSummary = text(R.string.wanxiang_extra_selected)
    private val tokenSummary = text(R.string.wanxiang_token_unset)
    private var busy = false
    private var targetAvailable = false
    private var compact = false

    init {
        orientation = VERTICAL
        addView(scroll, LayoutParams(-1, 0, 1f))
        addView(footer, LayoutParams(-1, -2))
        // The target is visible even while its long filesystem path is collapsed.
        content.addView(column().apply {
            addView(LinearLayout(context).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(profile, LayoutParams(0, -2, 1f))
                addView(directoryToggle, LayoutParams(-2, -2))
            })
            addView(pathBody, LayoutParams(-1, -2))
        }, block(8))
        showPath(false)

        fun field(label: Int, items: Int, selected: Int): Pair<MaterialSpinner, View> {
            val row = column()
            val caption = text(label)
            val spinner = MaterialSpinner(context).apply {
                id = View.generateViewId()
                contentDescription = context.getString(label)
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, resources.getStringArray(items))
                setSelection(selected)
            }
            caption.labelFor = spinner.id
            row.addView(caption)
            row.addView(spinner, gap())
            controls.addView(row, block())
            return spinner to row
        }
        scheme = field(R.string.wanxiang_scheme, R.array.wanxiang_schemes, initial.scheme.ordinal).first
        val legacyScope = field(R.string.wanxiang_scope, R.array.wanxiang_scopes, initial.scope.ordinal)
        scope = legacyScope.first
        scopeRow = legacyScope.second
        controls.addView(scopeHint, gap())
        controls.addView(evoOptions, LayoutParams(-1, -2))
        val aux = field(R.string.wanxiang_auxiliary, R.array.wanxiang_auxiliaries,
            WanxiangSelection.auxiliaryCodes.indexOf(initial.auxiliary).coerceAtLeast(0))
        auxiliary = aux.first
        auxiliaryRow = aux.second
        val release = field(R.string.wanxiang_channel, R.array.wanxiang_channels, initial.channel.ordinal)
        channel = release.first
        channelRow = release.second
        val download = field(R.string.wanxiang_source, R.array.wanxiang_sources, initial.source.ordinal)
        source = download.first
        sourceRow = download.second
        controls.addView(channelHint, block())
        extrasSection.addView(rule())
        extraSummary.text = context.getString(R.string.wanxiang_extra_selected, extras.size)
        extrasSection.addView(LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(column().apply {
                addView(text(R.string.wanxiang_extra, title = true))
                addView(extraSummary)
            }, LayoutParams(0, -2, 1f))
            addView(extraButton, LayoutParams(-2, -2))
        })
        extrasSection.addView(autoMountExtras, LayoutParams(-1, -2))
        extrasSection.addView(extrasHint, gap())
        controls.addView(extrasSection)
        content.addView(EditorUi.card(context, controls), block())

        // Less frequently used controls share one compact card.
        content.addView(EditorUi.card(context, box().apply {
            addView(disclosure(R.string.wanxiang_protection, column().apply {
                addView(text(R.string.wanxiang_protection_hint))
                addView(WrappingActionRow(context).apply { addView(protectionButton) }, gap())
            }))
            addView(rule())
            addView(disclosure(R.string.wanxiang_network_options, column().apply {
                addView(proxySummary)
                addView(text(R.string.wanxiang_proxy_hint), gap())
                addView(WrappingActionRow(context).apply { addView(proxyButton) }, block())
                addView(rule())
                addView(tokenSummary)
                addView(text(R.string.wanxiang_token_hint), gap())
                addView(WrappingActionRow(context).apply { addView(tokenButton); addView(checkButton) }, gap())
            }))
        }), block())
        content.addView(text(R.string.wanxiang_preserve_hint), block(4))
        footer.addView(status, block(4))
        footer.addView(actions, LayoutParams(-1, -2))
        val selectionListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                refreshControls()
                onSelectionChanged(selection())
            }
        }
        listOf(scope, scheme, auxiliary, channel, source).forEach { it.onItemSelectedListener = selectionListener }
        evoComponents.values.forEach { checkbox ->
            checkbox.setOnCheckedChangeListener { _, _ ->
                refreshControls()
                onSelectionChanged(selection())
            }
        }
        autoMountExtras.setOnCheckedChangeListener { _, _ -> onSelectionChanged(selection()) }
        setBusy(false, canUpdate = false)
    }

    fun setTarget(value: WanxiangTarget?, waiting: Boolean) {
        val fallback = if (waiting) R.string.wanxiang_waiting_directory else R.string.wanxiang_loading_directory
        target.text = value?.let { "${it.profile}\n${it.path}" } ?: context.getString(fallback)
        profile.text = value?.let { context.getString(R.string.wanxiang_current_target, it.profile) }
            ?: context.getString(if (waiting) R.string.wanxiang_preparing else R.string.wanxiang_loading_directory)
    }

    fun showPath(expanded: Boolean) {
        pathExpanded = expanded
        pathBody.visibility = if (expanded) VISIBLE else GONE
        directoryToggle.setIconResource(if (expanded) R.drawable.ic_baseline_expand_less_24 else R.drawable.ic_baseline_expand_more_24)
        ViewCompat.setStateDescription(directoryToggle, context.getString(if (expanded) R.string.wanxiang_expanded else R.string.wanxiang_collapsed))
    }

    private val edition get() = WanxiangSelection.Scheme.entries[scheme.selectedItemPosition]
    private val selectedScope get() = WanxiangSelection.Scope.entries[scope.selectedItemPosition]
    private val isEvo get() = edition == WanxiangSelection.Scheme.EVO

    fun selection() = WanxiangSelection(
        scheme = edition,
        auxiliary = WanxiangSelection.auxiliaryCodes[auxiliary.selectedItemPosition],
        channel = WanxiangSelection.Channel.entries[channel.selectedItemPosition],
        source = WanxiangSelection.Source.entries[source.selectedItemPosition],
        scope = selectedScope,
        protection = protection,
        githubProxyPrefix = githubProxyPrefix,
        extraDictionaries = extras,
        autoMountExtras = autoMountExtras.isChecked.takeIf { isEvo },
        evoComponents = if (isEvo) evoComponents.filterValues { it.isChecked }.keys.toList() else null
    )
    fun protectionText() = protection
    fun setProtection(value: String) {
        WanxiangProtection(value)
        protection = value
        onSelectionChanged(selection())
    }
    fun setProxyPrefix(prefix: String) {
        githubProxyPrefix = prefix
        proxySummary.text = prefix.ifEmpty { context.getString(R.string.wanxiang_proxy_direct) }
        onSelectionChanged(selection())
    }
    fun setExtras(ids: List<String>) {
        extras = ids
        extraSummary.text = context.getString(R.string.wanxiang_extra_selected, ids.size)
        refreshControls()
        onSelectionChanged(selection())
    }
    fun setTokenConfigured(value: Boolean) { tokenSummary.setText(if (value) R.string.wanxiang_token_set else R.string.wanxiang_token_unset) }

    fun setBusy(value: Boolean, canUpdate: Boolean, canCancel: Boolean = true) {
        busy = value
        targetAvailable = canUpdate
        refreshControls()
        cancel.visibility = if (value) View.VISIBLE else View.GONE
        cancel.isEnabled = value && canCancel
        retryDirectory.visibility = if (!value && !canUpdate) View.VISIBLE else View.GONE
        retryDirectory.isEnabled = !value
        val fullWidth = cancel.visibility == GONE && retryDirectory.visibility == GONE
        val width = if (fullWidth) LayoutParams.MATCH_PARENT else LayoutParams.WRAP_CONTENT
        if (update.layoutParams.width != width) update.layoutParams = ViewGroup.MarginLayoutParams(width, LayoutParams.WRAP_CONTENT)
    }

    private fun refreshControls() {
        val extraOnly = selectedScope == WanxiangSelection.Scope.EXTRA
        val modelOnly = selectedScope == WanxiangSelection.Scope.MODEL
        scopeRow.isVisible = !isEvo
        evoOptions.isVisible = isEvo
        channelRow.isVisible = !isEvo && selectedScope in setOf(WanxiangSelection.Scope.ALL, WanxiangSelection.Scope.SCHEME)
        channelHint.isVisible = channelRow.isVisible
        sourceRow.isVisible = !isEvo && !extraOnly
        auxiliaryRow.isVisible = edition == WanxiangSelection.Scheme.PRO && !modelOnly && !extraOnly
        scopeHint.setText(if (isEvo) R.string.wanxiang_evo_components_hint else when (selectedScope) {
            WanxiangSelection.Scope.ALL -> R.string.wanxiang_scope_all_hint
            WanxiangSelection.Scope.SCHEME -> R.string.wanxiang_scope_scheme_hint
            WanxiangSelection.Scope.DICTIONARY -> R.string.wanxiang_scope_dictionary_hint
            WanxiangSelection.Scope.MODEL -> R.string.wanxiang_scope_model_hint
            WanxiangSelection.Scope.EXTRA -> R.string.wanxiang_scope_extra_hint
        })
        extrasSection.isVisible = isEvo || (!modelOnly && selectedScope != WanxiangSelection.Scope.SCHEME)
        extrasHint.setText(if (isEvo) R.string.wanxiang_extra_hint else R.string.wanxiang_extra_legacy_hint)
        autoMountExtras.isVisible = isEvo
        evoComponents.values.forEach { it.isEnabled = !busy }
        listOf(scope, scheme, auxiliary, channel, source, autoMountExtras, protectionButton, proxyButton, tokenButton,
            checkButton, extraButton).forEach { it.isEnabled = !busy }
        val hasPackages = if (isEvo) evoComponents.values.any { it.isChecked } else !extraOnly
        update.isEnabled = !busy && targetAvailable && (hasPackages || extras.isNotEmpty())
    }

    /** Very short windows retain all actions by scrolling them with the form. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        footer.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val short = MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED &&
            MeasureSpec.getSize(heightMeasureSpec) < maxOf(dp(420), footer.measuredHeight + dp(160))
        if (short != compact) {
            compact = short
            (footer.parent as ViewGroup).removeView(footer)
            if (short) content.addView(footer, LayoutParams(-1, -2)) else addView(footer, LayoutParams(-1, -2))
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun settingRow(label: Int, action: () -> Unit) = EditorUi.button(context, label, action = action).apply {
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setSingleLine(false)
        insetTop = 0
        insetBottom = 0
        setPaddingRelative(dp(12), dp(8), dp(12), dp(8))
        setIconResource(R.drawable.ic_baseline_expand_more_24)
        iconGravity = MaterialButton.ICON_GRAVITY_END
        iconSize = dp(20)
    }

    private fun disclosure(label: Int, body: View): View = column().apply {
        val toggle = settingRow(label) {}.apply {
            setOnClickListener {
                body.isVisible = !body.isVisible
                setIconResource(if (body.isVisible) R.drawable.ic_baseline_expand_less_24 else R.drawable.ic_baseline_expand_more_24)
                ViewCompat.setStateDescription(this, context.getString(if (body.isVisible) R.string.wanxiang_expanded else R.string.wanxiang_collapsed))
            }
        }
        ViewCompat.setStateDescription(toggle, context.getString(R.string.wanxiang_collapsed))
        body.visibility = View.GONE
        addView(toggle, LayoutParams(-1, -2))
        addView(body, gap())
    }
    private fun rule() = View(context).apply {
        setBackgroundColor(context.settingsColor(com.google.android.material.R.attr.colorOutlineVariant))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        layoutParams = LayoutParams(-1, dp(1))
    }
    private fun column() = LinearLayout(context).apply { orientation = VERTICAL }
    private fun box() = column().apply { setPadding(dp(12), dp(8), dp(12), dp(8)) }
    private fun text(label: Int, title: Boolean = false): TextView = MaterialTextView(context).apply {
        setText(label)
        setTextAppearance(if (title) com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
            else com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        setTextColor(context.settingsColor(if (title) com.google.android.material.R.attr.colorOnSurface else com.google.android.material.R.attr.colorOnSurfaceVariant))
    }
    private fun gap() = LayoutParams(-1, -2).apply { topMargin = dp(4) }
    private fun block(bottom: Int = 8) = LayoutParams(-1, -2).apply { bottomMargin = dp(bottom) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
