package org.fcitx.directrime

/**
 * Constructor is the batched JNI boundary; cursor and selection are UTF-8 byte offsets from librime.
 * Display arrays are producer-owned, read-only values and may be shared across snapshots.
 */
class Snapshot(
    val generation: Long,
    val revision: Long,
    val optionsRevision: Long,
    val handled: Boolean,
    val gate: Int,
    val commit: String,
    val preedit: String,
    val schema: String,
    val ascii: Boolean,
    val page: Int,
    val lastPage: Boolean,
    val cursorBytes: Int,
    val candidates: Array<String>,
    val comments: Array<String>,
    val tabs: Array<String>,
    val schemaName: String,
    val highlighted: Int,
    val preview: String,
    val labels: Array<String>,
    /** -1 when not collected; otherwise pre-operation UTF-16 length << 1 plus the command bit. */
    val inputStatistics: Long = -1L,
    /** Changes only when the selectable tab labels or spans change. */
    val tabsRevision: Long = 0L,
    /** Frontend-owned stroke prefix; never a spelling tab or part of Rime's raw input. */
    val strokeSequence: String = "",
    val strokeAvailable: Boolean = false,
    /** Only a bounded prefix of the original candidate menu was scanned. */
    val strokeTruncated: Boolean = false,
    /** Root composition identity: append/undo keep it; clear and ordinary edits invalidate it. */
    val strokeEpoch: Long = 0L,
    val selStartBytes: Int = 0,
    val selEndBytes: Int = 0,
    val panelRevision: Long = 0,
    /** Level/text pairs, or null for no tips. */
    val panelTips: Array<String>? = null,
    /** Type/text/comment triples. Each triple retains the original engine index. */
    val auxiliaryCandidates: Array<String>? = null,
) {
    companion object {
        /** JNI has compared all display fields. Keep prior snapshots immutable and never replay their commit. */
        @JvmStatic fun reusePresentation(previous: Snapshot, revision: Long, inputStatistics: Long = -1L) = Snapshot(
            previous.generation, revision, previous.optionsRevision, false, previous.gate, "",
            previous.preedit, previous.schema, previous.ascii, previous.page, previous.lastPage,
            previous.cursorBytes, previous.candidates, previous.comments, previous.tabs,
            previous.schemaName, previous.highlighted, previous.preview, previous.labels,
            inputStatistics, previous.tabsRevision, previous.strokeSequence, previous.strokeAvailable,
            previous.strokeTruncated, previous.strokeEpoch, previous.selStartBytes, previous.selEndBytes,
            previous.panelRevision, previous.panelTips, previous.auxiliaryCandidates,
        )
    }

    val rawInputLength: Int get() {
        val length = inputStatistics ushr 1
        return if (inputStatistics >= 0 && length < Int.MAX_VALUE) length.toInt() else -1
    }
    val inputWasCommand: Boolean get() = rawInputLength >= 0 && (inputStatistics and 1L) != 0L
    val inputWasComposing: Boolean get() = rawInputLength > 0

    /** Rime still processes releases; only identical, unhandled presentation updates can be elided. */
    fun isUnchangedRelease(previous: Snapshot?): Boolean = previous != null && !handled &&
        commit.isEmpty() && generation == previous.generation && gate == previous.gate &&
        optionsRevision == previous.optionsRevision && tabsRevision == previous.tabsRevision &&
        strokeSequence == previous.strokeSequence && strokeAvailable == previous.strokeAvailable &&
        strokeTruncated == previous.strokeTruncated && strokeEpoch == previous.strokeEpoch &&
        preedit == previous.preedit &&
        cursorBytes == previous.cursorBytes && selStartBytes == previous.selStartBytes &&
        selEndBytes == previous.selEndBytes && schema == previous.schema &&
        schemaName == previous.schemaName && ascii == previous.ascii && page == previous.page &&
        lastPage == previous.lastPage && highlighted == previous.highlighted && preview == previous.preview &&
        candidates.contentEquals(previous.candidates) && comments.contentEquals(previous.comments) &&
        labels.contentEquals(previous.labels) && tabs.contentEquals(previous.tabs) &&
        panelRevision == previous.panelRevision && panelTips.contentEquals(previous.panelTips) &&
        auxiliaryCandidates.contentEquals(previous.auxiliaryCandidates)

    val ready get() = gate == 0
    val cursorUtf16: Int get() = utf16Offset(cursorBytes)
    val selStartUtf16: Int get() = utf16Offset(selStartBytes, exact = true)
    val selEndUtf16: Int get() = utf16Offset(selEndBytes, exact = true)

    // Invalid selection boundaries must not split a surrogate pair or style unrelated text.
    private fun utf16Offset(offset: Int, exact: Boolean = false): Int {
        if (exact && offset < 0) return -1
        var index = 0
        var bytes = 0
        while (index < preedit.length && bytes < offset) {
            val c = preedit[index]
            val pair = c.isHighSurrogate() && index + 1 < preedit.length && preedit[index + 1].isLowSurrogate()
            val width = when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                pair -> 4
                c.isSurrogate() -> 1 // Java UTF-8 encodes an unpaired surrogate as '?'.
                else -> 3
            }
            // Match UTF-8 decoding's replacement character for a truncated final code point.
            if (offset - bytes < width) return if (exact) -1 else index + 1
            bytes += width
            index += if (pair) 2 else 1
        }
        return if (exact && bytes != offset) -1 else index
    }
    val gateMessage get() = when (gate) {
        0 -> if (ascii) "英文" else schema
        1 -> "部署中，按键已拦截"
        2 -> "无可用方案，请导入方案并部署"
        3 -> "会话已过期"
        4 -> "部署失败，请检查方案后重新部署"
        else -> "引擎不可用"
    }
}

