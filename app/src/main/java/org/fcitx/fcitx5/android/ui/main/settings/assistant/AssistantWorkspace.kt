/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import android.view.View
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** A detached, target-bound view of the state explicitly sent by the user. */
internal data class AssistantSnapshot(
    val target: String,
    val fingerprint: String,
    val context: JsonObject,
    /** Reopening may lose a selected inspector key; absolute operations still bind the full source. */
    val recoveryFingerprint: String = fingerprint,
)

/** A validated proposal. Only the host callback may apply it after confirmation. */
internal data class AssistantProposal(
    val summary: String,
    val diff: String,
    val preview: View? = null,
    /** Optional exact-base check for re-applying this last reviewed proposal after undo. */
    val canReapply: (suspend () -> Boolean)? = null,
    val apply: suspend () -> String,
)

/** The common conversation layer has no file or layout mutation capability. */
internal interface AssistantWorkspace {
    /** Stable history namespace; layout and Rime never share a transcript. */
    val kind: String
    /** Syntax used by the shared proposal renderer. */
    val diffLanguage: String get() = "json"
    suspend fun capture(): AssistantSnapshot
    /** Restoration must not commit editable controls merely to reconstruct a preview. */
    suspend fun captureForRestore(): AssistantSnapshot = capture()
    suspend fun isCurrent(snapshot: AssistantSnapshot): Boolean
    suspend fun systemPrompt(): String
    /** Interpret bounded, read-only requests in this workspace only. */
    suspend fun read(requests: JsonArray, snapshot: AssistantSnapshot): JsonObject
    /** Validate the whole response and construct a detached preview, without writes. */
    suspend fun propose(response: JsonObject, snapshot: AssistantSnapshot): AssistantProposal?
}
