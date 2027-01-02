/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.content.ClipData
import android.content.ContentResolver
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.net.Uri
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContentKey
import org.fcitx.fcitx5.android.utils.Locales
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * The single production owner for the selected Foxy clipboard-sync registration.
 *
 * Selection is deliberately an exact, persisted identity. This class never chooses the first
 * provider in a catalog: a selection must be unique, enabled, unlocked, and still carry the
 * same source digest when the script is read and before every JS callback.
 */
internal class JsClipboardSyncOwner(
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
    private val locale: () -> String = { Locales.uiLanguageTag },
    private val directBoot: () -> Boolean = { FcitxApplication.getInstance().isDirectBootMode },
    private val selection: SelectionSource = DefaultSelectionSource,
    private val providers: ProviderSource = DefaultProviderSource,
    private val readScript: (JsVoiceProviders.Spec) -> String = JsVoiceProviders::readScript,
    private val rememberRemoteEcho: (ClipboardContentKey) -> Unit = {},
) {
    private val nextTimerId = AtomicLong()
    private val clipboardManager by lazy {
        FcitxApplication.getInstance().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }
    private val clipboardAdapter = object : JsClipboardSyncClipboardAdapter {
        override suspend fun read(): JsClipboardSyncClipboardValue = withContext(Dispatchers.Main.immediate) {
            val clip = runCatching { clipboardManager.primaryClip }.getOrNull()
                ?: return@withContext JsClipboardSyncClipboardValue.Empty
            if (clip.itemCount == 0) return@withContext JsClipboardSyncClipboardValue.Empty
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val extras = clip.description.extras
                if (!JsClipboardSyncClipboardPolicy.allowsSyncRead(clip)) {
                    return@withContext JsClipboardSyncClipboardValue.Empty
                }
            }
            clip.getItemAt(0).text?.toString()?.takeIf { it.isNotEmpty() }
                ?.let(JsClipboardSyncClipboardValue::Text) ?: JsClipboardSyncClipboardValue.Empty
        }

        override suspend fun write(value: JsClipboardSyncClipboardValue) {
            when (value) {
                is JsClipboardSyncClipboardValue.Text -> {
                    rememberRemoteEcho(ClipboardContentKey(value.text))
                    withContext(Dispatchers.Main.immediate) {
                        clipboardManager.setPrimaryClip(jsAppClipboardTextClip(value.text))
                    }
                }

                is JsClipboardSyncClipboardValue.Media -> {
                    // Stage into the app-owned cache, import it into the clipboard history, and
                    // only then publish the staged content:// URI. The publish helper registers
                    // the echo fingerprint before setPrimaryClip and marks the clip remote plus
                    // already-imported, so neither this listener nor the history re-stage it.
                    JsClipboardSyncMediaPublish.publish(
                        context = FcitxApplication.getInstance(),
                        bytes = value.bytes,
                        mimeType = value.mimeType,
                        displayName = value.name,
                        sensitive = true,
                        local = value.local,
                        rememberEcho = { rememberRemoteEcho(ClipboardContentKey(it, uriEntry = true)) },
                        clipboardManager = clipboardManager,
                    )
                }

                JsClipboardSyncClipboardValue.Empty ->
                    error("Clipboard write requires text or media")
            }
        }
    }
    private val mediaAdapter = object : JsClipboardSyncMediaAdapter {
        override suspend fun read(resourceId: String): JsClipboardSyncClipboardValue.Media {
            val uri = Uri.parse(resourceId)
            require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Only content media URIs are allowed" }
            val context = FcitxApplication.getInstance()
            val mimeType = withContext(Dispatchers.Main.immediate) {
                val clip = clipboardManager.primaryClip ?: error("Clipboard media is unavailable")
                check(!isRemoteOrSensitive(clip)) { "Remote or sensitive media cannot be read" }
                check((0 until clip.itemCount).any { clip.getItemAt(it).uri == uri }) {
                    "Media URI is not in the current clipboard"
                }
                context.contentResolver.getType(uri) ?: "application/octet-stream"
            }
            val bytes = withContext(Dispatchers.IO) {
                val output = ByteArrayOutputStream()
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= JsClipboardSyncBindings.MEDIA_BYTES) { "Media exceeds its 20 MiB limit" }
                        output.write(buffer, 0, count)
                    }
                } ?: error("Clipboard media cannot be opened")
                output.toByteArray()
            }
            return JsClipboardSyncClipboardValue.Media(mimeType, bytes)
        }
    }

    private fun isRemoteOrSensitive(clip: ClipData): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val extras = clip.description.extras ?: return false
        return extras.getString(org.fcitx.fcitx5.android.common.ClipboardMetadata.EXTRA_SOURCE) ==
            org.fcitx.fcitx5.android.common.ClipboardMetadata.SOURCE_REMOTE ||
            extras.getBoolean(org.fcitx.fcitx5.android.data.clipboard.db.ClipboardEntry.IS_SENSITIVE)
    }

    internal enum class State { STOPPED, STARTING, RUNNING, REJECTED }

    internal enum class RejectReason {
        DIRECT_BOOT,
        DISABLED,
        NO_SELECTION,
        PROVIDER_MISSING_OR_AMBIGUOUS,
        SOURCE_DIGEST_MISMATCH,
        DECLARATION_CHANGED,
        STALE_SOURCE,
        PERMISSION_NOT_APPROVED,
        START_FAILED,
    }

    internal data class Binding(
        val candidate: JsClipboardSyncSelection.Candidate,
        val provider: JsClipboardSyncProviders.Entry,
        val source: String,
    ) {
        val identity: JsClipboardSyncPermissions.Identity get() = candidate.identity
        val providerId: String get() = candidate.id
    }

    internal sealed interface SelectionResult {
        data class Accepted(val binding: Binding) : SelectionResult
        data class Rejected(val reason: RejectReason) : SelectionResult
    }

    internal interface SelectionSource {
        fun selected(enabled: Boolean): JsClipboardSyncSelection.Candidate?
        fun snapshot(identity: JsClipboardSyncPermissions.Identity): JsClipboardSyncSelection.Candidate?
    }

    internal interface ProviderSource {
        fun resolve(providerId: String, enabled: Boolean): JsClipboardSyncProviders.Entry?
        fun matchCount(providerId: String): Int
    }

    private object DefaultSelectionSource : SelectionSource {
        override fun selected(enabled: Boolean) = JsClipboardSyncSelection.current.selected(enabled)
        override fun snapshot(identity: JsClipboardSyncPermissions.Identity) =
            JsClipboardSyncSelection.current.snapshot(identity)
    }

    private object DefaultProviderSource : ProviderSource {
        override fun resolve(providerId: String, enabled: Boolean) =
            JsClipboardSyncProviders.resolve(providerId, enabled)

        override fun matchCount(providerId: String): Int =
            JsClipboardSyncProviders.all().count { it.id == providerId }
    }

    private val lock = Any()
    private val localEntries = Semaphore(JsClipboardSyncSession.MAX_OUTSTANDING_CALLBACKS)
    private val sourceSwitch = Mutex()
    private val localEntryOrder = Mutex()
    private var generation = 0L
    private var openingJob: Job? = null
    private var activeTicket: JsClipboardSyncSourceGate.Ticket? = null
    private var activeSession: JsClipboardSyncSession? = null
    @Volatile private var lastRejection: RejectReason? = null

    fun state(): State = synchronized(lock) {
        when {
            activeSession != null -> State.RUNNING
            openingJob?.isActive == true -> State.STARTING
            lastRejection != null -> State.REJECTED
            else -> State.STOPPED
        }
    }

    fun rejection(): RejectReason? = lastRejection

    /** Launches startup on the service scope; the service owns the scope and its quota. */
    fun start(): Job? {
        if (synchronized(lock) { activeSession?.isClosed == true }) stop()
        if (directBoot()) {
            stop()
            reject(RejectReason.DIRECT_BOOT)
            return null
        }
        if (!enabled()) {
            stop()
            reject(RejectReason.DISABLED)
            return null
        }
        synchronized(lock) {
            if (activeSession != null) return openingJob
            if (openingJob?.isActive == true) return openingJob
            lastRejection = null
            val token = ++generation
            return scope.launch { open(token) }.also { openingJob = it }
        }
    }

    /** Stops and invalidates the exact source generation before any suspend cleanup runs. */
    fun stop() {
        val ticket = synchronized(lock) {
            generation += 1
            openingJob?.cancel()
            openingJob = null
            activeSession = null
            activeTicket.also { activeTicket = null }
        }
        ticket?.let(JsClipboardSyncSourceLifetime::invalidate)
    }

    /** Selection and source validation are side-effect free and are intentionally testable. */
    internal fun resolveSelected(): SelectionResult {
        if (directBoot()) return SelectionResult.Rejected(RejectReason.DIRECT_BOOT)
        if (!enabled()) return SelectionResult.Rejected(RejectReason.DISABLED)
        val candidate = selection.selected(enabled = true)
            ?: return SelectionResult.Rejected(RejectReason.NO_SELECTION)
        if (candidate.identity.sourceSha256.isBlank()) {
            return SelectionResult.Rejected(RejectReason.SOURCE_DIGEST_MISMATCH)
        }
        if (providers.matchCount(candidate.id) != 1) {
            return SelectionResult.Rejected(RejectReason.PROVIDER_MISSING_OR_AMBIGUOUS)
        }
        val provider = providers.resolve(candidate.id, enabled = true)
            ?: return SelectionResult.Rejected(RejectReason.PROVIDER_MISSING_OR_AMBIGUOUS)
        if (provider.id != candidate.id ||
            provider.spec.id != candidate.identity.pluginId ||
            provider.registration.id != candidate.identity.registrationId ||
            provider.registration.permissions != candidate.declaration.permissions
        ) {
            return SelectionResult.Rejected(RejectReason.DECLARATION_CHANGED)
        }
        val fresh = selection.snapshot(candidate.identity)
            ?: return SelectionResult.Rejected(RejectReason.STALE_SOURCE)
        if (!sameSelection(fresh, candidate)) {
            return SelectionResult.Rejected(RejectReason.STALE_SOURCE)
        }
        if (!hasRequiredGrants(candidate)) {
            return SelectionResult.Rejected(RejectReason.PERMISSION_NOT_APPROVED)
        }
        val source = runCatching { readScript(provider.spec) }.getOrNull()
            ?: return SelectionResult.Rejected(RejectReason.SOURCE_DIGEST_MISMATCH)
        if (sha256(source) != candidate.identity.sourceSha256) {
            return SelectionResult.Rejected(RejectReason.SOURCE_DIGEST_MISMATCH)
        }
        return SelectionResult.Accepted(Binding(candidate, provider, source))
    }

    /** Keep clipboard order through asynchronous startup without blocking the cloud upload queue. */
    fun submitLocalEntry(identity: JsClipboardSyncPermissions.Identity, entry: JsonObject) {
        val text = entry["text"]?.jsonPrimitive?.contentOrNull
        if (text != null && (text.length > 48 * 1024 || text.toByteArray().size > 48 * 1024)) return
        if ((entry["uri"]?.jsonPrimitive?.contentOrNull?.length ?: 0) > 4096) return
        val arguments = buildJsonArray { add(entry) }
        if (arguments.toString().toByteArray().size > JsClipboardSyncSession.MAX_ARGUMENT_BYTES) return
        if (!localEntries.tryAcquire()) return
        val startup = start()
        val token = synchronized(lock) { generation }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                localEntryOrder.withLock {
                    startup?.join()
                    if (!isGenerationCurrent(token)) return@withLock
                    val current = selection.snapshot(identity) ?: return@withLock
                    if (!JsClipboardSyncPermissions.current.isApproved(current.declaration, "clipboard.read")) return@withLock
                    dispatch(JsClipboardSyncSession.Callback.ON_LOCAL_ENTRY, arguments, identity)?.join()
                }
            } finally {
                localEntries.release()
            }
        }
    }

    /** Dispatches the service existing periodic cadence; no independent owner timer is created. */
    fun onTick(): Job? = dispatch(JsClipboardSyncSession.Callback.ON_TICK)

    /** Reserved for backends that supply a provider-scoped remote ID. */
    fun onRemoteDeleted(id: String): Job? = dispatch(
        JsClipboardSyncSession.Callback.ON_REMOTE_DELETED,
        buildJsonArray { add(JsonPrimitive(id)) },
    )

    private fun dispatch(
        callback: JsClipboardSyncSession.Callback,
        arguments: JsonArray = JsonArray(emptyList()),
        expectedIdentity: JsClipboardSyncPermissions.Identity? = null,
    ): Job? {
        val session = synchronized(lock) {
            if (expectedIdentity != null && activeTicket?.identity != expectedIdentity) return null
            activeSession
        } ?: return null
        return scope.launch {
            try {
                session.dispatch(callback, arguments)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Throwable) {
                if (synchronized(lock) { activeSession === session }) stop()
            }
        }
    }

    private suspend fun open(token: Long) {
        var ticket: JsClipboardSyncSourceGate.Ticket? = null
        var session: JsClipboardSyncSession? = null
        var installedBindings: JsClipboardSyncBindings? = null
        var installed = false
        try {
            val result = resolveSelected()
            if (result is SelectionResult.Rejected) {
                reject(result.reason)
                return
            }
            val binding = (result as SelectionResult.Accepted).binding
            val sourceTicket = sourceSwitch.withLock {
                if (!isGenerationCurrent(token)) return
                val next = JsClipboardSyncSourceLifetime.gate.replace(binding.identity)
                ticket = next
                synchronized(lock) {
                    if (!isGenerationCurrentLocked(token)) return
                    activeTicket = next
                }
                next
            }
            val gate = JsClipboardSyncSourceLifetime.gate
            gate.trackJob(sourceTicket, currentCoroutineContext().job) ?: return
            val eventSignals = Channel<Unit>(Channel.CONFLATED)
            val storedSettings = JsVoiceSettingsStore.values(binding.identity.pluginId)
            val openedSession = JsClipboardSyncSession.open(
                source = binding.source,
                declaration = binding.provider.registration,
                declaredSettings = binding.provider.declaredSettings,
                locale = locale(),
                pluginId = binding.identity.pluginId,
                settings = storedSettings,
                configuredSecretFields = binding.provider.spec.clipboardSyncSettings
                    .filterTo(linkedSetOf()) { JsVoiceSettingsStore.hasSecret(binding.identity.pluginId, it) },
                ensureCurrent = { ensureCurrent(binding, sourceTicket) },
                eventSignals = eventSignals,
                installBindings = { js, fields ->
                    val ensureBindingCurrent = { ensureCurrent(binding, sourceTicket) }
                    JsPluginStorage.install(js, binding.identity.pluginId, ensureBindingCurrent)
                    val declared = binding.candidate.declaration
                    val settings = JsVoiceFields.currentValues(fields, storedSettings)
                    val endpointPolicy = JsClipboardSyncEndpointPolicy(binding.provider.registration, settings)
                    check(endpointPolicy.hosts == declared.hosts || "network.request" !in declared.permissions) {
                        "Clipboard sync endpoint settings changed"
                    }
                    fun requireGrant(permission: String) {
                        ensureBindingCurrent()
                        check(permission in declared.permissions &&
                            JsClipboardSyncPermissions.current.isApproved(declared, permission)) {
                            "Clipboard sync permission denied: $permission"
                        }
                    }
                    // A host approval never covers a different peer address, and LAN consent is separate.
                    val network = JsClipboardSyncNetwork(
                        ensureNetwork = { requireGrant("network.request") },
                        allowLan = { runCatching { requireGrant("network.lan") }.isSuccess },
                    )
                    val baseClient = JsAppHttp.CLIENT
                    val cookies = JsAppSessionCookies()
                    val httpClient = network.client(baseClient).newBuilder()
                        .sslSocketFactory(
                            network.tlsFactory(baseClient.sslSocketFactory),
                            requireNotNull(baseClient.x509TrustManager),
                        )
                        .cookieJar(cookies)
                        .build()
                    val appHttp = JsAppHttp(
                        checkUrl = { raw ->
                            ensureBindingCurrent()
                            check("network.request" in declared.permissions &&
                                JsClipboardSyncPermissions.current.isApproved(declared, "network.request")) {
                                "Clipboard sync network permission denied"
                            }
                            val checkedUrl = endpointPolicy.checkUrl(raw)
                            check(JsClipboardSyncPermissions.current.isHostApproved(declared, checkedUrl.host)) {
                                "Network host permission denied"
                            }
                            checkedUrl
                        },
                        secret = { field ->
                            ensureBindingCurrent()
                            check(fields.singleOrNull { it.key == field && it.isSecret } != null) { "Undeclared credential" }
                            JsVoiceSettingsStore.secret(binding.identity.pluginId, field).also { ensureBindingCurrent() }
                        },
                        client = httpClient,
                        sessionCookies = cookies,
                    )
                    val httpAdapter = object : JsClipboardSyncHttpAdapter {
                        override suspend fun request(url: okhttp3.HttpUrl, options: JsonObject): JsClipboardSyncHttpResponse {
                            ensureBindingCurrent()
                            val checkedUrl = endpointPolicy.checkUrl(url.toString())
                            check(checkedUrl == url && JsClipboardSyncPermissions.current.isHostApproved(declared, url.host)) {
                                "Network host permission denied"
                            }
                            val request = JsonObject(options.toMutableMap().apply { put("url", JsonPrimitive(url.toString())) })
                            val response = Json.parseToJsonElement(appHttp.request(request)).jsonObject
                            ensureBindingCurrent()
                            val status = response["status"]?.jsonPrimitive?.intOrNull
                                ?: error("Invalid HTTP response status")
                            val headers = response["headers"]?.jsonObject?.mapValues { it.value.jsonPrimitive.contentOrNull.orEmpty() }.orEmpty()
                            return JsClipboardSyncHttpResponse(
                                status = status,
                                body = response["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                                headers = headers,
                                ok = response["ok"]?.jsonPrimitive?.booleanOrNull ?: status in 200..299,
                            )
                        }
                    }
                    var wsEventListener: ((JsonObject) -> Unit)? = null
                    fun requireNetworkGrant() = requireGrant("network.request")
                    fun authorizeWss(raw: String): okhttp3.HttpUrl {
                        requireNetworkGrant()
                        val checked = endpointPolicy.checkWebSocketTransportUrl(raw)
                        check(JsClipboardSyncPermissions.current.isHostApproved(declared, checked.host)) {
                            "Network host permission denied"
                        }
                        ensureBindingCurrent()
                        return checked
                    }
                    fun readSecret(field: String): String? {
                        ensureBindingCurrent()
                        check(fields.singleOrNull { it.key == field && it.isSecret } != null) { "Undeclared credential" }
                        return JsVoiceSettingsStore.secret(binding.identity.pluginId, field).also { ensureBindingCurrent() }
                    }
                    val webSocketTransport = JsWebSocketTransport(
                        http = httpClient,
                        authorizeUrl = ::authorizeWss,
                        authorizeSend = { destination ->
                            val checked = authorizeWss(destination.toString())
                            check(checked == destination) { "WebSocket endpoint changed" }
                        },
                        headers = { secretField, authHeader, authPrefix, headersJson ->
                            requireNetworkGrant()
                            JsVoiceHeaders.build(secretField, if (secretField.isBlank()) null else readSecret(secretField),
                                authHeader, authPrefix, headersJson)
                        },
                        receive = { inbound ->
                            try {
                                ensureBindingCurrent()
                                val event = when (inbound) {
                                    is WsInbound.Text -> buildJsonObject { put("type", "message"); put("id", inbound.socketId); put("data", inbound.text) }
                                    is WsInbound.Binary -> buildJsonObject { put("type", "binary"); put("id", inbound.socketId); put("data", inbound.base64) }
                                    is WsInbound.Failed -> buildJsonObject { put("type", "error"); put("id", inbound.socketId); put("message", inbound.message.take(512)) }
                                    is WsInbound.Closed -> buildJsonObject { put("type", "close"); put("id", inbound.socketId); put("expected", inbound.expected) }
                                }
                                wsEventListener?.invoke(event)
                                true
                            } catch (_: Throwable) { false }
                        },
                        maxConnections = JsClipboardSyncBindings.MAX_SOCKETS,
                        secret = ::readSecret,
                    )
                    val webSocketAdapter = object : JsClipboardSyncWebSocketAdapter {
                        override fun setEventListener(listener: (JsonObject) -> Unit) { wsEventListener = listener }
                        override fun connect(url: okhttp3.HttpUrl, secretField: String, authHeader: String, authPrefix: String,
                            headers: Map<String, String>, authUsername: String?): String {
                            requireNetworkGrant()
                            check(authorizeWss(url.toString()) == url) { "WebSocket endpoint changed" }
                            val headersJson = JsonObject(headers.mapValues { JsonPrimitive(it.value) }).toString()
                            return webSocketTransport.openSocket(url.toString(), secretField, authHeader, authPrefix, headersJson, authUsername)
                        }
                        override suspend fun waitOpen(socketId: String) { requireNetworkGrant(); webSocketTransport.waitForOpen(socketId); requireNetworkGrant() }
                        override fun send(socketId: String, message: String) { requireNetworkGrant(); webSocketTransport.sendText(socketId, message); requireNetworkGrant() }
                        override fun sendBinary(socketId: String, bytes: ByteArray) {
                            requireNetworkGrant()
                            check(bytes.size <= JsClipboardSyncBindings.WEBSOCKET_BYTES) { "WebSocket message exceeds its limit" }
                            webSocketTransport.sendBinaryBase64(socketId, android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP))
                            requireNetworkGrant()
                        }
                        override fun close(socketId: String) { ensureBindingCurrent(); webSocketTransport.closeSocket(socketId) }
                        override fun closeAll() { webSocketTransport.closeAll() }
                    }
                    val timerJobs = ConcurrentHashMap<String, Job>()
                    val background = object : JsClipboardSyncBackgroundAdapter {
                        override suspend fun sleep(milliseconds: Long) = delay(milliseconds)
                        override fun every(milliseconds: Long): String {
                            requireGrant(JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION)
                            check(timerJobs.size < 4) { "Too many clipboard sync timers" }
                            val handle = "sync-bg-${nextTimerId.incrementAndGet()}"
                            val job = scope.launch {
                                while (isActive) {
                                    delay(milliseconds)
                                    try {
                                        requireGrant(JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION)
                                        onTick()?.join()
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (_: Throwable) {
                                        break
                                    }
                                }
                            }
                            check(timerJobs.putIfAbsent(handle, job) == null) { "Duplicate timer handle" }
                            return handle
                        }
                        override fun cancel(handle: String): Boolean {
                            requireGrant(JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION)
                            return timerJobs.remove(handle)?.let { it.cancel(); true } ?: false
                        }
                        override fun wake(): Boolean {
                            requireGrant(JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION)
                            return onTick() != null
                        }
                        override fun close() { timerJobs.values.forEach(Job::cancel); timerJobs.clear() }
                    }
                    installedBindings = installJsClipboardSyncBindings(js, JsClipboardSyncBindingAccess(
                        ensureCurrent = ensureBindingCurrent,
                        sourceGate = JsClipboardSyncSourceLifetime.gate,
                        sourceTicket = sourceTicket,
                        requirePermission = ::requireGrant,
                        notifyEvents = { eventSignals.trySend(Unit) },
                        isLanHost = { host -> runCatching { JsClipboardSyncLanAddress.resolveLan(host) }.isSuccess },
                        endpointPolicy = endpointPolicy,
                        isHostApproved = { host -> JsClipboardSyncPermissions.current.isHostApproved(declared, host) },
                        secretFor = { field ->
                            ensureBindingCurrent()
                            check(fields.singleOrNull { it.key == field && it.isSecret } != null) {
                                "Undeclared credential"
                            }
                            JsVoiceSettingsStore.secret(binding.identity.pluginId, field).also { ensureBindingCurrent() }
                        },
                        clipboard = clipboardAdapter,
                        media = mediaAdapter,
                        // One watcher per session: it holds a MediaStore observer, and a shared
                        // instance would let a closing session stop another session's events.
                        mediaWatcher = JsClipboardSyncImageWatcher(FcitxApplication.getInstance()),
                        lan = JsClipboardSyncLanHost(pluginId = binding.identity.pluginId),
                        http = httpAdapter,
                        websocket = webSocketAdapter,
                        background = background,
                        closeResources = { cookies.close() },
                    ))
                },
            )
            session = openedSession
            val lease = gate.trackSession(
                ticket = sourceTicket,
                retire = openedSession::retire,
                close = {
                    // Closing sockets first releases outstanding native reads before joining JS.
                    try { installedBindings?.close() } finally { openedSession.close() }
                },
            )
            if (lease == null) return
            val accepted = synchronized(lock) {
                if (!isGenerationCurrentLocked(token) || !enabled() || directBoot()) false else {
                    activeSession = session
                    true
                }
            }
            if (!accepted) return
            installed = true
            lastRejection = null
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            reject(RejectReason.START_FAILED)
        } finally {
            if (!installed) {
                ticket?.let(JsClipboardSyncSourceLifetime::invalidate)
                installedBindings?.close()
                runCatching { session?.close() }
            }
            synchronized(lock) {
                if (isGenerationCurrentLocked(token)) {
                    openingJob = null
                    if (!installed) activeTicket = null
                }
            }
        }
    }

    private fun ensureCurrent(binding: Binding, ticket: JsClipboardSyncSourceGate.Ticket) {
        check(!directBoot()) { "Clipboard sync is unavailable during Direct Boot" }
        check(enabled()) { "Clipboard sync is disabled" }
        JsClipboardSyncSourceLifetime.gate.ensureCurrent(ticket)
        val fresh = selection.snapshot(binding.identity)
        check(fresh != null && sameSelection(fresh, binding.candidate)) {
            "Clipboard sync source selection changed"
        }
        check(providers.matchCount(binding.providerId) == 1) { "Clipboard sync provider is not unique" }
        val provider = providers.resolve(binding.providerId, enabled = true)
        check(provider != null &&
            provider.id == binding.providerId &&
            provider.spec.id == binding.identity.pluginId &&
            provider.registration.id == binding.provider.registration.id &&
            provider.registration.permissions == binding.candidate.declaration.permissions
        ) { "Clipboard sync provider declaration changed" }
        check(hasRequiredGrants(binding.candidate)) { "Clipboard sync permissions are not approved" }
        check(sha256(readScript(provider.spec)) == binding.identity.sourceSha256) {
            "Clipboard sync source digest changed"
        }
    }

    private fun sameSelection(
        left: JsClipboardSyncSelection.Candidate,
        right: JsClipboardSyncSelection.Candidate,
    ): Boolean = left.identity == right.identity &&
        left.declaration.identity == right.declaration.identity &&
        left.declaration.permissions == right.declaration.permissions &&
        left.declaration.hosts == right.declaration.hosts

    private fun hasRequiredGrants(candidate: JsClipboardSyncSelection.Candidate): Boolean {
        val grants = JsClipboardSyncPermissions.current.approved(candidate.declaration)
        return grants.permissions.containsAll(candidate.declaration.permissions) &&
            grants.hosts.containsAll(candidate.declaration.hosts)
    }

    private fun isGenerationCurrent(token: Long): Boolean = synchronized(lock) {
        isGenerationCurrentLocked(token) && openingJob?.isActive != false
    }

    private fun isGenerationCurrentLocked(token: Long): Boolean = generation == token

    private fun reject(reason: RejectReason) {
        lastRejection = reason
    }

    private fun sha256(source: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }
}
