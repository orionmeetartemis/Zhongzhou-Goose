/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.cursor

import android.text.Selection
import android.text.SpannableStringBuilder
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = android.app.Application::class)
class HorizontalCursorMoverTest {
    private class Editor(text: String, start: Int, end: Int = start) :
        BaseInputConnection(View(RuntimeEnvironment.getApplication()), true) {
        val content = SpannableStringBuilder(text).also { Selection.setSelection(it, start, end) }
        val requests = mutableListOf<Pair<Int, Int>>()
        var reject = false
        var ignore = false
        var snapshot = true
        var adjacentText = true
        var shortenBefore = false
        var throwOnSet = false
        var extractedReads = 0
        var throwOnExtracted = false
        var textReads = 0
        var keyEvents = 0
        override fun getEditable() = content
        override fun getExtractedText(request: ExtractedTextRequest, flags: Int): ExtractedText? {
            extractedReads++
            if (throwOnExtracted) throw IllegalStateException("editor changed")
            assertEquals(4, request.hintMaxChars)
            assertEquals(1, request.hintMaxLines)
            return if (!snapshot) null else ExtractedText().apply {
                text = content
                startOffset = 0
                selectionStart = Selection.getSelectionStart(content)
                selectionEnd = Selection.getSelectionEnd(content)
            }
        }
        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? {
            textReads++
            assertTrue(n in 1..1024)
            val value = if (adjacentText) super.getTextBeforeCursor(n, flags) else null
            return if (shortenBefore && value != null && value.length > 1) value.takeLast(1) else value
        }
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? {
            textReads++
            assertTrue(n in 1..1024)
            return if (adjacentText) super.getTextAfterCursor(n, flags) else null
        }
        override fun setSelection(start: Int, end: Int): Boolean {
            requests += start to end
            if (throwOnSet) throw IllegalStateException("editor changed")
            if (reject) return false
            if (!ignore) Selection.setSelection(content, start, end)
            return true
        }
        override fun sendKeyEvent(event: KeyEvent): Boolean { keyEvents++; return true }
    }

    private fun tracker(start: Int, end: Int = start) = CursorTracker().apply { resetTo(start, end) }

    @Test fun bothDirectionsSkipAnEntireSupplementaryCodePoint() {
        val editor = Editor("A😀B", 3)
        val selection = tracker(3)
        HorizontalCursorMover.move(editor, selection, true)
        assertEquals(1, Selection.getSelectionStart(editor.content))
        HorizontalCursorMover.move(editor, selection, false)
        assertEquals(3, Selection.getSelectionStart(editor.content))
        assertFalse(editor.requests.any { it.first == 2 })
    }

    @Test fun repeatedMovesUseTheActualEditorWithoutWaitingForCallbacks() {
        val editor = Editor("A😀B", 4)
        val selection = tracker(4)
        repeat(8) { HorizontalCursorMover.move(editor, selection, true) }
        assertEquals(listOf(3 to 3, 1 to 1, 0 to 0), editor.requests)
        repeat(8) { HorizontalCursorMover.move(editor, selection, false) }
        assertEquals(4, Selection.getSelectionStart(editor.content))
        assertEquals(0, editor.keyEvents)
    }

    @Test fun repeatedEndOfTextArrowsLeaveNoPhantomPredictionBeforeReversal() {
        val editor = Editor("abc", 3)
        val selection = tracker(3)
        repeat(4) { HorizontalCursorMover.move(editor, selection, false) }
        assertTrue(editor.requests.isEmpty())
        assertEquals(3, selection.latest.start)
        assertTrue(selection.consume(3))
        HorizontalCursorMover.move(editor, selection, true)
        assertEquals(listOf(2 to 2), editor.requests)
        assertEquals(2, selection.latest.start)
    }

    @Test fun rejectedAndIgnoredRequestsAreReconciledBeforeReversal() {
        for (reject in listOf(true, false)) {
            val editor = Editor("abc", 1).apply { this.reject = reject; ignore = !reject }
            val selection = tracker(1)
            HorizontalCursorMover.move(editor, selection, false)
            if (reject) assertEquals(1, selection.latest.start)
            editor.reject = false
            editor.ignore = false
            HorizontalCursorMover.move(editor, selection, true)
            assertEquals(0, Selection.getSelectionStart(editor.content))
            assertEquals(0, selection.latest.start)
        }
    }

    @Test fun selectionCollapsesToItsDirectionalEdge() {
        for ((start, end) in listOf(1 to 3, 3 to 1)) {
            for (left in listOf(true, false)) {
                val editor = Editor("A😀B", start, end)
                val selection = tracker(start, end)
                HorizontalCursorMover.move(editor, selection, left)
                assertEquals(if (left) 1 else 3, selection.latest.start)
                assertEquals(selection.latest.start, selection.latest.end)
            }
        }
    }

    @Test fun missingSnapshotsAndMissingTextStillNeverNavigateFocus() {
        val editor = Editor("A😀B", 1).apply { snapshot = false }
        val selection = tracker(1)
        HorizontalCursorMover.move(editor, selection, false)
        assertEquals(3, selection.latest.start)
        selection.consume(3)
        editor.adjacentText = false
        HorizontalCursorMover.move(editor, selection, false)
        assertEquals(4, selection.latest.start)
        assertEquals(listOf(3 to 3, 4 to 4), editor.requests)
        assertEquals(0, editor.keyEvents)
    }

