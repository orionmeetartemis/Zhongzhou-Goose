/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import kotlin.math.floor

/**
 * Resolve the vertical item heights used by the Rime syllable-tab list.
 *
 * [visibleCount] 为同时可见的音节数（默认 6.5）。每项高度始终按
 * `containerHeight / visibleCount` 计算，不随当前音节数量拉伸；不足时靠上排列，
 * 剩余区域留空，超过可用高度时滚动。小数部分（如 .5）表现为末尾露出半个按钮。
 */
internal fun resolveVerticalAuxBarTabItemHeights(
    containerHeight: Int,
    itemCount: Int,
    visibleCount: Float = AuxBarConfig.DEFAULT_TAB_VISIBLE_COUNT
): IntArray {
    if (containerHeight <= 0 || itemCount <= 0) return IntArray(0)

    val visible = AuxBarConfig.normalizeTabVisibleCount(visibleCount)
    val itemHeight = floor(containerHeight / visible)
        .toInt()
        .coerceAtLeast(1)
    return IntArray(itemCount) { itemHeight }
}
