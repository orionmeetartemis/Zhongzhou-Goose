/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.stats

/**
 * Key events carry composition AFTER the operation. The preceding admitted state is needed
 * to include the deletion of the final code and the commit-trigger key in composing keys.
 * Unknown initial/gap state stays unattributed; neither persisted history nor editor text is
 * consulted. A non-composing deletion is a key event, not proof that text was removed.
 */
internal class StatsCorrectionTracker {
    private var schema: String? = null
    private var day: String? = null
    private var monotonic: Long = -1
    private var composing: Boolean? = null

    /** True: composing key, false: non-composing key, null: no reliable preceding state. */
    fun key(schemaId: String, localDay: String, time: Long, postComposing: Boolean): Boolean? {
        val previous = composing.takeIf { schema == schemaId && day == localDay && time >= monotonic }
        observe(schemaId, localDay, time, postComposing)
        // A false sample says nothing about whether a preceding key committed any text.
        return if (postComposing) true else previous
    }

    fun observe(schemaId: String, localDay: String, time: Long, postComposing: Boolean) {
        // A late sidecar sample cannot undo the newer state that was already observed.
        if (schema == schemaId && day == localDay && time < monotonic) return
        schema = schemaId; day = localDay; monotonic = time; composing = postComposing
    }

    fun reset() { schema = null; day = null; monotonic = -1; composing = null }
}