    @Test fun successfulSnapshotsKeepPendingPredictionsForLateCallbacks() {
        val editor = Editor("abcdef", 3)
        val selection = tracker(1)
        selection.predict(2)
        selection.predict(3)
        HorizontalCursorMover.move(editor, selection, false)
        assertEquals(4, selection.latest.start)
        assertTrue(selection.consume(2))
        assertTrue(selection.consume(3))
        assertEquals(4, selection.latest.start)
        assertTrue(selection.consume(4))
        assertEquals(4, selection.current.start)
    }

    @Test fun movementUsesExtendedGraphemeClustersAndStopsAtTheirEdges() {
        val clusters = listOf("👨‍👩‍👧‍👦", "👍🏽", "❤️", "1️⃣", "🇨🇳", "🏳️‍🌈", "👩🏽‍💻", "e\u0301")
        for (cluster in clusters) {
            val editor = Editor("甲${cluster}乙", 1 + cluster.length)
            val selection = tracker(1 + cluster.length)
            HorizontalCursorMover.move(editor, selection, true)
            assertEquals(1, selection.latest.start)
            assertEquals(1, Selection.getSelectionStart(editor.content))
            HorizontalCursorMover.move(editor, selection, false)
            assertEquals(1 + cluster.length, selection.latest.start)
            assertEquals(1 + cluster.length, Selection.getSelectionStart(editor.content))
        }
    }

    @Test fun collapsingALargeSelectionAvoidsTextAndSnapshotReads() {
        val editor = Editor("文".repeat(10_000), 1_000, 9_000).apply {
            throwOnExtracted = true
            adjacentText = false
        }
        val selection = tracker(1_000, 9_000)
        HorizontalCursorMover.move(editor, selection, true)
        assertEquals(1_000, Selection.getSelectionStart(editor.content))
        assertEquals(0, editor.textReads)
        assertEquals(0, editor.extractedReads)
        assertEquals(1_000 to 1_000, editor.requests.single())
    }

    @Test fun backwardSnapshotCalibratesBothEdges() {
        val editor = Editor("甲😀乙", 3, 1)
        val selection = tracker(0)
        assertTrue(HorizontalCursorMover.calibrate(editor, selection))
        assertEquals(1, selection.latest.start)
        assertEquals(3, selection.latest.end)
    }

    @Test fun throwingSnapshotCalibrationIsIgnored() {
        val editor = Editor("abc", 1).apply { throwOnExtracted = true }
        val selection = tracker(1)
        assertFalse(HorizontalCursorMover.calibrate(editor, selection))
        assertEquals(1, selection.latest.start)
    }

    @Test @Config(sdk = [30]) fun truncatedUnanchoredWindowNeverFallsBackByOneCodeUnit() {
        val editor = Editor("A😀B", 3).apply { shortenBefore = true }
        val selection = tracker(3)
        HorizontalCursorMover.move(editor, selection, true)
        assertEquals(3, Selection.getSelectionStart(editor.content))
        assertEquals(3, selection.latest.start)
        assertTrue(editor.requests.isEmpty())
    }

    @Test fun caretKnownInsideASurrogatePairDoesNotMove() {
        val editor = Editor("A😀B", 2)
        val selection = tracker(2)
        HorizontalCursorMover.move(editor, selection, true)
        HorizontalCursorMover.move(editor, selection, false)
        assertEquals(2, Selection.getSelectionStart(editor.content))
        assertEquals(2, selection.latest.start)
        assertTrue(editor.requests.isEmpty())

        Selection.setSelection(editor.content, 2, 4)
        val range = tracker(2, 4)
        HorizontalCursorMover.move(editor, range, true)
        HorizontalCursorMover.move(editor, range, false)
        assertEquals(2 to 4, range.latest.start to range.latest.end)
        assertTrue(editor.requests.isEmpty())
    }

    @Test fun extremeNegativeOffsetsProduceAPositiveBoundedReadLength() {
        val editor = Editor("A😀B", 3)
        assertTrue(CharacterCursor.read(editor, 3, 3, Int.MIN_VALUE) is CharacterCursorRead.Window)
    }

    @Test fun windowEndingExactlyAtRequestedBeforeLengthStillReachesDocumentStart() {
        val editor = Editor("a".repeat(CharacterCursor.MAX_WINDOW), CharacterCursor.MAX_WINDOW)
        val result = CharacterCursor.read(
            editor,
            CharacterCursor.MAX_WINDOW,
            CharacterCursor.MAX_WINDOW,
            -CharacterCursor.MAX_WINDOW
        )
        assertTrue(result is CharacterCursorRead.Window)
        result as CharacterCursorRead.Window
        assertEquals(0, result.cursor.move(CharacterCursor.MAX_WINDOW, -CharacterCursor.MAX_WINDOW))
    }

    @Test fun largeSelectionBeforeWindowStillKnowsWhenItsLeftEdgeIsDocumentStart() {
        val editor = Editor("a".repeat(5_000), 1_024, 5_000)
        val result = CharacterCursor.read(editor, 1_024, 5_000, -1_024)
        assertTrue(result is CharacterCursorRead.Window)
        result as CharacterCursorRead.Window
        assertEquals(0, result.cursor.move(1_024, -1_024))
    }

    @Test fun throwingSetSelectionRestoresThePreviousCursor() {
        val editor = Editor("abc", 1).apply { throwOnSet = true }
        val selection = tracker(1)
        HorizontalCursorMover.move(editor, selection, false)
        assertEquals(1, Selection.getSelectionStart(editor.content))
        assertEquals(1, selection.latest.start)
        assertEquals(listOf(2 to 2), editor.requests)
    }
}