/** Read only on explicit caret interaction; ordinary key snapshots do not copy raw input. */
internal class RawInputState(val text: String, val caretBytes: Int)

internal object Native {
    @Volatile var engineLogSink: ((Char, String) -> Unit)? = null

    // Called from librime threads after the native bridge has written the logcat copy.
    @JvmStatic private fun persistEngineLog(level: Int, message: String) {
        "IWEF".getOrNull(level)?.let { engineLogSink?.invoke(it, message) }
    }

    init { System.loadLibrary("direct-rime") }
    /** Select the built-in engine after the current engine has stopped. */
    /** Select the linked SDK and report whether it exposes the EVO API. */
    external fun selectBuiltin(): Boolean
    /** Version reported by the linked built-in SDK, independent of the selected engine. */
    external fun builtinVersion(): String
    /** Configure/select an authorized external engine after the current engine has stopped. */
    external fun configureExternal(fd: Int, entry: String, identity: String): Array<String>
    /**
     * [minLogLevel] is librime's min_log_level (0=INFO, 2=ERROR). librime initializes its
     * logger once per process, so only the first start after a process launch applies it.
     */
    external fun start(
        shared: String, user: String, version: String,
        fullCheck: Boolean = false, minLogLevel: Int = 2
    )
    external fun stop()
    external fun begin(generation: Long, program: String): Snapshot
    external fun beginInput(generation: Long, program: String, noLearning: Boolean, reuseAcrossApps: Boolean = false, resetAscii: Boolean = false): Snapshot
    external fun sessionStats(): LongArray
    // Core/read phases + core thread CPU (ns), faults and context-switch deltas.
    external fun operationTiming(): LongArray
    external fun end(generation: Long): Snapshot
    external fun key(generation: Long, sym: Int, mask: Int, release: Boolean, statistics: Boolean = false): Snapshot
    /** Actions 16 (single h/s/p/n/z) and 17 (0 clear, 1 undo) publish an invalidating handled snapshot. */
    external fun action(generation: Long, revision: Long, action: Int, index: Int, value: String, statistics: Boolean = false): Snapshot
    external fun rawInput(generation: Long, revision: Long): RawInputState?
    external fun deploy(): Boolean
    external fun schemas(): Array<String>
    external fun schemaEntries(): Array<String>
    external fun options(): Array<String>
    external fun prewarmAssets(active: java.util.concurrent.atomic.AtomicBoolean? = null): Array<String>
    external fun candidateEditAvailable(): Boolean
    external fun candidateEditMask(generation: Long, revision: Long, index: Int, global: Boolean): Int
    external fun nativeSettingsAvailable(): Boolean
    external fun schemaSwitchSelectionAvailable(): Boolean
    external fun runtimeSettings(schema: String): Array<Array<String>>
    external fun selectRuntimeSetting(schema: String, group: String, values: Array<String>): Boolean
    external fun deploymentDegraded(): Boolean
    /**
     * Wanxiang super_sequence returns four slots: up, down, reset, pin. Otherwise [evo],
     * the configured engine identity, enables raw editor bindings as
     * `["evo-editor-bindings-v1", rawKey, rawAction, ...]` in config iterator order.
     * All declarations remain, including noop/unknown actions; unreadable actions are empty.
     * No bindings returns an empty array. The frontend resolves keys and action collisions.
     */
    external fun sequenceKeys(evo: Boolean): Array<String>
    external fun schemaSelection(): String
    /** Schema a new session would activate; empty when no schema is available. */
    external fun currentSchema(): String
    external fun setCodeChoiceReadable(readable: Boolean): Boolean
    /** Selected option followed by deployed enabled options; empty for unsupported engine/schema. */
    external fun inputTypeState(schema: String, evo: Boolean): Array<String>
    external fun selectInputType(schema: String, option: String, evo: Boolean, generation: Long = -1): Boolean
    external fun selectSchemas(ids: Array<String>): Boolean
    external fun sync(): Boolean
    /** Actual librime sync root after configuration/deployment, including custom sync_dir. */
    external fun syncDir(): String
    external fun syncId(): String
    external fun changeSyncId(expected: String, replacement: String): Boolean
    external fun userDictionaryOperation(operation: Int, dictionary: String, snapshot: String): Int
    external fun candidates(generation: Long, offset: Int, limit: Int): Array<String>
}
