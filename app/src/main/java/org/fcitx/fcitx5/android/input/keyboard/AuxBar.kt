/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.input.popup.popupKeyAction

enum class AuxBarPosition { Top, Bottom, Left, Right, AbovePreedit }

/** Layout-owned candidate filtering; unrecognized/old values always fall back to pinyin. */
enum class CandidateFilterMode(val value: String) {
    PINYIN("pinyin"), STROKE("stroke");

    companion object {
        fun fromValue(value: String?): CandidateFilterMode =
            entries.firstOrNull { it.value == value } ?: PINYIN
    }
}

data class AuxBarConfig(
    val position: AuxBarPosition,
    val sizePercent: Float,
    /** 纵向（左/右）音节与 T9 符号区同时可见的项目数；默认 6.5。 */
    val tabVisibleCount: Float = DEFAULT_TAB_VISIBLE_COUNT,
    /** 左/右辅助栏的 T9 模式开关。保存键仍为 pin_last_key，关闭不清除独立内容。 */
    val pinLastKey: Boolean = false,
    /** 筛选方式独立保存在所属子布局的 __meta__.candidate_filter_mode。 */
    val filterMode: CandidateFilterMode = CandidateFilterMode.PINYIN,
    /** null 表示尚未配置；T9 启用时使用 t9 ?: AuxBarT9Config()。 */
    val t9: AuxBarT9Config? = null,
    /** When present, use scrollable idle symbols and reserve the bottom row if requested. */
    val codeChoiceFullWidthBottomRow: Boolean? = null,
    /** A fixed operator column stays visible while Rime is composing. */
    val fixedSymbols: List<String>? = null
) {
    internal val fixedSymbolKeys by lazy(LazyThreadSafetyMode.NONE) {
        fixedSymbols?.map { symbol ->
            KeyDef(
                KeyDef.Appearance.Text(symbol, 23f, variant = KeyDef.Appearance.Variant.Alternative),
                setOf(KeyDef.Behavior.Press(popupKeyAction(symbol)))
            )
        }
    }

    internal fun codeChoicesJson(): JsonObject? = codeChoiceFullWidthBottomRow?.let { fullWidth ->
        buildJsonObject {
            put("full_width_bottom_row", fullWidth)
            fixedSymbols?.let { symbols ->
                put("symbols_only", true)
                put("symbols", JsonArray(symbols.map(::JsonPrimitive)))
            }
        }
    }

    companion object {
        internal fun fromJson(
            bar: JsonObject,
            mode: CandidateFilterMode = CandidateFilterMode.PINYIN,
            t9: AuxBarT9Config? = null,
        ): AuxBarConfig? {
            val position = when ((bar["position"] as? JsonPrimitive)?.content) {
                "top" -> AuxBarPosition.Top
                "bottom" -> AuxBarPosition.Bottom
                "left" -> AuxBarPosition.Left
                "right" -> AuxBarPosition.Right
                "above_preedit" -> AuxBarPosition.AbovePreedit
                else -> return null
            }
            val size = if (position == AuxBarPosition.AbovePreedit) 0f else
                (bar["size_percent"] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }?.coerceIn(5f, 95f)
                    ?: return null
            val choices = (bar["code_choices"] as? JsonObject)?.takeIf { position == AuxBarPosition.Left }
            val fixed = choices?.takeIf { (it["symbols_only"] as? JsonPrimitive)?.booleanOrNull == true }
            val symbols = fixed?.let { config ->
                (config["symbols"] as? JsonArray).orEmpty().mapNotNull { entry ->
                    (entry as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotEmpty)
                }
            }
            return AuxBarConfig(
                position = position,
                sizePercent = size,
                tabVisibleCount = normalizeTabVisibleCount((bar["tab_visible_count"] as? JsonPrimitive)?.floatOrNull),
                pinLastKey = (bar["pin_last_key"] as? JsonPrimitive)?.booleanOrNull == true,
                filterMode = mode,
                t9 = t9,
                codeChoiceFullWidthBottomRow = choices?.let { (it["full_width_bottom_row"] as? JsonPrimitive)?.booleanOrNull == true },
                fixedSymbols = symbols
            )
        }

        const val DEFAULT_TAB_VISIBLE_COUNT = 6.5f
        const val MIN_TAB_VISIBLE_COUNT = 3f
        const val MAX_TAB_VISIBLE_COUNT = 9f

        fun normalizeTabVisibleCount(value: Float?): Float =
            value?.takeIf { it.isFinite() }
                ?.coerceIn(MIN_TAB_VISIBLE_COUNT, MAX_TAB_VISIBLE_COUNT)
                ?: DEFAULT_TAB_VISIBLE_COUNT
    }

    /**
     * 分体侧栏的百分比基准扣除设定中缝；其余位置/普通排列沿用原尺寸。
     * 侧栏与主键一起按整体宽度的 (1 - g) 缩放，保持普通排列里配好的宽度关系。
     */
    fun resolveSizeFraction(variant: LayoutVariant, splitGapFraction: Float): Float {
        val fraction = sizePercent / 100f
        if (!variant.isSplit || (position != AuxBarPosition.Left && position != AuxBarPosition.Right)) {
            return fraction
        }
        return fraction * (1f - splitGapFraction)
    }

    /**
     * 侧栏收窄后，主区由 (1 - p) 扩大到 (1 - p * (1 - g))。
     * 行内已有 (1 - g) 缩放，再乘此修正值，避免释放的侧栏宽度重新分给主键。
     */
    fun resolveKeyAreaScale(variant: LayoutVariant, splitGapFraction: Float): Float {
        if (!variant.isSplit || (position != AuxBarPosition.Left && position != AuxBarPosition.Right)) {
            return 1f
        }
        return (1f - sizePercent / 100f) / (1f - resolveSizeFraction(variant, splitGapFraction))
    }
}
