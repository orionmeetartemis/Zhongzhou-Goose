/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant

import android.content.Context
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.fcitx.fcitx5.android.utils.FileUtil
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID

/** Detached data only: never persist an editor, credentials, grants or read-result contents. */
internal data class AssistantPendingRecord(
    val target: String,
    val fingerprint: String,
    val connection: AssistantConnection,
    val response: JsonObject,
    val readBatches: List<JsonArray>,
    val summary: String,
    val diff: String,
)

internal data class AssistantStoredPending(val token: String, val record: AssistantPendingRecord)

/**
 * One last reviewed proposal per workspace kind, outside both system and user-data backups.
 * A new page/request owns a UUID even before it has a proposal; older pages may neither save
 * over nor clear that ownership. Restoration still has to re-read and re-propose in the workspace.
 */
internal class AssistantPendingStore(context: Context, kind: String) {
    private val deviceProtected = ContextCompat.isDeviceProtectedStorage(context)
    private val context = context.applicationContext
    private val kind = kind.also { AssistantHistoryCodec.key(it) }
    // Computing this identity performs no directory access. The actual noBackupFilesDir is
    // resolved on IO below; Android places it under the credential-protected data directory.
    private val ownerKey by lazy {
        check(!deviceProtected && !ContextCompat.isDeviceProtectedStorage(context)) { "Assistant pending data requires credential-protected storage" }
        File(context.applicationInfo.dataDir, "no_backup/assistant_pending/$kind.json").absoluteFile.normalize().path
    }
    private val stateFile by lazy {
        check(!deviceProtected && !ContextCompat.isDeviceProtectedStorage(context)) { "Assistant pending data requires credential-protected storage" }
        File(context.noBackupFilesDir, "assistant_pending/$kind.json").absoluteFile.normalize()
    }
    private val pathLock by lazy {
        synchronized(pathLocks) { pathLocks.getOrPut(stateFile.absolutePath) { Any() } }
    }

    /** An explicit new send may replace even a corrupt old record, without decoding it. */
    suspend fun begin(): String {
        FcitxDaemon.requireUserDataAvailable()
        val token = UUID.randomUUID().toString()
        // Reserve before the first suspension: IO scheduling cannot let an older begin
        // replace a newer begin, and the previous proposal loses its apply capability now.
        synchronized(memoryTokens) { memoryTokens[ownerKey] = token }
        return locked { writeState(token, null); token }
    }

    /** Corruption and IO failures are reported without deleting or resetting the stored data. */
    suspend fun read(): AssistantStoredPending? = locked {
        val state = readState() ?: return@locked null
        val pending = state.pending?.let { AssistantStoredPending(state.token, decodeRecord(it)) }
        adoptIfUnreserved(state.token)
        pending
    }

    suspend fun save(token: String, record: AssistantPendingRecord): Boolean = locked {
        if (!validToken(token) || readState()?.token != token) return@locked false
        adoptIfUnreserved(token)
        if (!isCurrentInMemory(token)) return@locked false
        writeState(token, encodeRecord(validated(record)))
    }

    /** Ownership depends on the envelope token, including an envelope with no pending record. */
    suspend fun isCurrent(token: String): Boolean = locked {
        if (!validToken(token) || readState()?.token != token) return@locked false
        adoptIfUnreserved(token)
        isCurrentInMemory(token)
    }

    /** No suspension or disk access: use immediately before a restored proposal can mutate. */
    fun isCurrentInMemory(token: String): Boolean = synchronized(memoryTokens) {
        memoryTokens[ownerKey] == token
    }

    suspend fun clear(token: String): Boolean {
        FcitxDaemon.requireUserDataAvailable()
        if (!validToken(token)) return false
        val replacement = UUID.randomUUID().toString()
        var reserved = reserveClear(token, replacement, adopt = false)
        if (!reserved && synchronized(memoryTokens) { memoryTokens.containsKey(ownerKey) }) return false
        return locked {
            if (readState()?.token != token) return@locked false
            if (!reserved) reserved = reserveClear(token, replacement, adopt = true)
            reserved && writeState(replacement, null)
        }
    }

    private fun adoptIfUnreserved(token: String) = synchronized(memoryTokens) {
        if (!memoryTokens.containsKey(ownerKey)) memoryTokens[ownerKey] = token
    }

