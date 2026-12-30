/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.rime

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.RimeAssistantFiles
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantProposal
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantProtocol
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantSnapshot
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantUnifiedDiff
import org.fcitx.fcitx5.android.ui.main.settings.assistant.AssistantWorkspace
import java.io.File

/** Every conversation and confirmed proposal remains bound to the page's original profile. */
internal class RimeAssistantWorkspace(
    private val context: Context,
    private val target: RimeAssistantFiles.Target,
    private val currentTarget: suspend () -> RimeAssistantFiles.Target,
    private val save: suspend (RimeAssistantFiles.Snapshot, Map<String, String>) -> RimeAssistantFiles.UndoRecord?,
    private val undo: suspend (RimeAssistantFiles.UndoRecord) -> Unit = { error("Rime undo is unavailable") },
    private val skillRoot: String = "assistants/rime",
    private val engineIdentity: String = "",
    private val currentEngineIdentity: suspend () -> String = { engineIdentity },
) : AssistantWorkspace {
    override val kind = if (skillRoot == RimeAssistantKnowledge.EVO_ROOT) "rime-evo" else "rime"
    override val diffLanguage = "yaml"
    @Volatile private var valid = true
    private var baseline: RimeAssistantFiles.Snapshot? = null
    private val readRanges = mutableMapOf<String, MutableList<IntRange>>()
    private var lastUndo: RimeAssistantFiles.UndoRecord? = null
    private var proposalGeneration = 0L
    private val knowledge by lazy { RimeAssistantKnowledge(context, skillRoot) }
    // Include backend identity in persisted targets as well as live checks. Family alone is
    // insufficient: two imported engines can both use the generic knowledge bundle.
    private val targetId = "rime:${target.profile}:${RimeAssistantFiles.digest(target.path.toByteArray())}:" +
        RimeAssistantFiles.digest(engineIdentity.toByteArray())

    fun invalidate() {
        valid = false
        baseline = null
        lastUndo = null
        readRanges.clear()
        proposalGeneration++
    }

    fun canUndo(): Boolean = valid && lastUndo != null

    suspend fun undoLastSave(): String {
        requireTarget()
        val record = checkNotNull(lastUndo) { context.getString(R.string.rime_assistant_stale) }
        withContext(Dispatchers.IO) { record.verify(File(target.path)) }
        requireTarget()
        undo(record)
        // The owner callback has already completed its reverse transaction. Do not turn a
        // committed undo into a generic failure with a later, fallible identity read.
        // The next read/apply/undo still has to pass requireTarget before it can start.
        // A failed reverse deploy leaves the record available for a safe retry.
        if (lastUndo === record) lastUndo = null
        baseline = null
        readRanges.clear()
        return context.getString(R.string.rime_assistant_undone)
    }

    private suspend fun requireTarget() {
        val matches = try {
            valid && currentTarget() == target && currentEngineIdentity() == engineIdentity
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) {
            // A failed identity read must not leave a capability that can revive later.
            invalidate()
            throw error
        }
        if (!matches) {
            invalidate()
            error(context.getString(R.string.rime_assistant_stale))
        }
    }

    private suspend fun matches(source: RimeAssistantFiles.Snapshot, expected: Map<String, String?>, generation: Long): Boolean = try {
        requireTarget()
        check(proposalGeneration == generation && source.target == target)
        withContext(Dispatchers.IO) {
            check(File(target.path).canonicalPath == target.path)
            RimeAssistantFiles.verify(File(target.path), expected)
        }
        requireTarget()
        proposalGeneration == generation
    } catch (error: CancellationException) { throw error }
    catch (_: Exception) { false }

    override suspend fun capture(): AssistantSnapshot {
        requireTarget()
        val copy = withContext(Dispatchers.IO) { RimeAssistantFiles.capture(target) }
        requireTarget()
        baseline = copy
        proposalGeneration++
        readRanges.clear()
        return AssistantSnapshot(
            target = targetId,
            fingerprint = copy.fingerprint,
            context = buildJsonObject {
                put("profile", target.profile)
                put("canonicalPath", target.path)
                put("engineIdentity", engineIdentity)
                put("engineFamily", if (skillRoot == RimeAssistantKnowledge.EVO_ROOT) "evo" else "rime")
                put("files", buildJsonArray {
                    copy.files.forEach { (name, document) -> add(buildJsonObject {
                        put("path", name); put("expectedSha256", document.sha256); put("bytes", document.bytes)
                        put("lines", document.content.lines().size)
                    }) }
                })
                put("limits", buildJsonObject {
                    put("files", RimeAssistantFiles.MAX_FILES); put("fileBytes", RimeAssistantFiles.MAX_FILE_BYTES)
                    put("totalBytes", RimeAssistantFiles.MAX_TOTAL_BYTES); put("writes", RimeAssistantFiles.MAX_WRITES)
                    put("readRequests", MAX_READ_REQUESTS); put("readLines", MAX_READ_LINES); put("readCharacters", MAX_READ_CHARACTERS)
                    put("readRounds", 4); put("knowledgeRequests", RimeAssistantKnowledge.MAX_REQUESTS)
                    put("knowledgeDefaultPageCharacters", RimeAssistantKnowledge.DEFAULT_PAGE_CHARACTERS)
                    put("knowledgePageCharacters", RimeAssistantKnowledge.MAX_PAGE_CHARACTERS); put("readResultBytes", MAX_READ_RESULT_BYTES)
                })
            },
        )
    }

    private fun bound(snapshot: AssistantSnapshot): RimeAssistantFiles.Snapshot {
        val copy = checkNotNull(baseline) { context.getString(R.string.rime_assistant_stale) }
        check(valid && snapshot.fingerprint == copy.fingerprint &&
            snapshot.target == targetId) {
            context.getString(R.string.rime_assistant_stale)
        }
        return copy
    }

    override suspend fun isCurrent(snapshot: AssistantSnapshot): Boolean = try {
        val copy = bound(snapshot)
        requireTarget()
        withContext(Dispatchers.IO) { RimeAssistantFiles.verify(File(target.path), copy.expected) }
        requireTarget()
        true
    } catch (error: CancellationException) { throw error }
    catch (_: Exception) { false }

    override suspend fun systemPrompt(): String = withContext(Dispatchers.IO) {
        listOf("system.md", "SKILL.md", "index.md", "references/configuration.md").joinToString("\n\n") { name ->
            context.assets.open("$skillRoot/$name").bufferedReader().use { it.readText() }
        }
    }

    override suspend fun read(requests: JsonArray, snapshot: AssistantSnapshot): JsonObject {
        check(isCurrent(snapshot)) { context.getString(R.string.rime_assistant_stale) }
        require(requests.size in 1..MAX_READ_REQUESTS) { "Too many Rime read requests" }
        val copy = bound(snapshot)
        val admittedRanges = mutableMapOf<String, MutableList<IntRange>>()
        val result = withContext(Dispatchers.IO) {
            var characters = 0
            var knowledgeRequests = 0
            val files = mutableListOf<JsonElement>()
            val references = mutableListOf<JsonElement>()
            requests.forEach { element ->
                val request = element as? JsonObject ?: error("Invalid Rime read request")
                when (string(request, "type")) {
                    "read_knowledge" -> {
                        require(++knowledgeRequests <= RimeAssistantKnowledge.MAX_REQUESTS) { "Too many Rime knowledge requests" }
                        val page = knowledge.read(request)
                        val length = page.getValue("content").jsonPrimitive.content.length
                        require(length <= MAX_READ_CHARACTERS - characters) { "Rime read exceeds the context limit" }
                        characters += length
                        references.add(page)
                    }
                    "read_file" -> {
                        require(request.keys.all { it in setOf("type", "path", "startLine", "endLine") })
                        val name = string(request, "path")
                        require(RimeAssistantFiles.allowed(name)) { "Unsupported Rime configuration: $name" }
                        val first = lineNumber(request, "startLine", 1)
                        val last = lineNumber(request, "endLine", (first.toLong() + 199).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                        require(first >= 1 && last >= first && last.toLong() - first < MAX_READ_LINES)
                        val document = copy.files[name]
                        files.add(buildJsonObject {
                            put("path", name); put("exists", document != null)
                            put("expectedSha256", document?.sha256?.let(::JsonPrimitive) ?: JsonNull)
                            if (document != null) {
                                val lines = document.content.lines()
                                require(first <= lines.size) { "Rime read starts after the end of $name" }
                                val end = minOf(last, lines.size)
                                val starts = listOf(0) + Regex("\r\n|\n|\r").findAll(document.content).map { it.range.last + 1 }.toList()
                                val content = document.content.substring(starts[first - 1], starts.getOrElse(end) { document.content.length })
                                require(content.length <= MAX_READ_CHARACTERS - characters) { "Rime read exceeds the context limit" }
                                characters += content.length
                                admittedRanges.getOrPut(name) { mutableListOf() }.add(first..end)
                                put("startLine", first); put("endLine", end); put("totalLines", lines.size)
                                put("truncated", first > 1 || end < lines.size); put("lineEnding", lineEnding(document.content)); put("content", content)
                            }
                        })
                    }
                    else -> error("Unsupported Rime read request")
                }
            }
            buildJsonObject {
                put("files", JsonArray(files))
                if (references.isNotEmpty()) put("knowledge", JsonArray(references))
            }.also {
                // Include JSON escaping and multibyte UTF-8, with room for the host's envelope.
                require(it.toString().toByteArray(Charsets.UTF_8).size <= MAX_READ_RESULT_BYTES) { "Rime read exceeds the serialized context limit" }
            }
        }
        check(isCurrent(snapshot)) { context.getString(R.string.rime_assistant_stale) }
        // A rejected batch delivered no context; knowledge never counts as reading a user file.
        admittedRanges.forEach { (name, ranges) -> readRanges.getOrPut(name) { mutableListOf() }.addAll(ranges) }
        return result
    }

    override suspend fun propose(response: JsonObject, snapshot: AssistantSnapshot): AssistantProposal? {
        require(response.keys.all { it in setOf("message", "read", "operations") }) { "Unknown Rime response field" }
        val operations = response["operations"] as? JsonArray ?: return null
        if (operations.isEmpty()) return null
        require((response["read"] as? JsonArray).isNullOrEmpty()) { "Read requests cannot include writes" }
        require(operations.size <= RimeAssistantFiles.MAX_WRITES)
        check(isCurrent(snapshot)) { context.getString(R.string.rime_assistant_stale) }
        val copy = bound(snapshot)
        val changes = linkedMapOf<String, String>()
        operations.forEach { element ->
            val operation = element as? JsonObject ?: error("Invalid Rime operation")
            require(operation.keys == setOf("type", "path", "expectedSha256", "content")) { "Unknown Rime operation field" }
            require(string(operation, "type") == "write_file") { "Unsupported Rime operation" }
            val name = string(operation, "path")
            require(RimeAssistantFiles.allowed(name) && name !in changes) { "Invalid or duplicate Rime filename: $name" }
            val original = copy.files[name]
            val hash = operation.getValue("expectedSha256")
            require(if (original == null) hash == JsonNull else hash is JsonPrimitive && hash.isString && hash.content == original.sha256) {
                "Rime source hash does not match: $name"
            }
            if (original != null) require(readCompletely(name, original.content.lines().size)) {
                "Read the complete original file before replacing $name"
            }
            changes[name] = string(operation, "content")
        }
        withContext(Dispatchers.IO) { RimeAssistantFiles.validateChanges(copy, changes) }
        val summary = (response["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            .ifBlank { context.getString(R.string.rime_assistant_proposal, changes.size) }
        val diff = withContext(Dispatchers.Default) {
            changes.entries.joinToString("\n\n") { (name, text) -> difference(name, copy.files[name]?.content, text) }
        }
        val admitted = changes.toMap()
        val generation = proposalGeneration
        val expected: Map<String, String?> = copy.expected + admitted.keys.filter { it !in copy.files }.associateWith { null }
        // The approved proposal owns this immutable base; clearing conversational baseline after
        // apply must not prevent its explicit reapply once undo restores that exact base.
        return AssistantProposal(summary, diff, canReapply = { matches(copy, expected, generation) }, apply = {
            check(matches(copy, expected, generation)) { context.getString(R.string.rime_assistant_stale) }
            val record = save(copy, admitted)
            // A normal return is the owner's committed outcome, not a new admission point.
            // Post-commit identity checks can fail after the files have been installed and
            // would prevent pending-proposal consumption. Keep the receipt while this page
            // is valid; every later use checks its original target again before any write.
            if (valid) lastUndo = record
            baseline = null
            readRanges.clear()
            context.getString(R.string.rime_assistant_saved, admitted.size)
        })
    }

    private fun readCompletely(name: String, lines: Int): Boolean {
        var next = 1
        readRanges[name].orEmpty().sortedBy { it.first }.forEach { range ->
            if (range.first > next) return false
            next = maxOf(next, range.last + 1)
        }
        return next > lines
    }

    private fun difference(name: String, before: String?, after: String): String = buildString {
        if (before != null && (lineEnding(before) != lineEnding(after) || (before != after && before.lines() == after.lines()))) {
            append(context.getString(R.string.rime_assistant_line_endings, lineEnding(before), lineEnding(after))).append('\n')
        }
        append(AssistantUnifiedDiff.diff(before.orEmpty(), after, if (before == null) "/dev/null" else name, name))
        if (before == null && after.isEmpty()) append("--- /dev/null\n+++ ").append(name).append("\n@@ -0,0 +0,0 @@\n")
    }

    private fun lineEnding(text: String): String {
        val kinds = Regex("\r\n|\n|\r").findAll(text).map { match ->
            when (match.value) { "\r\n" -> "CRLF"; "\r" -> "CR"; else -> "LF" }
        }.toSet()
        return if (kinds.isEmpty()) "none" else kinds.sorted().joinToString("+")
    }

    private fun lineNumber(request: JsonObject, name: String, default: Int): Int {
        val value = request[name] ?: return default
        require(value is JsonPrimitive && !value.isString && value.intOrNull != null) { "Rime $name must be an integer" }
        return value.int
    }

    private fun string(value: JsonObject, name: String): String =
        (value[name] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("Rime $name must be a string")

    companion object {
        private const val MAX_READ_REQUESTS = 8
        private const val MAX_READ_LINES = 1000
        private const val MAX_READ_CHARACTERS = 64 * 1024
        private const val MAX_READ_RESULT_BYTES = AssistantProtocol.MAX_RESPONSE - 16 * 1024
    }
}
