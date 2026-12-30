/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.cursor

import android.icu.text.BreakIterator
import android.os.Build
import android.view.inputmethod.InputConnection
import java.util.Locale
import kotlin.math.abs

/** 一次受限文本读取的结果。只有 [Unavailable] 才允许普通编辑器沿用 UTF-16 相对回退。 */
internal sealed interface CharacterCursorRead {
    data class Window(
        val cursor: CharacterCursor,
        val selectionStart: Int,
        val selectionEnd: Int
    ) : CharacterCursorRead

    data class Selection(val start: Int, val end: Int) : CharacterCursorRead
    data object Unavailable : CharacterCursorRead
    data object Unanchored : CharacterCursorRead
    data object Invalid : CharacterCursorRead
}

/**
 * 光标附近的一段编辑器文本，用于按字形簇（而非 UTF-16 单位）计算光标目标，
 * 避免把 emoji、ZWJ 组合表情、国旗或组合附加符拆开。
 *
 * @param base [text] 首字符在编辑器中的 UTF-16 位置
 * @param atDocumentStart 窗口左边界是否就是文档开头
 * @param atDocumentEnd 窗口右边界是否就是文档末尾
 */
internal class CharacterCursor(
    private val text: String,
    private val base: Int,
    private val atDocumentStart: Boolean = false,
    private val atDocumentEnd: Boolean = false
) {

    private val iterator = BreakIterator.getCharacterInstance(Locale.ROOT).also { it.setText(text) }

    fun isBoundary(position: Int): Boolean {
        val origin = position.toLong() - base
        if (origin !in 0L..text.length.toLong()) return false
        val local = origin.toInt()
        if (local > 0 && local < text.length &&
            text[local - 1].isHighSurrogate() && text[local].isLowSurrogate()
        ) return false
        if (local == 0 && text.isNotEmpty() && text[0].isLowSurrogate()) return false
        if (local == text.length && text.isNotEmpty() && text.last().isHighSurrogate()) return false
        return iterator.isBoundary(local)
    }

    /**
     * 从 [position] 移动 [offset] 个完整字符，返回编辑器中的 UTF-16 位置。
     * 起点不是字形簇边界，或方向前方只到未经确认的截断窗口边界时返回 null。
     */
    fun move(position: Int, offset: Int): Int? {
        val origin = position.toLong() - base
        if (origin !in 0L..text.length.toLong() || !isBoundary(position)) return null
        if (offset == 0) return position
        val backward = offset < 0
        var remaining = if (backward) -(offset.toLong()) else offset.toLong()
        var local = origin.toInt()
        while (remaining-- > 0) {
            val atEdge = local == if (backward) 0 else text.length
            if (atEdge) {
                val atKnownDocumentBoundary = if (backward) atDocumentStart else atDocumentEnd
                if (!atKnownDocumentBoundary) return null
                return (base.toLong() + local).takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt()
            }
            local = if (backward) iterator.preceding(local) else iterator.following(local)
            if (local == 0 && backward && !atDocumentStart) return null
            if (local == text.length && !backward && !atDocumentEnd) return null
        }
        val result = base.toLong() + local
        return result.takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt()
    }

    companion object {
        // 单个组合表情通常不超过 16 个 UTF-16 单位，按两倍留余量，并多读一段上下文
        // 供国旗（区域指示符两两成对）等依赖前文的断字规则使用
        private const val CONTEXT_LENGTH = 128
        private const val LENGTH_PER_CHARACTER = 32
        internal const val MAX_WINDOW = 1024

        fun read(
            ic: InputConnection, start: Int, end: Int, offsetStart: Int, offsetEnd: Int = 0
        ): CharacterCursorRead {
            if (start < 0 || end < start) return CharacterCursorRead.Invalid
            val steps = maxOf(magnitude(offsetStart), magnitude(offsetEnd))
            val length = (CONTEXT_LENGTH + LENGTH_PER_CHARACTER * steps).coerceAtMost(MAX_WINDOW)
            return try {
                if (end - start > MAX_WINDOW) {
                    if (offsetStart < 0 && offsetEnd == 0) {
                        return readBefore(ic, start, end, length)
                    }
                    if (offsetStart == 0 && offsetEnd > 0) {
                        return readAfter(ic, start, end, length)
                    }
                    return CharacterCursorRead.Invalid
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val window = try {
                        ic.getSurroundingText(length, length, 0)
                    } catch (_: RuntimeException) {
                        null
                    }
                    if (window != null) {
                        return readSurrounding(
                            window.text,
                            window.selectionStart,
                            window.selectionEnd,
                            window.offset,
                            start,
                            end,
                            length
                        )
                    }
                }
                readAdjacent(ic, start, end, length)
            } catch (_: RuntimeException) {
                CharacterCursorRead.Unavailable
            }
        }

        private fun readBefore(
            ic: InputConnection, start: Int, end: Int, length: Int
        ): CharacterCursorRead {
            val before = ic.getTextBeforeCursor(length, 0) ?: return CharacterCursorRead.Unavailable
            val expected = minOf(start, length)
            if (before.length < expected) return CharacterCursorRead.Unanchored
            if (before.length > expected) return CharacterCursorRead.Invalid
            if (before.isNotEmpty() && before.last().isHighSurrogate()) return CharacterCursorRead.Invalid
            val cursor = CharacterCursor(
                before.toString(),
                start - before.length,
                atDocumentStart = before.length == start
            )
            return CharacterCursorRead.Window(cursor, start, end)
        }

        private fun readAfter(
            ic: InputConnection, start: Int, end: Int, length: Int
        ): CharacterCursorRead {
            val after = ic.getTextAfterCursor(length, 0) ?: return CharacterCursorRead.Unavailable
            if (after.length > length) return CharacterCursorRead.Invalid
            if (after.isNotEmpty() && after.first().isLowSurrogate()) return CharacterCursorRead.Invalid
            val cursor = CharacterCursor(
                after.toString(),
                end,
                atDocumentEnd = after.length < length
            )
            return CharacterCursorRead.Window(cursor, start, end)
        }

        private fun readAdjacent(
            ic: InputConnection, start: Int, end: Int, length: Int
        ): CharacterCursorRead {
            val before = try {
                ic.getTextBeforeCursor(length, 0)
            } catch (_: RuntimeException) {
                return CharacterCursorRead.Unavailable
            } ?: return CharacterCursorRead.Unavailable
            val expectedBefore = minOf(start, length)
            if (before.length < expectedBefore) return CharacterCursorRead.Unanchored
            if (before.length > expectedBefore) return CharacterCursorRead.Invalid
            val selectedLength = end - start
            val selected = if (selectedLength == 0) {
                ""
            } else {
                try {
                    ic.getSelectedText(0)
                } catch (_: RuntimeException) {
                    return CharacterCursorRead.Unanchored
                } ?: return CharacterCursorRead.Unanchored
            }
            if (selected.length < selectedLength) return CharacterCursorRead.Unanchored
            if (selected.length > selectedLength) return CharacterCursorRead.Invalid
            val after = try {
                ic.getTextAfterCursor(length, 0)
            } catch (_: RuntimeException) {
                return CharacterCursorRead.Unanchored
            } ?: return CharacterCursorRead.Unanchored
            if (after.length > length) return CharacterCursorRead.Invalid
            if (before.isEmpty() && selected.isEmpty() && after.isEmpty()) {
                return if (start == 0) {
                    CharacterCursorRead.Unavailable
                } else {
                    CharacterCursorRead.Invalid
                }
            }
            val text = buildString(before.length + selected.length + after.length) {
                append(before)
                append(selected)
                append(after)
            }
            val cursor = CharacterCursor(
                text,
                start - before.length,
                atDocumentStart = before.length == start,
                atDocumentEnd = after.length < length
            )
            if (!cursor.isBoundary(start) || !cursor.isBoundary(end)) {
                return CharacterCursorRead.Invalid
            }
            return CharacterCursorRead.Window(cursor, start, end)
        }

        private fun readSurrounding(
            text: CharSequence?,
            selectionStart: Int,
            selectionEnd: Int,
            reportedOffset: Int,
            expectedStart: Int,
            expectedEnd: Int,
            length: Int
        ): CharacterCursorRead {
            text ?: return CharacterCursorRead.Invalid
            // Editors can report the anchor after the moving end of a backward selection.
            val localStart = minOf(selectionStart, selectionEnd)
            val localEnd = maxOf(selectionStart, selectionEnd)
            if (localStart < 0 || localEnd > text.length) {
                return CharacterCursorRead.Invalid
            }
            if (reportedOffset < 0) {
                if (text.isEmpty()) {
                    return if (expectedStart == 0 && expectedEnd == 0) {
                        CharacterCursorRead.Unavailable
                    } else {
                        CharacterCursorRead.Unanchored
                    }
                }
                if (text.length > length * 2 + MAX_WINDOW) return CharacterCursorRead.Invalid
                val expectedBefore = minOf(expectedStart, length)
                val selectedLength = expectedEnd - expectedStart
                if (localStart != expectedBefore || localEnd - localStart != selectedLength) {
                    return CharacterCursorRead.Unanchored
                }
                val base = expectedStart - localStart
                val cursor = CharacterCursor(
                    text.toString(),
                    base,
                    atDocumentStart = base == 0,
                    atDocumentEnd = text.length - localEnd < length
                )
                if (!cursor.isBoundary(expectedStart) || !cursor.isBoundary(expectedEnd)) {
                    return CharacterCursorRead.Invalid
                }
                return CharacterCursorRead.Window(cursor, expectedStart, expectedEnd)
            }
            val offset = reportedOffset
            val start = offset.toLong() + localStart
            val end = offset.toLong() + localEnd
            if (start > Int.MAX_VALUE || end > Int.MAX_VALUE) return CharacterCursorRead.Invalid
            val selectedLength = localEnd - localStart
            if (selectedLength > MAX_WINDOW || text.length > length * 2 + MAX_WINDOW ||
                text.length - selectedLength > length * 2
            ) {
                return CharacterCursorRead.Selection(start.toInt(), end.toInt())
            }
            val cursor = CharacterCursor(
                text.toString(),
                offset,
                atDocumentStart = offset == 0,
                atDocumentEnd = text.length - localEnd < length
            )
            return CharacterCursorRead.Window(cursor, start.toInt(), end.toInt())
        }

        private fun magnitude(value: Int): Int {
            val distance = abs(value.toLong())
            return distance.coerceAtMost(MAX_WINDOW.toLong()).toInt()
        }
    }
}