    private fun reserveClear(token: String, replacement: String, adopt: Boolean): Boolean = synchronized(memoryTokens) {
        val current = memoryTokens[ownerKey]
        if (current == token || (adopt && current == null)) {
            memoryTokens[ownerKey] = replacement
            true
        } else false
    }

    private suspend fun <T> locked(operation: () -> T): T = withContext(Dispatchers.IO) {
        FcitxDaemon.requireUserDataAvailable()
        synchronized(pathLock) {
            FcitxDaemon.requireUserDataAvailable()
            operation()
        }
    }

    private data class State(val token: String, val pending: JsonObject?)

    /** Complete migration from the Android AtomicFile layout and discard interrupted writes. */
    private fun recoverAtomicArtifacts() {
        val legacyBackup = File(stateFile.path + ".bak")
        val legacyNew = File(stateFile.path + ".new")
        val temporary = File(stateFile.path + ".tmp")
        for (file in listOf(stateFile, legacyBackup, legacyNew, temporary)) {
            if (file.exists() && !file.isFile) throw IOException("Invalid assistant pending state file")
        }
        if (!stateFile.exists()) {
            when {
                legacyBackup.isFile -> FileUtil.replaceAtomically(legacyBackup, stateFile)
                legacyNew.isFile -> FileUtil.replaceAtomically(legacyNew, stateFile)
            }
        }
        for (file in listOf(legacyBackup, legacyNew, temporary)) {
            if (file.exists() && !file.delete()) throw IOException("Unable to remove stale assistant pending state")
        }
    }

    private fun readState(): State? {
        recoverAtomicArtifacts()
        if (!stateFile.exists()) return null
        val bytes = stateFile.inputStream().use(::boundedBytes)
        val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        val state = Json.parseToJsonElement(text).jsonObject
        require(state.keys == setOf("version", "token") || state.keys == setOf("version", "token", "pending")) {
            "Unknown assistant pending envelope field"
        }
        val version = state["version"] as? JsonPrimitive
        require(version != null && !version.isString && version.intOrNull == 1) { "Unsupported assistant pending version" }
        val token = string(state, "token", 36)
        require(validToken(token)) { "Invalid assistant pending token" }
        val pending = state["pending"]
        require(pending == null || pending is JsonObject) { "Invalid assistant pending record" }
        return State(token, pending as? JsonObject)
    }

