/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.cursor

import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/** Horizontal movement without DPAD focus navigation or positions inside extended grapheme clusters. */
internal object HorizontalCursorMover {
    fun move(
        connection: InputConnection,
        selection: CursorTracker,
        left: Boolean,
        allowTextRead: Boolean = true
    ) {
        if (!allowTextRead) {
            moveWithoutTextRead(connection, selection, left)
            return
        }
        val initial = selection.latest
        if (initial.start < 0 || initial.end < 0) return
        if (initial.isNotEmpty() && initial.end - initial.start > CharacterCursor.MAX_WINDOW) {
            collapseSelection(connection, selection, initial, left)
            return
        }

        val direction = if (left) -1 else 1
        var result = CharacterCursor.read(connection, initial.start, initial.end, direction)
        if (result == CharacterCursorRead.Unanchored && calibrate(connection, selection)) {
            val calibrated = selection.latest
            if (calibrated.isNotEmpty()) {
                collapseSelection(connection, selection, calibrated, left)
                return
            }
            result = CharacterCursor.read(connection, calibrated.start, calibrated.end, direction)
        }

        when (result) {
            is CharacterCursorRead.Window -> {
                selection.reconcile(result.selectionStart, result.selectionEnd)
                val start = result.selectionStart
                val end = result.selectionEnd
                if (!result.cursor.isBoundary(start) || !result.cursor.isBoundary(end)) return
                val target = if (start != end) {
                    if (left) start else end
                } else {
                    result.cursor.move(start, direction) ?: return
                }
                if (start == end && target == start) return
                applyTarget(connection, selection, start, end, target, target)
            }
            is CharacterCursorRead.Selection -> {
                selection.reconcile(result.start, result.end)
                if (result.start != result.end) {
                    collapseSelection(
                        connection, selection, CursorRange(result.start, result.end), left
                    )
                }
            }
            CharacterCursorRead.Unavailable -> moveWithoutTextRead(connection, selection, left)
            CharacterCursorRead.Unanchored, CharacterCursorRead.Invalid -> Unit
        }
    }

    /**
     * 仅在普通编辑器返回自洽的绝对快照时校准；长选区不进入此路径，
     * 编辑器抛错或返回无效坐标时只放弃校准，不中断方向键。
     */
    internal fun calibrate(connection: InputConnection, selection: CursorTracker): Boolean {
        val known = selection.latest
        if (known.start < 0 || known.end < known.start) return false
        if (known.isNotEmpty() && known.end - known.start > CharacterCursor.MAX_WINDOW) return false
        val extracted = try {
            connection.getExtractedText(ExtractedTextRequest().apply {
                hintMaxChars = 4
                hintMaxLines = 1
            }, 0)
        } catch (_: RuntimeException) {
            return false
        } ?: return false
        if (extracted.startOffset < 0 || extracted.selectionStart < 0 || extracted.selectionEnd < 0) {
            return false
        }
        val start = extracted.startOffset.toLong() + extracted.selectionStart
        val end = extracted.startOffset.toLong() + extracted.selectionEnd
        if (start > Int.MAX_VALUE || end > Int.MAX_VALUE) return false
        selection.reconcile(minOf(start, end).toInt(), maxOf(start, end).toInt())
        return true
    }

    private fun collapseSelection(
        connection: InputConnection,
        selection: CursorTracker,
        range: CursorRange,
        left: Boolean
    ) {
        val target = if (left) range.start else range.end
        applyTarget(connection, selection, range.start, range.end, target, target)
    }

    private fun moveWithoutTextRead(
        connection: InputConnection,
        selection: CursorTracker,
        left: Boolean
    ) {
        val range = selection.latest
        if (range.start < 0 || range.end < 0) return
        val direction = if (left) -1 else 1
        val target = if (range.start != range.end) {
            if (left) range.start else range.end
        } else {
            (range.start.toLong() + direction).takeIf { it in 0L..Int.MAX_VALUE.toLong() }?.toInt()
                ?: return
        }
        if (range.start == range.end && target == range.start) return
        applyTarget(connection, selection, range.start, range.end, target, target)
    }

    private fun applyTarget(
        connection: InputConnection,
        selection: CursorTracker,
        start: Int,
        end: Int,
        targetStart: Int,
        targetEnd: Int
    ) {
        selection.predict(targetStart, targetEnd)
        val accepted = try {
            connection.setSelection(targetStart, targetEnd)
        } catch (_: RuntimeException) {
            false
        }
        if (!accepted) {
            selection.resetTo(start, end)
        }
    }
}
