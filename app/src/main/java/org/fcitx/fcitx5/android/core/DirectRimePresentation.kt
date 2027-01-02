/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core

import org.fcitx.directrime.Snapshot

/** Stateless conversion from a native snapshot to frontend presentation values. */
internal object DirectRimePresentation {
    private val EMPTY_TABS = emptyArray<CandidateAction>()

    fun clientPreedit(snapshot: Snapshot, preeditMode: String): FormattedText = when (preeditMode) {
        "ComposingText" -> formatted(snapshot.preedit, snapshot.cursorUtf16, underline = true)
        "CommitPreview" -> formatted(snapshot.preview, underline = true)
        else -> FormattedText.Empty
    }

    fun isSymbolCommand(raw: String?): Boolean = !raw.isNullOrEmpty() &&
        (raw[0] in 'A'..'Z' || raw.startsWith("/rc"))

    fun inputPanel(
        snapshot: Snapshot,
        preeditMode: String,
        directInput: Boolean,
        bindingUsable: Boolean,
        statusHint: String,
        startupError: String,
        statusHintId: Long,
        wanxiangSymbolMode: Boolean = false,
    ): FcitxEvent.InputPanelEvent.Data {
        val tabs = if (snapshot.tabs.isEmpty()) EMPTY_TABS else {
            val context = CandidateTabActionContext(snapshot.generation, snapshot.tabsRevision)
            Array(snapshot.tabs.size) { index ->
                CandidateAction(
                    index,
                    snapshot.tabs[index],
                    false,
                    "",
                    false,
                    false,
                    CandidateTabActionTarget(context, index),
                )
            }
        }
        val auxUp = when {
            directInput && bindingUsable -> FormattedText.Empty
            snapshot.ready -> formatted(statusHint)
            else -> formatted(startupError.ifEmpty { snapshot.gateMessage })
        }
        return FcitxEvent.InputPanelEvent.Data(
            if (preeditMode == "No") panelPreedit(snapshot) else FormattedText.Empty,
            auxUp,
            FormattedText.Empty,
            tabs,
            statusHintId = if (snapshot.ready) statusHintId else 0,
            auxiliary = if (!directInput && bindingUsable && snapshot.ready) auxiliary(snapshot) else null,
            stroke = strokeState(snapshot, !directInput && bindingUsable),
            wanxiangSymbolMode = !directInput && bindingUsable && snapshot.ready && wanxiangSymbolMode,
        )
    }

    fun strokeState(snapshot: Snapshot, bindingUsable: Boolean = true) = StrokeFilterState(
        sequence = snapshot.strokeSequence,
        available = bindingUsable && snapshot.ready && !snapshot.ascii && snapshot.strokeAvailable,
        truncated = snapshot.strokeTruncated,
        context = StrokeActionContext(snapshot.generation, snapshot.strokeEpoch),
    )

    private fun auxiliary(snapshot: Snapshot): AuxiliaryPanel? {
        val messages = snapshot.panelTips
        val words = snapshot.auxiliaryCandidates
        if (messages.isNullOrEmpty() && words.isNullOrEmpty()) return null
        val tips = buildList {
            if (messages == null) return@buildList
            for (i in 0 until messages.size / 2) {
                val text = messages[2 * i + 1]
                if (text.isNotEmpty()) add(PanelTip(messages[2 * i], text))
            }
        }
        val candidates = buildList {
            if (words == null || snapshot.panelRevision == 0L || snapshot.strokeSequence.isNotEmpty()) return@buildList
            for (i in 0 until words.size / 3) {
                val text = words[i * 3 + 1]
                if (text.isEmpty()) continue
                val target = AuxiliaryTarget(snapshot.generation, snapshot.panelRevision, i)
                add(AuxiliaryCandidate(words[i * 3], text, words[i * 3 + 2], target))
            }
        }
        return if (tips.isEmpty() && candidates.isEmpty()) null else AuxiliaryPanel(tips, candidates)
    }

    fun candidates(snapshot: Snapshot): Array<CandidateWord> = Array(snapshot.candidates.size) { index ->
        // Codes remain separate metadata; only the schema-provided comment is displayed.
        CandidateWord(
            snapshot.labels.getOrElse(index) { "${(index + 1) % 10} " },
            snapshot.candidates[index],
            snapshot.comments.getOrElse(index) { "" },
        )
    }

    fun candidateEvent(
        snapshot: Snapshot,
        pagingMode: Int,
        candidates: Array<CandidateWord>,
    ): FcitxEvent<*> = when {
        pagingMode == 0 -> FcitxEvent.CandidateListEvent(FcitxEvent.CandidateListEvent.Data(-1, candidates))
        candidates.isEmpty() -> FcitxEvent.PagedCandidateEvent(FcitxEvent.PagedCandidateEvent.Data.Empty)
        else -> FcitxEvent.PagedCandidateEvent(
            FcitxEvent.PagedCandidateEvent.Data(
                candidates,
                snapshot.highlighted,
                FcitxEvent.PagedCandidateEvent.LayoutHint.NotSet,
                snapshot.page > 0,
                !snapshot.lastPage,
            )
        )
    }

    private fun panelPreedit(snapshot: Snapshot): FormattedText {
        val text = snapshot.preedit
        if (snapshot.selStartBytes >= snapshot.selEndBytes) return formatted(text, snapshot.cursorUtf16)
        val start = snapshot.selStartUtf16
        val end = snapshot.selEndUtf16
        if (start < 0 || end <= start || end > text.length) return formatted(text, snapshot.cursorUtf16)

        val strings = ArrayList<String>(3)
        val flags = ArrayList<Int>(3)
        if (start > 0) {
            strings.add(text.substring(0, start))
            flags.add(TextFormatFlag.PreeditConfirmed.flag)
        }
        strings.add(text.substring(start, end))
        flags.add(TextFormatFlag.Underline.flag)
        // The suffix is outside the active selection; it can also contain a schema prompt.
        if (end < text.length) {
            strings.add(text.substring(end))
            flags.add(TextFormatFlag.PreeditRemainder.flag)
        }
        return FormattedText(strings.toTypedArray(), flags.toIntArray(), snapshot.cursorUtf16)
    }

    private fun formatted(
        text: String,
        cursor: Int = text.length,
        underline: Boolean = false,
    ): FormattedText = if (text.isEmpty()) {
        FormattedText.Empty
    } else {
        FormattedText(
            arrayOf(text),
            intArrayOf(if (underline) TextFormatFlag.Underline.flag else 0),
            cursor.coerceIn(0, text.length),
        )
    }
}