    private fun writeState(token: String, pending: JsonObject?): Boolean {
        if (!isCurrentInMemory(token)) return false
        val text = buildJsonObject {
            put("version", 1); put("token", token)
            if (pending != null) put("pending", pending)
        }.toString()
        val encoded = Charsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(text))
        require(encoded.remaining() <= MAX_BYTES) { "Assistant pending state exceeds the byte limit" }
        val bytes = ByteArray(encoded.remaining()).also { encoded.get(it) }
        val parent = checkNotNull(stateFile.parentFile)
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Unable to create assistant pending directory")
        recoverAtomicArtifacts()
        val temporary = File(stateFile.path + ".tmp")
        if (temporary.exists() && !temporary.isFile) throw IOException("Invalid assistant pending state file")
        FcitxDaemon.requireUserDataAvailable()
        if (!isCurrentInMemory(token)) return false
        FileUtil.writeAtomically(stateFile) { output ->
            output.write(bytes)
            output.flush()
        }
        return isCurrentInMemory(token)
    }

    private fun boundedBytes(input: InputStream): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > MAX_BYTES - result.size()) throw IOException("Assistant pending state exceeds the byte limit")
            result.write(buffer, 0, count)
        }
        return result.toByteArray()
    }

    private fun validated(record: AssistantPendingRecord): AssistantPendingRecord {
        require(record.target.isNotBlank() && record.target.length <= MAX_TARGET) { "Invalid assistant pending target" }
        require(record.fingerprint.isNotBlank() && record.fingerprint.length <= MAX_FINGERPRINT) { "Invalid assistant pending fingerprint" }
        require(record.summary.length <= MAX_SUMMARY && record.diff.length <= MAX_DIFF) { "Assistant pending review exceeds the text limit" }
        val connection = record.connection
        require(connection.model.isNotBlank() && connection.model.length <= 256 && connection.revision.length <= 128) {
            "Invalid assistant pending connection identity"
        }
        AssistantProtocol.endpoint(connection)
        val response = AssistantProtocol.reply(record.response.toString())
        require(record.readBatches.size <= 4 && record.readBatches.all { it.size <= 16 }) { "Too many assistant pending read requests" }
        val batches = record.readBatches.map { batch -> JsonArray(batch.map(::readRequest)) }
        return record.copy(response = response, readBatches = batches)
    }

    /** Only original, flat request parameters are accepted; result text has no storage field. */
    private fun readRequest(raw: JsonElement): JsonObject {
        val request = raw as? JsonObject ?: error("Invalid assistant pending read request")
        val type = string(request, "type", 32)
        val allowed = when (type) {
            "context" -> setOf("type")
            "document", "example" -> setOf("type", "name")
            "read_file" -> setOf("type", "path", "startLine", "endLine")
            "read_knowledge" -> setOf("type", "path", "offset", "limit")
            else -> error("Unknown assistant pending read request")
        }
        require(request.keys.all { it in allowed }) { "Unknown assistant pending read field" }
        if (type in setOf("document", "example")) string(request, "name", MAX_TARGET)
        if (type in setOf("read_file", "read_knowledge")) string(request, "path", MAX_TARGET)
        for (name in listOf("startLine", "endLine", "offset", "limit")) {
            val value = request[name] ?: continue
            require(value is JsonPrimitive && !value.isString && value.intOrNull != null && value.int >= if (name == "offset") 0 else 1) {
                "Invalid assistant pending read range"
            }
        }
        return buildJsonObject { request.forEach { (key, value) -> put(key, value) } }
    }

    private fun encodeRecord(record: AssistantPendingRecord): JsonObject = buildJsonObject {
        put("target", record.target); put("fingerprint", record.fingerprint)
        put("connection", buildJsonObject {
            put("endpoint", record.connection.endpoint); put("model", record.connection.model)
            put("protocol", record.connection.protocol); put("revision", record.connection.revision)
            if (record.connection.openCodeCompat) put("openCodeCompat", true)
            if (record.connection.codexCompat) put("codexCompat", true)
        })
        put("response", record.response); put("readBatches", JsonArray(record.readBatches))
        put("summary", record.summary); put("diff", record.diff)
    }

    private fun decodeRecord(value: JsonObject): AssistantPendingRecord {
        require(value.keys == setOf("target", "fingerprint", "connection", "response", "readBatches", "summary", "diff")) {
            "Unknown assistant pending record field"
        }
        val connection = value.getValue("connection").jsonObject
        val baseConnectionKeys = setOf("endpoint", "model", "protocol", "revision")
        val allowedConnectionKeys = baseConnectionKeys + setOf("openCodeCompat", "codexCompat")
        require(connection.keys.all { it in allowedConnectionKeys } && connection.keys.containsAll(baseConnectionKeys)) {
            "Unknown assistant pending connection field"
        }
        fun optionalFlag(name: String): Boolean {
            val raw = connection[name] ?: return false
            require(raw is JsonPrimitive && !raw.isString && raw.booleanOrNull != null) {
                "Invalid assistant pending connection field"
            }
            return raw.boolean
        }
        val openCodeCompat = optionalFlag("openCodeCompat")
        val codexCompat = optionalFlag("codexCompat")
        require(!(openCodeCompat && codexCompat)) { "Conflicting assistant pending compatibility fields" }
        return validated(AssistantPendingRecord(
            target = string(value, "target", MAX_TARGET),
            fingerprint = string(value, "fingerprint", MAX_FINGERPRINT),
            connection = AssistantConnection(
                endpoint = string(connection, "endpoint", 4096),
                model = string(connection, "model", 256),
                protocol = string(connection, "protocol", 32),
                revision = string(connection, "revision", 128),
                openCodeCompat = openCodeCompat,
                codexCompat = codexCompat,
            ),
            response = value.getValue("response").jsonObject,
            readBatches = value.getValue("readBatches").jsonArray.map { it.jsonArray },
            summary = string(value, "summary", MAX_SUMMARY),
            diff = string(value, "diff", MAX_DIFF),
        ))
    }

    private fun string(value: JsonObject, key: String, limit: Int): String {
        val text = value[key] as? JsonPrimitive
        require(text != null && text.isString && text.content.length <= limit) { "Invalid assistant pending string field" }
        return text.content
    }

    private fun validToken(value: String): Boolean = value.length == 36 && runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    private companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
        const val MAX_TARGET = 4096
        const val MAX_FINGERPRINT = 256
        const val MAX_SUMMARY = 32 * 1024
        const val MAX_DIFF = 1024 * 1024
        val pathLocks = mutableMapOf<String, Any>()
        val memoryTokens = mutableMapOf<String, String>()
    }
}
