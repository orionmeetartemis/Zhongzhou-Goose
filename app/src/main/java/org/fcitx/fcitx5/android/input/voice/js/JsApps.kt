/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.text.InputType
import androidx.lifecycle.lifecycleScope
import com.dokar.quickjs.QuickJs
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.clipboardsync.MainService
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.clipboard.ClipboardSearchController
import org.fcitx.fcitx5.android.input.voice.VoiceInputProviderManager
import org.fcitx.fcitx5.android.ui.main.settings.voice.JsVoicePluginSettingsActivity
import org.fcitx.fcitx5.android.ui.main.settings.voice.JsVoicePluginsActivity
import org.fcitx.fcitx5.android.utils.Locales
import org.fcitx.fcitx5.android.utils.appContext
import org.fcitx.fcitx5.android.utils.toast

internal object JsAppPermissions {
    private fun prefs() = appContext.getSharedPreferences("js_app_permissions", Context.MODE_PRIVATE)
    fun granted(plugin: String, app: String): Set<String> = prefs().getStringSet("$plugin/$app", emptySet()).orEmpty().toSet()
    fun grant(plugin: String, app: String, permissions: Set<String>) {
        check(prefs().edit().putStringSet("$plugin/$app", permissions).commit())
    }
    fun revoke(plugin: String) {
        val edit = prefs().edit()
        prefs().all.keys.filter { it.startsWith("$plugin/") }.forEach(edit::remove)
        check(edit.commit())
    }
}

/** App capabilities share plugin source/settings, but never enter the voice provider registry. */
internal object JsApps {
    private const val APP_WEBSOCKET_QUEUE_CAPACITY = 8
    private const val APP_LAN_QUEUE_CAPACITY = 8
    private const val APP_LAN_OPERATION_MS = 60_000L
    private const val APP_LAN_LINE_UNITS = 64 * 1024
    private const val APP_LAN_LINE_BYTES = 64 * 1024
    private const val APP_LAN_UDP_UNITS = 8 * 1024
    private const val APP_LAN_UDP_BYTES = 8 * 1024
    private const val APP_LAN_FINGERPRINT_CHARS = 256
    private const val APP_LAN_BYTES = 20 * 1024 * 1024
    private const val APP_CRYPTO_TEXT_UNITS = 64 * 1024
    private val APP_RESOURCE_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")
    @Volatile private var activeSession: Session? = null
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private fun preferred() = JsAppSelection.preferred()

    /** Called before source/permission writes; safe while the store holds its IO lock. */
    fun onPluginSourceChanging(pluginId: String) {
        JsVoiceServices.invalidate()
        JsAppServicePermissions.revoke(pluginId)
        JsTextProcessing.onPluginSourceChanging(pluginId)
        activeSession?.takeIf { it.spec.id == pluginId }?.invalidateSource()
    }

    /** Permission revocation has the same live-session boundary as replacing plugin source. */
    fun onPluginAuthorizationChanging(pluginId: String) {
        JsVoiceServices.invalidate()
        JsAppServicePermissions.revoke(pluginId)
        JsTextProcessing.onPluginAuthorizationChanging(pluginId)
        activeSession?.takeIf { it.spec.id == pluginId }?.invalidateSource()
    }

    /** Reconcile only after the catalog has rebuilt, outside the store's write lock. */
    fun onPluginsChanged() {
        JsTextProcessing.onPluginsChanged()
        activeSession?.invalidateSource()
        JsAppSelection.reconcile()
    }

    fun configure(context: Context) {
        if (isDirectBootMode()) { context.toast(R.string.js_app_direct_boot); return }
        val spec = preferred()?.first ?: return
        configure(context, spec.id)
    }

