/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core

import org.fcitx.directrime.Snapshot

/** The editor and candidate list to which a displayed candidate action belongs. */
data class CandidateActionContext(val inputSession: Long, val version: Long)

/** Capture both the source index and its meaning before a candidate reaches the UI. */
data class CandidateSelectionTarget(val context: CandidateActionContext, val index: Int, val global: Boolean)

/** Auxiliary actions are bound to the exact displayed EVO panel, independently of page changes. */
data class AuxiliaryTarget(val inputSession: Long, val revision: Long, val index: Int) {
    internal fun matches(snapshot: Snapshot): Boolean {
        val words = snapshot.auxiliaryCandidates ?: return false
        return snapshot.ready && snapshot.generation == inputSession && revision != 0L &&
            snapshot.panelRevision == revision && snapshot.strokeSequence.isEmpty() &&
            index in 0 until words.size / 3 && words[3 * index + 1].isNotEmpty()
    }
}
data class AuxiliaryCandidate(val type: String, val text: String, val comment: String, val target: AuxiliaryTarget)
data class PanelTip(val level: String, val text: String)
data class AuxiliaryPanel(val tips: List<PanelTip>, val candidates: List<AuxiliaryCandidate>)

/** The editor and native tab target set to which a displayed tab belongs. */
data class CandidateTabActionContext(val inputSession: Long, val version: Long)

/** Capture a tab ID together with the exact target set displayed by the UI. */
data class CandidateTabActionTarget(val context: CandidateTabActionContext, val id: Int)
