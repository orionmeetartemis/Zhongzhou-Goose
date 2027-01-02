/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.editor

import android.content.Context
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils.gridInt
import splitties.dimensions.dp

/** One dialog per edit. Keep the draft untouched until all fields and occupied cells are valid. */
internal class KeyboardGridDialogs(
    private val context: Context,
    private val style: (AlertDialog) -> Unit
) {
    private val form = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), dp(8))
    }

    private fun field(label: Int, value: String, kind: Int = InputType.TYPE_CLASS_NUMBER): TextInputEditText {
        val container = TextInputLayout(context).apply {
            hint = context.getString(label)
            isExpandedHintEnabled = false
        }
        val edit = TextInputEditText(container.context).apply {
            inputType = kind
            setSingleLine()
            setText(value)
            minHeight = dp(48)
        }
        container.addView(edit, LinearLayout.LayoutParams(-1, -2))
        form.addView(container, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
        return edit
    }

    private fun show(title: Int, delete: (() -> Unit)? = null, save: () -> Boolean) {
        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(ScrollView(context).apply { addView(form) })
            .setPositiveButton(R.string.layout_editor_done, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (delete != null) builder.setNeutralButton(R.string.layout_editor_grid_delete) { _, _ -> delete() }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (save()) dialog.dismiss()
            }
            style(dialog)
        }
        dialog.show()
    }

    fun geometry(key: Map<String, Any?>, save: (MutableMap<String, Any?>) -> Boolean) {
        val row = field(R.string.layout_editor_grid_geometry_row, ((gridInt(key, "row") ?: 0) + 1).toString())
        val column = field(R.string.layout_editor_grid_geometry_column, ((gridInt(key, "column") ?: 0) + 1).toString())
        val rowSpan = field(R.string.layout_editor_grid_geometry_row_span, (gridInt(key, "rowSpan") ?: 1).toString())
        val columnSpan = field(R.string.layout_editor_grid_geometry_column_span, (gridInt(key, "columnSpan") ?: 1).toString())
        show(R.string.layout_editor_key_geometry) {
            val y = row.text.toString().toIntOrNull()
            val x = column.text.toString().toIntOrNull()
            val height = rowSpan.text.toString().toIntOrNull()
            val width = columnSpan.text.toString().toIntOrNull()
            val valid = y != null && y > 0 && x != null && x > 0 && height != null && width != null &&
                save(key.toMutableMap().apply {
                    put("row", y - 1)
                    put("column", x - 1)
                    put("rowSpan", height)
                    put("columnSpan", width)
                })
            if (!valid) row.error = context.getString(R.string.layout_editor_grid_geometry_invalid)
            valid
        }
    }

    fun settings(
        current: KeyboardGridSettings?,
        delete: (() -> Unit)?,
        save: (KeyboardGridSettings) -> Boolean
    ) {
        val initial = current ?: KeyboardGridSettings(4, 3)
        val columns = field(R.string.layout_editor_grid_columns, initial.columns.toString())
        val rows = field(R.string.layout_editor_grid_rows, initial.rows.toString())
        val heights = field(R.string.layout_editor_grid_row_heights, initial.rowHeights.joinToString(","),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        val percent = field(R.string.layout_editor_grid_row_height_percent, initial.heightPercent?.toString().orEmpty(),
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        show(if (current == null) R.string.structure_grid_add else R.string.layout_editor_grid_settings, delete) {
            val columnCount = columns.text.toString().toIntOrNull()
            val rowCount = rows.text.toString().toIntOrNull()
            if (columnCount == null || columnCount !in 1..128 || rowCount == null || rowCount !in 1..32) {
                columns.error = context.getString(R.string.layout_editor_grid_dimensions_invalid)
                return@show false
            }
            val raw = heights.text.toString().trim()
            val rowHeights = if (raw.isEmpty()) emptyList() else raw.split(',', '，').map {
                it.trim().toFloatOrNull() ?: Float.NaN
            }
            if (rowHeights.isNotEmpty() && (rowHeights.size != rowCount || rowHeights.any { !it.isFinite() || it <= 0f })) {
                heights.error = context.getString(R.string.layout_editor_grid_row_heights_invalid)
                return@show false
            }
            val percentText = percent.text.toString().trim()
            val heightPercent = percentText.toFloatOrNull()
            if (percentText.isNotEmpty() && (heightPercent == null || heightPercent !in 1f..100f)) {
                percent.error = context.getString(R.string.layout_editor_height_invalid)
                return@show false
            }
            val valid = save(KeyboardGridSettings(columnCount, rowCount, rowHeights, heightPercent))
            if (!valid) columns.error = context.getString(R.string.layout_editor_grid_geometry_invalid)
            valid
        }
    }
}
