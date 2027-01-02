/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.adapter

import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils

/** Visual hints only; never writes the user's key data. */
internal object LayoutKeyUi {
    private val identityFields = mapOf(
        "AlphabetKey" to setOf("type", "main", "alt"),
        "PlaceholderKey" to setOf("type", "main", "alt"),
        "LayoutSwitchKey" to setOf("type", "label", "subLabel"),
        "SymbolKey" to setOf("type", "label"),
        "NumPadKey" to setOf("type", "label"),
        "MacroKey" to setOf("type", "label", "tap"),
        "StickyModifierKey" to setOf("type", "modifier", "label")
    )
    private val wideKeys = setOf("CapsKey", "LayoutSwitchKey", "ReturnKey", "BackspaceKey", "MiniSpaceKey")
    private val gridGeometryFields = setOf(
        "column", "row", "columnSpan", "rowSpan",
        "gridColumns", "gridRows", "gridRowHeights"
    )

    fun defaultWeight(type: String?) = when (type) {
        "SpaceKey" -> 0f
        in wideKeys -> 0.15f
        else -> 0.1f
    }

    /** Match BaseKeyboard's absolute widths, including shared remaining space for flex keys. */
    fun rowWidths(row: List<Map<String, Any?>>): List<Float> {
        // Foxy object rows keep their source weights (including the literal `auto`) in the
        // editor model. Resolve those weights before falling back to the legacy per-key
        // defaults so the structure page has the same proportions as the runtime keyboard.
        val foxyWidths = runCatching { LayoutJsonUtils.foxyRowWidths(row) }.getOrElse {
            return if (row.isEmpty()) emptyList() else List(row.size) { 1f / row.size }
        }
        if (foxyWidths != null) return foxyWidths

        val widths = row.map { key ->
            key["weight"]?.toString()?.toFloatOrNull()?.takeIf { it.isFinite() }
                ?: defaultWeight(key["type"] as? String)
        }
        val flexible = widths.count { it <= 0f }
        val absolute = if (flexible == 0) {
            widths
        } else {
            val fixed = widths.sumOf { it.coerceAtLeast(0f).toDouble() }.toFloat()
            val remaining = (1f - fixed).coerceAtLeast(0f) / flexible
            widths.map { if (it > 0f) it else remaining }
        }
        val sum = absolute.sum()
        return if (sum > 0f) {
            absolute.map { it / sum }
        } else {
            List(absolute.size) { 1f / absolute.size }
        }
    }

    fun hasCustomizedProperties(key: Map<String, Any?>): Boolean {
        val type = key["type"] as? String
        val required = identityFields[type] ?: setOf("type")
        val defaultWeight = defaultWeight(type)
        return key.any { (name, value) ->
            when {
                name in required || value == null -> false
                name == "splitRowDisabled" -> false // Row metadata, not a key customization.
                name == LayoutJsonUtils.ROW_METADATA_FIELD -> false // Foxy row metadata, not a key customization.
                name in gridGeometryFields -> false // Grid placement metadata is structural.
                name == "weight" || name == "percentWidth" -> {
                    val weight = (value as? Number)?.toFloat() ?: value.toString().toFloatOrNull()
                    weight != null && kotlin.math.abs(weight - defaultWeight) > 0.00001f
                }
                name == "rowHeightPercent" -> value.toString().toFloatOrNull()?.let { it != 100f } ?: false
                // An explicit displayText equal to main still suppresses Shift/Caps rewriting.
                value is String -> value.isNotEmpty()
                value is Boolean -> value
                value is Map<*, *> -> value.isNotEmpty()
                value is Collection<*> -> value.isNotEmpty()
                else -> true
            }
        }
    }
}
