/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.input.keyboard.AuxBarT9Config
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.AuxBarT9SymbolsDialog
import org.fcitx.fcitx5.android.ui.main.settings.behavior.dialog.KeyColorEditor
import org.fcitx.fcitx5.android.utils.settingsColor
import org.fcitx.fcitx5.android.ui.common.MaterialSpinner
import org.fcitx.fcitx5.android.ui.common.SettingsSlider
import splitties.dimensions.dp

/** Inline editor for the layout-owned auxiliary selection bar. */
internal class AuxBarInlineInspector(context: Context) : LinearLayout(context) {
    var onChange: (AuxBarConfig?) -> Unit = {}
    var onT9ConfigChange: (AuxBarT9Config) -> Unit = {}
    var onEditColor: (Int, String, Int?, String?, Int, (Int?, String?) -> Unit) -> Unit =
        { _, _, _, _, _, _ -> }
    var onDone: () -> Unit = {}
    var onCancel: () -> Unit = {}

    private val title = TextView(context).apply {
        setText(R.string.layout_editor_aux_bar_properties)
        setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
        setPadding(0, context.dp(12), 0, context.dp(6))
    }
    private val position = MaterialSpinner(context, cornerRadiusDp = 12).apply {
        tag = "inline_aux_bar_position"
    }
    private val filter = MaterialSpinner(context, cornerRadiusDp = 12).apply {
        tag = "inline_aux_bar_filter"
    }
    private val size = SettingsSlider(context).apply {
        max = 90
        tag = "inline_aux_bar_size"
    }
    private val sizeValue = TextView(context)
    private val minHalfSteps = (AuxBarConfig.MIN_TAB_VISIBLE_COUNT * 2).toInt()
    private val count = SettingsSlider(context).apply {
        max = (AuxBarConfig.MAX_TAB_VISIBLE_COUNT * 2).toInt() - minHalfSteps
        tag = "inline_aux_bar_count"
    }
    private val countValue = TextView(context)
    private val sizeRow = sliderRow(R.string.text_keyboard_layout_aux_bar_size_percent, size, sizeValue)
    private val countRow = sliderRow(R.string.text_keyboard_layout_aux_bar_tab_count, count, countValue)
    private val t9 = MaterialSwitch(context).apply {
        text = context.getString(R.string.text_keyboard_layout_aux_bar_pin_last_key)
        minHeight = context.dp(48)
        tag = "inline_aux_bar_t9"
    }
    private var bound: AuxBarConfig? = null
    private var boundT9: AuxBarT9Config? = null
    private var symbolsSelected = false
    private val symbols = TextInputEditText(context).apply {
        tag = "inline_aux_bar_symbols"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        gravity = Gravity.TOP or Gravity.START
        minLines = 4
        maxLines = 9
        setHorizontallyScrolling(false)
        contentDescription = context.getString(R.string.text_keyboard_layout_aux_bar_t9_symbols_title)
    }
    private val colorRows = LinearLayout(context).apply { orientation = VERTICAL }
    private val symbolsEditor = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(TextView(context).apply {
            setText(R.string.text_keyboard_layout_aux_bar_t9_symbols_hint)
            setTextColor(context.settingsColor(android.R.attr.textColorSecondary))
            textSize = 12f
            setPadding(0, context.dp(4), 0, context.dp(4))
        })
        addView(TextInputLayout(context).apply {
            hint = context.getString(R.string.text_keyboard_layout_aux_bar_t9_symbols_title)
            addView(symbols, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        })
        addView(EditorUi.card(context, colorRows), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = context.dp(12)
        })
    }
    private val barActions = LinearLayout(context).apply {
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        addView(EditorUi.button(context, R.string.layout_editor_discard) { onCancel() })
        addView(EditorUi.button(context, R.string.layout_editor_done, tonal = true) { onDone() })
    }

    companion object {
        val positions = listOf(
            R.string.text_keyboard_layout_aux_bar_none to null,
            R.string.text_keyboard_layout_aux_bar_left to AuxBarPosition.Left,
            R.string.text_keyboard_layout_aux_bar_right to AuxBarPosition.Right,
            R.string.text_keyboard_layout_aux_bar_top to AuxBarPosition.Top,
            R.string.text_keyboard_layout_aux_bar_bottom to AuxBarPosition.Bottom,
            R.string.text_keyboard_layout_aux_bar_above_preedit to AuxBarPosition.AbovePreedit,
        )
        val filters = listOf(
            R.string.text_keyboard_layout_candidate_filter_pinyin to CandidateFilterMode.PINYIN,
            R.string.text_keyboard_layout_candidate_filter_stroke to CandidateFilterMode.STROKE,
        )
    }

    init {
        orientation = VERTICAL
        val pad = context.dp(12)
        setPadding(pad, 0, pad, pad)
        addView(title)
        addLabeledSpinner(R.string.text_keyboard_layout_aux_bar_position, position)
        addLabeledSpinner(R.string.text_keyboard_layout_candidate_filter_mode, filter)
        addView(sizeRow)
        addView(countRow)
        addView(t9)
        addView(symbolsEditor)
        addView(barActions)

        position.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
            positions.map { context.getString(it.first) })
        filter.adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item,
            filters.map { context.getString(it.first) })
        position.onItemSelectedListener = SimpleSelectionListener {
            val next = positions[position.selectedItemPosition].second
            update { config -> next?.let { config.copy(position = it) } }
        }
        filter.onItemSelectedListener = SimpleSelectionListener {
            update { it.copy(filterMode = filters[filter.selectedItemPosition].second) }
        }
        size.setOnSeekBarChangeListener(object : SettingsSlider.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SettingsSlider, progress: Int, fromUser: Boolean) {
                sizeValue.text = context.getString(R.string.layout_editor_aux_bar_percent_value, progress + 5)
                if (fromUser) update { it.copy(sizePercent = (progress + 5).toFloat()) }
            }
            override fun onStartTrackingTouch(seekBar: SettingsSlider) = Unit
            override fun onStopTrackingTouch(seekBar: SettingsSlider) = Unit
        })
        count.setOnSeekBarChangeListener(object : SettingsSlider.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SettingsSlider, progress: Int, fromUser: Boolean) {
                val visibleCount = (progress + minHalfSteps) / 2f
                countValue.text = context.getString(R.string.text_keyboard_layout_aux_bar_tab_count_value, visibleCount)
                if (fromUser) update { it.copy(tabVisibleCount = visibleCount) }
            }
            override fun onStartTrackingTouch(seekBar: SettingsSlider) = Unit
            override fun onStopTrackingTouch(seekBar: SettingsSlider) = Unit
        })
        t9.setOnCheckedChangeListener { _, checked -> update { it.copy(pinLastKey = checked) } }
        symbols.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val current = boundT9 ?: return
                val next = current.copy(symbols = AuxBarT9Config.parseSymbols(s?.toString().orEmpty()))
                if (next == current) return
                boundT9 = next
                onT9ConfigChange(next)
            }
        })
        visibility = View.GONE
    }

    fun bind(
        config: AuxBarConfig,
        t9Config: AuxBarT9Config,
        keySelected: Boolean,
        symbolsSelected: Boolean,
    ) {
        bound = null
        boundT9 = null
        position.setSelection(positions.indexOfFirst { it.second == config.position })
        filter.setSelection(filters.indexOfFirst { it.second == config.filterMode })
        size.progress = config.sizePercent.toInt().coerceIn(5, 95) - 5
        sizeValue.text = context.getString(R.string.layout_editor_aux_bar_percent_value, size.progress + 5)
        val visibleCount = AuxBarConfig.normalizeTabVisibleCount(config.tabVisibleCount)
        count.progress = (visibleCount * 2).toInt() - minHalfSteps
        countValue.text = context.getString(R.string.text_keyboard_layout_aux_bar_tab_count_value, visibleCount)
        t9.isChecked = config.pinLastKey
        barActions.visibility = if (keySelected) View.GONE else View.VISIBLE
        symbols.setText(t9Config.symbols.joinToString("\n"))
        boundT9 = t9Config
        renderColorRows(t9Config)
        this.symbolsSelected = symbolsSelected
        bound = config
        updateEnabledState(config)
    }

    fun clear() {
        bound = null
        boundT9 = null
        symbolsSelected = false
        visibility = View.GONE
    }

    private fun update(change: (AuxBarConfig) -> AuxBarConfig?) {
        val old = bound ?: return
        val next = change(old)
        if (next == old) return
        bound = next
        next?.let(::updateEnabledState)
        onChange(next)
    }

    private fun updateEnabledState(config: AuxBarConfig) {
        val vertical = config.position == AuxBarPosition.Left || config.position == AuxBarPosition.Right
        size.isEnabled = config.position != AuxBarPosition.AbovePreedit
        sizeRow.alpha = if (size.isEnabled) 1f else 0.5f
        val showCount = vertical && (config.filterMode == CandidateFilterMode.PINYIN || config.pinLastKey)
        countRow.visibility = if (showCount) View.VISIBLE else View.GONE
        t9.isEnabled = vertical
        t9.alpha = if (vertical) 1f else 0.5f
        symbolsEditor.visibility = if (vertical && config.pinLastKey && symbolsSelected) View.VISIBLE else View.GONE
    }

    private fun renderColorRows(config: AuxBarT9Config) {
        colorRows.removeAllViews()
        val theme = ThemeManager.activeTheme
        addColorRow(
            R.string.text_keyboard_layout_key_text_color, "aux_t9_text",
            config.textColor, config.textColorRef, theme.keyTextColor, AuxBarT9SymbolsDialog.TEXT_BUTTON_TAG
        ) { current, color, reference -> current.copy(textColor = color, textColorRef = reference) }
        addColorRow(
            R.string.text_keyboard_layout_key_background_color, "aux_t9_background",
            config.backgroundColor, config.backgroundColorRef, theme.keyBackgroundColor,
            AuxBarT9SymbolsDialog.BACKGROUND_BUTTON_TAG
        ) { current, color, reference -> current.copy(backgroundColor = color, backgroundColorRef = reference) }
        addColorRow(
            R.string.text_keyboard_layout_key_shadow_color, "aux_t9_shadow",
            config.shadowColor, config.shadowColorRef, theme.keyShadowColor, AuxBarT9SymbolsDialog.SHADOW_BUTTON_TAG
        ) { current, color, reference -> current.copy(shadowColor = color, shadowColorRef = reference) }
    }

    private fun addColorRow(
        title: Int,
        fieldName: String,
        color: Int?,
        reference: String?,
        fallback: Int,
        tag: String,
        update: (AuxBarT9Config, Int?, String?) -> AuxBarT9Config,
    ) {
        val applyColor: (Int?, String?) -> Unit = { nextColor, nextReference ->
            val current = boundT9
            if (current != null) {
                val next = update(current, nextColor, nextReference)
                if (next != current) {
                    boundT9 = next
                    onT9ConfigChange(next)
                    renderColorRows(next)
                }
            }
        }
        colorRows.addView(KeyColorEditor.createRow(context, title, color, reference, fallback) {
            onEditColor(title, fieldName, color, reference, fallback, applyColor)
        }.apply { this.tag = tag }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun sliderRow(res: Int, slider: SettingsSlider, value: TextView) = LinearLayout(context).apply {
        orientation = VERTICAL
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { setText(res) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(value)
        })
        slider.contentDescription = context.getString(res)
        addView(slider)
    }

    private fun addLabeledSpinner(res: Int, spinner: MaterialSpinner) {
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { setText(res) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            spinner.contentDescription = context.getString(res)
            addView(spinner, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1.35f))
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = context.dp(8) })
    }

    private class SimpleSelectionListener(private val callback: () -> Unit) : android.widget.AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = callback()
        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
    }
}