    fun configure(context: Context, pluginId: String) {
        if (isDirectBootMode()) { context.toast(R.string.js_app_direct_boot); return }
        val intent = if (JsVoiceProviders.specOf(pluginId) != null) {
            JsVoicePluginSettingsActivity.intent(context, pluginId)
        } else {
            context.toast(R.string.js_app_shortcut_missing)
            JsVoicePluginsActivity.intent(context)
        }
        context.startActivity(intent.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }

    private fun isDirectBootMode(): Boolean =
        runCatching { FcitxApplication.getInstance().isDirectBootMode }.getOrDefault(false)

    fun toggle(service: FcitxInputMethodService) {
        if (isDirectBootMode()) { service.toast(R.string.js_app_direct_boot); return }
        val (spec, app) = preferred() ?: run { service.toast(R.string.js_app_none); return }
        toggleTarget(service, spec.id, app.id, R.string.js_app_password)
    }

    fun toggleExact(service: FcitxInputMethodService, pluginId: String, appId: String) {
        toggleTarget(service, pluginId, appId, R.string.js_app_shortcut_password)
    }

    private fun toggleTarget(service: FcitxInputMethodService, pluginId: String, appId: String,
        passwordMessage: Int) {
        val current = activeSession
        if (current != null && current.service === service && current.spec.id == pluginId &&
            current.app.id == appId && !current.closed) {
            current.dialog.dismiss()
            return
        }
        openTarget(service, pluginId, appId, passwordMessage)
    }

    fun openExact(service: FcitxInputMethodService, pluginId: String, appId: String) {
        openTarget(service, pluginId, appId, R.string.js_app_shortcut_password)
    }

    fun openFromMacro(service: FcitxInputMethodService, id: String, selectAll: Boolean) {
        if (isDirectBootMode()) {
            service.toast(R.string.js_app_direct_boot)
            return
        }
        val exact = JsAppButtonBinding.decode(id)
        if (exact != null) {
            openTarget(service, exact.pluginId, exact.appId, R.string.js_app_shortcut_password, selectAll, fromMacro = true)
            return
        }
        val target = JsAppCommand.resolve(id, JsAppSelection.available().map { it.first.id to it.second })
        if (target == null) service.toast(R.string.js_app_shortcut_missing)
        else openTarget(service, target.pluginId, target.appId, R.string.js_app_shortcut_password, selectAll, fromMacro = true)
    }

    private fun openTarget(service: FcitxInputMethodService, pluginId: String, appId: String,
        passwordMessage: Int, selectAll: Boolean = false, fromMacro: Boolean = false) {
        if (isDirectBootMode()) {
            service.toast(R.string.js_app_direct_boot)
            return
        }
        val spec = JsVoiceProviders.specOf(pluginId)
        val app = spec?.apps?.firstOrNull { it.id == appId }
        if (spec == null || app == null) {
            service.toast(R.string.js_app_shortcut_missing)
            return
        }
        if (!prepare(service, passwordMessage)) return
        Session(service, spec, app).start(selectAll, fromMacro)
    }

    private fun prepare(service: FcitxInputMethodService, passwordMessage: Int): Boolean {
        if (isDirectBootMode()) {
            service.toast(R.string.js_app_direct_boot); return false
        }
        // No plugin editor access from password fields, even after a previous grant.
        val type = service.currentInputEditorInfo?.inputType ?: return false
        val variation = type and InputType.TYPE_MASK_VARIATION
        val kind = type and InputType.TYPE_MASK_CLASS
        if ((kind == InputType.TYPE_CLASS_TEXT && variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)) {
            service.toast(passwordMessage); return false
        }
        JsTextProcessing.close(service)
        if (VoiceInputProviderManager.isActive()) VoiceInputProviderManager.stop(service)
        if (service.speechVoice.isActive()) service.speechVoice.cancel()
        ClipboardSearchController.stop()
        service.jsAppDismiss?.invoke()
        return true
    }

    private class Session(
        val service: FcitxInputMethodService,
        val spec: JsVoiceProviders.Spec,
        val app: JsPluginApp,
    ) {
        val token = service.editorSession.capture()
        val connection = service.applicationInputConnection
        val scope = CoroutineScope(service.lifecycleScope.coroutineContext + SupervisorJob(service.lifecycleScope.coroutineContext[Job]))
        val locale = Locales.uiLanguageTag
        var js: QuickJs? = null
        @Volatile var closed = false
        @Volatile private var sourceCurrent = true
        private var working = false
        private var pluginLoading = false
        val editor = connection?.let { JsAppEditor(it, {
            !closed && sourceCurrent && token?.isCurrent() == true && service.applicationInputConnection === connection
        }, ::requirePermission, {
            activeSession === this && token?.isCurrent() == true && service.applicationInputConnection === connection
        }) }
        var fields = emptyList<JsVoiceField>()
        @Volatile var settings = emptyMap<String, String>()
        var configuredSecrets = emptyList<String>()
        val dialog = JsAppDialog(service, ::event, ::close, command = ::openCommand,
            tools = JsAppPanelTools(app.label,
                JsAppSelection.panelAlternatives(JsAppButtonBinding.Target(spec.id, app.id)), ::openPanelTool), pluginId = spec.id)

        /** WebSocket 入站帧先入队：OkHttp 回调线程不能直接碰引擎，消费协程负责串行投递。 */
        private val wsEvents = Channel<WsInbound>(APP_WEBSOCKET_QUEUE_CAPACITY)

        /** foxy.lan 事件由传输线程入队，消费协程再串行投递给插件；队列满了直接断开该句柄。 */
        private val lanEvents = Channel<JsonObject>(APP_LAN_QUEUE_CAPACITY)
        private val lan = JsClipboardSyncLanHost(service.applicationContext, pluginId = spec.id)
        private val lanHandlerReady = CompletableDeferred<Unit>()


        /** 同一引擎上的 JS 调用必须串行：对话框事件与 WebSocket 回调都从这里过。 */
        private val jsLock = Mutex()
        private val hostApprovals = JsHostApprovalCoordinator(scope)
        private val httpCookies = JsAppSessionCookies()

        private val services = JsAppServiceBinding(
            callerId = spec.id, appId = app.id, locale = locale, approvals = hostApprovals,
            requirePermission = { requirePermission("services.invoke") }, ensureCurrent = ::ensureCurrent,
            promptService = { descriptor -> withContext(Dispatchers.Main.immediate) {
                showPanel()
                dialog.confirm(service.getString(R.string.js_app_service_title),
                    service.getString(R.string.js_app_service_message, descriptor.pluginLabel, descriptor.label),
                    service.getString(R.string.js_app_allow), service.getString(android.R.string.cancel))
            } },
            promptHost = { providerId, host -> withContext(Dispatchers.Main.immediate) {
                showPanel()
                val provider = requireNotNull(JsVoiceProviders.specOf(providerId))
                dialog.confirm(service.getString(R.string.js_voice_network_title),
                    service.getString(R.string.js_app_service_host_message, provider.label, host),
                    service.getString(R.string.js_app_allow), service.getString(android.R.string.cancel))
            } },
        )

        /**
         * App 会话的 WebSocket 传输。授权沿用 endpoint policy：connect 是同步的，没法在里边弹授权框，
         * 所以插件必须先 await foxy.websocket.authorize(url)，这里只校验「已授权」。
         */
        private val ws = JsWebSocketTransport(
            http = JsAppHttp.CLIENT,
            authorizeUrl = { url ->
                requirePermission("network.request")
                val parsed = JsAppEndpointPolicy(spec.hosts, settings).checkWebSocketUrl(url)
                require(parsed.host.trimEnd('.') in JsVoiceHostPermissions.approvedHosts(spec.id)) {
                    "Host is not authorized; call foxy.websocket.authorize first"
                }
                parsed
            },
            authorizeSend = { destination ->
                requirePermission("network.request")
                val host = destination.host.trimEnd('.')
                require(JsAppEndpointPolicy(spec.hosts, settings).allows(host) &&
                    host in JsVoiceHostPermissions.approvedHosts(spec.id)) {
                    "Network permission revoked"
                }
            },
            headers = { secretField, authHeader, authPrefix, headersJson ->
                require(secretField.isBlank() || fields.any { it.key == secretField && it.isSecret }) {
                    "Undeclared credential"
                }
                JsVoiceHeaders.build(
                    secretField = secretField,
                    secret = secretField.takeIf { it.isNotBlank() }?.let { JsVoiceSettingsStore.secret(spec.id, it) },
                    authHeader = authHeader,
                    authPrefix = authPrefix,
                    headersJson = headersJson,
                )
            },
            secret = { field ->
                requirePermission("network.request")
                require(fields.any { it.key == field && it.isSecret }) { "Undeclared credential" }
                JsVoiceSettingsStore.secret(spec.id, field)
            },
            receive = { inbound ->
                val accepted = wsEvents.trySend(inbound).isSuccess
                if (!accepted && !closed) {
                    mainHandler.post {
                        if (!closed && sourceCurrent && token?.isCurrent() == true && service.applicationInputConnection === connection) {
                            showPanel()
                            dialog.showError("WebSocket input queue exceeded its limit")
                        }
                    }
                }
                accepted
            },
        )

        /**
         * App 会话的流式 HTTP。授权与普通请求共用 endpoint policy 和主机批准；stream() 同步返回
         * 流 ID，所以批准在协程里做，被拒绝时以 onError 通知插件。
         */
        private val streams = JsAppStreams(
            scope = scope,
            checkUrl = { url -> JsAppEndpointPolicy(spec.hosts, settings).checkUrl(url) },
            secret = { key ->
                require(fields.any { it.key == key && it.isSecret }) { "Undeclared credential" }
                JsVoiceSettingsStore.secret(spec.id, key)
            },
            approve = { parsed ->
                requirePermission("network.request")
                approveHost(parsed.host.trimEnd('.'))
            },
            authorizeSend = { parsed ->
                ensureCurrent()
                requirePermission("network.request")
                require(parsed.host.trimEnd('.') in JsVoiceHostPermissions.approvedHosts(spec.id)) {
                    "Network permission revoked"
                }
            },
            dispatch = { event, isActive -> dispatchStream(event, isActive) },
        )

        private fun showPanel() {
            ensureCurrent()
            if (dialog.isShowing) return
            service.showDialog(dialog)
            if (!dialog.isShowing) {
                dialog.dismiss()
                throw CancellationException("The keyboard is no longer visible")
            }
        }

        private suspend fun cancelInvocation(error: CancellationException): Nothing {
            // A nested deadline can expire before a gesture attaches any window to dismiss.
            if (error is TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                if (!closed && sourceCurrent && activeSession === this) {
                    service.toast(R.string.js_app_execution_timeout)
                    dialog.dismiss()
                }
            }
            throw error
        }

        fun start(selectAll: Boolean, fromMacro: Boolean) {
            if (connection == null || token?.isCurrent() != true) {
                close()
                return
            }
            activeSession = this
            service.finishComposing()
            service.resetJsAppEditorState()
            service.jsAppInputConnection = JsAppInputConnection.blocked(service)
            service.jsAppDismiss = dialog::dismiss
            scope.launch {
                try {
                    // A gesture can commit and close without ever attaching a panel to the IME.
                    if (!fromMacro) showPanel()
                    if (!JsAppPermissions.granted(spec.id, app.id).containsAll(app.permissions)) {
                        val names = app.permissions.sorted().joinToString("\n") { permissionLabel(it) }
                        showPanel()
                        if (!dialog.confirm(app.label, service.getString(R.string.js_app_permission_message, names),
                                service.getString(R.string.js_app_allow), service.getString(android.R.string.cancel))) {
                            dialog.dismiss(); return@launch
                        }
                        synchronized(this@Session) {
                            ensureCurrent()
                            JsAppPermissions.grant(spec.id, app.id, app.permissions)
                        }
                    }
                    initialize()
                    if (selectAll) {
                        ensureCurrent()
                        check(connection.performContextMenuAction(android.R.id.selectAll)) {
                            service.getString(R.string.js_app_select_all_failed)
                        }
                    }
                    event("open", JsonObject(emptyMap()))
                } catch (error: CancellationException) { cancelInvocation(error) }
                catch (error: Exception) {
                    if (dialog.isShowing) dialog.showError(error.message.orEmpty())
                    else {
                        service.toast(error.message.orEmpty().take(500))
                        dialog.dismiss()
                    }
                }
            }
        }

        suspend fun initialize() {
            val engine = JsVoiceRuntime.create()
            js = engine
            withContext(Dispatchers.IO) {
                JsVoiceStubNatives.install(engine, locale, JsHostSession.APP)
                JsPluginStorage.install(engine, spec.id, ::ensureCurrent, this)
                // 覆盖占位实现：App 会话现在有真实 WebSocket，授权与端点校验走 endpoint policy。
                ws.install(engine)
                services.initialize()
                services.install(engine)
                installJsAppDelay(engine) { withContext(Dispatchers.Main.immediate) { ensureCurrent() } }
                lan.setEventListener { event ->
                    if (lanEvents.trySend(event).isFailure) {
                        event["id"]?.jsonPrimitive?.contentOrNull?.let(lan::close)
                    }
                }
                engine.hostAsyncFunction("__n_appEditor") { args -> withContext(Dispatchers.Main.immediate) {
                    requireNotNull(editor).call(args.getOrNull(0).toString(), args.getOrNull(1).toString())
                } }
                val clipboardManager = service.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val mediaTarget = JsClipboardSyncMediaPublish.production(service, clipboardManager)
                val requireClipboardWriteCurrent = {
                    synchronized(this@Session) {
                        requirePermission(JS_APP_CLIPBOARD_WRITE_PERMISSION)
                        ensureCurrent()
                        check(activeSession === this@Session) { "App session ended" }
                    }
                }
                val appMediaTarget = object : JsClipboardSyncMediaPublish.Target {
                    override suspend fun stage(bytes: ByteArray, displayName: String, mimeType: String): String {
                        requireClipboardWriteCurrent()
                        return mediaTarget.stage(bytes, displayName, mimeType).also { requireClipboardWriteCurrent() }
                    }
                    override suspend fun recordInHistory(uri: String, mimeType: String, local: Boolean, sensitive: Boolean): String? {
                        requireClipboardWriteCurrent()
                        return mediaTarget.recordInHistory(uri, mimeType, local, sensitive).also { requireClipboardWriteCurrent() }
                    }
                    override suspend fun setPrimaryClip(uri: String, title: String, sensitive: Boolean) {
                        withContext(Dispatchers.Main.immediate) {
                            requireClipboardWriteCurrent()
                            mediaTarget.setPrimaryClip(uri, title, sensitive)
                        }
                    }
                }
                val clipboardWriter = JsAppClipboardWriter(
                    sessionLock = this,
                    requirePermission = ::requirePermission,
                    ensureCurrent = ::ensureCurrent,
                    isCurrentSession = { activeSession === this@Session },
                    writePrimaryClip = { clip -> clipboardManager.setPrimaryClip(clip) },
                    publishMediaImpl = { bytes, mimeType, displayName ->
                        JsClipboardSyncMediaPublish.publish(appMediaTarget, bytes, mimeType, displayName, sensitive = true)
                    },
                )
                engine.hostAsyncFunction("__n_appClipboardWrite") { args ->
                    val text = args.getOrNull(0)?.toString().orEmpty()
                    withContext(Dispatchers.Main.immediate) { clipboardWriter.publishText(text) }
                    null
                }
                engine.hostAsyncFunction("__n_appClipboardMedia") { args ->
                    requireClipboardWriteCurrent()
                    val bytes = appBase64Decode(appText(args, 0), JsClipboardSyncMediaPublish.MAX_BYTES)
                    val mimeType = args.getOrNull(1)?.toString()
                    val displayName = args.getOrNull(2)?.toString()
                    withContext(Dispatchers.Main.immediate) { clipboardWriter.publishMedia(bytes, mimeType, displayName) }
                    null
                }
                engine.hostFunction("__n_appCredentials") {
                    requirePermission("credentials.list")
                    JsonArray(configuredSecrets.map(::JsonPrimitive)).toString()
                }
                engine.hostFunction("__n_appSettings") { args ->
                    val key = args.getOrNull(0).toString()
                    val value = args.getOrNull(1)?.toString().orEmpty()
                    writeSetting(key, value)
                    null
                }
                engine.hostAsyncFunction("__n_appHttp") { args ->
                    requirePermission("network.request")
                    val options = Json.parseToJsonElement(args[0].toString()).jsonObject
                    val host = JsAppEndpointPolicy(spec.hosts, settings).checkUrl(options.text("url")).host.trimEnd('.')
                    check(approveHost(host)) { "Network permission denied" }
                    JsAppHttp(checkUrl = { url ->
                        checkHttpUrl(url, host)
                    }, secret = { key ->
                        require(fields.any { it.key == key && it.isSecret }) { "Undeclared credential" }
                        JsVoiceSettingsStore.secret(spec.id, key)
                    }, sessionCookies = httpCookies).request(options)
                }
                engine.hostFunction("__n_appLanTakeEvents") { takeLanEvents() }
                engine.hostFunction("__n_appLanHandlerReady") { lanHandlerReady.complete(Unit) }
                engine.hostAsyncFunction("__n_appLanIdentity") { appLanIdentity() }
                engine.hostAsyncFunction("__n_appLanUdpOpen") { args -> appLanUdpOpen(appText(args, 0)) }
                engine.hostAsyncFunction("__n_appLanUdpSend") { args ->
                    appLanUdpSend(appText(args, 0), appText(args, 1), appText(args, 2), appText(args, 3))
                }
                engine.hostAsyncFunction("__n_appLanListen") { args -> appLanListen(appText(args, 0), appText(args, 1)) }
                engine.hostAsyncFunction("__n_appLanConnect") { args -> appLanConnect(appText(args, 0), appText(args, 1)) }
                engine.hostAsyncFunction("__n_appLanStartTls") { args ->
                    appLanStartTls(appText(args, 0), appText(args, 1), appText(args, 2))
                }
                engine.hostAsyncFunction("__n_appLanReadLine") { args -> appLanReadLine(appText(args, 0)) }
                engine.hostFunction("__n_appLanWatchLines") { args -> appLanWatchLines(appText(args, 0)) }
                engine.hostAsyncFunction("__n_appLanSendLine") { args -> appLanSendLine(appText(args, 0), appText(args, 1)) }
                engine.hostAsyncFunction("__n_appLanReadBytes") { args -> appLanReadBytes(appText(args, 0), appText(args, 1)) }
                engine.hostAsyncFunction("__n_appLanServeBytes") { args ->
                    appLanServeBytes(appText(args, 0), appText(args, 1), appText(args, 2), appText(args, 3))
                }
                engine.hostFunction("__n_appLanClose") { args -> appLanClose(appText(args, 0)) }
                engine.hostFunction("__n_appBackgroundWake") { appBackgroundWake() }
                engine.hostFunction("__n_appCryptoHash") { args -> appCryptoHash(appText(args, 0), appText(args, 1)) }
                engine.hostFunction("__n_appCryptoSecret") { args ->
                    appCryptoSecret(
                        operation = appText(args, 0),
                        secretField = appText(args, 1),
                        saltBase64 = appText(args, 2),
                        // foxy falls back to 100000 rounds and 256 bits for anything that is
                        // not a number; out-of-range numbers are then clamped in the derivation.
                        rounds = appText(args, 3).toIntOrNull() ?: 100_000,
                        keyLengthBits = appText(args, 4).toIntOrNull() ?: 256,
                        username = appText(args, 5),
                        saltText = appText(args, 6),
                    )
                }
                engine.hostFunction("__n_appHttpStream") { args ->
                    requirePermission("network.request")
                    streams.start(Json.parseToJsonElement(args[0].toString()).jsonObject)
                }
                engine.hostFunction("__n_appHttpCancelStream") { args ->
                    streams.cancel(args.getOrNull(0).toString())
                    null
                }
                // foxy.websocket.authorize：App 的 WebSocket 连接是同步的，插件必须在 connect 前先拿到
                // 主机授权。返回 true/false 让插件自己决定要不要继续，而不是在这里抛错。
                engine.hostAsyncFunction("__n_wsAuthorize") { args ->
                    requirePermission("network.request")
                    val host = JsVoiceHelpers.authorizeHost(args.getOrNull(0).toString())
                        ?: throw IllegalArgumentException("Invalid WebSocket host")
                    require(JsAppEndpointPolicy(spec.hosts, settings).allows(host)) {
                        "Endpoint must be declared or configured in plugin settings"
                    }
                    approveHost(host)
                }
                engine.hostAsyncFunction("__n_appUi") { args -> withContext(Dispatchers.Main.immediate) {
                    ensureCurrent()
                    val method = args[0].toString()
                    val value = Json.parseToJsonElement(args[1].toString()).jsonObject
                    if (method == "update" || method == "setError") showPanel()
                    when (method) {
                        "update" -> dialog.render(value)
                        "setValue" -> dialog.setValue(value.text("id"), value.text("value"))
                        "setEnabled" -> dialog.setEnabled(value.text("id"), value["enabled"]?.jsonPrimitive?.booleanOrNull == true)
                        "setLoading" -> {
                            pluginLoading = value["loading"]?.jsonPrimitive?.booleanOrNull == true
                            dialog.setBusy(working || pluginLoading)
                        }
                        "setError" -> dialog.showError(value.text("message"))
                        "evalWebView" -> dialog.evalWebView(value.text("id"), value.text("script"))
                        "close" -> dialog.dismiss()
                        else -> error("Unsupported UI operation")
                    }
                    null
                } }
                JsVoiceRuntime.initialize(engine, JsVoicePrelude.SOURCE + "\n" + JsVoiceProviders.readScript(spec))
                val actual = requireNotNull(JsVoicePluginMeta.parse(engine.evaluate("__meta()")))
                require(actual.id == spec.id.removePrefix("js:") && actual.hosts.toSet() == spec.hosts &&
                    actual.apps.any { it.id == app.id && it.permissions == app.permissions }) { "Plugin declaration changed; import it again" }
                fields = JsVoiceFields.parse(engine.evaluate("__describe(" + JsonPrimitive(locale) + ")"))
                settings = JsVoiceFields.currentValues(fields, JsVoiceSettingsStore.values(spec.id))
                configuredSecrets = fields.filter { it.isSecret && JsVoiceSettingsStore.hasSecret(spec.id, it.key) }.map { it.key }
                JsVoiceRuntime.prepareAppCallbacks(engine)
            }
            scope.launch { consumeWebSocket() }
            scope.launch { consumeLanEvents() }
        }

        private suspend fun evaluateApp(engine: QuickJs, code: String): String? = try {
            JsVoiceRuntime.withAppExecution(engine) { engine.evaluate<String>(code) }
        } catch (error: Throwable) {
            if (JsVoiceRuntime.isAppExecutionPoisoned(engine)) {
                synchronized(this) { sourceCurrent = false }
                mainHandler.post {
                    if (!closed) {
                        service.toast(R.string.js_app_execution_timeout)
                        dialog.dismiss()
                        close()
                    }
                }
            }
            throw error
        }

        /** Serialize individual QuickJS evaluations while allowing pending invocations to interleave. */
        private suspend fun invoke(
            engine: QuickJs,
            name: String,
            context: JsonObject,
            active: () -> Boolean = { true },
        ): JsVoiceInvoker.Outcome = JsVoiceInvoker.call(
            evaluate = { code ->
                jsLock.withLock {
                    if (js !== engine || closed || !sourceCurrent || !active()) {
                        throw CancellationException("App callback is no longer active")
                    }
                    evaluateApp(engine, code)
                }
            },
            name = name,
            argJson = context.toString(),
            timeoutMs = JsVoiceRuntime.APP_CALLBACK_MS,
            cleanupEvaluate = { code ->
                jsLock.withLock {
                    if (js !== engine || closed) null
                    else if (JsVoiceRuntime.isAppExecutionPoisoned(engine)) null
                    else evaluateApp(engine, code)
                }
            },
        )

        /**
         * 把入站帧翻成 foxy.websocket.onMessage/onBinary/onError/onClose 的调用。
         * 与语音会话的 plugin.onMessage 单入口不同：App 侧按种类分派，且没有处理器时静默丢弃。
         */
        private suspend fun consumeWebSocket() {
            for (inbound in wsEvents) {
                val engine = js ?: continue
                val context = buildJsonObject {
                    when (inbound) {
                        is WsInbound.Text -> { put("kind", "message"); put("payload", inbound.text) }
                        is WsInbound.Binary -> { put("kind", "binary"); put("payload", inbound.base64) }
                        is WsInbound.Failed -> { put("kind", "error"); put("payload", inbound.message) }
                        // foxy 的 onClose 第二个参数是 wasClean，不是关闭码。
                        is WsInbound.Closed -> { put("kind", "close"); put("payload", inbound.code == 1000) }
                    }
                    put("socket", inbound.socketId)
                }
                JsAppCallbackDispatch.run {
                    invoke(engine, "ws", context)
                }
            }
        }

        /**
         * 把流式事件翻成 foxy.http.onChunk/onEnd/onError 的调用。每个事件都 await 插件处理完
         * 才返回，读循环因此不会跑在插件前面；没有处理器时静默丢弃。
         */
        private suspend fun dispatchStream(event: StreamEvent, active: () -> Boolean) {
            val engine = js ?: return
            val context = buildJsonObject {
                when (event) {
                    is StreamEvent.Chunk -> {
                        put("kind", "chunk"); put("event", event.event); put("data", event.data)
                    }
                    is StreamEvent.End -> put("kind", "end")
                    is StreamEvent.Failed -> { put("kind", "error"); put("payload", event.message) }
                }
                put("id", event.streamId)
            }
            JsAppCallbackDispatch.run {
                invoke(engine, "stream", context, active)
            }
        }

        fun event(name: String, values: JsonObject) {
            if (closed || !sourceCurrent) return
            val dismissAfterEvent = name == "cancel" || name == "dismiss"
            if (working) {
                if (name == "close" || dismissAfterEvent) dialog.dismiss()
                return
            }
            val engine = js ?: return
            working = true
            dialog.setBusy(true)
            scope.launch {
                try {
                    ensureCurrent()
                    val context = buildJsonObject {
                        settings.forEach { (key, value) -> put(key, value) }
                        put("event", name); put("values", values); put("appId", app.id); put("command", app.command)
                        put("settings", buildJsonObject { settings.forEach { (key, value) -> put(key, value) } })
                        put("configuredSecrets", JsonArray(if ("credentials.list" in app.permissions) configuredSecrets.map(::JsonPrimitive) else emptyList()))
                    }
                    val outcome = invoke(engine, "app", context)
                    ensureCurrent()
                    if (dismissAfterEvent) return@launch
                    outcome.error?.let { error(it) }
                    val result = outcome.result as? JsonObject ?: error("Plugin returned no dialog")
                    when {
                        (result["close"] as? JsonPrimitive)?.booleanOrNull == true -> dialog.dismiss()
                        result.isNotEmpty() -> {
                            showPanel()
                            dialog.render(result["dialog"] as? JsonObject ?: result)
                        }
                        name == "open" && !dialog.hasContent -> dialog.dismiss()
                    }
                } catch (error: CancellationException) { cancelInvocation(error) }
                catch (error: Exception) {
                    if (!closed && name == "open" && !dialog.hasContent) {
                        service.toast(error.message.orEmpty().take(500))
                        dialog.dismiss()
                    } else if (!closed) dialog.showError(error.message.orEmpty())
                } finally {
                    working = false
                    if (dismissAfterEvent) dialog.dismiss()
                    if (!closed) dialog.setBusy(pluginLoading)
                }
            }
        }

        /**
         * 同一插件的主机授权对所有 App 共享：用户在这里点过允许，别的 App 的同一主机不再重复弹窗。
         * 用户拒绝时返回 false，由调用方决定是抛错还是让插件降级。
         */
        private suspend fun approveHost(host: String): Boolean {
            return hostApprovals.approve(
                host = host,
                isApproved = { host in JsVoiceHostPermissions.approvedHosts(spec.id) },
                prompt = {
                    withContext(Dispatchers.Main.immediate) {
                        showPanel()
                        dialog.confirm(
                            service.getString(R.string.js_voice_network_title),
                            service.getString(R.string.js_app_endpoint_message, host),
                            service.getString(R.string.js_app_allow),
                            service.getString(android.R.string.cancel),
                        )
                    }
                },
                persist = {
                    synchronized(this@Session) {
                        ensureCurrent()
                        JsVoiceHostPermissions.approve(
                            spec.id,
                            JsVoiceHostPermissions.approvedHosts(spec.id) + host,
                        )
                    }
                },
            )
        }

        /**
         * 布局里的 `{"type":"app","command":"js.<id>"}`：解析成唯一匹配的 App 后切过去。
         * 解析失败（未注册或同 ID 出现在多个插件里）就提示改用编辑按钮里的精确绑定。
         */
        private fun openCommand(command: String) {
            val target = JsAppCommand.resolve(command, JsAppSelection.available().map { it.first.id to it.second })
            if (target == null) { service.toast(R.string.js_app_shortcut_missing); return }
            dialog.dismiss()
            openTarget(service, target.pluginId, target.appId, R.string.js_app_shortcut_password)
        }

        private fun openPanelTool(target: JsAppButtonBinding.Target) {
            if (activeSession !== this || closed || !sourceCurrent ||
                token?.isCurrent() != true || service.applicationInputConnection !== connection) return
            service.jsAppInputConnection?.finishComposingText()
            openExact(service, target.pluginId, target.appId)
        }

        fun requirePermission(permission: String) {
            check(!closed && sourceCurrent && permission in app.permissions && permission in JsAppPermissions.granted(spec.id, app.id)) { "Permission denied: $permission" }
        }
        fun ensureCurrent() {
            check(!closed && sourceCurrent && token?.isCurrent() == true && service.applicationInputConnection === connection) { "Editor session ended" }
        }
        /** foxy.lan：每次调用都重做权限、来源与资源校验；不缓存任何授权结果。 */
        private fun lanBefore(id: String) {
            requirePermission(JS_CLIPBOARD_SYNC_LAN_PERMISSION)
            ensureCurrent()
            requireAppResourceId(id)
        }

        private fun takeLanEvents(): String {
            requirePermission(JS_CLIPBOARD_SYNC_LAN_PERMISSION)
            ensureCurrent()
            val events = ArrayList<JsonElement>()
            while (true) {
                val event = lanEvents.tryReceive().getOrNull() ?: break
                events.add(event)
            }
            return JsonArray(events).toString()
        }

        private suspend fun <T> lanChecked(id: String, block: suspend () -> T): T {
            lanBefore(id)
            val value = withTimeout(APP_LAN_OPERATION_MS) { block() }
            lanBefore(id)
            return value
        }

        private suspend fun consumeLanEvents() {
            lanHandlerReady.await()
            for (event in lanEvents) {
                val engine = js ?: continue
                JsAppCallbackDispatch.run {
                    invoke(engine, "lan", buildJsonObject { put("events", JsonArray(listOf(event))) })
                }
            }
        }

        private suspend fun appLanIdentity(): String = lanChecked("lan") { lan.identity().toString() }

        private suspend fun appLanUdpOpen(portText: String): String {
            val port = appLanPort(portText)
            return lanChecked("lan") { lan.udpOpen(port).toString() }
        }

        private suspend fun appLanListen(firstText: String, lastText: String): String {
            val first = appLanPort(firstText)
            val last = appLanPort(lastText)
            require(first <= last) { "Invalid LAN port range" }
            return lanChecked("lan") { lan.listen(first, last).toString() }
        }

        private suspend fun appLanUdpSend(idText: String, hostText: String, portText: String, payload: String): Any? {
            val id = requireAppResourceId(idText)
            val port = appLanPort(portText)
            require(payload.length <= APP_LAN_UDP_UNITS && payload.toByteArray(Charsets.UTF_8).size <= APP_LAN_UDP_BYTES) {
                "UDP payload exceeds its limit"
            }
            return lanChecked(id) {
                val host = if (hostText.trim().equals("broadcast", ignoreCase = true)) "broadcast"
                else JsClipboardSyncLanAddress.requireLan(hostText)
                lan.udpSend(id, host, port, payload)
                null
            }
        }

        private suspend fun appLanConnect(hostText: String, portText: String): String {
            val port = appLanPort(portText)
            return lanChecked("lan") {
                val host = JsClipboardSyncLanAddress.requireLan(hostText)
                requireAppResourceId(lan.connect(host, port))
            }
        }

        private suspend fun appLanStartTls(idText: String, clientText: String, fingerprint: String): String {
            val id = requireAppResourceId(idText)
            val client = when (clientText.trim().lowercase(java.util.Locale.ROOT)) {
                "", "true" -> true
                "false" -> false
                else -> throw IllegalArgumentException("Invalid LAN TLS role")
            }
            require(fingerprint.length <= APP_LAN_FINGERPRINT_CHARS) { "Invalid LAN peer fingerprint" }
            return lanChecked(id) { lan.startTls(id, client, fingerprint).toString() }
        }

        private suspend fun appLanReadLine(idText: String): String {
            val id = requireAppResourceId(idText)
            val line = lanChecked(id) { lan.readLine(id) }
            require(line.length <= APP_LAN_LINE_UNITS && line.toByteArray(Charsets.UTF_8).size <= APP_LAN_LINE_BYTES) {
                "LAN line exceeds its limit"
            }
            return line
        }

        private fun appLanWatchLines(idText: String): Any? {
            val id = requireAppResourceId(idText)
            lanBefore(id)
            lan.watchLines(id)
            return null
        }

        private suspend fun appLanSendLine(idText: String, payload: String): Any? {
            val id = requireAppResourceId(idText)
            require(payload.length <= APP_LAN_LINE_UNITS && payload.toByteArray(Charsets.UTF_8).size <= APP_LAN_LINE_BYTES) {
                "LAN line exceeds its limit"
            }
            require(payload.none { it == '\n' || it == '\r' }) { "LAN line must not contain a newline" }
            return lanChecked(id) {
                lan.sendLine(id, payload)
                null
            }
        }

        private suspend fun appLanReadBytes(idText: String, lengthText: String): String {
            val id = requireAppResourceId(idText)
            val length = appLanLength(lengthText)
            return lanChecked(id) { java.util.Base64.getEncoder().encodeToString(lan.readBytes(id, length)) }
        }

        private suspend fun appLanServeBytes(
            firstText: String,
            lastText: String,
            payload: String,
            fingerprint: String,
        ): String {
            val first = appLanPort(firstText)
            val last = appLanPort(lastText)
            require(first <= last) { "Invalid LAN port range" }
            require(fingerprint.length <= APP_LAN_FINGERPRINT_CHARS) { "Invalid LAN peer fingerprint" }
            val bytes = appBase64Decode(payload, APP_LAN_BYTES)
            return lanChecked("lan") { lan.serveBytes(first, last, bytes, fingerprint).toString() }
        }

        private fun appLanClose(idText: String): Any? {
            val id = requireAppResourceId(idText)
            lanBefore(id)
            lan.close(id)
            return null
        }

        private fun appLanPort(value: String): Int {
            val port = value.trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid LAN port")
            require(port in 1..65535) { "Invalid LAN port" }
            return port
        }

        private fun appLanLength(value: String): Int {
            val length = value.trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid LAN payload length")
            require(length in 0..APP_LAN_BYTES) { "LAN payload exceeds its limit" }
            return length
        }

        /** background.task 只唤醒已选中的同步提供方，不在这里新建计时器。 */
        private fun appBackgroundWake(): Boolean {
            requirePermission(JS_CLIPBOARD_SYNC_BACKGROUND_PERMISSION)
            ensureCurrent()
            return MainService.wakeJsSync(service.applicationContext)
        }

        private fun appCryptoHash(algorithm: String, text: String): String {
            ensureCurrent()
            require(text.length <= APP_CRYPTO_TEXT_UNITS) { "Hash input exceeds its limit" }
            return when (algorithm.trim().lowercase(java.util.Locale.ROOT)) {
                "sha256" -> JsClipboardSyncCrypto.sha256Hex(text)
                "sha256base64" -> JsClipboardSyncCrypto.sha256Base64(text)
                else -> throw IllegalArgumentException("Unsupported hash")
            }
        }

        private fun appCryptoSecret(
            operation: String,
            secretField: String,
            saltBase64: String,
            rounds: Int,
            keyLengthBits: Int,
            username: String,
            saltText: String,
        ): String {
            requirePermission("credentials.list")
            ensureCurrent()
            check(activeSession === this@Session) { "App session ended" }
            check(fields.any { it.key == secretField && it.isSecret }) { "Secret field is not declared" }
            val secretFor: (String) -> String? = { field ->
                ensureCurrent()
                check(activeSession === this@Session) { "App session ended" }
                check(field == secretField && fields.any { it.key == field && it.isSecret }) { "Secret field is not declared" }
                JsVoiceSettingsStore.secret(spec.id, field).also {
                    ensureCurrent()
                    check(activeSession === this@Session) { "App session ended" }
                }
            }
            val result = when (operation.trim().lowercase(java.util.Locale.ROOT)) {
                "sha3_512secret" -> JsClipboardSyncCrypto.sha3_512Secret(secretField, secretFor)
                "derivepbkdf2" -> JsClipboardSyncCrypto.derivePbkdf2(
                    secretField, saltBase64, rounds, keyLengthBits, username, saltText, secretFor
                )
                else -> throw IllegalArgumentException("Unsupported secret crypto")
            }
            requirePermission("credentials.list")
            ensureCurrent()
            check(activeSession === this@Session) { "App session ended" }
            return result
        }

        private fun appBase64Decode(value: String, maxBytes: Int): ByteArray {
            val maxEncodedChars = ((maxBytes.toLong() + 2L) / 3L) * 4L
            require(value.length.toLong() <= maxEncodedChars) { "Encoded data exceeds its limit" }
            val bytes = try { java.util.Base64.getDecoder().decode(value) }
            catch (error: IllegalArgumentException) { throw IllegalArgumentException("Invalid base64", error) }
            require(bytes.size <= maxBytes) { "Decoded data exceeds its limit" }
            return bytes
        }

        private fun requireAppResourceId(value: String): String {
            require(APP_RESOURCE_ID.matches(value)) { "Invalid resource id" }
            return value
        }

        private fun appText(args: Array<Any?>, index: Int): String = args.getOrNull(index)?.toString().orEmpty()

        private fun writeSetting(key: String, value: String) = synchronized(this) {
            // Source invalidation shares this lock: an old callback cannot persist after replacement.
            ensureCurrent()
            require(JsVoiceFields.writable(fields, key)) { "Undeclared setting: $key" }
            JsVoiceFields.requireWritableValue(settings, key, value)
            JsVoiceSettingsStore.setValue(spec.id, key, value)
            settings = settings + (key to value)
        }
        private fun checkHttpUrl(url: String, approvedHost: String): okhttp3.HttpUrl {
            requirePermission("network.request")
            // Recompute eligibility after approval and credentials: another callback can change settings.
            val parsed = JsAppEndpointPolicy(spec.hosts, settings).checkUrl(url)
            require(parsed.host.trimEnd('.') == approvedHost &&
                approvedHost in JsVoiceHostPermissions.approvedHosts(spec.id)) { "Network permission revoked" }
            return parsed
        }
        fun invalidateSource() {
            synchronized(this) { sourceCurrent = false }
            httpCookies.close()
            scope.cancel()
            // Keep editor ownership intact until close restores any temporary composition.
            mainHandler.post {
                dialog.dismiss()
                close()
            }
        }
        fun close() {
            synchronized(this) { if (closed) return; closed = true }
            editor?.restorePreviewOnClose()

            if (activeSession === this) {
                activeSession = null
                service.jsAppInputConnection = null
                service.jsAppDismiss = null
                service.resetJsAppEditorState()
            }
            runCatching { lan.closeAll() }
            lanEvents.close()
            ws.closeAll()
            wsEvents.close()
            streams.closeAll()
            httpCookies.close()
            scope.cancel()
            val engine = js
            js = null
            service.lifecycleScope.launch(Dispatchers.IO + NonCancellable) { runCatching { engine?.close() } }
        }
        fun permissionLabel(permission: String): String = service.getString(when (permission) {
            "editor.read_selection" -> R.string.js_app_read_selection
            "editor.read_text" -> R.string.js_app_read_text
            "editor.composition" -> R.string.js_app_composition
            "editor.commit" -> R.string.js_app_commit
            "network.request" -> R.string.js_app_network
            "services.invoke" -> R.string.js_app_services
            "clipboard.write" -> R.string.js_app_clipboard
            "network.lan" -> R.string.js_app_lan
            "background.task" -> R.string.js_app_background
            else -> R.string.js_app_credentials
        })
    }
}
