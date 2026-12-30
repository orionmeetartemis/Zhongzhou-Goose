/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.layout

import android.content.Context
import android.view.View
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.input.voice.js.JsAppButtonBinding
import org.fcitx.fcitx5.android.input.voice.js.JsVoiceProviders
import org.fcitx.fcitx5.android.input.voice.js.JsVoiceServices
import org.fcitx.fcitx5.android.ui.main.settings.assistant.*
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutDocument
import org.fcitx.fcitx5.android.ui.main.settings.behavior.data.LayoutEditTarget
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorKeyPosition
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils
import java.security.MessageDigest

internal data class LayoutAssistantJsAppAction(
    val id: String,
    val pluginId: String,
    val appId: String,
    val label: String,
    val pluginLabel: String,
    val sourceFingerprint: String,
) {
    fun json(): JsonObject = buildJsonObject {
        put("id", id); put("pluginId", pluginId); put("appId", appId)
        put("label", label); put("pluginLabel", pluginLabel); put("sourceFingerprint", sourceFingerprint)
    }
}

/** Script reads and hashes run on IO. The catalog identity check never reads script contents. */
internal class LayoutAssistantJsAppCatalog(
    val actions: List<LayoutAssistantJsAppAction>,
    val plugins: List<JsVoiceProviders.Spec> = emptyList(),
    val isCurrent: () -> Boolean,
) {
    companion object {
        fun capture(
            providers: () -> List<JsVoiceProviders.Spec> = JsVoiceProviders::all,
            readScript: (JsVoiceProviders.Spec) -> String = JsVoiceProviders::readScript,
        ): LayoutAssistantJsAppCatalog {
            val revision = JsVoiceServices.sourceRevision
            val specs = providers().toList()
            val actions = specs.flatMap { spec ->
                val apps = spec.apps.mapNotNull { app -> JsAppButtonBinding.encode(spec.id, app.id)?.let { it to app } }
                if (apps.isEmpty()) return@flatMap emptyList()
                val script = runCatching { readScript(spec) }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: return@flatMap emptyList()
                val source = when (val value = spec.source) {
                    is JsVoiceProviders.Source.Asset -> "asset:" + value.path
                    is JsVoiceProviders.Source.Imported -> "imported:" + value.file.absolutePath
                }
                val fingerprint = sha256(buildJsonObject {
                    put("source", source); put("script", sha256(script))
                    put("id", spec.id); put("label", spec.label); put("version", spec.version)
                    put("hosts", JsonArray(spec.hosts.sorted().map(::JsonPrimitive))); put("sampleRate", spec.sampleRate)
                    put("builtIn", spec.builtIn); put("originName", spec.originName)
                    put("hasVoice", spec.hasVoice); put("overridesBuiltIn", spec.overridesBuiltIn)
                    put("apps", JsonArray(spec.apps.sortedBy { it.id }.map { it.json() }))
                }.toString())
                apps.map { (id, app) -> LayoutAssistantJsAppAction(id, spec.id, app.id, app.label, spec.label, fingerprint) }
            }.sortedBy { it.id }
            // An ambiguous catalog must never authorize a new binding.
            val unique = actions.groupBy { it.id }.filterValues { it.size == 1 }.values.map { it.single() }
            return LayoutAssistantJsAppCatalog(unique, specs) {
                revision == JsVoiceServices.sourceRevision && specs == providers()
            }
        }

        private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}

internal data class LayoutAssistantState(
    val profile: String,
    val entryKey: String,
    val target: LayoutEditTarget,
    val selectedKey: EditorKeyPosition?,
    val orientation: String,
    val composing: Boolean,
    val document: LayoutDocument,
    val textEditing: Boolean = false,
) {
    fun sameSource(other: LayoutAssistantState?): Boolean = other != null && this == other

    fun sameTarget(other: LayoutAssistantState?): Boolean = other != null && copy(document = other.document) == other

    fun context(jsAppActions: List<LayoutAssistantJsAppAction> = emptyList()): JsonObject = buildJsonObject {
        put("jsAppActions", JsonArray(jsAppActions.map { it.json() }))
        put("profile", profile); put("entryKey", entryKey)
        put("layout", target.layout); put("subMode", target.subMode)
        val storage = LayoutJsonUtils.parseEntryKey(entryKey)
        put("storageLabel", storage?.subLayout)
        put("editingBaseRows", storage?.subLayout == null)
        put("variant", if (target.split) "split" else "docked")
        put("orientation", orientation); put("composing", composing); put("textEditing", textEditing)
        put("selectedKey", selectedKey?.let { buildJsonObject { put("row", it.row); put("column", it.key) } } ?: JsonNull)
        put("rows", LayoutAssistantPatch.toJson(document.entries[entryKey]))
        val base = LayoutJsonUtils.baseLayoutNameFromEntryKey(entryKey)
        val owner = LayoutJsonUtils.auxBarOwnerKey(entryKey)
        put("metadata", buildJsonObject {
            put("candidateFilterMode", document.filterModes.effectiveFilterMode(owner).value)
            put("candidateFilterModeOverride", document.filterModes[owner]?.value?.let(::JsonPrimitive) ?: JsonNull)
            put("auxBarDisabled", owner in document.auxConfigs && (document.auxConfigs[owner] == null || document.auxConfigs[owner]?.isDisabled == true))
            put("heightOwner", owner)
            put("height", document.heights[owner]?.let(::JsonPrimitive) ?: JsonNull)
            put("landscapeHeight", document.landscapeHeights[owner]?.let(::JsonPrimitive) ?: JsonNull)
            put("baseCandidateFilterMode", document.filterModes.effectiveFilterMode(base).value)
            put("baseHeight", document.heights[base]?.let(::JsonPrimitive) ?: JsonNull)
            put("baseLandscapeHeight", document.landscapeHeights[base]?.let(::JsonPrimitive) ?: JsonNull)
            put("auxOwner", owner)
            put("auxConfig", document.auxConfigs[owner]?.takeUnless { it.isDisabled }?.let { config -> buildJsonObject {
                put("position", if (config.position == AuxBarPosition.AbovePreedit) "above_preedit" else config.position.name.lowercase())
                put("sizePercent", config.sizePercent)
                put("tabVisibleCount", config.tabVisibleCount); put("pinLastKey", config.pinLastKey)
            } } ?: JsonNull)
            put("auxKeys", LayoutAssistantPatch.toJson(document.auxKeys[owner].orEmpty()))
        })
        put("availableEntries", JsonArray(document.entries.keys.sorted().map(::JsonPrimitive)))
    }

    /** SHA-256 of the whole editor document and the available App sources. */
    fun fingerprint(jsAppActions: List<LayoutAssistantJsAppAction> = emptyList()): String {
        val full = buildJsonObject {
            put("context", context(jsAppActions))
            put("entries", LayoutAssistantPatch.toJson(document.entries))
            put("heights", LayoutAssistantPatch.toJson(document.heights))
            put("landscapeHeights", LayoutAssistantPatch.toJson(document.landscapeHeights))
            put("filterModes", LayoutAssistantPatch.toJson(document.filterModes.mapValues { it.value.value }))
            put("auxKeys", LayoutAssistantPatch.toJson(document.auxKeys))
            // Keep T9 content local to the digest, including inactive bars and other owners.
            put("auxConfigs", buildJsonObject {
                document.auxConfigs.forEach { (key, config) ->
                    put(key, config?.let {
                        buildJsonObject {
                            put("position", it.position.name); put("sizePercent", it.sizePercent)
                            put("tabVisibleCount", it.tabVisibleCount); put("pinLastKey", it.pinLastKey)
                            put("filterMode", it.filterMode.value)
                            put("t9", it.t9?.let(LayoutJsonUtils::auxBarT9ConfigToJson) ?: JsonNull)
                            put("disabledJson", it.disabledJson ?: JsonNull)
                        }
                    } ?: JsonNull)
                }
            })
        }
        fun canonical(value: JsonElement): JsonElement = when (value) {
            is JsonObject -> JsonObject(value.toSortedMap().mapValues { canonical(it.value) })
            is JsonArray -> JsonArray(value.map(::canonical))
            else -> value
        }
        return MessageDigest.getInstance("SHA-256").digest(canonical(full).toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}

/** The Activity owns live data. This adapter only retains detached, immutable source documents. */
internal class LayoutAssistantWorkspace(
    private val context: Context,
    private val finishEditing: () -> Boolean,
    private val currentState: () -> LayoutAssistantState?,
    private val renderPreview: (LayoutAssistantState, LayoutDocument) -> View,
    private val applyDocument: (LayoutAssistantState, LayoutDocument) -> Unit,
    private val currentJsApps: () -> LayoutAssistantJsAppCatalog = { LayoutAssistantJsAppCatalog.capture() },
) : AssistantWorkspace {
    override val kind = "layout"
    private data class Bound(val snapshot: AssistantSnapshot, val state: LayoutAssistantState, val jsApps: LayoutAssistantJsAppCatalog, val epoch: Long) {
        val menus = lazy { LayoutMenuCapabilities() }
    }
    private var bound: Bound? = null
    private var proposalEpoch = 0L
    private var appliedTarget: LayoutAssistantState? = null

    override suspend fun capture(): AssistantSnapshot = captureState(finishEdits = true)

    override suspend fun captureForRestore(): AssistantSnapshot = captureState(finishEdits = false)

    private suspend fun captureState(finishEdits: Boolean): AssistantSnapshot = withContext(Dispatchers.Main.immediate) {
        if (finishEdits) check(finishEditing()) { context.getString(R.string.layout_assistant_finish_key) }
        val state = checkNotNull(currentState()) { context.getString(R.string.layout_assistant_unavailable) }
        revoke()
        val epoch = proposalEpoch
        val jsApps = withContext(Dispatchers.IO) { currentJsApps() }
        check(epoch == proposalEpoch && state.sameSource(currentState()) && jsApps.isCurrent()) { context.getString(R.string.layout_assistant_stale) }
        val payload = state.context(jsApps.actions)
        require(payload.toString().length <= 256 * 1024) { context.getString(R.string.layout_assistant_context_large) }
        val snapshot = AssistantSnapshot(state.profile+" / "+state.entryKey, state.fingerprint(jsApps.actions), payload,
            recoveryFingerprint = state.copy(selectedKey = null).fingerprint(jsApps.actions))
        bound = Bound(snapshot, state, jsApps, epoch)
        appliedTarget = null
        snapshot
    }

    private fun checked(snapshot: AssistantSnapshot): Bound = checkNotNull(bound?.takeIf { it.snapshot == snapshot }) {
        context.getString(R.string.layout_assistant_stale)
    }
    private fun revoke() {
        bound = null
        appliedTarget = null
        proposalEpoch++
    }

    private fun catalogIsCurrent(value: Bound): Boolean {
        if (bound !== value) return false
        if (value.jsApps.isCurrent()) return true
        revoke()
        return false
    }

    private suspend fun appsAreCurrent(value: Bound): Boolean {
        val (current, menusCurrent) = withContext(Dispatchers.IO) {
            currentJsApps() to (!value.menus.isInitialized() || value.menus.value.isCurrent())
        }
        val matches = menusCurrent && catalogIsCurrent(value) && current.isCurrent() && value.jsApps.actions == current.actions
        if (!matches && bound === value) revoke()
        return matches
    }

    private suspend fun requireCurrent(snapshot: AssistantSnapshot): Bound {
        val value = checked(snapshot)
        check(appsAreCurrent(value) && bound === value && value.state.sameSource(currentState())) {
            context.getString(R.string.layout_assistant_stale)
        }
        return value
    }

    override suspend fun isCurrent(snapshot: AssistantSnapshot): Boolean = withContext(Dispatchers.Main.immediate) {
        val value = bound?.takeIf { it.snapshot == snapshot } ?: return@withContext false
        appsAreCurrent(value) && bound === value && value.state.sameSource(currentState())
    }
    /** A draft can return to this exact base through undo; switching targets permanently revokes it. */
    fun invalidateIfChanged(restoredHistory: Boolean = false): Boolean {
        val value = bound ?: return false
        val current = currentState()
        // Only the synchronous editor history restore can acknowledge its own selection restoration.
        if (restoredHistory && value.state.sameSource(current)) appliedTarget = null
        if (!value.jsApps.isCurrent() || !(appliedTarget ?: value.state).sameTarget(current)) {
            revoke()
            return true
        }
        return !value.state.sameSource(current)
    }

    fun hasCurrentTarget(): Boolean = bound?.let { catalogIsCurrent(it) && (appliedTarget ?: it.state).sameTarget(currentState()) } == true

    /** Read-only: restore the AI-cleared selection only with the full source document and target back. */
    fun sourceForHistoryRestore(): LayoutAssistantState? {
        val value = bound ?: return null
        if (!catalogIsCurrent(value)) return null
        val expected = appliedTarget ?: return null
        val current = currentState() ?: return null
        return value.state.takeIf { expected.sameTarget(current) && it.copy(selectedKey = current.selectedKey).sameSource(current) }
    }

    override suspend fun systemPrompt(): String = withContext(Dispatchers.IO) {
        val paths = listOf("system.md", "SKILL.md", "references/format.md", "references/keys.md", "references/actions.md")
        val docs = paths.map { name -> name to context.assets.open("assistants/layout/"+name).bufferedReader().use { it.readText() } }
        require(docs.sumOf { it.second.length } <= 96 * 1024) { "The bundled layout grammar exceeds its size limit" }
        docs.joinToString("\n\n") { (name, text) -> "[Bundled document: "+name+"; chars="+text.length+"]\n"+text }
    }

    override suspend fun read(requests: JsonArray, snapshot: AssistantSnapshot): JsonObject {
        val binding = withContext(Dispatchers.Main.immediate) { requireCurrent(snapshot) }
        require(requests.size in 1..4) { "Expected 1–4 read requests" }
        val payload = withContext(Dispatchers.IO) {
            val documents = mapOf("skill" to "SKILL.md") + listOf("format", "keys", "actions", "configuration", "special-layouts", "troubleshooting", "verification", "sources").associateWith { "references/"+it+".md" }
            val examples = context.assets.list("assistants/layout/examples").orEmpty().filter { Regex("[A-Za-z0-9_.-]+[.]json").matches(it) }.toSet()
            var remaining = 64 * 1024
            JsonArray(requests.map { raw ->
                val req = raw as? JsonObject ?: error("A read request must be an object")
                val type = (req["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("Missing read type")
                require(req.keys.all { it == "type" || it == "name" }) { "Unknown read field" }
                if (type == "context") {
                    require(req.keys == setOf("type")) { "context has no parameters" }
                    buildJsonObject { put("type", "context"); put("context", binding.snapshot.context) }
                } else if (type in LayoutPluginCapabilities.types || type in LayoutMenuCapabilities.types) {
                    val name = req["name"]?.let { value ->
                        (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("Invalid capability name")
                    }
                    val result = if (type in LayoutMenuCapabilities.types) binding.menus.value.read(type, name)
                        else LayoutPluginCapabilities.read(binding.jsApps, type, name)
                    remaining -= result.toString().length
                    require(remaining >= 0) { "Capability metadata exceeds the read budget. Request fewer entries." }
                    result
                } else {
                    val name = (req["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("Missing document name")
                    val path = when (type) {
                        "document" -> documents[name] ?: error("Unknown layout document")
                        "example" -> { require(name in examples) { "Unknown bundled example" }; "examples/"+name }
                        else -> error("Unknown layout read type")
                    }
                    val text = context.assets.open("assistants/layout/"+path).bufferedReader().use { it.readText() }
                    val limit = minOf(32 * 1024, remaining).coerceAtLeast(0)
                    val excerpt = text.take(limit); remaining -= excerpt.length
                    buildJsonObject { put("type", type); put("name", name); put("text", excerpt); put("totalChars", text.length); put("truncated", text.length > excerpt.length) }
                }
            })
        }
        withContext(Dispatchers.Main.immediate) { requireCurrent(snapshot) }
        return buildJsonObject { put("results", payload) }
    }

    private fun reviewDocument(document: LayoutDocument, entry: String): String {
        val owner = LayoutJsonUtils.auxBarOwnerKey(entry)
        val value = buildJsonObject {
            put("entryKey", entry); put("rows", LayoutAssistantPatch.toJson(document.entries[entry]))
            put("candidateFilterMode", document.filterModes.effectiveFilterMode(owner).value)
            put("candidateFilterModeOverride", document.filterModes[owner]?.value?.let(::JsonPrimitive) ?: JsonNull)
            put("auxBarDisabled", owner in document.auxConfigs && (document.auxConfigs[owner] == null || document.auxConfigs[owner]?.isDisabled == true))
            put("heightOwner", owner)
            put("height", document.heights[owner]?.let(::JsonPrimitive) ?: JsonNull)
            put("landscapeHeight", document.landscapeHeights[owner]?.let(::JsonPrimitive) ?: JsonNull)
            put("auxConfig", document.auxConfigs[owner]?.takeUnless { it.isDisabled }?.let { config -> buildJsonObject {
                put("position", if (config.position == AuxBarPosition.AbovePreedit) "above_preedit" else config.position.name.lowercase())
                put("sizePercent", config.sizePercent)
                put("tabVisibleCount", config.tabVisibleCount); put("pinLastKey", config.pinLastKey)
            } } ?: JsonNull)
            put("auxKeys", LayoutAssistantPatch.toJson(document.auxKeys[owner].orEmpty()))
        }
        return AssistantUnifiedDiff.stableJson(value)
    }

    override suspend fun propose(response: JsonObject, snapshot: AssistantSnapshot): AssistantProposal? {
        val binding = withContext(Dispatchers.Main.immediate) { requireCurrent(snapshot) }
        val source = binding.state
        require(response.keys.all { it in setOf("message", "read", "operations") }) { "Unknown response field" }
        val operations = response["operations"] as? JsonArray
        require(response["operations"] == null || operations != null) { "operations must be an array" }
        if (operations.isNullOrEmpty()) return null
        val result = withContext(Dispatchers.IO) {
            LayoutAssistantPatch.apply(source.document, source.entryKey, operations, isTextEditingLayout = source.textEditing,
                jsAppActionIds = binding.jsApps.actions.mapTo(mutableSetOf()) { it.id }, menus = { binding.menus.value.targets })
        }
        check(result.document != source.document) { context.getString(R.string.layout_assistant_no_changes) }
        val reviewDiff = withContext(Dispatchers.Default) {
            AssistantUnifiedDiff.diff(
                reviewDocument(source.document, source.entryKey),
                reviewDocument(result.document, source.entryKey),
            )
        }
        val view = withContext(Dispatchers.Main.immediate) {
            requireCurrent(snapshot)
            renderPreview(source, result.document)
        }
        return AssistantProposal(
            summary = context.getString(R.string.layout_assistant_proposal),
            diff = reviewDiff,
            preview = view,
            canReapply = {
                withContext(Dispatchers.Main.immediate) { bound === binding && isCurrent(snapshot) }
            },
            apply = {
                withContext(Dispatchers.Main.immediate) {
                    requireCurrent(snapshot) // Re-read the current scripts on IO before the final main-thread gate.
                    // No suspension is allowed between the final comparison and the single restore.
                    check(finishEditing()) { context.getString(R.string.layout_assistant_finish_key) }
                    check(catalogIsCurrent(binding) && proposalEpoch == binding.epoch && source.sameSource(currentState())) {
                        context.getString(R.string.layout_assistant_stale)
                    }
                    applyDocument(source, result.document)
                    appliedTarget = currentState()
                    context.getString(R.string.layout_assistant_applied)
                }
            },
        )
    }
}
