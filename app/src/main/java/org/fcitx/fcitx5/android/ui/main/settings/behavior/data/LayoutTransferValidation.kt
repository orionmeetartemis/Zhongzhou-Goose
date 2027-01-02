/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils

/** Check the entire incoming file before the tolerant disk reader can skip an invalid branch. */
internal object LayoutTransferValidation {
    private const val SPLIT = "__variant__:split"
    private val gestures = listOf("tap", "longPress", "swipe", "swipeUp", "swipeDown")
    private fun JsonElement?.stringValue() = this is JsonPrimitive && isString

    fun validate(element: JsonElement) {
        require(element is JsonObject && element.isNotEmpty()) { "至少需要一个布局" }
        element.forEach { (base, value) ->
            require(base == "default" || LayoutObjects.validName(base)) { "无效的布局名：$base" }
            owner(value, base, baseEntry = true, split = false)
        }
    }

    private fun owner(value: JsonElement, path: String, baseEntry: Boolean, split: Boolean) {
        if (value is JsonArray) return rows(value, path)
        require(value is JsonObject) { "$path 应为布局对象或行数组" }
        val meta = value["__meta__"]
        if (meta != null) {
            require(meta is JsonObject) { "$path 的 __meta__ 必须是对象" }
            for (key in listOf("keyboard_height_percent", "keyboard_height_percent_landscape")) {
                val raw = meta[key]?.takeUnless { it is JsonNull } ?: continue
                val height = (raw as? JsonPrimitive)?.content?.toIntOrNull()
                require(height != null && height in 10..90) { "$path 的 $key 必须在 10 到 90 之间" }
            }
            val bar = meta["aux_bar"]?.takeUnless { it is JsonNull }
            if (bar != null) {
                require(bar is JsonObject) { "$path 的 aux_bar 必须是对象或 null" }
                listOfNotNull(bar, bar["t9"] as? JsonObject).forEach { config ->
                    config["keys"]?.takeUnless { it is JsonNull }?.let { keys ->
                        require(keys is JsonArray) { "$path 的辅助栏按键必须是数组" }
                        keys.forEachIndexed { i, key -> checkKey(key, "$path 辅助栏 ${i + 1}") }
                    }
                }
            }
        }
        require("default" !in value || "" !in value) { "$path 有两个默认排列" }
        var content = !split && meta != null
        LayoutJsonUtils.normalizeLayoutOwner(value).forEach { (label, child) ->
            val childPath = "$path:$label"
            when (label) {
                "__meta__" -> return@forEach
                "default", "" -> {
                    if (child is JsonObject && "sections" in child) {
                        owner(child, childPath, baseEntry = false, split = split)
                    } else rows(child, childPath)
                }
                SPLIT -> {
                    require(!split) { "$childPath 的排列不能嵌套" }
                    owner(child, childPath, baseEntry = false, split = true)
                }
                else -> {
                    val name = label.removePrefix(LayoutJsonUtils.LAYER_SUBMODE_PREFIX)
                    require(baseEntry && LayoutObjects.validName(name)) { "无效的子布局：$childPath" }
                    owner(child, childPath, baseEntry = false, split = false)
                }
            }
            content = true
        }
        require(content) { "$path 缺少有效排列" }
    }

    private fun rows(value: JsonElement, path: String) {
        val normalized = LayoutJsonUtils.normalizeLayoutRows(value)
            ?: throw IllegalArgumentException("$path 应为行数组或 sections 布局")
        require(normalized.isNotEmpty()) { "$path 应为非空行数组" }
        normalized.forEachIndexed { r, row ->
            val expanded = runCatching { LayoutJsonUtils.expandLayoutRow(row) }
                .getOrElse { throw IllegalArgumentException("$path 第 ${r + 1} 行网格无效", it) }
            require(expanded.isNotEmpty()) { "$path 第 ${r + 1} 行无效" }
            runCatching { LayoutJsonUtils.foxyRowWidths(expanded) }
                .getOrElse { throw IllegalArgumentException("$path 第 ${r + 1} 行权重无效：${it.message}", it) }
            expanded.forEachIndexed { i, key -> checkKey(key, "$path 第 ${r + 1} 行第 ${i + 1} 键") }
        }
    }

    private fun checkKey(value: JsonElement, path: String, override: Boolean = false) {
        require(value is JsonObject) { "$path 必须是对象" }
        if ("type" !in value && (value["ref"] as? JsonPrimitive)?.contentOrNull == "rime.KP_Enter") {
            // Match the existing parser's sole missing-type ref exception, including override.
            return checkKey(LayoutJsonUtils.normalizeGestureKey(value), path, override)
        }
        if (!override || "type" in value) {
            val type = value["type"]
            require(type is JsonPrimitive && type.isString && type.content.isNotBlank()) { "$path 缺少有效 type" }
        }
        value["iconSlot"]?.takeUnless { it is JsonNull }?.let {
            require(it.stringValue()) { "$path 的 iconSlot 必须是字符串" }
        }
        value["displayText"]?.takeUnless { it is JsonNull }?.let {
            require(it.stringValue() || (it is JsonObject && it.values.all { label -> label.stringValue() })) {
                "$path 的 displayText 必须是字符串或方案到字符串的映射"
            }
        }
        value["composeOverride"]?.takeUnless { it is JsonNull }?.let {
            require(!override) { "$path 的合成覆盖不能嵌套" }
            checkKey(it, "$path.composeOverride", true)
        }
        for (action in gestures) {
            val steps = (value[action] as? JsonObject)?.get("macro")?.takeUnless { it is JsonNull } ?: continue
            require(steps is JsonArray && steps.all { it is JsonObject }) { "$path.$action.macro 必须为步骤对象数组" }
        }
    }
}
