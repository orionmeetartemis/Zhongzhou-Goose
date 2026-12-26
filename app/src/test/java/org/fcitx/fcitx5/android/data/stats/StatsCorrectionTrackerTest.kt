/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatsCorrectionTrackerTest {
    @Test fun postOperationCompositionIncludesFinalCodeDeletionAndCommitTrigger() {
        val tracker = StatsCorrectionTracker()
        assertEquals(true, tracker.key("wx", "2026-11-07", 1, true))
        assertEquals(true, tracker.key("wx", "2026-11-07", 2, true))
        tracker.observe("wx", "2026-11-07", 3, true)
        assertEquals(true, tracker.key("wx", "2026-11-07", 4, false))
        assertEquals(false, tracker.key("wx", "2026-11-07", 5, false))
    }

    @Test fun deletingTheLastCodeThenPressingDeleteAgainDoesNotRequireACommit() {
        val tracker = StatsCorrectionTracker()
        val bucket = StatsBucket("2026-11-07", "wx")
        bucket.key(false, tracker.key("wx", bucket.day, 1, true))
        bucket.key(true, tracker.key("wx", bucket.day, 2, false))
        bucket.key(true, tracker.key("wx", bucket.day, 3, false))
        assertEquals(0L, bucket.totals.commits)
        assertEquals(1L, bucket.totals.composingDeletions)
        assertEquals(1L, bucket.totals.nonComposingDeletions)
    }

    @Test fun missingSessionSchemeDateAndOutOfOrderEventsStayUnclassified() {
        val tracker = StatsCorrectionTracker()
        assertNull(tracker.key("wx", "2026-11-07", 10, false))
        assertNull(tracker.key("wx", "2026-11-07", 9, false))
        assertNull(tracker.key("other", "2026-11-07", 11, false))
        tracker.reset()
        assertNull(tracker.key("wx", "2026-11-07", 12, false))
        tracker.observe("wx", "2026-11-07", 13, true)
        assertNull(tracker.key("wx", "2026-11-08", 14, false))
    }

    @Test fun outOfOrderSamplesDoNotOverwriteNewerCompositionState() {
        val tracker = StatsCorrectionTracker()
        assertEquals(true, tracker.key("wx", "2026-11-07", 100, true))
        assertNull(tracker.key("wx", "2026-11-07", 50, false))
        assertEquals(true, tracker.key("wx", "2026-11-07", 101, false))
    }
}
