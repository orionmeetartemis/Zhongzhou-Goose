package org.fcitx.fcitx5.android.clipboardsync

import android.app.Service
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PersistableBundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
import android.util.Log
import org.fcitx.fcitx5.android.BuildConfig
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.voice.js.JsClipboardSyncOwner
import org.fcitx.fcitx5.android.input.voice.js.JsClipboardSyncSelection
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.preference.PreferenceManager
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.fcitx.fcitx5.android.common.ClipboardMetadata
import org.fcitx.fcitx5.android.common.ipc.FcitxRemoteConnection
import org.fcitx.fcitx5.android.common.ipc.IClipboardEntryTransformer
import org.fcitx.fcitx5.android.common.ipc.bindFcitxRemoteService
import org.fcitx.fcitx5.android.data.clipboard.ClipboardContentKey
import org.fcitx.fcitx5.android.data.clipboard.HostClipboardFilter
import org.fcitx.fcitx5.android.data.clipboard.firstClipboardContent
import org.fcitx.fcitx5.android.clipboardsync.ui.ClipboardSyncSettingsActivity
import org.fcitx.fcitx5.android.clipboardsync.network.ClipCascadeClient
import org.fcitx.fcitx5.android.clipboardsync.network.ClipCascadeClipboardData
import org.fcitx.fcitx5.android.clipboardsync.network.ClipboardData
import org.fcitx.fcitx5.android.clipboardsync.network.HashUtils
import org.fcitx.fcitx5.android.clipboardsync.network.OneClipEventClient
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClient.ServerBackend
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClipboardHistoryRecord
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClipboardPushEvent
import org.fcitx.fcitx5.android.clipboardsync.network.SyncClipboardSignalRClient
import org.fcitx.fcitx5.android.clipboardsync.service.QuickSyncTileService
import org.fcitx.fcitx5.android.clipboardsync.ui.ClipboardCaptureActivity
import org.fcitx.fcitx5.android.clipboardsync.ui.StoragePathUtils
import org.fcitx.fcitx5.android.utils.userManager
import java.io.IOException
import android.provider.OpenableColumns
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class MainService : Service() {

    companion object {
        private const val TAG = "FcitxClipboardSync"
        private const val PREF_QUICK_SYNC = "quick_sync"
        private const val PREF_RESUME_CLOUD = "resume_cloud_after_pause"
        private const val DEFAULT_QUICK_SYNC_ENABLED = false
        private const val PREF_SCREENSHOT_SYNC = "screenshot_sync"
        private const val PREF_QUICK_SYNC_UNREACHABLE = "quick_sync_unreachable"
        private const val PREF_IME_SYNC_ACTIVE = "ime_sync_active"
        private const val PREF_SYNC_INTERVAL = "sync_interval"
        private const val PREF_USERNAME = "username"
        private const val PREF_PASSWORD = "password"
        private const val SERVER_PROFILE_TYPE_KEY = "server_profile_type"
        private const val SERVER_ADDRESS_KEY = "server_address"
        private const val SERVER_ADDRESS_SYNC_CLIPBOARD_KEY = "server_address_syncclipboard"
        private const val SERVER_ADDRESS_ONE_CLIP_KEY = "server_address_oneclip"
        private const val SERVER_ADDRESS_CLIP_CASCADE_KEY = "server_address_clipcascade"
        private const val SERVER_ADDRESS_CUSTOM_KEY = "server_address_custom"
        private const val PROFILE_SYNC_CLIPBOARD = "syncclipboard"
        private const val PROFILE_ONE_CLIP = "oneclip"
        private const val PROFILE_CLIP_CASCADE = "clipcascade"
        private const val PROFILE_CUSTOM = "custom"
        private val CONNECTIVITY_RETRY_DELAYS_MS = longArrayOf(3_000L, 10_000L, 30_000L)
        private const val EVENT_BACKEND_HEALTH_CHECK_MS = 30_000L
        private const val EVENT_BACKEND_FALLBACK_PULL_MS = 60_000L
        private const val EVENT_BACKEND_STALE_RECONNECT_MS = 120_000L
        /**
         * Poll interval while the screen is on but no text field is focused (see C17).
         *
         * Between the normal interval and the screen-off one: sync keeps working after the
         * keyboard closes, without polling at typing frequency all day. 10s was still ~360
         * requests an hour with nobody typing, so this sits closer to the screen-off cadence;
         * a real keystroke drops back to the user's own interval via RuntimeMode.NORMAL.
         */
        private const val IME_IDLE_POLL_INTERVAL_SECONDS = 30L

        /**
         * Hard cap on an incoming binary clipboard payload (see A9).
         *
         * Applies regardless of the user's receive filter: the whole payload passes through
         * memory, so an unbounded one is an OOM in the IME process.
         */
        private const val MAX_INCOMING_BINARY_BYTES = 32L * 1024 * 1024
        private const val SCREEN_OFF_POLL_INTERVAL_SECONDS = 15L
        private const val POWER_SAVE_POLL_INTERVAL_SECONDS = 30L
        private const val AGGRESSIVE_POLL_INTERVAL_SECONDS = 60L
        private const val SCREEN_OFF_HEALTH_CHECK_MS = 60_000L
        private const val POWER_SAVE_HEALTH_CHECK_MS = 120_000L
        private const val AGGRESSIVE_HEALTH_CHECK_MS = 180_000L
        private const val SCREEN_OFF_FALLBACK_PULL_MS = 180_000L
        private const val POWER_SAVE_FALLBACK_PULL_MS = 240_000L
        private const val AGGRESSIVE_FALLBACK_PULL_MS = 300_000L
        private const val SCREEN_OFF_STALE_RECONNECT_MS = 300_000L
        private const val POWER_SAVE_STALE_RECONNECT_MS = 420_000L
        private const val AGGRESSIVE_STALE_RECONNECT_MS = 600_000L
        private const val NETWORK_RECONNECT_DEBOUNCE_MS = 2_000L
        /** Independent of cloud polling, SSE and WebSocket reconnects. */
        private const val JS_SYNC_TICK_INTERVAL_MS = 5_000L
        private const val NOTIFICATION_CHANNEL_ID = "clipboard-sync-keepalive"
        private const val NOTIFICATION_ID = 1302
        private const val ACTION_START_SYNC = "org.fcitx.fcitx5.android.clipboardsync.action.START"
        private const val ACTION_RECONNECT_SYNC = "org.fcitx.fcitx5.android.clipboardsync.action.RECONNECT"
        private const val ACTION_WAKE_JS = "org.fcitx.fcitx5.android.clipboardsync.action.WAKE_JS"
        private const val ACTION_PAUSE_SYNC = "org.fcitx.fcitx5.android.clipboardsync.action.PAUSE"
        private const val ACTION_INGEST_CAPTURED_CLIPBOARD = "org.fcitx.fcitx5.android.clipboardsync.action.INGEST_CAPTURED_CLIPBOARD"
        private const val ACTION_SUPPRESS_REMOTE_CLIPBOARD =
            "org.fcitx.fcitx5.android.clipboardsync.action.SUPPRESS_REMOTE_CLIPBOARD"
        private const val EXTRA_START_REASON = "start_reason"
        private const val EXTRA_FORCE_ENABLE_SYNC = "force_enable_sync"
        private const val EXTRA_CAPTURED_CLIPBOARD_CONTENT = "captured_clipboard_content"
        private const val EXTRA_SYNC_ENTRY = "sync_entry"
        private const val EXTRA_CAPTURED_CLIPBOARD_URI_ENTRY = "captured_clipboard_uri_entry"
        private const val EXTRA_SUPPRESSED_REMOTE_ITEMS = "suppressed_remote_items"
        private const val EXTRA_SUPPRESSED_REMOTE_URI_FLAGS = "suppressed_remote_uri_flags"
        private const val PREF_PENDING_UPLOADS = "pending_uploads"
        private const val PREF_REMOTE_REVISIONS = "remote_revisions"
        private const val PREF_LAST_SYNCED_CONTENT = "last_synced_content"
        private const val PREF_LAST_SYNCED_ITEM = "last_synced_item"
        private const val PREF_SUPPRESSED_REMOTE_ITEMS = "suppressed_remote_items"
        private const val PREF_RECENT_UPLOADED_FILES = "recent_uploaded_files"
        private const val MAX_PENDING_UPLOADS = 50
        private const val MAX_SUPPRESSED_REMOTE_ITEMS = 256
        private const val MAX_RECENT_UPLOADED_FILES = 64
        private const val RECENT_UPLOADED_FILE_TTL_MS = 10 * 60 * 1000L

        /** Keys moved from the default SharedPreferences into [SyncStateStore]. */
        private val MIGRATED_STATE_KEYS = listOf(
            PREF_PENDING_UPLOADS,
            PREF_REMOTE_REVISIONS,
            PREF_LAST_SYNCED_CONTENT,
            PREF_SUPPRESSED_REMOTE_ITEMS,
            PREF_RECENT_UPLOADED_FILES
        )

        private fun isCredentialStorageUnlocked(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true
            return context.userManager.isUserUnlocked
        }

        /**
         * True when a JS clipboard sync provider is explicitly selected (see C29).
         *
         * Deliberately answers false in direct boot and never touches credential-encrypted
         * storage: [JsClipboardSyncSelection] returns no selection while the user is locked,
         * which is exactly the answer that keeps this service off the CE store.
         */
        private fun jsSyncSelected(context: Context): Boolean =
            isCredentialStorageUnlocked(context) && JsClipboardSyncSelection.current.activeIdentity() != null &&
                JsClipboardSyncSelection.current.selected() != null

        internal fun requestReconnect(context: Context) {
            if (!isCredentialStorageUnlocked(context) || !shouldAutoStart(context)) return
            runCatching {
                context.startService(Intent(context, MainService::class.java).setAction(ACTION_RECONNECT_SYNC))
            }.onFailure {
                Log.w(TAG, "Failed to request manual reconnect", it)
            }
        }

        internal fun wakeJsSync(context: Context): Boolean {
            if (!jsSyncSelected(context)) return false
            context.startService(Intent(context, MainService::class.java).setAction(ACTION_WAKE_JS))
            return true
        }

        private fun pauseTargets(prefs: SharedPreferences) {
            val cloud = prefs.getBoolean(PREF_QUICK_SYNC, DEFAULT_QUICK_SYNC_ENABLED)
            val resumeCloud = cloud || (JsClipboardSyncSelection.current.activeIdentity() == null &&
                prefs.getBoolean(PREF_RESUME_CLOUD, false))
            JsClipboardSyncSelection.current.setPaused(true)
            prefs.edit().putBoolean(PREF_RESUME_CLOUD, resumeCloud)
                .putBoolean(PREF_QUICK_SYNC, false)
                .putBoolean(PREF_QUICK_SYNC_UNREACHABLE, false).apply()
        }

        internal fun toggleQuickSync(context: Context) {
            if (!isCredentialStorageUnlocked(context)) return
            val prefs = defaultSharedPreferencesOrNull(context) ?: return
            if (shouldAutoStart(context)) {
                pauseTargets(prefs)
                stopSyncService(context)
                return
            }
            val resumeJs = JsClipboardSyncSelection.current.selected() != null
            if (resumeJs && !JsClipboardSyncSelection.current.setPaused(false)) return
            val resumeCloud = !resumeJs || prefs.getBoolean(PREF_RESUME_CLOUD, false)
            prefs.edit().remove(PREF_RESUME_CLOUD)
                .putBoolean(PREF_QUICK_SYNC, resumeCloud)
                .putBoolean(PREF_QUICK_SYNC_UNREACHABLE, false).apply()
            startSyncService(context, "qs-tile", forceEnableSync = resumeCloud && !resumeJs)
        }

        private fun defaultSharedPreferencesOrNull(context: Context): SharedPreferences? {
            return try {
                PreferenceManager.getDefaultSharedPreferences(context).also(SyncServerPreferences::migrate)
            } catch (e: IllegalStateException) {
                Log.i(TAG, "Skip accessing shared preferences: ${e.message}")
                null
            }
        }

        fun shouldAutoStart(context: Context): Boolean {
            if (!isCredentialStorageUnlocked(context)) return false
            val prefs = defaultSharedPreferencesOrNull(context) ?: return false
            return MainServiceJsSyncGate.shouldAutoStart(
                quickSync = prefs.getBoolean(PREF_QUICK_SYNC, DEFAULT_QUICK_SYNC_ENABLED),
                hasConfiguredCurrent = SyncServerPreferences.hasConfiguredCurrent(prefs),
                jsSelected = jsSyncSelected(context),
            )
        }

        fun startSyncService(
            context: Context,
            reason: String,
            forceEnableSync: Boolean = false,
            imeSyncActive: Boolean? = null
        ) {
            if (!isCredentialStorageUnlocked(context)) {
                Log.i(TAG, "Skip startSyncService($reason): user storage is still locked")
                return
            }
            val prefs = defaultSharedPreferencesOrNull(context) ?: return
            val jsSync = jsSyncSelected(context)
            val quickSync = prefs.getBoolean(PREF_QUICK_SYNC, DEFAULT_QUICK_SYNC_ENABLED)
            val hasConfiguredCurrent = SyncServerPreferences.hasConfiguredCurrent(prefs)
            if (!MainServiceJsSyncGate.canStartService(forceEnableSync, quickSync, jsSync)) {
                return
            }
            // Only a JS selection may skip the "please set a server" requirement.
            if (!MainServiceJsSyncGate.hasRunnableTarget(hasConfiguredCurrent, jsSync)) {
                if (forceEnableSync) {
                    androidx.core.content.ContextCompat.getMainExecutor(context.applicationContext).execute {
                        android.widget.Toast.makeText(context.applicationContext, R.string.please_set_server_address,
                            android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
                return
            }
            if (imeSyncActive != null && prefs.getBoolean(PREF_IME_SYNC_ACTIVE, false) != imeSyncActive) {
                prefs.edit().putBoolean(PREF_IME_SYNC_ACTIVE, imeSyncActive).apply()
            }
            val intent = Intent(context, MainService::class.java).apply {
                action = ACTION_START_SYNC
                putExtra(EXTRA_START_REASON, reason)
                putExtra(EXTRA_FORCE_ENABLE_SYNC, forceEnableSync && hasConfiguredCurrent)
            }
            context.startService(intent)
        }

        /**
         * Called when the IME loses its input connection.
         *
         * Despite the name this no longer stops syncing while quick sync is on: it clears the
         * "IME in front" flag, which now only lowers the polling frequency, and refreshes the
         * service. Sync used to halt completely here and stay halted (see C17).
         */
        fun stopSyncService(context: Context) {
            if (!isCredentialStorageUnlocked(context)) return
            val prefs = defaultSharedPreferencesOrNull(context) ?: return
            if (prefs.getBoolean(PREF_IME_SYNC_ACTIVE, false)) {
                prefs
                    .edit()
                    .putBoolean(PREF_IME_SYNC_ACTIVE, false)
                    .apply()
            }
            if (shouldAutoStart(context)) {
                startSyncService(context, "ime-stop-refresh")
                return
            }
            runCatching {
                context.stopService(Intent(context, MainService::class.java))
            }
        }

        internal fun syncEntry(clip: ClipData, item: ClipboardContentKey): JsonObject {
            val uri = clip.getItemAt(0).uri?.takeIf { item.uriEntry }
            val mimeType = runCatching { clip.description.getMimeType(0) }.getOrDefault("text/plain")
            return buildJsonObject {
                if (uri != null) {
                    put("type", if (mimeType.startsWith("image/", ignoreCase = true)) "image" else "file")
                    put("uri", uri.toString())
                    put("name", clip.description.label?.toString()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment.orEmpty())
                    put("mimeType", mimeType)
                } else {
                    put("type", "text")
                }
                put("timestamp", System.currentTimeMillis())
            }
        }

        fun submitCapturedClipboard(
            context: Context,
            item: ClipboardContentKey,
            reason: String = "manual-capture",
            syncEntry: JsonObject? = null,
        ) {
            if (item.content.isBlank()) return
            val intent = Intent(context, MainService::class.java).apply {
                action = ACTION_INGEST_CAPTURED_CLIPBOARD
                putExtra(EXTRA_START_REASON, reason)
                putExtra(EXTRA_CAPTURED_CLIPBOARD_CONTENT, item.content)
                if (syncEntry != null) putExtra(EXTRA_SYNC_ENTRY, syncEntry.toString())
                putExtra(EXTRA_CAPTURED_CLIPBOARD_URI_ENTRY, item.uriEntry)
            }
            context.startService(intent)
        }

        fun suppressRemoteClipboardContents(
            context: Context,
            contents: Collection<ClipboardContentKey>,
            reason: String = "suppress-remote"
        ) {
            if (contents.isEmpty()) return
            val items = contents.distinct()
            val intent = Intent(context, MainService::class.java).apply {
                action = ACTION_SUPPRESS_REMOTE_CLIPBOARD
                putExtra(EXTRA_START_REASON, reason)
                putStringArrayListExtra(EXTRA_SUPPRESSED_REMOTE_ITEMS, items.mapTo(ArrayList()) { it.content })
                putExtra(EXTRA_SUPPRESSED_REMOTE_URI_FLAGS, BooleanArray(items.size) { items[it].uriEntry })
            }
            context.startService(intent)
        }

        internal fun remoteContent(data: ClipboardData): ClipboardContentKey? {
            if (data.type.equals("Text", ignoreCase = true)) {
                return ClipboardContentKey(HostClipboardFilter.transform(data.text))
            }
            val uri = data.localMediaUri ?: return null
            return ClipboardContentKey(uri.toString(), uriEntry = true)
        }
    }


    private lateinit var prefs: SharedPreferences
    private var connection: FcitxRemoteConnection? = null
    private var syncJob: Job? = null
    private var healthMonitorJob: Job? = null
    @Volatile
    private var jsSyncTickJob: Job? = null
    private val jsWake = Channel<Unit>(Channel.CONFLATED)
    private var networkReconnectJob: Job? = null
    private var screenOffDisconnectJob: Job? = null
    @Volatile
    private var screenOffAtElapsedMs: Long? = null
    @Volatile
    private var screenOffPauseActive: Boolean = false
    private data class PendingSystemClipboardWrite(
        val item: ClipboardContentKey,
        val uri: Uri?,
        val rootUri: Uri?,
        val historyEntryAlreadyPresent: Boolean,
    )
    @Volatile
    private var pendingSystemClipboardWrite: PendingSystemClipboardWrite? = null
    private var scope = createScope()
    private val foxyClipboardSyncOwner by lazy {
        JsClipboardSyncOwner(
            scope = scope,
            enabled = { !stopRequested && shouldRunJsSync() },
            rememberRemoteEcho = ::rememberIgnoredRemoteClipboardContent,
        )
    }
    private val clipboardTasks = ClipboardTaskQueue()
    private var transformerRegistered = false
    private var serviceRunning = false
    private var selfStarted = false
    @Volatile
    private var stopRequested = false
    private var networkCallbackRegistered = false
    private var foregroundActive = false
    private var screenStateReceiverRegistered = false
    private val clipboardManager by lazy {
        getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }
    private val connectivityManager by lazy {
        getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    }
    private val powerManager by lazy {
        getSystemService(Context.POWER_SERVICE) as PowerManager
    }
    private val screenshotClipboardWatcher by lazy {
        ScreenshotClipboardWatcher(this, clipboardManager, ::handleScreenshotClipboardUri)
    }
    private var clipboardListenerRegistered = false
    private var prefsListenerRegistered = false
    private var clipCascadeClient: ClipCascadeClient? = null
    private var remoteClipboardQueue: RemoteClipboardQueue<ClipCascadeClipboardData>? = null
    private var oneClipClient: OneClipEventClient? = null
    private var syncClipboardClient: SyncClipboardSignalRClient? = null
    private var syncClipboardEventQueue: RemoteClipboardQueue<SyncClipboardPushEvent>? = null
    private val signalRUnsupportedEndpoints = ConcurrentHashMap.newKeySet<String>()
    private var lastForegroundNotificationText: String? = null
    private val networkReconnectTracker = NetworkReconnectTracker(NETWORK_RECONNECT_DEBOUNCE_MS)
    private var connectionSessionId = 0
    private var activeEndpointIdentity: String? = null

    /**
     * Identity of the connection configuration the running sync runtime was built for.
     *
     * Keeps an IME focus change from tearing down and rebuilding a healthy polling/SSE/WebSocket
     * session (see [start]). Deliberately excludes the polling, health, fallback and stale
     * cadences: every loop re-reads [currentRuntimeMode] on each iteration, so a cadence change
     * must not trigger a rebuild.
     */
    private var activeRuntimeFingerprint: String? = null

    // Cache to avoid circular updates (Pull -> Local -> Push -> Loop)
    private var lastLocalContent: ClipboardContentKey? = null
    private var lastRemoteContent: ClipboardContentKey? = null
    private var lastRemoteRevision: String? = null
    private var lastUploadedContent: ClipboardContentKey? = null
    @Volatile
    private var inFlightUploadTextSha256: String? = null
    private var lastSyncedSyncClipboardMetadataKey: String? = null
    private val recentImportedSyncClipboardItems = object : LinkedHashMap<String, ClipboardData>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ClipboardData>?): Boolean = size > 64
    }
    private var lastSuccessfulRemoteSyncAt = 0L
    private var lastBackendActivityAt = 0L
    private var lastClipboardReadFailureLoggedAt = 0L
    private val remoteFetchMutex = Mutex()
    private val pendingUploadMutex = Mutex()
    private val pendingUploadDrainMutex = Mutex()
    private val ignoredRemoteClipboardContents = linkedSetOf<ClipboardContentKey>()
    /** File-backed replacement for the state that used to live in the default prefs. */
    private lateinit var syncStateStore: SyncStateStore

    private val pendingUploads = mutableListOf<ClipboardContentKey>()
    @Volatile
    private var pendingUploadCountSnapshot = 0
    private val storedRemoteRevisions = mutableMapOf<String, String>()
    private val suppressedRemoteClipboardContents = linkedSetOf<ClipboardContentKey>()
    private val recentUploadedFiles = mutableListOf<RecentUploadedFile>()
    // Track imported profile IDs to avoid duplicate imports within a sync cycle
    private val importedProfileIdsInCurrentSync = mutableSetOf<String>()
    private val stateJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val now = SystemClock.elapsedRealtime()
            if (networkReconnectTracker.onAvailable(
                    networkId = network.networkHandle,
                    nowMs = now,
                    syncHealthyOrConnecting = isSyncStreamHealthyOrConnecting(),
                )
            ) {
                scheduleReconnect("network-available")
            }
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            val now = SystemClock.elapsedRealtime()
            val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val validated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            if (networkReconnectTracker.onCapabilitiesChanged(
                    networkId = network.networkHandle,
                    hasInternet = hasInternet,
                    validated = validated,
                    nowMs = now,
                    syncHealthyOrConnecting = isSyncStreamHealthyOrConnecting(),
                )
            ) {
                scheduleReconnect("network-capabilities")
            }
        }

        override fun onLost(network: Network) {
            networkReconnectTracker.onLost(network.networkHandle)
        }
    }

    private fun isSyncStreamHealthyOrConnecting(): Boolean {
        if (syncJob?.isActive != true) return false
        val state = SyncRuntimeStatusStore.status.value.state
        if (state == SyncConnectionState.CONNECTING) return true
        val endpoint = currentEndpoint()
        return when (endpoint.backend) {
            ServerBackend.CLIPCASCADE -> clipCascadeClient?.isConnected() == true
            ServerBackend.ONECLIP -> oneClipClient?.isConnected() == true
            ServerBackend.SYNCCLIPBOARD -> {
                if (endpoint.identity in signalRUnsupportedEndpoints) {
                    state == SyncConnectionState.CONNECTED
                } else {
                    syncClipboardClient?.isConnected() == true
                }
            }
        }
    }

    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        handleSystemClipboardChanged()
    }

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    // Always stop screenshot watcher and JS sync tick immediately on screen-off.
                    screenshotClipboardWatcher.stop()
                    stopJsSyncTick()
                    val delaySec = screenOffDisconnectDelaySeconds()
                    when {
                        delaySec == ScreenOffDisconnectPolicy.DELAY_IMMEDIATE_SEC -> {
                            Log.d(TAG, "[Power] Screen turned off, stopping sync loops immediately")
                            pauseCloudSyncForScreenOff()
                        }

                        delaySec < 0 -> {
                            cancelScreenOffDisconnectTimer()
                            screenOffPauseActive = false
                            screenOffAtElapsedMs = screenOffAtElapsedMs ?: SystemClock.elapsedRealtime()
                            Log.d(TAG, "[Power] Screen turned off, keeping sync alive (never auto-disconnect)")
                            publishRuntimeStatus()
                            updateForegroundState()
                        }

                        else -> {
                            ensureScreenOffGraceTimerArmed(delaySec)
                            publishRuntimeStatus()
                            updateForegroundState()
                        }
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    clearScreenOffState()
                    if (isSyncStreamHealthyOrConnecting()) {
                        publishRuntimeStatus()
                    } else {
                        scheduleReconnect("screen-on")
                    }
                    if (shouldRunJsSync()) startJsSyncTick()
                    // Re-register the watcher that screen-off stopped. updateScreenshotWatcher()
                    // issues one compensating query immediately, so a screenshot taken while the
                    // screen was off is not missed until the next observer callback.
                    updateScreenshotWatcher()
                    // Re-acquire the foreground state dropped at screen-off. A pause (user or
                    // timeout) instead unregisters this receiver and waits for an explicit enable.
                    updateForegroundState()
                }
                Intent.ACTION_USER_PRESENT -> {
                    clearScreenOffState()
                    if (!isSyncStreamHealthyOrConnecting()) {
                        scheduleReconnect("user-present")
                    }
                    updateForegroundState()
                }
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    if (isSyncStreamHealthyOrConnecting()) {
                        publishRuntimeStatus()
                    } else {
                        scheduleReconnect("power-save-mode")
                    }
                    // Power save only changes the cadence, not the foreground state, but it does
                    // change active <-> idle in the notification text.
                    refreshForegroundNotification()
                }
            }
        }
    }

    private val transformer = object : IClipboardEntryTransformer.Stub() {
        override fun getPriority(): Int = 100

        override fun transform(clipboardText: String): String = clipboardText

        override fun transformWithUriTag(clipboardText: String, uriEntry: Boolean): String {
            val item = ClipboardContentKey(clipboardText, uriEntry)
            if (item == lastRemoteContent) {
                // If this change matches what we just pulled, ignore it (don't push back)
                return clipboardText
            }

            handleLocalClipboardUpdate(item, "transformer")
            return clipboardText
        }

        override fun getDescription(): String = "SyncClipboard"
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "MainService onCreate")
        prefs = PreferenceManager.getDefaultSharedPreferences(this)
        SyncServerPreferences.migrate(prefs)
        // Service state moved out of the default SharedPreferences (see SyncStateStore):
        // these values embed clipboard payloads, and the default prefs file is loaded whole
        // into every process that touches PreferenceManager, the IME included.
        syncStateStore = SyncStateStore(this)
        syncStateStore.migrateFromPreferences(prefs, MIGRATED_STATE_KEYS)
        loadPersistentSyncState()
        // The "IME is in front" flag is persistent but describes a live condition. If the IME
        // process died without onFinishInput (crash, low memory, force stop) it stayed true, and
        // currentRuntimeMode() then reported NORMAL forever — polling at the user's base interval
        // (3s by default) with no keyboard on screen. This service starting fresh means no IME
        // session is attached yet; whoever attaches next sets the flag again.
        prefs.edit().putBoolean(PREF_IME_SYNC_ACTIVE, false).apply()
        publishRuntimeStatus(
            state = if (cloudSyncEnabled()) SyncConnectionState.IDLE_PAUSED else SyncConnectionState.DISABLED,
            transport = SyncTransportMode.NONE,
            serviceActive = false,
            clearError = true,
        )
        createNotificationChannelIfNeeded()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureScope()
        selfStarted = true
        if (intent?.action == ACTION_PAUSE_SYNC) {
            pauseSyncAndStop()
            return START_NOT_STICKY
        }
        val jsEnabled = jsSyncSelected(applicationContext)
        if (MainServiceJsSyncGate.shouldStopOnStartCommand(
                SyncServerPreferences.hasConfiguredCurrent(prefs), jsEnabled)
        ) {
            stopAndRemoveSelf()
            return START_NOT_STICKY
        }
        // A focus/network refresh may already be queued when the user pauses, or when the
        // system ends the foreground state. Only an explicit enable may undo the pause.
        val action = intent?.action
        if (MainServiceJsSyncGate.mustStopForDisabledRuntime(
                refreshAction = action == null || action == ACTION_START_SYNC ||
                    action == ACTION_RECONNECT_SYNC || action == ACTION_WAKE_JS ||
                    (action == ACTION_INGEST_CAPTURED_CLIPBOARD && intent.hasExtra(EXTRA_SYNC_ENTRY)),
                forceEnableSync = intent?.getBooleanExtra(EXTRA_FORCE_ENABLE_SYNC, false) == true,
                quickSync = prefs.getBoolean(PREF_QUICK_SYNC, DEFAULT_QUICK_SYNC_ENABLED),
                jsSelected = jsEnabled,
            )
        ) {
            stopAndRemoveSelf()
            return START_NOT_STICKY
        }
        stopRequested = false
        handleActionIntent(intent)
        start(readInitialClip = action != ACTION_INGEST_CAPTURED_CLIPBOARD)
        return START_NOT_STICKY
    }

    fun start() = start(readInitialClip = true)

    private fun start(readInitialClip: Boolean) {
        if (stopRequested) return
        ensureScope()
        reconcileScreenOffState()
        flushPendingSystemClipboardWriteIfReady()
        if (serviceRunning) {
            // This is the path an IME focus change takes (startSyncService / stopSyncService both
            // end up here), and focus is what flips active <-> idle in the notification;
            // updateForegroundState rebuilds it.
            updateForegroundState()
            if (stopRequested) return
            // refreshSyncRuntime() used to run unconditionally here, and its startPeriodicSync()
            // starts by calling stopPeriodicSync(): the polling loop / SSE / WebSocket was torn
            // down and rebuilt — followed by an immediate pull — on every focus in and out.
            // Focus only changes the polling cadence (RuntimeMode.IME_IDLE), and each loop
            // re-reads it every iteration, so it no longer needs a rebuild. Rebuild only when the
            // connection identity actually changed, or when the runtime is not running at all
            // (the health monitor self-heals a silently dead loop as well).
            val fingerprint = currentRuntimeFingerprint()
            val runtimeAlive = syncJob?.isActive == true || healthMonitorJob?.isActive == true
            if (fingerprint != activeRuntimeFingerprint || !runtimeAlive) {
                refreshSyncRuntime()
            } else {
                publishRuntimeStatus()
            }
            ensureRemoteBinding()
            if (shouldRunJsSync()) startJsSyncTick()
            return
        }
        Log.d(TAG, "MainService start")
        serviceRunning = true
        ensureSelfStarted()
        updateForegroundState()
        if (stopRequested) return
        registerClipboardListenerIfNeeded()
        registerPrefsListenerIfNeeded()
        registerNetworkCallbackIfNeeded()
        registerScreenStateReceiverIfNeeded()
        updateScreenshotWatcher()
        refreshSyncRuntime()
        ensureRemoteBinding(forceRebind = true)
        if (readInitialClip) handleSystemClipboardChanged()
    }

    fun stop() {
        stopJsSyncTick()
        if (!serviceRunning) return
        Log.d(TAG, "MainService stop")
        serviceRunning = false
        unregisterClipboardListenerIfNeeded()
        unregisterPrefsListenerIfNeeded()
        unregisterNetworkCallbackIfNeeded()
        unregisterScreenStateReceiverIfNeeded()
        screenshotClipboardWatcher.stop()
        stopPeriodicSync()
        stopHealthMonitor()
        clearScreenOffState()
        pendingSystemClipboardWrite = null
        activeRuntimeFingerprint = null
        stopForegroundState()
        publishRuntimeStatus(
            state = if (cloudSyncEnabled()) SyncConnectionState.IDLE_PAUSED else SyncConnectionState.DISABLED,
            transport = SyncTransportMode.NONE,
            serviceActive = false,
            clearError = true,
        )
        connectionSessionId += 1
        val activeConnection = connection
        connection = null
        runCatching {
            if (transformerRegistered) {
                activeConnection?.remoteService?.unregisterClipboardEntryTransformer(transformer)
            }
        }
        transformerRegistered = false
        runCatching {
            if (activeConnection != null) {
                unbindService(activeConnection)
            }
        }
        scope.coroutineContext.cancelChildren()
    }

    private fun stopAndRemoveSelf() {
        stopRequested = true
        try {
            stop()
            scope.coroutineContext.cancelChildren()
            stopForegroundState()
        } finally {
            selfStarted = false
            // Dropping the notification alone does not satisfy Android 15's timeout
            // contract: the started service must actually stop within a few seconds.
            stopSelf()
        }
    }

    private fun pauseSyncAndStop() {
        // Unregister the preference listener first; changing quick_sync must not
        // re-enter the runtime while it is being torn down.
        stopAndRemoveSelf()
        pauseTargets(prefs)
        QuickSyncTileService.requestTileRefresh(this)
    }

    override fun onDestroy() {
        if (serviceRunning) {
            stop()
        } else {
            connectionSessionId += 1
            connection = null
        }
        scope.cancel()
        selfStarted = false
        publishRuntimeStatus(
            state = if (cloudSyncEnabled()) SyncConnectionState.IDLE_PAUSED else SyncConnectionState.DISABLED,
            transport = SyncTransportMode.NONE,
            serviceActive = false,
            clearError = true,
            resetSessionStats = true,
        )
        super.onDestroy()
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SERVER_ADDRESS_KEY || key == PREF_USERNAME || key == PREF_PASSWORD || key == SERVER_PROFILE_TYPE_KEY) {
            Log.d(TAG, "Sync credential/config changed: $key, resetting sync cache")
            resetRemoteCache()
            resetFailureState()
            publishRuntimeStatus(
                state = if (cloudSyncEnabled()) SyncConnectionState.CONNECTING else SyncConnectionState.DISABLED,
                clearError = true,
                resetSessionStats = true,
            )
            refreshSyncRuntime()
        } else if (
            key == SyncFilterPrefs.PREF_FILTER_BLOCKED_EXTENSIONS ||
            key == SyncFilterPrefs.PREF_FILTER_MAX_FILE_SIZE ||
            key == SyncFilterPrefs.PREF_FILTER_MAX_FILE_SIZE_UNIT ||
            key == SyncFilterPrefs.PREF_FILTER_MIN_TEXT_CHARS ||
            key == SyncFilterPrefs.PREF_FILTER_MAX_TEXT_CHARS
        ) {
            Log.d(TAG, "Receive filter changed: $key")
            invalidateReceiveFilterCache()
        } else if (key == PREF_QUICK_SYNC || key == PREF_SYNC_INTERVAL || key == PREF_SCREENSHOT_SYNC) {
            if (key == PREF_QUICK_SYNC && !prefs.getBoolean(PREF_QUICK_SYNC, DEFAULT_QUICK_SYNC_ENABLED) &&
                !jsSyncSelected()
            ) {
                stopAndRemoveSelf()
                QuickSyncTileService.requestTileRefresh(this)
                return@OnSharedPreferenceChangeListener
            }
            Log.d(TAG, "Preference changed: $key, restarting sync")
            updateForegroundState()
            if (stopRequested) return@OnSharedPreferenceChangeListener
            updateScreenshotWatcher()
            refreshSyncRuntime()
            if (key == PREF_QUICK_SYNC) {
                publishRuntimeStatus(
                    state = if (cloudSyncEnabled()) SyncConnectionState.CONNECTING else SyncConnectionState.DISABLED,
                    clearError = true,
                )
                QuickSyncTileService.requestTileRefresh(this)
            }
        }
    }

    private fun handleLocalClipboardUpdate(
        item: ClipboardContentKey,
        origin: String,
        syncEntry: JsonObject? = null
    ) {
        if (item.content.isBlank()) return
        val sendToCloud = cloudSyncEnabled()
        val syncIdentity = if (syncEntry != null && isScreenInteractive()) {
            JsClipboardSyncSelection.current.activeIdentity()
        } else null
        if (!sendToCloud && syncIdentity == null) return
        clipboardTasks.submit(scope, prepare = prepare@{
            val normalizedContent = item.copy(content = HostClipboardFilter.transform(item.content))
            currentCoroutineContext().ensureActive()
            if (consumeIgnoredRemoteClipboardContent(item) ||
                consumeIgnoredRemoteClipboardContent(normalizedContent) ||
                isClipboardEcho(item.content, normalizedContent, lastRemoteContent, lastUploadedContent, HostClipboardFilter::transform)) {
                return@prepare false
            }
            if (sendToCloud) {
                lastLocalContent = normalizedContent
                pendingSystemClipboardWrite = null
            }
            if (syncEntry != null && syncIdentity != null && shouldRunJsSync()) {
                val entry = buildJsonObject {
                    syncEntry.forEach { (key, value) -> put(key, value) }
                    if (!item.uriEntry) put("text", normalizedContent.content)
                    put("origin", origin)
                }
                foxyClipboardSyncOwner.submitLocalEntry(syncIdentity, entry)
            }
            sendToCloud && enqueuePendingUpload(normalizedContent)
        }, consume = { queued ->
            if (queued) {
                Log.d(TAG, "[Push] Detected local change from $origin, queued for upload")
                flushPendingUploads("local-change:$origin")
            }
        })
    }

    private fun handleScreenshotClipboardUri(uri: String) {
        val item = ClipboardContentKey(uri, uriEntry = true)
        handleLocalClipboardUpdate(item, "screenshot-watcher")
        rememberIgnoredRemoteClipboardContent(item)
    }

    private fun refreshSyncRuntime() {
        reconcileScreenOffState()
        if (shouldRunJsSync()) startJsSyncTick() else stopJsSyncTick()
        if (!shouldRunSyncLoops() && !shouldRunJsSync()) {
            stopPeriodicSync()
            stopHealthMonitor()
            activeRuntimeFingerprint = null
            return
        }
        ensureSelfStarted()
        activeRuntimeFingerprint = currentRuntimeFingerprint()
        if (shouldRunSyncLoops()) startPeriodicSync() else stopPeriodicSync()
        startHealthMonitor()
    }

    /**
     * Configuration identity the sync runtime is built from.
     *
     * Credentials are intentionally absent: any credential preference change already goes
     * through [prefListener], which resets the remote cache and calls [refreshSyncRuntime]
     * unconditionally, so it never relies on this comparison.
     */
    private fun currentRuntimeFingerprint(): String {
        val endpoint = currentEndpoint()
        return buildString {
            append(endpoint.identity)
            append('|')
            append(endpoint.backend.name)
            append('|')
            append(prefs.getBoolean(PREF_QUICK_SYNC, DEFAULT_QUICK_SYNC_ENABLED))
            append('|')
            append(isCloudSyncAllowedByScreenState())
            append('|')
            append(jsSyncSelected())
        }
    }

    private fun updateScreenshotWatcher() {
        if (
            serviceRunning &&
            isScreenInteractive() &&
            cloudSyncEnabled() &&
            prefs.getBoolean(PREF_SCREENSHOT_SYNC, false)
        ) {
            screenshotClipboardWatcher.start()
            // Compensating query: the periodic poll only fires after POLL_INTERVAL_MS, and after
            // a screen-on (or a fresh enable) a screenshot from the gap would otherwise wait for
            // the next MediaStore change callback. Safe when already running: scheduleQuery()
            // coalesces into a single pending query.
            screenshotClipboardWatcher.requestImmediateQuery()
        } else {
            screenshotClipboardWatcher.stop()
        }
    }

    private fun startHealthMonitor() {
        if (!healthMonitorShouldRun()) return
        if (healthMonitorJob?.isActive == true) return
        healthMonitorJob = scope.launch {
            while (isActive) {
                if (!healthMonitorShouldRun()) {
                    Log.d(TAG, "[Health] Sync loops are disabled, stop health monitor")
                    break
                }
                delay(currentHealthCheckDelayMs())
                if (!healthMonitorShouldRun()) {
                    Log.d(TAG, "[Health] Sync loops are disabled after delay, stop health monitor")
                    break
                }
                // A JS-only runtime has no cloud endpoint: the legacy health checks and
                // fallback pulls must never run against a blank address.
                if (!shouldRunSyncLoops()) continue
                val endpoint = currentEndpoint()
                val backend = endpoint.backend
                if (backend == ServerBackend.SYNCCLIPBOARD && endpoint.identity in signalRUnsupportedEndpoints) {
                    if (syncJob?.isActive != true) {
                        Log.w(TAG, "[Health] Polling loop is inactive, restarting")
                        startPeriodicSync()
                    }
                    continue
                }

                val connected = when (backend) {
                    ServerBackend.CLIPCASCADE -> clipCascadeClient?.isConnected() == true
                    ServerBackend.ONECLIP -> oneClipClient?.isConnected() == true
                    ServerBackend.SYNCCLIPBOARD -> syncClipboardClient?.isConnected() == true
                }
                if (!connected || syncJob?.isActive != true) {
                    Log.w(TAG, "[Health] Event stream is disconnected, restarting $backend")
                    noteReconnect(SyncReconnectReason.STREAM_DISCONNECTED)
                    startPeriodicSync()
                    continue
                }

                val now = SystemClock.elapsedRealtime()
                if (now - lastBackendActivityAt >= currentStaleReconnectDelayMs()) {
                    Log.w(TAG, "[Health] Backend stream appears stale, forcing reconnect for $backend")
                    noteReconnect(SyncReconnectReason.STALE_HEARTBEAT)
                    startPeriodicSync()
                }
            }
        }
    }

    private fun healthMonitorShouldRun(): Boolean =
        MainServiceJsSyncGate.shouldRunHealthMonitor(shouldRunSyncLoops(), shouldRunJsSync())

    private fun stopHealthMonitor() {
        healthMonitorJob?.cancel()
        healthMonitorJob = null
    }

    private fun startPeriodicSync() {
        stopPeriodicSync()

        if (!shouldRunSyncLoops()) {
            Log.d(TAG, "[Pull] Sync loops paused by runtime state (quick-sync off or screen not interactive)")
            return
        }

        when (currentBackend()) {
            ServerBackend.CLIPCASCADE -> {
                Log.d(TAG, "[ClipCascade] Starting persistent websocket sync")
                startClipCascadeSync()
                return
            }

            ServerBackend.ONECLIP -> {
                Log.d(TAG, "[OneClip] Starting persistent SSE sync")
                startOneClipSync()
                return
            }

            ServerBackend.SYNCCLIPBOARD -> {
                if (currentEndpoint().identity !in signalRUnsupportedEndpoints) {
                    Log.d(TAG, "[SyncClipboard] Starting persistent SignalR sync")
                    startSyncClipboardSync()
                    return
                }
            }
        }

        Log.d(TAG, "[Pull] Starting periodic sync")
        syncJob = scope.launch {
            while (isActive) {
                if (!shouldRunSyncLoops()) {
                    Log.d(TAG, "[Pull] Sync loops are disabled, stop polling loop")
                    break
                }
                val endpoint = currentEndpoint()
                try {
                    val safeInterval = runCatching {
                        prefs.getInt(PREF_SYNC_INTERVAL, 3).toLong()
                    }.getOrElse {
                        prefs.getString(PREF_SYNC_INTERVAL, "3")?.toLongOrNull() ?: 3L
                    }.coerceIn(1, 60)

                    val effectiveIntervalSec = currentPollingIntervalSeconds(safeInterval)
                    if (SyncRuntimeStatusStore.status.value.state != SyncConnectionState.CONNECTED) {
                        publishRuntimeStatus(
                            state = SyncConnectionState.CONNECTING,
                            transport = SyncTransportMode.HTTP_POLLING,
                            effectivePollIntervalSec = effectiveIntervalSec.toInt(),
                        )
                    }
                    checkRemoteClipboard()
                    resetFailureState()
                    publishRuntimeStatus(
                        state = SyncConnectionState.CONNECTED,
                        transport = SyncTransportMode.HTTP_POLLING,
                        effectivePollIntervalSec = effectiveIntervalSec.toInt(),
                        clearError = true,
                    )
                    flushPendingUploads("poll-loop")

                    delay(effectiveIntervalSec * 1000L)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (handleConnectivityFailure(endpoint, e)) {
                        continue
                    }
                    Log.e(TAG, "[Pull] Loop error", e)
                    delay(5000)
                }
            }
        }
    }

    private fun stopPeriodicSync() {
        syncJob?.cancel()
        syncJob = null
        networkReconnectJob?.cancel()
        networkReconnectJob = null
        disconnectClipCascadeClient()
        disconnectOneClipClient()
        disconnectSyncClipboardClient()
    }

    private fun startClipCascadeSync() {
        disconnectClipCascadeClient()
        syncJob = scope.launch {
            while (isActive) {
                if (!shouldRunSyncLoops()) {
                    Log.d(TAG, "[ClipCascade] Sync loops are disabled, stop websocket loop")
                    break
                }
                val endpoint = currentEndpoint()
                if (endpoint.address.isBlank()) {
                    Log.d(TAG, "[ClipCascade] Server address is blank, skipping websocket sync")
                    return@launch
                }

                val username = currentUsernameForProfile(endpoint.profileKey)
                val password = currentPasswordForProfile(endpoint.profileKey)
                val client = ClipCascadeClient(
                    serverUrl = endpoint.address,
                    username = username,
                    password = password
                )
                clipCascadeClient = client
                val receiveQueue = RemoteClipboardQueue<ClipCascadeClipboardData>(
                    scope = this,
                    maxBytes = (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(96L * 1024 * 1024),
                    weight = { 128L + 2L * (it.payload.length.toLong() + it.type.length + (it.filename?.length ?: 0)) },
                ) { data ->
                    try {
                        handleClipCascadeMessage(data)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.e(TAG, "[ClipCascade] Could not apply remote clipboard", error)
                    }
                }
                remoteClipboardQueue = receiveQueue

                try {
                    publishRuntimeStatus(
                        state = SyncConnectionState.CONNECTING,
                        transport = SyncTransportMode.WEBSOCKET,
                    )
                    client.connect { data ->
                        markBackendActivity()
                        if (!receiveQueue.offer(data)) {
                            Log.w(TAG, "[ClipCascade] Remote clipboard queue exceeded its budget; reconnecting")
                            receiveQueue.close()
                            client.close()
                        }
                    }
                    markBackendActivity()
                    resetFailureState()
                    publishRuntimeStatus(
                        state = SyncConnectionState.CONNECTED,
                        transport = SyncTransportMode.WEBSOCKET,
                        clearError = true,
                    )
                    flushPendingUploads("clipcascade-connected")
                    val closeCause = client.awaitClose()
                    if (!isActive) {
                        return@launch
                    }

                    val error = closeCause as? Exception
                        ?: IOException("ClipCascade websocket disconnected")
                    if (handleConnectivityFailure(endpoint, error)) {
                        continue
                    }
                    delay(5000)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (handleConnectivityFailure(endpoint, e)) {
                        continue
                    }
                    Log.e(TAG, "[ClipCascade] Connection loop error", e)
                    delay(5000)
                } finally {
                    receiveQueue.close()
                    if (remoteClipboardQueue === receiveQueue) remoteClipboardQueue = null
                    if (clipCascadeClient === client) {
                        clipCascadeClient = null
                    }
                    client.close()
                }
            }
        }
    }

    private fun startOneClipSync() {
        disconnectOneClipClient()
        syncJob = scope.launch {
            while (isActive) {
                if (!shouldRunSyncLoops()) {
                    Log.d(TAG, "[OneClip] Sync loops are disabled, stop SSE loop")
                    break
                }
                val endpoint = currentEndpoint()
                if (endpoint.address.isBlank()) {
                    Log.d(TAG, "[OneClip] Server address is blank, skipping SSE sync")
                    return@launch
                }

                val client = OneClipEventClient(endpoint.address)
                oneClipClient = client

                try {
                    publishRuntimeStatus(
                        state = SyncConnectionState.CONNECTING,
                        transport = SyncTransportMode.SSE,
                    )
                    client.connect { event ->
                        markBackendActivity()
                        if (!event.update) {
                            return@connect
                        }
                        scope.launch {
                            runCatching { checkRemoteClipboard(forceRefresh = true) }
                                .onFailure { error ->
                                    Log.e(TAG, "[OneClip] Failed to refresh clipboard after SSE event", error)
                                }
                        }
                    }

                    checkRemoteClipboard()
                    markBackendActivity()
                    resetFailureState()
                    publishRuntimeStatus(
                        state = SyncConnectionState.CONNECTED,
                        transport = SyncTransportMode.SSE,
                        clearError = true,
                    )
                    flushPendingUploads("oneclip-connected")

                    val closeCause = client.awaitClose()
                    if (!isActive) {
                        return@launch
                    }

                    val error = closeCause as? Exception
                        ?: IOException("OneClip SSE disconnected")
                    if (handleConnectivityFailure(endpoint, error)) {
                        continue
                    }
                    delay(5000)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (handleConnectivityFailure(endpoint, e)) {
                        continue
                    }
                    Log.e(TAG, "[OneClip] Connection loop error", e)
                    delay(5000)
                } finally {
                    if (oneClipClient === client) {
                        oneClipClient = null
                    }
                    client.close()
                }
            }
        }
    }

    private fun startSyncClipboardSync() {
        disconnectSyncClipboardClient()
        syncJob = scope.launch {
            while (isActive) {
                if (!shouldRunSyncLoops()) {
                    Log.d(TAG, "[SyncClipboard] Sync loops are disabled, stop SignalR loop")
                    break
                }
                val endpoint = currentEndpoint()
                if (endpoint.address.isBlank()) {
                    Log.d(TAG, "[SyncClipboard] Server address is blank, skipping SignalR sync")
                    return@launch
                }
                if (endpoint.identity in signalRUnsupportedEndpoints) {
                    Log.i(TAG, "[SyncClipboard] Endpoint does not expose SignalR hub, falling back to polling")
                    scope.launch { startPeriodicSync() }
                    return@launch
                }

                val username = currentUsernameForProfile(endpoint.profileKey)
                val password = currentPasswordForProfile(endpoint.profileKey)
                val client = SyncClipboardSignalRClient(
                    serverUrl = endpoint.address,
                    username = username,
                    password = password,
                )
                syncClipboardClient = client
                val receiveQueue = RemoteClipboardQueue<SyncClipboardPushEvent>(
                    scope = this,
                    maxBytes = (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(32L * 1024 * 1024),
                    maxItems = 64,
                    weight = { event ->
                        when (event) {
                            is SyncClipboardPushEvent.ProfileChanged ->
                                128L + 2L * (event.profile.text.length.toLong() + event.profile.dataName.length + event.profile.hash.length)
                            is SyncClipboardPushEvent.HistoryChanged ->
                                128L + 2L * (event.record.text.length.toLong() + event.record.hash.length)
                        }
                    },
                ) { event ->
                    try {
                        handleSyncClipboardPushEvent(endpoint, event)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.e(TAG, "[SyncClipboard] Could not apply SignalR event", error)
                    }
                }
                syncClipboardEventQueue = receiveQueue

                try {
                    publishRuntimeStatus(
                        state = SyncConnectionState.CONNECTING,
                        transport = SyncTransportMode.SIGNALR,
                    )
                    client.connect(
                        onActivity = ::markBackendActivity,
                        onEvent = { event ->
                            markBackendActivity()
                            if (!receiveQueue.offer(event)) {
                                Log.w(TAG, "[SyncClipboard] Event queue exceeded budget; reconnecting to catch up")
                                receiveQueue.close()
                                client.close()
                            }
                        },
                    )
                    markBackendActivity()
                    publishRuntimeStatus(
                        state = SyncConnectionState.CONNECTED,
                        transport = SyncTransportMode.SIGNALR,
                        clearError = true,
                    )
                    checkRemoteClipboard()
                    resetFailureState()
                    flushPendingUploads("syncclipboard-connected")

                    val closeCause = client.awaitClose()
                    if (!isActive) {
                        return@launch
                    }

                    val error = closeCause as? Exception
                        ?: IOException("SyncClipboard SignalR disconnected")
                    if (handleConnectivityFailure(endpoint, error)) {
                        continue
                    }
                    delay(5000)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SyncClipboardSignalRClient.SignalRUnsupportedException) {
                    Log.i(TAG, "[SyncClipboard] SignalR hub unavailable on ${endpoint.address}; switching to HTTP polling")
                    signalRUnsupportedEndpoints.add(endpoint.identity)
                    publishRuntimeStatus(
                        state = SyncConnectionState.CONNECTING,
                        transport = SyncTransportMode.HTTP_POLLING,
                    )
                    scope.launch { startPeriodicSync() }
                    return@launch
                } catch (e: Exception) {
                    if (handleConnectivityFailure(endpoint, e)) {
                        continue
                    }
                    Log.e(TAG, "[SyncClipboard] SignalR connection loop error", e)
                    delay(5000)
                } finally {
                    receiveQueue.close()
                    if (syncClipboardEventQueue === receiveQueue) {
                        syncClipboardEventQueue = null
                    }
                    if (syncClipboardClient === client) {
                        syncClipboardClient = null
                    }
                    client.close()
                }
            }
        }
    }

    private suspend fun handleSyncClipboardPushEvent(
        endpoint: ServerEndpoint,
        event: SyncClipboardPushEvent,
    ) {
        remoteFetchMutex.withLock {
            if (currentEndpoint().identity != endpoint.identity) return@withLock
            ensureEndpointState(endpoint)
            noteRemoteSyncSuccess()
            when (event) {
                is SyncClipboardPushEvent.ProfileChanged ->
                    applySyncClipboardProfilePush(endpoint, event.profile)
                is SyncClipboardPushEvent.HistoryChanged ->
                    applySyncClipboardHistoryPush(endpoint, event.record)
            }
        }
    }

    private suspend fun applySyncClipboardProfilePush(
        endpoint: ServerEndpoint,
        profile: ClipboardData,
    ) {
        val metadataKey = SyncClient.syncClipboardMetadataKey(profile)
        if (!profile.hasData && profile.type.equals("Text", ignoreCase = true)) {
            val previewContent = remoteContent(profile)
            if (previewContent != null) {
                acknowledgePendingUploads(previewContent)
                if (previewContent == lastLocalContent || previewContent == lastUploadedContent || previewContent == lastRemoteContent) {
                    if (metadataKey == lastSyncedSyncClipboardMetadataKey) return
                }
            }
        }
        if (isCurrentSyncClipboardProfileUnchanged(profile)) {
            return
        }
        if (!shouldAcceptIncomingMetadata(profile)) {
            Log.d(TAG, "[SyncClipboard] Push profile skipped by metadata/echo filter: type=${profile.type} name=${profile.dataName}")
            lastSyncedSyncClipboardMetadataKey = metadataKey
            return
        }

        val downloadUri = resolveDownloadUri()
        val cached = recentImportedSyncClipboardItems[metadataKey]?.takeIf(::isCachedSyncClipboardItemUsable)
        val alreadyInHistory = cached != null
        val materialized = cached ?: SyncClient.materializeSyncClipboardProfile(
            context = this,
            serverUrl = endpoint.address,
            username = currentUsernameForProfile(endpoint.profileKey),
            pass = currentPasswordForProfile(endpoint.profileKey),
            profile = profile,
            downloadDirUri = downloadUri,
        ) ?: return

        if (!shouldAcceptIncomingClipboard(materialized)) {
            lastSyncedSyncClipboardMetadataKey = metadataKey
            return
        }
        val content = remoteContent(materialized)
        if (content == null) {
            Log.d(TAG, "[SyncClipboard] Skipping pushed binary profile without readable local URI: type=${materialized.type}")
            return
        }
        if (isSuppressedRemoteClipboard(materialized, content)) {
            lastSyncedSyncClipboardMetadataKey = metadataKey
            return
        }

        acknowledgePendingUploads(content)
        val localEcho = shouldSkipRemoteImportForLocalEcho(materialized, content)
        val imported = when {
            alreadyInHistory || localEcho -> true
            else -> importRemoteClipboardEntry(materialized, downloadUri, content)
        }
        if (imported) {
            lastSyncedSyncClipboardMetadataKey = metadataKey
            recentImportedSyncClipboardItems[metadataKey] = materialized
        } else {
            ensureRemoteBinding()
        }

        if (
            content.content.isNotEmpty() &&
            content != lastLocalContent &&
            content != lastRemoteContent &&
            content != lastUploadedContent
        ) {
            Log.d(TAG, "[SyncClipboard] Remote profile changed via SignalR, updating local")
            lastRemoteContent = content
            lastLocalContent = content
            lastUploadedContent = content
            persistLastSyncedContent(content)
            rememberIgnoredRemoteClipboardContent(content)

            withContext(Dispatchers.Main) {
                if (!content.uriEntry) {
                    updateSystemClipboard(content.content)
                } else {
                    updateSystemClipboardWithUri(
                        requireNotNull(materialized.localMediaUri),
                        downloadUri,
                        historyEntryAlreadyPresent = imported
                    )
                }
            }
        }
    }

    private suspend fun applySyncClipboardHistoryPush(
        endpoint: ServerEndpoint,
        record: SyncClipboardHistoryRecord,
    ) {
        val nextRevision = SyncClient.advanceSyncClipboardRevisionWithHistoryRecord(lastRemoteRevision, record)
        if (record.isDeleted) {
            nextRevision?.let {
                lastRemoteRevision = it
                persistRemoteRevision(endpoint, it)
            }
            return
        }

        val metadata = ClipboardData(
            id = "${record.type}-${record.hash}",
            type = record.type,
            text = record.text,
            hash = record.hash,
            hasData = record.hasData,
            size = record.size,
        )
        val metadataKey = SyncClient.syncClipboardMetadataKey(metadata)
        if (metadataKey in recentImportedSyncClipboardItems || !shouldAcceptIncomingMetadata(metadata)) {
            nextRevision?.let {
                lastRemoteRevision = it
                persistRemoteRevision(endpoint, it)
            }
            return
        }

        val downloadUri = resolveDownloadUri()
        val materialized = SyncClient.materializeSyncClipboardHistoryRecord(
            context = this,
            serverUrl = endpoint.address,
            username = currentUsernameForProfile(endpoint.profileKey),
            pass = currentPasswordForProfile(endpoint.profileKey),
            record = record,
            downloadDirUri = downloadUri,
            preDownloadFilter = ::shouldAcceptIncomingMetadata,
        )
        if (materialized == null || !shouldAcceptIncomingClipboard(materialized)) {
            nextRevision?.let {
                lastRemoteRevision = it
                persistRemoteRevision(endpoint, it)
            }
            return
        }
        val content = remoteContent(materialized) ?: return
        if (isSuppressedRemoteClipboard(materialized, content)) {
            nextRevision?.let {
                lastRemoteRevision = it
                persistRemoteRevision(endpoint, it)
            }
            return
        }

        acknowledgePendingUploads(content)
        val imported = if (shouldSkipRemoteImportForLocalEcho(materialized, content)) {
            true
        } else {
            importRemoteClipboardEntry(materialized, downloadUri, content)
        }
        if (!imported) {
            ensureRemoteBinding()
            return
        }
        recentImportedSyncClipboardItems[metadataKey] = materialized
        nextRevision?.let {
            lastRemoteRevision = it
            persistRemoteRevision(endpoint, it)
        }
    }

    private fun isCurrentSyncClipboardProfileUnchanged(data: ClipboardData): Boolean {
        val lastKey = lastSyncedSyncClipboardMetadataKey ?: return false
        if (SyncClient.syncClipboardMetadataKey(data) != lastKey) return false
        val remote = lastRemoteContent ?: return false
        return lastLocalContent == remote
    }

    private fun isCachedSyncClipboardItemUsable(data: ClipboardData): Boolean {
        if (data.type.equals("Text", ignoreCase = true)) return data.text.isNotBlank()
        val uri = data.localMediaUri ?: return false
        return runCatching {
            contentResolver.openInputStream(uri)?.use { true } == true
        }.getOrDefault(false)
    }

    private suspend fun checkRemoteClipboard(forceRefresh: Boolean = false) {
        remoteFetchMutex.withLock {
            importedProfileIdsInCurrentSync.clear()
            val endpoint = currentEndpoint()
            ensureEndpointState(endpoint)
            val url = endpoint.address
            val user = currentUsernameForProfile(endpoint.profileKey)
            val pass = currentPasswordForProfile(endpoint.profileKey)
            val backend = endpoint.backend

            if (url.isBlank()) return

            val downloadPath = prefs.getString("download_path", null)
            val downloadUri = StoragePathUtils.resolveDownloadUri(
                displayPath = downloadPath,
                storedUri = prefs.getString("download_path_uri", null)
            )

            val result = SyncClient.fetchClipboard(
                context = this,
                serverUrl = url,
                username = user,
                pass = pass,
                backend = backend,
                lastRevision = if (forceRefresh && backend == ServerBackend.ONECLIP) null else lastRemoteRevision,
                downloadDirUri = downloadUri,
                preDownloadFilter = ::shouldAcceptIncomingMetadata,
                skipCurrentIfUnchanged = if (backend == ServerBackend.SYNCCLIPBOARD && !forceRefresh) {
                    ::isCurrentSyncClipboardProfileUnchanged
                } else {
                    null
                }
            )
            noteRemoteSyncSuccess()

            val fetchedItems = result.items
            if (fetchedItems.isEmpty()) {
                result.revision?.let {
                    lastRemoteRevision = it
                    persistRemoteRevision(endpoint, it)
                }
                return
            }
            val acceptedItems = buildList {
                for (data in fetchedItems) {
                    if (!shouldAcceptIncomingClipboard(data)) {
                        Log.d(TAG, "[Pull] Incoming clipboard rejected by receive filter: type=${data.type} name=${data.dataName}")
                        continue
                    }
                    val content = remoteContent(data)
                    if (content == null) {
                        Log.d(TAG, "[Pull] Skipping remote binary clipboard item without a readable local URI: type=${data.type} name=${data.dataName}")
                        continue
                    }
                    if (isSuppressedRemoteClipboard(data, content)) {
                        Log.d(TAG, "[Pull] Skipping locally suppressed remote clipboard item: type=${data.type} textLength=${data.text.length}")
                        continue
                    }
                    val profileId = data.id
                    if (profileId.isNotBlank() && profileId in importedProfileIdsInCurrentSync) {
                        Log.d(TAG, "[Pull] Skipping duplicate profileId: $profileId")
                        continue
                    }
                    if (profileId.isNotBlank()) {
                        importedProfileIdsInCurrentSync.add(profileId)
                    }
                    add(data to content)
                }
            }
            if (acceptedItems.isEmpty()) {
                result.revision?.let {
                    lastRemoteRevision = it
                    persistRemoteRevision(endpoint, it)
                }
                return
            }

            // Import every accepted item, for every backend. The SyncClipboard branch used
            // to keep only the last one (takeLast(1)) even though fetchSyncClipboardHistory
            // had already downloaded each item's payload to disk, and the revision cursor was
            // advanced regardless — so the rest were never fetched again and their downloaded
            // files were left orphaned. Updating the system clipboard is a separate step below
            // and still uses only the newest item.
            val itemsToImport = acceptedItems
            var importedAll = true
            var latestItemAlreadyInHistory = false
            itemsToImport.forEachIndexed { index, (data, content) ->
                Log.d(TAG, "[Pull] Processed data: type=${data.type}, textLength=${content.content.length}")
                acknowledgePendingUploads(content)
                if (shouldSkipRemoteImportForLocalEcho(data, content)) {
                    Log.d(TAG, "[Pull] Skipping echoed local clipboard item in remote history")
                    if (index == itemsToImport.lastIndex) latestItemAlreadyInHistory = true
                    return@forEachIndexed
                }
                val imported = importRemoteClipboardEntry(data, downloadUri, content)
                if (imported && endpoint.backend == ServerBackend.SYNCCLIPBOARD) {
                    recentImportedSyncClipboardItems[SyncClient.syncClipboardMetadataKey(data)] = data
                }
                if (index == itemsToImport.lastIndex) latestItemAlreadyInHistory = imported
                importedAll = imported && importedAll
            }

            if (endpoint.backend == ServerBackend.SYNCCLIPBOARD && !importedAll) {
                Log.d(TAG, "[Pull] Remote history import is not ready yet; keeping SyncClipboard revision unchanged")
                SyncClient.clearCurrentJsonEtag(url)
                ensureRemoteBinding()
                return
            }

            val (latestItem, latestContent) = itemsToImport.last()
            if (endpoint.backend == ServerBackend.SYNCCLIPBOARD) {
                val latestKey = SyncClient.syncClipboardMetadataKey(latestItem)
                lastSyncedSyncClipboardMetadataKey = latestKey
                recentImportedSyncClipboardItems[latestKey] = latestItem
            }
            if (
                latestContent.content.isNotEmpty() &&
                latestContent != lastLocalContent &&
                latestContent != lastRemoteContent &&
                latestContent != lastUploadedContent
            ) {
                Log.d(TAG, "[Pull] Remote content changed, updating local")
                rememberAcceptedRemotePayload(latestContent)

                withContext(Dispatchers.Main) {
                    if (!latestContent.uriEntry) {
                        updateSystemClipboard(latestContent.content)
                    } else {
                        updateSystemClipboardWithUri(
                            requireNotNull(latestItem.localMediaUri),
                            downloadUri,
                            historyEntryAlreadyPresent = latestItemAlreadyInHistory
                        )
                    }
                }
            }

            result.revision?.let {
                lastRemoteRevision = it
                persistRemoteRevision(endpoint, it)
            }
        }
    }

    private fun importRemoteClipboardEntry(
        data: ClipboardData,
        downloadUri: Uri?,
        item: ClipboardContentKey
    ): Boolean {
        val remoteService = connection?.remoteService ?: return false
        val remoteText = item.content.takeIf { it.isNotBlank() } ?: return false
        val remoteUri = data.localMediaUri.takeIf { item.uriEntry }
        val rootUri = downloadUri.takeIf { item.uriEntry }
        if (remoteUri != null) grantRemoteClipboardPermissions(remoteUri, rootUri)
        val imported = runCatching {
            remoteService.importRemoteClipboardEntryWithUriTag(
                remoteText,
                when {
                    item.uriEntry -> remoteText
                    remoteText != data.text -> data.text
                    else -> ""
                },
                rootUri?.toString().orEmpty(),
                importedClipboardMimeType(data, remoteUri),
                data.remoteTimestamp.takeIf { it > 0L } ?: System.currentTimeMillis(),
                false,
                item.uriEntry
            )
        }.onFailure { error ->
            Log.w(TAG, "[Pull] Failed to import remote clipboard entry into Fcitx history", error)
        }.isSuccess
        if (imported) {
            noteContentSync(SyncDirection.RECEIVED, SyncContentKind.fromRemoteType(data.type))
        }
        return imported
    }

    private fun grantRemoteClipboardPermissions(remoteUri: Uri, rootUri: Uri?) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        remoteUri
            .takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
            ?.let { uri ->
                runCatching {
                    grantUriPermission(BuildConfig.APPLICATION_ID, uri, flags)
                }.onFailure { error ->
                    Log.w(TAG, "[Pull] Failed to grant remote clipboard URI permission to main app: $uri", error)
                }
            }
        rootUri?.let { uri ->
            runCatching {
                grantUriPermission(BuildConfig.APPLICATION_ID, uri, flags)
            }.onFailure { error ->
                Log.w(TAG, "[Pull] Failed to grant remote clipboard root permission to main app: $uri", error)
            }
        }
    }

    private fun importedClipboardMimeType(data: ClipboardData, remoteUri: Uri?): String {
        data.mimeType.takeIf { it.isNotBlank() }?.let { return it }
        if (remoteUri == null) return ClipDescription.MIMETYPE_TEXT_PLAIN
        return runCatching { contentResolver.getType(remoteUri) }.getOrNull()
            ?: ClipDescription.MIMETYPE_TEXT_URILIST
    }

    private fun updateSystemClipboard(text: String) {
        if (!isScreenInteractive() || !isImeSyncActive()) {
            pendingSystemClipboardWrite = PendingSystemClipboardWrite(
                item = ClipboardContentKey(text),
                uri = null,
                rootUri = null,
                historyEntryAlreadyPresent = true,
            )
        } else {
            pendingSystemClipboardWrite = null
        }
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("SyncClipboard", text).also { markRemoteClip(it) }
            clipboard.setPrimaryClip(clip)
            Log.d(TAG, "[Pull] System clipboard updated (Text)")
        } catch (e: Exception) {
            Log.e(TAG, "[Pull] Failed to update system clipboard", e)
        }
    }

    private fun updateSystemClipboardWithUri(
        uri: Uri,
        rootUri: Uri? = null,
        historyEntryAlreadyPresent: Boolean = false
    ) {
        if (!isScreenInteractive() || !isImeSyncActive()) {
            pendingSystemClipboardWrite = PendingSystemClipboardWrite(
                item = ClipboardContentKey(uri.toString(), uriEntry = true),
                uri = uri,
                rootUri = rootUri,
                historyEntryAlreadyPresent = historyEntryAlreadyPresent,
            )
        } else {
            pendingSystemClipboardWrite = null
        }
        try {
            grantRemoteClipboardPermissions(uri, rootUri)
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newUri(contentResolver, "SyncClipboard", uri).also {
                markRemoteClip(it, rootUri, historyEntryAlreadyPresent)
            }
            clipboard.setPrimaryClip(clip)
            Log.d(TAG, "[Pull] System clipboard updated with URI: $uri")
        } catch (e: Exception) {
            Log.e(TAG, "[Pull] Failed to update system clipboard with URI", e)
        }
    }

    private fun flushPendingSystemClipboardWriteIfReady() {
        if (!isScreenInteractive() || !isImeSyncActive()) return
        val pending = pendingSystemClipboardWrite ?: return
        pendingSystemClipboardWrite = null
        if (pending.item != lastRemoteContent || pending.item != lastLocalContent) return
        Log.d(TAG, "[Pull] Replaying deferred background clipboard write on IME focus")
        rememberIgnoredRemoteClipboardContent(pending.item)
        if (pending.item.uriEntry) {
            updateSystemClipboardWithUri(
                uri = pending.uri ?: Uri.parse(pending.item.content),
                rootUri = pending.rootUri,
                historyEntryAlreadyPresent = pending.historyEntryAlreadyPresent,
            )
        } else {
            updateSystemClipboard(pending.item.content)
        }
    }

    private fun markRemoteClip(
        clip: ClipData,
        rootUri: Uri? = null,
        historyEntryAlreadyPresent: Boolean = false
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        clip.description.extras = PersistableBundle().apply {
            putString(ClipboardMetadata.EXTRA_SOURCE, ClipboardMetadata.SOURCE_REMOTE)
            if (historyEntryAlreadyPresent) {
                putBoolean(ClipboardMetadata.EXTRA_ENTRY_ALREADY_IMPORTED, true)
            }
            rootUri?.toString()?.takeIf { it.isNotBlank() }?.let {
                putString(ClipboardMetadata.EXTRA_REMOTE_ROOT_URI, it)
            }
        }
    }

    private fun isRemoteOrSensitiveClip(clip: ClipData): Boolean {
        return !org.fcitx.fcitx5.android.input.voice.js.JsClipboardSyncClipboardPolicy.allowsSyncRead(clip)
    }

    private fun handleSystemClipboardChanged() {
        val clip = runCatching { clipboardManager.primaryClip }.getOrNull() ?: return
        if (isRemoteOrSensitiveClip(clip)) return
        val item = clip.firstClipboardContent(this) ?: return
        handleLocalClipboardUpdate(item, "system-clipboard", syncEntry(clip, item))
    }

    private suspend fun handleClipCascadeMessage(data: ClipCascadeClipboardData) {
        val normalizedType = data.type.lowercase(Locale.ROOT)
        val payloadFingerprint = buildClipCascadePayloadFingerprint(data)
        Log.d(TAG, "[ClipCascade] Received remote payload type=$normalizedType size=${data.payload.length}")
        if (payloadFingerprint.content.isEmpty() ||
            payloadFingerprint == lastLocalContent ||
            payloadFingerprint == lastRemoteContent ||
            payloadFingerprint == lastUploadedContent
        ) {
            return
        }

        when (normalizedType) {
            "text" -> {
                if (!shouldAcceptIncomingText(data.payload)) {
                    Log.d(TAG, "[ClipCascade] Rejected text payload by receive filter")
                    return
                }
                val normalized = ClipboardContentKey(HostClipboardFilter.transform(data.payload))
                if (normalized == lastLocalContent || isClipboardEcho(
                        data.payload, normalized, lastRemoteContent, lastUploadedContent, HostClipboardFilter::transform
                    )) return
                acknowledgePendingUploads(normalized)
                withContext(Dispatchers.Main) {
                    rememberAcceptedRemotePayload(normalized, contentKind = SyncContentKind.TEXT)
                    updateSystemClipboard(normalized.content)
                }
            }

            "image" -> handleClipCascadeImage(data, payloadFingerprint)

            "file_eager" -> handleClipCascadeFileEager(data, payloadFingerprint)

            "file_stub" -> {
                if (!shouldAcceptIncomingBinary(data.filename, null)) {
                    Log.d(TAG, "[ClipCascade] Rejected file placeholder by receive filter")
                    return
                }
                withContext(Dispatchers.Main) {
                    val summary = buildClipCascadeFileStubSummary(data)
                    rememberAcceptedRemotePayload(
                        payloadFingerprint,
                        ClipboardContentKey(summary),
                        SyncContentKind.FILE,
                    )
                    updateSystemClipboard(summary)
                }
            }

            else -> Log.w(TAG, "[ClipCascade] Ignoring unsupported payload type: ${data.type}")
        }
    }

    private suspend fun handleClipCascadeImage(data: ClipCascadeClipboardData, payloadFingerprint: ClipboardContentKey) {
        val fileName = SyncClient.buildClipCascadeImageFileName(data.filename)
        // Filter on the *estimated* size before decoding. Decoding first meant a STOMP text
        // frame -> String -> JSON -> ByteArray chain peaking at 3-4x the payload, with the size
        // check arriving far too late to prevent it (see A9).
        if (!acceptsClipCascadePayload(fileName, data.payload)) return
        val bytes = runCatching { Base64.decode(data.payload, Base64.DEFAULT) }
            .getOrElse { error ->
                Log.e(TAG, "[ClipCascade] Failed to decode image payload", error)
                return
            }
        val downloadUri = resolveDownloadUri()
        // Re-check the real size, not just the estimate: the pre-decode filter uses an upper
        // bound, so a payload that decodes to more than the hard cap must still be dropped here.
        if (bytes.size > MAX_INCOMING_BINARY_BYTES) {
            Log.w(TAG, "[ClipCascade] Decoded image exceeds the size cap: $fileName")
            return
        }
        if (!shouldAcceptIncomingBinary(fileName, bytes.size.toLong())) {
            Log.d(TAG, "[ClipCascade] Rejected image payload by receive filter: $fileName")
            return
        }
        val mimeType = SyncClient.guessClipCascadeImageMimeType(fileName)
        val savedUri = SyncClient.saveIncomingBytes(
            context = this,
            dirUri = downloadUri,
            fileName = fileName,
            bytes = bytes,
            mimeType = mimeType
        )
        if (savedUri != null) {
            withContext(Dispatchers.Main) {
                rememberAcceptedRemotePayload(
                    payloadFingerprint,
                    ClipboardContentKey(savedUri.toString(), uriEntry = true),
                    SyncContentKind.IMAGE,
                )
                updateSystemClipboardWithUri(savedUri, downloadUri)
            }
        }
    }

    private suspend fun handleClipCascadeFileEager(data: ClipCascadeClipboardData, payloadFingerprint: ClipboardContentKey) {
        val fileName = data.filename
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }
            ?: "ClipCascade-${System.currentTimeMillis()}.bin"
        // See handleClipCascadeImage: filter before decoding (A9).
        if (!acceptsClipCascadePayload(fileName, data.payload)) return
        val bytes = runCatching { Base64.decode(data.payload, Base64.DEFAULT) }
            .getOrElse { error ->
                Log.e(TAG, "[ClipCascade] Failed to decode file payload", error)
                return
            }
        val downloadUri = resolveDownloadUri()
        // Same post-decode re-check as handleClipCascadeImage.
        if (bytes.size > MAX_INCOMING_BINARY_BYTES) {
            Log.w(TAG, "[ClipCascade] Decoded file exceeds the size cap: $fileName")
            return
        }
        if (!shouldAcceptIncomingBinary(fileName, bytes.size.toLong())) {
            Log.d(TAG, "[ClipCascade] Rejected file payload by receive filter: $fileName")
            return
        }
        val savedUri = SyncClient.saveIncomingBytes(
            context = this,
            dirUri = downloadUri,
            fileName = fileName,
            bytes = bytes
        )
        if (savedUri != null) {
            withContext(Dispatchers.Main) {
                rememberAcceptedRemotePayload(
                    payloadFingerprint,
                    ClipboardContentKey(savedUri.toString(), uriEntry = true),
                    SyncContentKind.FILE,
                )
                updateSystemClipboardWithUri(savedUri, downloadUri)
            }
        }
    }

    /**
     * Decide whether a base64 ClipCascade payload is worth decoding.
     *
     * Uses the Base64 decoded-size estimate so both the receive filter and the
     * hard cap are applied before the allocation, not after it (see A9). The estimate is an upper
     * bound including omitted padding, and the callers still re-check the decoded
     * length against the hard cap.
     */
    private fun acceptsClipCascadePayload(fileName: String, payload: String): Boolean {
        val estimatedBytes = Base64Payload.estimatedDecodedBytes(payload)
        if (estimatedBytes > MAX_INCOMING_BINARY_BYTES) {
            Log.w(
                TAG,
                "[ClipCascade] Rejected payload of about ${estimatedBytes / (1024 * 1024)}MB " +
                    "(limit ${MAX_INCOMING_BINARY_BYTES / (1024 * 1024)}MB): $fileName"
            )
            return false
        }
        if (!shouldAcceptIncomingBinary(fileName, estimatedBytes)) {
            Log.d(TAG, "[ClipCascade] Rejected payload by receive filter before decoding: $fileName")
            return false
        }
        return true
    }

    private fun buildClipCascadePayloadFingerprint(data: ClipCascadeClipboardData): ClipboardContentKey {
        return when (data.type.lowercase(Locale.ROOT)) {
            "text" -> ClipboardContentKey(data.payload)
            else -> ClipboardContentKey(
                "${data.type}:${data.filename.orEmpty()}:${data.payload.hashCode()}",
                uriEntry = true
            )
        }
    }

    private fun buildClipCascadeFileStubSummary(data: ClipCascadeClipboardData): String {
        val firstName = data.filename
            ?.takeIf { it.isNotBlank() }
            ?: data.payload.lineSequence().firstOrNull()?.trim().orEmpty()
        return if (firstName.isNotBlank()) {
            "ClipCascade file placeholder: $firstName"
        } else {
            "ClipCascade file placeholder received"
        }
    }

    private fun resolveDownloadUri(): Uri? {
        val downloadPath = prefs.getString("download_path", null)
        return StoragePathUtils.resolveDownloadUri(
            displayPath = downloadPath,
            storedUri = prefs.getString("download_path_uri", null)
        )
    }

    private fun readClipboardContent(): String? {
        val clip = runCatching { clipboardManager.primaryClip }
            .onFailure { error ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastClipboardReadFailureLoggedAt >= 60_000L) {
                    lastClipboardReadFailureLoggedAt = now
                    Log.w(
                        TAG,
                        "[Push] Failed to read system clipboard. On Android 10+, non-default-IME background access can be blocked by platform policy.",
                        error
                    )
                }
            }
            .getOrNull()
            ?: return null
        if (clip.itemCount == 0) return null
        val item = clip.getItemAt(0)
        item.uri?.toString()?.let { return it }
        item.text?.toString()?.takeIf { it.isNotEmpty() }?.let { return it }
        return item.coerceToText(this)?.toString()?.takeIf { it.isNotEmpty() }
    }

    private fun registerClipboardListenerIfNeeded() {
        if (clipboardListenerRegistered) return
        clipboardManager.addPrimaryClipChangedListener(clipboardListener)
        clipboardListenerRegistered = true
    }

    private fun unregisterClipboardListenerIfNeeded() {
        if (!clipboardListenerRegistered) return
        runCatching { clipboardManager.removePrimaryClipChangedListener(clipboardListener) }
        clipboardListenerRegistered = false
    }

    private fun registerPrefsListenerIfNeeded() {
        if (prefsListenerRegistered) return
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        prefsListenerRegistered = true
    }

    private fun unregisterPrefsListenerIfNeeded() {
        if (!prefsListenerRegistered) return
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        prefsListenerRegistered = false
    }

    private fun registerScreenStateReceiverIfNeeded() {
        if (screenStateReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(screenStateReceiver, filter)
            }
            screenStateReceiverRegistered = true
        }.onFailure {
            Log.w(TAG, "Failed to register screen-state receiver", it)
        }
    }

    private fun unregisterScreenStateReceiverIfNeeded() {
        if (!screenStateReceiverRegistered) return
        runCatching {
            unregisterReceiver(screenStateReceiver)
        }.onFailure {
            Log.w(TAG, "Failed to unregister screen-state receiver", it)
        }
        screenStateReceiverRegistered = false
    }

    private fun ensureScope() {
        if (!scope.isActive) {
            scope = createScope()
        }
    }

    private fun ensureRemoteBinding(forceRebind: Boolean = false) {
        if (!serviceRunning) return
        if (!forceRebind && transformerRegistered && connection?.remoteService != null) {
            return
        }

        val previousConnection = connection
        connection = null
        if (previousConnection != null) {
            runCatching { unbindService(previousConnection) }
        }

        val sessionId = ++connectionSessionId
        connection = bindFcitxRemoteService(
            BuildConfig.APPLICATION_ID,
            onDisconnect = {
                if (sessionId != connectionSessionId) return@bindFcitxRemoteService
                Log.d(TAG, "Disconnected from Fcitx")
                transformerRegistered = false
                scope.launch {
                    delay(1000)
                    if (serviceRunning) {
                        ensureRemoteBinding(forceRebind = true)
                    }
                }
            },
            onConnected = { service ->
                if (sessionId != connectionSessionId || !serviceRunning) {
                    return@bindFcitxRemoteService
                }
                Log.d(TAG, "Connected to Fcitx")
                runCatching {
                    service.registerClipboardEntryTransformer(transformer)
                }.onSuccess {
                    transformerRegistered = true
                    Log.d(TAG, "Clipboard transformer registered")
                    if (shouldRunSyncLoops() && currentEndpoint().backend == ServerBackend.SYNCCLIPBOARD) {
                        scope.launch {
                            runCatching { if (shouldRunSyncLoops()) checkRemoteClipboard() }
                                .onFailure { error ->
                                    Log.w(TAG, "Failed to refresh SyncClipboard after Fcitx IPC connected", error)
                                }
                        }
                    }
                }.onFailure { error ->
                    transformerRegistered = false
                    Log.e(TAG, "Failed to register transformer; pull sync will continue", error)
                }
            }
        )
    }

    private fun registerNetworkCallbackIfNeeded() {
        if (networkCallbackRegistered) return
        runCatching {
            val activeNetwork = connectivityManager.activeNetwork
            val activeCaps = activeNetwork?.let { connectivityManager.getNetworkCapabilities(it) }
            networkReconnectTracker.seed(
                networkId = activeNetwork?.networkHandle,
                validated = activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                connectivityManager.registerDefaultNetworkCallback(networkCallback)
            } else {
                val request = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                connectivityManager.registerNetworkCallback(request, networkCallback)
            }
            networkCallbackRegistered = true
        }.onFailure {
            networkReconnectTracker.reset()
            Log.w(TAG, "Failed to register network callback", it)
        }
    }

    private fun unregisterNetworkCallbackIfNeeded() {
        if (!networkCallbackRegistered) return
        runCatching {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        }.onFailure {
            Log.w(TAG, "Failed to unregister network callback", it)
        }
        networkReconnectTracker.reset()
        networkCallbackRegistered = false
    }

    private fun handleActionIntent(intent: Intent?) {
        when (intent?.action) {
            ACTION_WAKE_JS -> {
                if (shouldRunJsSync() && jsSyncTickJob?.isActive == true) jsWake.trySend(Unit)
            }
            ACTION_RECONNECT_SYNC -> {
                scheduleReconnect("notification-reconnect", immediate = true)
            }

            ACTION_START_SYNC,
            null -> {
                if (intent?.getBooleanExtra(EXTRA_FORCE_ENABLE_SYNC, false) == true) {
                    prefs.edit()
                        .putBoolean(PREF_QUICK_SYNC, true)
                        .putBoolean(PREF_QUICK_SYNC_UNREACHABLE, false)
                        .apply()
                    QuickSyncTileService.requestTileRefresh(this)
                }
            }

            ACTION_INGEST_CAPTURED_CLIPBOARD -> {
                val content = intent.getStringExtra(EXTRA_CAPTURED_CLIPBOARD_CONTENT).orEmpty()
                if (content.isNotBlank()) {
                    val entry = intent.getStringExtra(EXTRA_SYNC_ENTRY)
                    val item = ClipboardContentKey(content, intent.getBooleanExtra(EXTRA_CAPTURED_CLIPBOARD_URI_ENTRY, false))
                    if (entry != null) {
                        handleLocalClipboardUpdate(item, "manual-capture", Json.parseToJsonElement(entry).jsonObject)
                    } else if (SyncServerPreferences.hasConfiguredCurrent(prefs)) {
                        forceUploadClipboard(item, "manual-upload")
                    }
                }
            }

            ACTION_SUPPRESS_REMOTE_CLIPBOARD -> {
                val tags = intent.getBooleanArrayExtra(EXTRA_SUPPRESSED_REMOTE_URI_FLAGS)
                val contents = intent.getStringArrayListExtra(EXTRA_SUPPRESSED_REMOTE_ITEMS).orEmpty()
                suppressRemoteClipboardContents(contents.mapIndexed { index, content ->
                    ClipboardContentKey(content, uriEntry = tags?.getOrNull(index) == true)
                })
            }
        }
    }

    private fun scheduleReconnect(reason: String, immediate: Boolean = false) {
        if (!shouldRunSyncLoops() && !shouldRunJsSync()) return
        networkReconnectJob?.cancel()
        networkReconnectJob = scope.launch {
            if (!immediate) {
                delay(NETWORK_RECONNECT_DEBOUNCE_MS)
            }
            Log.d(TAG, "[Reconnect] Restarting sync runtime: $reason")
            mapReconnectReason(reason)?.let(::noteReconnect)
            withContext(Dispatchers.Main) {
                updateForegroundState()
            }
            refreshSyncRuntime()
        }
    }

    private fun mapReconnectReason(reason: String): SyncReconnectReason? = when (reason) {
        "notification-reconnect" -> SyncReconnectReason.MANUAL
        "network-available", "network-capabilities" -> SyncReconnectReason.NETWORK_CHANGE
        "screen-on", "user-present", "power-save-mode" -> null
        else -> SyncReconnectReason.STREAM_DISCONNECTED
    }

    private fun updateForegroundState() {
        if (!shouldRunInForeground()) {
            stopForegroundState()
            return
        }
        if (foregroundActive) {
            // Already in the foreground: only the notification text can be stale. Re-posting it
            // with notify() rather than calling startForeground() again keeps this off the
            // Android 12+ background-start path, whose failure branch would otherwise clear
            // foregroundActive for a service that is in fact still in the foreground.
            refreshForegroundNotification()
            return
        }
        startForegroundCompat()
    }

    /**
     * Foreground state: quick sync enabled **and** the screen interactive.
     *
     * It used to also require the screenshot-sync preference, which produced two bad outcomes
     * (see C17): with screenshot sync off this was a plain background Service that Android 8+
     * kills at will, and with it on the notification was permanent while sync itself was
     * suspended most of the time. Dropping that requirement alone went too far the other way:
     * [shouldRunSyncLoops] is false while the screen is off, so the service held a foreground
     * notification all night without running a single loop. Screen-off therefore releases the
     * foreground state, and ACTION_SCREEN_ON re-acquires it.
     */
    private fun shouldRunInForeground(): Boolean {
        return MainServiceJsSyncGate.shouldRunInForeground(
            quickSync = cloudSyncEnabled(),
            jsSelected = jsSyncSelected(),
            screenInteractive = isScreenInteractive(),
        ) || (cloudSyncEnabled() && isCloudSyncAllowedByScreenState())
    }

    private fun createNotificationChannelIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            getString(R.string.keep_alive_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.keep_alive_notification_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundCompat() {
        val text = buildForegroundNotificationText()
        val notification = buildForegroundNotification(text)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Must match the manifest declaration, which is remoteMessaging (see C21).
                // dataSync is capped at roughly six hours per day on Android 15; once that quota
                // was spent the system refused to start the service at all, so sync silently
                // stopped until the next day. remoteMessaging has no such per-day budget.
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            foregroundActive = true
            lastForegroundNotificationText = text
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is android.app.ForegroundServiceStartNotAllowedException
            ) {
                Log.w(
                    TAG,
                    "[Service] Foreground service start not allowed; pausing sync until explicitly enabled.",
                    e
                )
                pauseSyncAndStop()
            } else {
                throw e
            }
            foregroundActive = false
            lastForegroundNotificationText = null
        }
    }

    /**
     * Foreground-service timeout, kept as a safety net.
     *
     * The per-day foreground budget that triggers this (Android 15's dataSync quota) does not
     * apply to [android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING], so with
     * the current type this should never run. If the platform ever times the service out anyway,
     * stop it and persist the paused state: IME focus and screen broadcasts must not immediately
     * restart it while the condition still holds.
     */
    @RequiresApi(35)
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "[Service] Foreground service timed out (startId=$startId, type=$fgsType), pausing sync loops")
        pauseSyncAndStop()
    }

    /**
     * Re-post the foreground notification so its state line matches reality.
     *
     * [buildForegroundNotificationText] derives active/idle/paused from the runtime mode, but the
     * notification used to be built only when the foreground state was (re)entered — so after the
     * screen went off it kept reading "syncing" while the loops were stopped. The state sources
     * (screen, IME focus, power save, quota timeout) now call this.
     */
    private fun refreshForegroundNotification() {
        if (!foregroundActive) return
        val text = buildForegroundNotificationText()
        if (text == lastForegroundNotificationText) return
        runCatching {
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.notify(NOTIFICATION_ID, buildForegroundNotification(text))
            lastForegroundNotificationText = text
        }.onFailure { Log.w(TAG, "[Service] Failed to refresh foreground notification", it) }
    }

    private fun stopForegroundState() {
        if (!foregroundActive) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        foregroundActive = false
        lastForegroundNotificationText = null
    }

    private fun buildForegroundNotification(text: String = buildForegroundNotificationText()) = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentTitle(getString(R.string.keep_alive_notification_title))
        .setContentText(text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                1,
                Intent(this, ClipboardSyncSettingsActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .addAction(
            android.R.drawable.ic_popup_sync,
            getString(R.string.keep_alive_notification_reconnect),
            PendingIntent.getService(
                this,
                2,
                Intent(this, MainService::class.java).apply { action = ACTION_RECONNECT_SYNC },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .addAction(
            android.R.drawable.ic_media_pause,
            getString(R.string.keep_alive_notification_pause),
            PendingIntent.getService(
                this,
                3,
                Intent(this, MainService::class.java).apply { action = ACTION_PAUSE_SYNC },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .addAction(
            android.R.drawable.ic_menu_send,
            getString(R.string.keep_alive_notification_capture),
            PendingIntent.getActivity(
                this,
                4,
                Intent(this, ClipboardCaptureActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .build()

    private fun buildForegroundNotificationText(): String {
        if (MainServiceJsSyncGate.usesJsOnlyNotification(cloudSyncEnabled())) {
            // A saved but disabled profile is not the current notification target.
            val jsStateLabel = if (shouldRunJsSync()) {
                getString(R.string.keep_alive_notification_state_active)
            } else {
                getString(R.string.keep_alive_notification_state_paused)
            }
            return jsStateLabel + " \u00b7 " + getString(R.string.keep_alive_notification_js_sync)
        }
        val backendLabel = when (currentBackend()) {
            ServerBackend.SYNCCLIPBOARD -> getString(R.string.server_profile_syncclipboard)
            ServerBackend.ONECLIP -> getString(R.string.server_profile_oneclip)
            ServerBackend.CLIPCASCADE -> getString(R.string.server_profile_clipcascade)
        }
        val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringBatteryOptimization = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            powerManager?.isIgnoringBatteryOptimizations(packageName) == true
        } else {
            true
        }
        // Say what is actually happening. The notification used to read "syncing in background"
        // even while the loops were stopped (see C17).
        val stateLabel = when {
            !shouldRunSyncLoops() -> getString(R.string.keep_alive_notification_state_paused)
            currentRuntimeMode() == RuntimeMode.NORMAL -> getString(R.string.keep_alive_notification_state_active)
            else -> getString(R.string.keep_alive_notification_state_idle)
        }
        val base = if (ignoringBatteryOptimization) {
            getString(R.string.keep_alive_notification_text, backendLabel)
        } else {
            getString(R.string.keep_alive_notification_text_battery, backendLabel)
        }
        return "$stateLabel · $base"
    }

    private fun ServerBackend.toBackendKind(): SyncBackendKind = when (this) {
        ServerBackend.SYNCCLIPBOARD -> SyncBackendKind.SYNCCLIPBOARD
        ServerBackend.ONECLIP -> SyncBackendKind.ONECLIP
        ServerBackend.CLIPCASCADE -> SyncBackendKind.CLIPCASCADE
    }

    private fun currentTransportMode(endpoint: ServerEndpoint): SyncTransportMode = when (endpoint.backend) {
        ServerBackend.SYNCCLIPBOARD ->
            if (endpoint.identity in signalRUnsupportedEndpoints) SyncTransportMode.HTTP_POLLING
            else SyncTransportMode.SIGNALR
        ServerBackend.CLIPCASCADE -> SyncTransportMode.WEBSOCKET
        ServerBackend.ONECLIP -> SyncTransportMode.SSE
    }

    private fun RuntimeMode.toModeKind(): SyncRuntimeModeKind = when (this) {
        RuntimeMode.NORMAL, RuntimeMode.AGGRESSIVE -> SyncRuntimeModeKind.NORMAL
        RuntimeMode.IME_IDLE -> SyncRuntimeModeKind.IME_IDLE
        RuntimeMode.POWER_SAVE -> SyncRuntimeModeKind.POWER_SAVE
        RuntimeMode.SCREEN_OFF -> SyncRuntimeModeKind.SCREEN_OFF
    }

    private fun publishRuntimeStatus(
        state: SyncConnectionState? = null,
        transport: SyncTransportMode? = null,
        serviceActive: Boolean = serviceRunning,
        markSyncedNow: Boolean = false,
        clearError: Boolean = false,
        errorCause: Throwable? = null,
        effectivePollIntervalSec: Int? = null,
        reconnectReason: SyncReconnectReason? = null,
        resetSessionStats: Boolean = false,
    ) {
        val endpoint = currentEndpoint()
        val resolvedAddress = SyncRuntimeStatusStore.redactEndpointForDisplay(endpoint.address)
        val resolvedBackend = endpoint.backend.toBackendKind()
        val resolvedTransport = transport ?: currentTransportMode(endpoint)
        val resolvedMode = currentRuntimeMode().toModeKind()
        val errorSummary = errorCause?.let(SyncRuntimeStatusStore::summarizeSyncError)
        val pendingCount = pendingUploadCountSnapshot
        val nowMs = System.currentTimeMillis()
        if (resetSessionStats) {
            SyncRuntimeStatusStore.recordHeartbeat(0L)
        }
        SyncRuntimeStatusStore.update { prev ->
            val nextState = state ?: prev.state
            val nextConnectedSince = when {
                resetSessionStats -> 0L
                nextState == SyncConnectionState.CONNECTED ->
                    if (prev.state == SyncConnectionState.CONNECTED && prev.connectedSinceEpochMs > 0L) {
                        prev.connectedSinceEpochMs
                    } else {
                        nowMs
                    }
                else -> 0L
            }
            val nextPollInterval = when {
                effectivePollIntervalSec != null -> effectivePollIntervalSec
                resolvedTransport == SyncTransportMode.HTTP_POLLING -> prev.effectivePollIntervalSec
                else -> 0
            }
            val enteringReconnecting = nextState == SyncConnectionState.RECONNECTING &&
                prev.state != SyncConnectionState.RECONNECTING
            val nextReconnectCount = when {
                resetSessionStats -> 0
                enteringReconnecting -> prev.reconnectCount + 1
                else -> prev.reconnectCount
            }
            val nextReconnectReason = when {
                resetSessionStats -> SyncReconnectReason.NONE
                reconnectReason != null -> reconnectReason
                enteringReconnecting -> SyncReconnectReason.STREAM_DISCONNECTED
                else -> prev.lastReconnectReason
            }
            prev.copy(
                state = nextState,
                transport = resolvedTransport,
                backend = resolvedBackend,
                endpointAddress = resolvedAddress,
                serviceActive = serviceActive,
                lastSyncAtEpochMs = when {
                    resetSessionStats -> 0L
                    markSyncedNow -> nowMs
                    else -> prev.lastSyncAtEpochMs
                },
                pendingUploadCount = pendingCount,
                lastErrorSummary = when {
                    clearError -> null
                    errorSummary != null -> errorSummary
                    else -> prev.lastErrorSummary
                },
                connectedSinceEpochMs = nextConnectedSince,
                reconnectCount = nextReconnectCount,
                lastReconnectReason = nextReconnectReason,
                uploadedCount = if (resetSessionStats) 0 else prev.uploadedCount,
                receivedCount = if (resetSessionStats) 0 else prev.receivedCount,
                lastSyncDirection = if (resetSessionStats) SyncDirection.NONE else prev.lastSyncDirection,
                lastSyncContentKind = if (resetSessionStats) SyncContentKind.NONE else prev.lastSyncContentKind,
                lastContentSyncAtEpochMs = if (resetSessionStats) 0L else prev.lastContentSyncAtEpochMs,
                runtimeMode = resolvedMode,
                effectivePollIntervalSec = nextPollInterval,
                recentErrorSummary = when {
                    resetSessionStats -> null
                    errorSummary != null -> errorSummary
                    else -> prev.recentErrorSummary
                },
                recentErrorAtEpochMs = when {
                    resetSessionStats -> 0L
                    errorSummary != null -> nowMs
                    else -> prev.recentErrorAtEpochMs
                },
            )
        }
    }

    private fun noteReconnect(reason: SyncReconnectReason) {
        val resolvedMode = currentRuntimeMode().toModeKind()
        SyncRuntimeStatusStore.update { prev ->
            val alreadyRecovering = prev.state == SyncConnectionState.RECONNECTING ||
                prev.state == SyncConnectionState.CONNECTING
            val nextCount = if (alreadyRecovering && reason != SyncReconnectReason.MANUAL) {
                prev.reconnectCount
            } else {
                prev.reconnectCount + 1
            }
            prev.copy(
                reconnectCount = nextCount,
                lastReconnectReason = reason,
                runtimeMode = resolvedMode,
            )
        }
    }

    private fun noteContentSync(direction: SyncDirection, kind: SyncContentKind) {
        val nowMs = System.currentTimeMillis()
        val resolvedMode = currentRuntimeMode().toModeKind()
        SyncRuntimeStatusStore.recordHeartbeat(nowMs)
        SyncRuntimeStatusStore.update { prev ->
            prev.copy(
                lastSyncAtEpochMs = nowMs,
                uploadedCount = if (direction == SyncDirection.UPLOADED) prev.uploadedCount + 1 else prev.uploadedCount,
                receivedCount = if (direction == SyncDirection.RECEIVED) prev.receivedCount + 1 else prev.receivedCount,
                lastSyncDirection = direction,
                lastSyncContentKind = kind,
                lastContentSyncAtEpochMs = nowMs,
                runtimeMode = resolvedMode,
                lastErrorSummary = if (prev.state == SyncConnectionState.CONNECTED) null else prev.lastErrorSummary,
            )
        }
    }

    private fun noteRemoteSyncSuccess() {
        lastSuccessfulRemoteSyncAt = SystemClock.elapsedRealtime()
        markBackendActivity()
        val nowMs = System.currentTimeMillis()
        val resolvedMode = currentRuntimeMode().toModeKind()
        SyncRuntimeStatusStore.update { prev ->
            prev.copy(
                lastSyncAtEpochMs = nowMs,
                runtimeMode = resolvedMode,
                lastErrorSummary = if (prev.state == SyncConnectionState.CONNECTED) null else prev.lastErrorSummary,
            )
        }
    }

    private fun markBackendActivity() {
        lastBackendActivityAt = SystemClock.elapsedRealtime()
        SyncRuntimeStatusStore.recordHeartbeat()
    }

    private fun rememberAcceptedRemotePayload(
        payloadFingerprint: ClipboardContentKey,
        published: ClipboardContentKey = payloadFingerprint,
        contentKind: SyncContentKind? = null,
    ) {
        lastRemoteContent = published
        lastLocalContent = published
        lastUploadedContent = payloadFingerprint
        persistLastSyncedContent(payloadFingerprint)
        rememberIgnoredRemoteClipboardContent(published)
        noteRemoteSyncSuccess()
        if (contentKind != null) {
            noteContentSync(SyncDirection.RECEIVED, contentKind)
        }
    }

    private fun rememberIgnoredRemoteClipboardContent(content: ClipboardContentKey) {
        if (content.content.isBlank()) return
        synchronized(ignoredRemoteClipboardContents) {
            ignoredRemoteClipboardContents.remove(content)
            ignoredRemoteClipboardContents.add(content)
            while (ignoredRemoteClipboardContents.size > 8) {
                val first = ignoredRemoteClipboardContents.firstOrNull() ?: break
                ignoredRemoteClipboardContents.remove(first)
            }
        }
    }

    private fun consumeIgnoredRemoteClipboardContent(content: ClipboardContentKey): Boolean {
        synchronized(ignoredRemoteClipboardContents) {
            return ignoredRemoteClipboardContents.remove(content)
        }
    }

    private fun suppressRemoteClipboardContents(contents: Collection<ClipboardContentKey>) {
        val normalized = contents
            .asSequence()
            .map { it.copy(content = it.content.trim()) }
            .filter { it.content.isNotEmpty() }
            .distinct()
            .toList()
        if (normalized.isEmpty()) return
        synchronized(suppressedRemoteClipboardContents) {
            normalized.forEach { content ->
                suppressedRemoteClipboardContents.remove(content)
                suppressedRemoteClipboardContents.add(content)
            }
            while (suppressedRemoteClipboardContents.size > MAX_SUPPRESSED_REMOTE_ITEMS) {
                val first = suppressedRemoteClipboardContents.firstOrNull() ?: break
                suppressedRemoteClipboardContents.remove(first)
            }
        }
        persistSuppressedRemoteClipboardContents()
    }

    private fun isSuppressedRemoteClipboard(data: ClipboardData, item: ClipboardContentKey): Boolean {
        val normalized = item.copy(content = item.content.trim())
        synchronized(suppressedRemoteClipboardContents) {
            return normalized in suppressedRemoteClipboardContents ||
                (!item.uriEntry && ClipboardContentKey(data.text.trim()) in suppressedRemoteClipboardContents)
        }
    }

    private fun disconnectClipCascadeClient() {
        remoteClipboardQueue?.close()
        remoteClipboardQueue = null
        clipCascadeClient?.close()
        clipCascadeClient = null
    }

    private fun disconnectOneClipClient() {
        oneClipClient?.close()
        oneClipClient = null
    }

    private fun disconnectSyncClipboardClient() {
        syncClipboardEventQueue?.close()
        syncClipboardEventQueue = null
        syncClipboardClient?.close()
        syncClipboardClient = null
    }

    private fun ensureSelfStarted() {
        if (selfStarted) return
        runCatching {
            startSyncService(this, "self-start")
            selfStarted = true
            Log.d(TAG, "MainService promoted to started service")
        }.onFailure {
            Log.w(TAG, "Failed to self-start MainService; background sync may depend on IME binding", it)
        }
    }

    private fun resetRemoteCache() {
        activeEndpointIdentity = null
        lastRemoteRevision = null
        lastRemoteContent = null
        lastSyncedSyncClipboardMetadataKey = null
        pendingSystemClipboardWrite = null
        recentImportedSyncClipboardItems.clear()
        signalRUnsupportedEndpoints.clear()
        SyncClient.clearEndpointCache()
    }

    private fun resetFailureState() {
        if (prefs.getBoolean(PREF_QUICK_SYNC_UNREACHABLE, false)) {
            prefs.edit().putBoolean(PREF_QUICK_SYNC_UNREACHABLE, false).apply()
        }
    }

    private fun currentBackend(): ServerBackend {
        return ServerBackend.fromProfileType(
            prefs.getString(SERVER_PROFILE_TYPE_KEY, null)
        )
    }

    /**
     * Whether the pull/health loops should run at all.
     *
     * Deliberately does **not** consult [PREF_IME_SYNC_ACTIVE]. That flag is set on
     * `onStartInput` and cleared as soon as any text field loses focus, so sync stopped
     * completely on every defocus and could not come back: `scheduleReconnect()` starts with
     * this same check, so neither screen-on nor unlock recovered it — the user had to tap into a
     * text field again (see C17). The IME being in front now only affects how often we poll,
     * via [RuntimeMode.IME_IDLE].
     */
    private fun cloudSyncEnabled(): Boolean =
        prefs.getBoolean(PREF_QUICK_SYNC, DEFAULT_QUICK_SYNC_ENABLED) && SyncServerPreferences.hasConfiguredCurrent(prefs)

    private fun screenOffDisconnectDelaySeconds(): Int =
        ScreenOffDisconnectPolicy.parseDelaySeconds(
            prefs.getString(ScreenOffDisconnectPolicy.PREF_KEY, ScreenOffDisconnectPolicy.DEFAULT_DELAY_VALUE)
        )

    @Synchronized
    private fun cancelScreenOffDisconnectTimer() {
        screenOffDisconnectJob?.cancel()
        screenOffDisconnectJob = null
    }

    @Synchronized
    private fun clearScreenOffState() {
        cancelScreenOffDisconnectTimer()
        screenOffAtElapsedMs = null
        screenOffPauseActive = false
    }

    @Synchronized
    private fun markScreenOffPaused() {
        screenOffPauseActive = true
        screenOffAtElapsedMs = null
        cancelScreenOffDisconnectTimer()
    }

    private fun reconcileScreenOffState() {
        if (isScreenInteractive()) {
            if (screenOffPauseActive || screenOffAtElapsedMs != null) {
                clearScreenOffState()
            }
            return
        }
        val delaySec = screenOffDisconnectDelaySeconds()
        if (delaySec > 0 && !screenOffPauseActive && screenOffAtElapsedMs == null) {
            ensureScreenOffGraceTimerArmed(delaySec)
        }
    }

    @Synchronized
    private fun ensureScreenOffGraceTimerArmed(delaySec: Int) {
        if (delaySec <= 0 || screenOffPauseActive) return
        if (screenOffAtElapsedMs != null && screenOffDisconnectJob?.isActive == true) return
        val offAt = screenOffAtElapsedMs ?: SystemClock.elapsedRealtime().also {
            screenOffAtElapsedMs = it
        }
        val remainingMs = ScreenOffDisconnectPolicy.remainingDelayMs(
            delaySeconds = delaySec,
            screenOffAtElapsedMs = offAt,
            nowElapsedMs = SystemClock.elapsedRealtime(),
        )
        if (remainingMs <= 0L) {
            scope.launch(Dispatchers.Main) {
                if (!isScreenInteractive() && screenOffAtElapsedMs == offAt) {
                    pauseCloudSyncForScreenOff()
                }
            }
            return
        }
        cancelScreenOffDisconnectTimer()
        Log.d(TAG, "[Power] Screen turned off, will pause sync after ${remainingMs}ms")
        screenOffDisconnectJob = scope.launch {
            delay(remainingMs)
            withContext(Dispatchers.Main) {
                if (!isScreenInteractive() && screenOffAtElapsedMs == offAt) {
                    Log.d(TAG, "[Power] Screen-off grace period (${delaySec}s) expired, pausing sync")
                    pauseCloudSyncForScreenOff()
                }
            }
        }
    }

    private fun pauseCloudSyncForScreenOff() {
        markScreenOffPaused()
        stopPeriodicSync()
        stopHealthMonitor()
        if (cloudSyncEnabled()) {
            publishRuntimeStatus(state = SyncConnectionState.IDLE_PAUSED, clearError = true)
        }
        updateForegroundState()
    }

    private fun isCloudSyncAllowedByScreenState(): Boolean {
        if (isScreenInteractive()) return true
        return ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(
            delaySeconds = screenOffDisconnectDelaySeconds(),
            screenOffAtElapsedMs = screenOffAtElapsedMs,
            nowElapsedMs = SystemClock.elapsedRealtime(),
            pauseActive = screenOffPauseActive,
        )
    }

    private fun shouldRunSyncLoops(): Boolean = cloudSyncEnabled() && isCloudSyncAllowedByScreenState()

    private fun jsSyncSelected(): Boolean = JsClipboardSyncSelection.current.activeIdentity() != null

    private fun shouldRunJsSync(): Boolean =
        MainServiceJsSyncGate.shouldRunJsSync(jsSyncSelected(), isScreenInteractive())

    @Synchronized
    private fun startJsSyncTick() {
        if (!MainServiceJsSyncGate.shouldStartJsTick(shouldRunJsSync(), jsSyncTickJob?.isActive == true)) return
        jsSyncTickJob = scope.launch {
            while (isActive && shouldRunJsSync()) {
                foxyClipboardSyncOwner.start()?.join()
                ensureActive()
                if (!shouldRunJsSync()) break
                foxyClipboardSyncOwner.onTick()?.join()
                withTimeoutOrNull(JS_SYNC_TICK_INTERVAL_MS) { jsWake.receive() }
            }
            if (isActive && !jsSyncSelected() && !cloudSyncEnabled()) {
                withContext(Dispatchers.Main.immediate) {
                    if (!shouldAutoStart(this@MainService)) stopAndRemoveSelf()
                }
            }
        }
    }

    @Synchronized
    private fun stopJsSyncTick() {
        jsSyncTickJob?.cancel()
        jsSyncTickJob = null
        jsWake.tryReceive()
        foxyClipboardSyncOwner.stop()
    }

    private fun isImeSyncActive(): Boolean =
        prefs.getBoolean(PREF_IME_SYNC_ACTIVE, false)

    private fun isScreenInteractive(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            powerManager.isInteractive
        } else {
            @Suppress("DEPRECATION")
            powerManager.isScreenOn
        }
    }

    private fun isPowerSaveEnabled(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && powerManager.isPowerSaveMode
    }

    private fun currentRuntimeMode(): RuntimeMode {
        return when {
            isPowerSaveEnabled() -> RuntimeMode.POWER_SAVE
            !isScreenInteractive() -> RuntimeMode.SCREEN_OFF
            !isImeSyncActive() -> RuntimeMode.IME_IDLE
            else -> RuntimeMode.NORMAL
        }
    }

    private fun currentPollingIntervalSeconds(baseIntervalSeconds: Long): Long {
        return when (currentRuntimeMode()) {
            RuntimeMode.NORMAL -> baseIntervalSeconds
            RuntimeMode.IME_IDLE -> maxOf(baseIntervalSeconds, IME_IDLE_POLL_INTERVAL_SECONDS)
            RuntimeMode.SCREEN_OFF -> maxOf(baseIntervalSeconds, SCREEN_OFF_POLL_INTERVAL_SECONDS)
            RuntimeMode.POWER_SAVE -> maxOf(baseIntervalSeconds, POWER_SAVE_POLL_INTERVAL_SECONDS)
            RuntimeMode.AGGRESSIVE -> maxOf(baseIntervalSeconds, AGGRESSIVE_POLL_INTERVAL_SECONDS)
        }
    }

    private fun currentHealthCheckDelayMs(): Long {
        return when (currentRuntimeMode()) {
            RuntimeMode.NORMAL -> EVENT_BACKEND_HEALTH_CHECK_MS
            RuntimeMode.IME_IDLE -> maxOf(EVENT_BACKEND_HEALTH_CHECK_MS, SCREEN_OFF_HEALTH_CHECK_MS)
            RuntimeMode.SCREEN_OFF -> SCREEN_OFF_HEALTH_CHECK_MS
            RuntimeMode.POWER_SAVE -> POWER_SAVE_HEALTH_CHECK_MS
            RuntimeMode.AGGRESSIVE -> AGGRESSIVE_HEALTH_CHECK_MS
        }
    }

    private fun currentFallbackPullDelayMs(): Long {
        return when (currentRuntimeMode()) {
            RuntimeMode.NORMAL -> EVENT_BACKEND_FALLBACK_PULL_MS
            RuntimeMode.IME_IDLE -> maxOf(EVENT_BACKEND_FALLBACK_PULL_MS, SCREEN_OFF_FALLBACK_PULL_MS)
            RuntimeMode.SCREEN_OFF -> SCREEN_OFF_FALLBACK_PULL_MS
            RuntimeMode.POWER_SAVE -> POWER_SAVE_FALLBACK_PULL_MS
            RuntimeMode.AGGRESSIVE -> AGGRESSIVE_FALLBACK_PULL_MS
        }
    }

    private fun currentStaleReconnectDelayMs(): Long {
        return when (currentRuntimeMode()) {
            RuntimeMode.NORMAL -> EVENT_BACKEND_STALE_RECONNECT_MS
            RuntimeMode.IME_IDLE -> maxOf(EVENT_BACKEND_STALE_RECONNECT_MS, SCREEN_OFF_STALE_RECONNECT_MS)
            RuntimeMode.SCREEN_OFF -> SCREEN_OFF_STALE_RECONNECT_MS
            RuntimeMode.POWER_SAVE -> POWER_SAVE_STALE_RECONNECT_MS
            RuntimeMode.AGGRESSIVE -> AGGRESSIVE_STALE_RECONNECT_MS
        }
    }

    /** Construction/publication and invalidation share one monitor. */
    private val receiveFilterCache = ReceiveFilterCache<ReceiveFilter>()

    /**
     * The active receive filter.
     *
     * Cached because this is called once per candidate item, and building it reads four
     * preferences and splits a string with a regex — 50 history entries meant 50 rebuilds
     * (see G3).
     */
    private fun currentReceiveFilter(): ReceiveFilter = receiveFilterCache.getOrLoad {
        val state = SyncFilterPrefs.loadState(prefs)
        val filter = if (!state.hasActiveRule) {
            ReceiveFilter(
                blockedExtensions = emptySet(),
                minFileSizeBytes = null,
                maxFileSizeBytes = null,
                minTextChars = null,
                maxTextChars = null
            )
        } else {
            ReceiveFilter(
                blockedExtensions = state.blockedExtensions,
                minFileSizeBytes = null,
                maxFileSizeBytes = state.maxFileSizeBytes,
                minTextChars = state.minTextChars,
                maxTextChars = state.maxTextChars
            ).normalized()
        }
        filter
    }

    private fun invalidateReceiveFilterCache() {
        receiveFilterCache.invalidate()
    }

    private fun shouldAcceptIncomingMetadata(data: ClipboardData): Boolean {
        if (isRecentUploadedFileEcho(data)) {
            Log.d(TAG, "[Pull] Skipping echoed uploaded file metadata: name=${data.dataName}")
            return false
        }
        val inFlightSha = inFlightUploadTextSha256
        if (inFlightSha != null && data.type.equals("Text", ignoreCase = true) &&
            data.hash.isNotBlank() && data.hash.equals(inFlightSha, ignoreCase = true)
        ) {
            Log.d(TAG, "[Pull] Skipping in-flight uploaded text echo: hash=${data.hash}")
            return false
        }
        return if (isBinaryClipboardData(data)) {
            shouldAcceptIncomingBinary(
                fileName = inferIncomingFileName(data),
                sizeBytes = data.size.takeIf { it > 0 }
            )
        } else {
            shouldAcceptIncomingText(data.text)
        }
    }

    private fun isRecentUploadedFileEcho(data: ClipboardData): Boolean {
        if (!isBinaryClipboardData(data)) return false
        val remoteHash = data.hash.trim()
        val fileName = inferIncomingFileName(data)?.takeIf { it.isNotBlank() }
        if (remoteHash.isEmpty() && fileName == null) return false
        val size = data.size.takeIf { it > 0 }
        pruneRecentUploadedFiles()
        return synchronized(recentUploadedFiles) {
            recentUploadedFiles.any { uploaded ->
                val hashMatches = remoteHash.isNotEmpty() && (
                    uploaded.hash.equals(remoteHash, ignoreCase = true) ||
                        HashUtils.calculateFileHashFromContentSha256(uploaded.fileName, uploaded.hash)
                            .equals(remoteHash, ignoreCase = true)
                    )
                val nameAndSizeMatches = fileName != null &&
                    uploaded.fileName == fileName &&
                    (size == null || uploaded.size == size)
                hashMatches || nameAndSizeMatches
            }
        }
    }

    private fun shouldAcceptIncomingClipboard(data: ClipboardData): Boolean {
        return if (isBinaryClipboardData(data)) {
            shouldAcceptIncomingBinary(
                fileName = inferIncomingFileName(data),
                sizeBytes = data.size.takeIf { it > 0 }
            )
        } else {
            shouldAcceptIncomingText(data.text)
        }
    }

    private fun shouldAcceptIncomingText(text: String): Boolean {
        val filter = currentReceiveFilter()
        val length = text.codePointCount(0, text.length)
        filter.minTextChars?.let { minChars ->
            if (length < minChars) {
                return false
            }
        }
        filter.maxTextChars?.let { maxChars ->
            if (length > maxChars) {
                return false
            }
        }
        return true
    }

    private fun shouldAcceptIncomingBinary(fileName: String?, sizeBytes: Long?): Boolean {
        val filter = currentReceiveFilter()
        val extension = fileName
            ?.substringAfterLast('.', "")
            ?.trim()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        if (extension.isNotEmpty() && extension in filter.blockedExtensions) {
            return false
        }
        sizeBytes?.takeIf { it > 0 }?.let { actualSize ->
            filter.minFileSizeBytes?.let { minSize ->
                if (actualSize < minSize) {
                    return false
                }
            }
            filter.maxFileSizeBytes?.let { maxSize ->
                if (actualSize > maxSize) {
                    return false
                }
            }
        }
        return true
    }

    private fun isBinaryClipboardData(data: ClipboardData): Boolean {
        return !data.type.equals("text", ignoreCase = true) ||
            data.hasData ||
            data.hasImage ||
            data.dataName.isNotBlank()
    }

    private fun inferIncomingFileName(data: ClipboardData): String? {
        if (data.dataName.isNotBlank()) {
            return data.dataName
        }
        if (data.type.equals("text", ignoreCase = true)) {
            return null
        }
        return data.text
            .substringAfterLast('/')
            .substringBefore('?')
            .takeIf { it.isNotBlank() }
    }

    private suspend fun handleConnectivityFailure(
        endpoint: ServerEndpoint,
        cause: Exception
    ): Boolean {
        if (!isScreenInteractive()) {
            Log.i(TAG, "[Power] Connectivity lost while screen is off; pausing quietly until screen-on", cause)
            withContext(Dispatchers.Main) {
                if (!isScreenInteractive()) {
                    pauseCloudSyncForScreenOff()
                }
            }
            return true
        }
        Log.e(TAG, "[Pull] Error checking remote clipboard for ${endpoint.profileKey}@${endpoint.address}", cause)
        publishRuntimeStatus(state = SyncConnectionState.RECONNECTING, errorCause = cause)

        if (verifyEndpointRecovered(endpoint)) {
            Log.d(TAG, "[Pull] Endpoint recovered during connectivity retry: ${endpoint.address}")
            resetFailureState()
            return true
        }

        if (switchToReachableEndpoint(endpoint)) {
            Log.w(TAG, "[Pull] Switched active endpoint away from ${endpoint.address}")
            resetRemoteCache()
            resetFailureState()
            return true
        }

        Log.e(TAG, "[Pull] All configured endpoints are unreachable, keeping quick sync enabled but marking it unavailable")
        prefs.edit().putBoolean(PREF_QUICK_SYNC_UNREACHABLE, true).apply()
        publishRuntimeStatus(state = SyncConnectionState.UNREACHABLE, errorCause = cause)
        stopPeriodicSync()
        return true
    }

    private suspend fun verifyEndpointRecovered(endpoint: ServerEndpoint): Boolean {
        val username = currentUsernameForProfile(endpoint.profileKey)
        val password = currentPasswordForProfile(endpoint.profileKey)

        CONNECTIVITY_RETRY_DELAYS_MS.forEach { delayMs ->
            delay(delayMs)
            val result = SyncClient.testConnection(
                serverUrl = endpoint.address,
                username = username,
                pass = password,
                backend = endpoint.backend
            )
            if (result.isSuccess) {
                return true
            }
        }
        return false
    }

    private suspend fun switchToReachableEndpoint(failedEndpoint: ServerEndpoint): Boolean {
        val alternatives = endpointCandidates()
            .filter { it.identity != failedEndpoint.identity }

        for (candidate in alternatives) {
            val username = currentUsernameForProfile(candidate.profileKey)
            val password = currentPasswordForProfile(candidate.profileKey)
            val result = SyncClient.testConnection(
                serverUrl = candidate.address,
                username = username,
                pass = password,
                backend = candidate.backend
            )
            if (result.isSuccess) {
                prefs.edit()
                    .putString(SERVER_PROFILE_TYPE_KEY, candidate.profileKey)
                    .putString(SERVER_ADDRESS_KEY, candidate.address)
                    .putString(PREF_USERNAME, username)
                    .putString(PREF_PASSWORD, password)
                    .apply()
                return true
            }
        }
        return false
    }

    private fun currentEndpoint(): ServerEndpoint {
        val profileKey = prefs.getString(SERVER_PROFILE_TYPE_KEY, PROFILE_SYNC_CLIPBOARD)
            ?.takeIf { it.isNotBlank() }
            ?: PROFILE_SYNC_CLIPBOARD
        val address = prefs.getString(SERVER_ADDRESS_KEY, null)
            ?.trim()
            .orEmpty()
            .ifBlank { storedAddressForProfile(profileKey) }
        return ServerEndpoint(
            profileKey = profileKey,
            address = address,
            backend = ServerBackend.fromProfileType(profileKey)
        )
    }

    private fun endpointCandidates(): List<ServerEndpoint> {
        val current = currentEndpoint()
        val orderedProfiles = buildList {
            add(current.profileKey)
            add(PROFILE_SYNC_CLIPBOARD)
            add(PROFILE_ONE_CLIP)
            add(PROFILE_CLIP_CASCADE)
            add(PROFILE_CUSTOM)
        }.distinct()

        return orderedProfiles.mapNotNull { profileKey ->
            val address = if (profileKey == current.profileKey) {
                current.address
            } else {
                storedAddressForProfile(profileKey)
            }.trim()

            if (address.isBlank()) {
                null
            } else {
                ServerEndpoint(
                    profileKey = profileKey,
                    address = address,
                    backend = ServerBackend.fromProfileType(profileKey)
                )
            }
        }.distinctBy { it.identity }
    }

    private fun storedAddressForProfile(profileKey: String): String {
        val key = when (profileKey) {
            PROFILE_SYNC_CLIPBOARD -> SERVER_ADDRESS_SYNC_CLIPBOARD_KEY
            PROFILE_ONE_CLIP -> SERVER_ADDRESS_ONE_CLIP_KEY
            PROFILE_CLIP_CASCADE -> SERVER_ADDRESS_CLIP_CASCADE_KEY
            PROFILE_CUSTOM -> SERVER_ADDRESS_CUSTOM_KEY
            else -> null
        }
        val stored = key?.let { prefs.getString(it, null) }?.trim().orEmpty()
        return stored
    }

    private fun currentUsernameForProfile(profileKey: String): String {
        val key = when (profileKey) {
            PROFILE_SYNC_CLIPBOARD -> "username_syncclipboard"
            PROFILE_ONE_CLIP -> "username_oneclip"
            PROFILE_CLIP_CASCADE -> "username_clipcascade"
            PROFILE_CUSTOM -> "username_custom"
            else -> null
        }
        val stored = key?.let { prefs.getString(it, null) }.orEmpty()
        return if (stored.isNotBlank() || profileKey == PROFILE_ONE_CLIP) {
            stored
        } else if (profileKey == PROFILE_CLIP_CASCADE || profileKey == PROFILE_SYNC_CLIPBOARD || profileKey == PROFILE_CUSTOM) {
            "admin"
        } else {
            ""
        }
    }

    private fun currentPasswordForProfile(profileKey: String): String {
        val key = when (profileKey) {
            PROFILE_SYNC_CLIPBOARD -> "password_syncclipboard"
            PROFILE_ONE_CLIP -> "password_oneclip"
            PROFILE_CLIP_CASCADE -> "password_clipcascade"
            PROFILE_CUSTOM -> "password_custom"
            else -> null
        }
        val stored = key?.let { prefs.getString(it, null) }.orEmpty()
        return if (stored.isNotBlank() || profileKey == PROFILE_ONE_CLIP) {
            stored
        } else when (profileKey) {
            PROFILE_ONE_CLIP -> ""
            else -> "admin123"
        }
    }

    private data class ServerEndpoint(
        val profileKey: String,
        val address: String,
        val backend: ServerBackend
    ) {
        val identity: String
            get() = "$profileKey|${address.trim()}"
    }

    @Serializable
    private data class RecentUploadedFile(
        val fileName: String,
        val size: Long,
        val hash: String,
        val uploadedAt: Long = System.currentTimeMillis()
    )

    private fun loadPersistentSyncState() {
        val legacy = syncStateStore.read(PREF_LAST_SYNCED_CONTENT)
        val saved = syncStateStore.read(PREF_LAST_SYNCED_ITEM)?.let { serialized ->
            runCatching { stateJson.decodeFromString<ClipboardContentKey>(serialized) }
                .onFailure { Log.w(TAG, "[State] Failed to restore last synced item", it) }
                .getOrNull()
        }
        lastUploadedContent = saved ?: legacy?.let { ClipboardContentKey(it) }
        if (saved != null && legacy != null) syncStateStore.write(PREF_LAST_SYNCED_CONTENT, null)

        pendingUploads.clear()
        syncStateStore.read(PREF_PENDING_UPLOADS)
            ?.let { serialized ->
                runCatching {
                    stateJson.decodeFromString<List<ClipboardContentKey>>(serialized)
                }.onSuccess { restored ->
                    pendingUploads += restored
                }.onFailure { error ->
                    Log.w(TAG, "[State] Failed to restore pending uploads", error)
                }
            }

        synchronized(storedRemoteRevisions) { storedRemoteRevisions.clear() }
        syncStateStore.read(PREF_REMOTE_REVISIONS)
            ?.let { serialized ->
                runCatching {
                    stateJson.decodeFromString<Map<String, String>>(serialized)
                }.onSuccess { restored ->
                    synchronized(storedRemoteRevisions) { storedRemoteRevisions.putAll(restored) }
                }.onFailure { error ->
                    Log.w(TAG, "[State] Failed to restore remote revisions", error)
                }
            }

        suppressedRemoteClipboardContents.clear()
        syncStateStore.read(PREF_SUPPRESSED_REMOTE_ITEMS)
            ?.let { serialized ->
                runCatching {
                    stateJson.parseToJsonElement(serialized).jsonArray.map { value ->
                        if (value is JsonPrimitive && value.isString) ClipboardContentKey(value.content)
                        else stateJson.decodeFromJsonElement<ClipboardContentKey>(value)
                    }
                }.onSuccess { restored ->
                    restored.forEach { item ->
                        if (item.content.isNotBlank()) {
                            suppressedRemoteClipboardContents.add(item)
                        }
                    }
                }.onFailure { error ->
                    Log.w(TAG, "[State] Failed to restore suppressed remote clipboard items", error)
                }
            }

        synchronized(recentUploadedFiles) {
            recentUploadedFiles.clear()
            syncStateStore.read(PREF_RECENT_UPLOADED_FILES)
                ?.let { serialized ->
                    runCatching {
                        stateJson.decodeFromString<List<RecentUploadedFile>>(serialized)
                    }.onSuccess { restored ->
                        recentUploadedFiles += restored
                    }.onFailure { error ->
                        Log.w(TAG, "[State] Failed to restore recent uploaded files", error)
                    }
                }
        }
        pruneRecentUploadedFiles()
        syncPendingUploadCount()
    }

    private fun syncPendingUploadCount() {
        val count = pendingUploads.size
        pendingUploadCountSnapshot = count
        SyncRuntimeStatusStore.update { it.copy(pendingUploadCount = count) }
    }

    private fun persistPendingUploadsLocked() {
        // Only persist entries small enough to be worth restoring; oversized ones stay in
        // memory for this session (see SyncStateStore.MAX_PERSISTED_CONTENT_LENGTH).
        val persistable = pendingUploads.filter { SyncStateStore.isPersistable(it.content) }
        val dropped = pendingUploads.size - persistable.size
        if (dropped > 0) {
            // Say so: these uploads are lost if the process dies before they drain, and a silent
            // difference between memory and disk is exactly what makes that hard to diagnose.
            Log.w(TAG, "[State] $dropped pending upload(s) too large to persist")
        }
        syncStateStore.write(PREF_PENDING_UPLOADS, stateJson.encodeToString(persistable))
    }

    private fun persistRemoteRevisions() {
        // Snapshot under the same lock the mutations use, like the other persist* helpers
        // (see C18). encodeToString iterates the map, and only remoteFetchMutex happened to keep
        // the writers away from it — an invariant nothing states or enforces.
        val snapshot = synchronized(storedRemoteRevisions) { storedRemoteRevisions.toMap() }
        syncStateStore.write(PREF_REMOTE_REVISIONS, stateJson.encodeToString(snapshot))
    }

    private fun persistSuppressedRemoteClipboardContents() {
        // Snapshot inside the lock, filter outside it: the copy is private to this call.
        val snapshot = synchronized(suppressedRemoteClipboardContents) {
            suppressedRemoteClipboardContents.toList()
        }
        val persistable = snapshot.filter { SyncStateStore.isPersistable(it.content) }
        if (snapshot.size > persistable.size) {
            // An unpersisted suppression means that remote item comes back after a restart.
            Log.w(
                TAG,
                "[State] ${snapshot.size - persistable.size} suppressed item(s) too large to persist"
            )
        }
        syncStateStore.write(
            PREF_SUPPRESSED_REMOTE_ITEMS,
            stateJson.encodeToString(persistable)
        )
    }

    private fun persistRecentUploadedFiles() {
        // Snapshot inside the lock before serializing: this list is mutated from the upload
        // path while the receive path prunes it, and encodeToString iterates it.
        val snapshot = synchronized(recentUploadedFiles) { recentUploadedFiles.toList() }
        syncStateStore.write(PREF_RECENT_UPLOADED_FILES, stateJson.encodeToString(snapshot))
    }

    private fun persistLastSyncedContent(item: ClipboardContentKey) {
        if (!SyncStateStore.isPersistable(item.content)) {
            // Too large to keep on disk. Leave the previous value in place instead of deleting
            // it: that value is content this device really did sync, so keeping it still
            // suppresses one round trip, whereas clearing the key left the next start with no
            // baseline at all — the remote item was re-imported and could be uploaded straight
            // back by the local clipboard listener.
            Log.w(TAG, "[State] Last synced content too large to persist (${item.content.length} chars)")
            return
        }
        syncStateStore.write(PREF_LAST_SYNCED_ITEM, stateJson.encodeToString(item))
    }

    private suspend fun enqueuePendingUpload(item: ClipboardContentKey, force: Boolean = false): Boolean {
        return pendingUploadMutex.withLock {
            if (item.content.isEmpty() || (!force && !cloudSyncEnabled())) {
                return@withLock false
            }
            pendingUploads.remove(item)
            pendingUploads += item
            val overflow = pendingUploads.size - MAX_PENDING_UPLOADS
            if (overflow > 0) {
                repeat(overflow) {
                    pendingUploads.removeAt(0)
                }
            }
            persistPendingUploadsLocked()
            syncPendingUploadCount()
            true
        }
    }

    private suspend fun acknowledgePendingUploads(item: ClipboardContentKey) {
        pendingUploadMutex.withLock {
            if (pendingUploads.remove(item)) {
                persistPendingUploadsLocked()
                syncPendingUploadCount()
            }
        }
    }

    private fun shouldSkipRemoteImportForLocalEcho(
        data: ClipboardData,
        item: ClipboardContentKey
    ): Boolean {
        if (item.content.isBlank()) return false
        if (item.uriEntry) {
            return item == lastRemoteContent ||
                item == lastLocalContent ||
                item == lastUploadedContent ||
                isRecentUploadedFileEcho(data)
        }
        return item == lastRemoteContent ||
            item == lastLocalContent ||
            item == lastUploadedContent
    }

    private fun rememberUploadedFile(item: ClipboardContentKey) {
        val uri = SyncClient.uploadUriFor(item.content, item.uriEntry) ?: return
        // 只读一遍，同时拿到 size 与 hash：这里原先用 readBytes() 把整个文件（上限 32MB）
        // 读进堆，只为算一个哈希，峰值内存与 GC 压力都随文件大小走；改为固定缓冲区流式摘要后
        // 峰值内存是常量。runCatching 的失败语义保持不变——打不开或读失败直接 return，
        // 不写入任何记录，也不向调用方抛新异常。
        val (size, hash) = runCatching {
            contentResolver.openInputStream(uri)?.use { HashUtils.sha256AndSize(it) }
        }.getOrNull() ?: return
        val fileName = queryDisplayName(uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: return
        val uploaded = RecentUploadedFile(
            fileName = fileName,
            size = size,
            hash = hash
        )
        synchronized(recentUploadedFiles) {
            recentUploadedFiles.removeAll {
                it.fileName == uploaded.fileName && it.size == uploaded.size && it.hash.equals(uploaded.hash, ignoreCase = true)
            }
            recentUploadedFiles += uploaded
        }
        pruneRecentUploadedFiles()
        persistRecentUploadedFiles()
    }

    private fun pruneRecentUploadedFiles() {
        val cutoff = System.currentTimeMillis() - RECENT_UPLOADED_FILE_TTL_MS
        var changed = false
        synchronized(recentUploadedFiles) {
            changed = recentUploadedFiles.removeAll { it.uploadedAt < cutoff } || changed
            val overflow = recentUploadedFiles.size - MAX_RECENT_UPLOADED_FILES
            if (overflow > 0) {
                repeat(overflow) {
                    recentUploadedFiles.removeAt(0)
                }
                changed = true
            }
        }
        if (changed) {
            persistRecentUploadedFiles()
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                    } else {
                        null
                    }
                }
        }.getOrNull()
    }

    private fun ensureEndpointState(endpoint: ServerEndpoint) {
        if (activeEndpointIdentity == endpoint.identity) {
            return
        }
        activeEndpointIdentity = endpoint.identity
        lastRemoteRevision = synchronized(storedRemoteRevisions) {
            storedRemoteRevisions[endpoint.identity]
        }
        lastRemoteContent = null
        lastSyncedSyncClipboardMetadataKey = null
        pendingSystemClipboardWrite = null
        recentImportedSyncClipboardItems.clear()
    }

    private fun persistRemoteRevision(endpoint: ServerEndpoint, revision: String) {
        val changed = synchronized(storedRemoteRevisions) {
            storedRemoteRevisions.put(endpoint.identity, revision) != revision
        }
        if (changed) {
            persistRemoteRevisions()
        }
    }

    private suspend fun flushPendingUploads(reason: String, force: Boolean = false) {
        pendingUploadDrainMutex.withLock {
            while (true) {
                if (!force && !cloudSyncEnabled()) return
                val next = pendingUploadMutex.withLock {
                    pendingUploads.firstOrNull()
                } ?: return

                try {
                    pushClipboardToCloud(next)
                    Log.d(TAG, "[Push] Uploaded queued clipboard item from $reason")
                } catch (_: SyncClient.StaleClipboardContentException) {
                    Log.w(TAG, "[Push] Dropping unreadable or oversized clipboard item")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Provider and server exceptions can contain private URIs or clipboard data.
                    Log.e(TAG, "[Push] Queued upload from $reason failed: ${e.javaClass.simpleName}")
                    return
                }
                // A new copy may move an equal key to the tail during network I/O. Only
                // acknowledge the exact queue entry we took, not its replacement.
                pendingUploadMutex.withLock {
                    if (pendingUploads.firstOrNull() === next) {
                        pendingUploads.removeAt(0)
                        persistPendingUploadsLocked()
                        syncPendingUploadCount()
                    }
                }
            }
        }
    }

    private suspend fun pushClipboardToCloud(item: ClipboardContentKey) {
        val (text, uriEntry) = item
        val endpoint = currentEndpoint()
        val url = endpoint.address
        val user = currentUsernameForProfile(endpoint.profileKey)
        val pass = currentPasswordForProfile(endpoint.profileKey)
        val backend = endpoint.backend

        if (url.isBlank()) {
            throw IOException("Server address is blank")
        }

        if (uriEntry && backend == ServerBackend.SYNCCLIPBOARD) {
            // Record the file fingerprint before the HTTP upload so an immediate SignalR
            // broadcast arriving before the HTTP response returns is still recognized as our echo.
            rememberUploadedFile(item)
        } else if (!uriEntry) {
            inFlightUploadTextSha256 = HashUtils.sha256(text)
        }
        try {
            val activeClient = clipCascadeClient
            if (backend == ServerBackend.CLIPCASCADE && activeClient?.isConnected() == true) {
                val outgoing = SyncClient.buildClipCascadeClipboardData(this, text, uriEntry)
                activeClient.sendClipboard(
                    payload = outgoing.payload,
                    type = outgoing.type,
                    filename = outgoing.filename
                )
            } else {
                SyncClient.putClipboard(this, url, user, pass, backend, text, uriEntry)
            }
            lastUploadedContent = item
            if (uriEntry && backend != ServerBackend.SYNCCLIPBOARD) {
                rememberUploadedFile(item)
            }
            if (!uriEntry && backend == ServerBackend.SYNCCLIPBOARD) {
                val textHash = inFlightUploadTextSha256 ?: HashUtils.sha256(text)
                lastRemoteContent = item
                lastSyncedSyncClipboardMetadataKey = "text|${textHash.lowercase(Locale.ROOT)}"
            }
            persistLastSyncedContent(item)
            markBackendActivity()
            val uploadedKind = if (uriEntry) {
                val mimeType = runCatching { contentResolver.getType(Uri.parse(text)) }.getOrNull()
                SyncContentKind.fromLocalUri(text, mimeType)
            } else {
                SyncContentKind.TEXT
            }
            noteContentSync(SyncDirection.UPLOADED, uploadedKind)
        } finally {
            inFlightUploadTextSha256 = null
        }
    }

    private fun forceUploadClipboard(item: ClipboardContentKey, origin: String) {
        clipboardTasks.submit(scope, prepare = {
            val normalizedContent = item.copy(content = HostClipboardFilter.transform(item.content))
            currentCoroutineContext().ensureActive()
            enqueuePendingUpload(normalizedContent, force = true)
        }, consume = { queued ->
            if (queued) {
                Log.d(TAG, "[Push] Received explicit upload request from $origin")
                flushPendingUploads("explicit:$origin", force = true)
            }
        })
    }

    private enum class RuntimeMode {
        NORMAL,

        /**
         * Screen on, quick sync on, but no text field focused.
         *
         * Replaces the old behaviour of stopping the loops entirely in this state (see C17).
         */
        IME_IDLE,
        SCREEN_OFF,
        POWER_SAVE,
        AGGRESSIVE
    }

    private data class ReceiveFilter(
        val blockedExtensions: Set<String>,
        val minFileSizeBytes: Long?,
        val maxFileSizeBytes: Long?,
        val minTextChars: Int?,
        val maxTextChars: Int?
    ) {
        fun normalized(): ReceiveFilter {
            val normalizedFileBounds = normalizeBounds(minFileSizeBytes, maxFileSizeBytes)
            val normalizedTextBounds = normalizeBounds(minTextChars, maxTextChars)
            return copy(
                minFileSizeBytes = normalizedFileBounds.first,
                maxFileSizeBytes = normalizedFileBounds.second,
                minTextChars = normalizedTextBounds.first,
                maxTextChars = normalizedTextBounds.second
            )
        }

        private fun normalizeBounds(minValue: Long?, maxValue: Long?): Pair<Long?, Long?> {
            return when {
                minValue == null -> null to maxValue
                maxValue == null -> minValue to null
                minValue <= maxValue -> minValue to maxValue
                else -> maxValue to minValue
            }
        }

        private fun normalizeBounds(minValue: Int?, maxValue: Int?): Pair<Int?, Int?> {
            return when {
                minValue == null -> null to maxValue
                maxValue == null -> minValue to null
                minValue <= maxValue -> minValue to maxValue
                else -> maxValue to minValue
            }
        }
    }

    private fun createScope() = CoroutineScope(Dispatchers.IO + SupervisorJob())
}

/**
 * Startup, foreground and scheduling decisions for cloud and JS clipboard sync.
 */
internal object MainServiceJsSyncGate {
    /** Boot/refresh autostart: the cloud profile needs quick sync, a JS selection stands alone. */
    fun shouldAutoStart(quickSync: Boolean, hasConfiguredCurrent: Boolean, jsSelected: Boolean): Boolean =
        (quickSync && hasConfiguredCurrent) || jsSelected

    /** [MainService.startSyncService] gate 1: does anything ask for the service to run? */
    fun canStartService(forceEnableSync: Boolean, quickSync: Boolean, jsSelected: Boolean): Boolean =
        forceEnableSync || quickSync || jsSelected

    /** [MainService.startSyncService] gate 2: is there a runtime behind it? */
    fun hasRunnableTarget(hasConfiguredCurrent: Boolean, jsSelected: Boolean): Boolean =
        jsSelected || hasConfiguredCurrent

    /** No cloud profile and no selection: nothing can run, so the command must stop the service. */
    fun shouldStopOnStartCommand(hasConfiguredCurrent: Boolean, jsSelected: Boolean): Boolean =
        !hasConfiguredCurrent && !jsSelected

    /** A queued focus/network refresh may not revive the service while quick sync is off. */
    fun mustStopForDisabledRuntime(
        refreshAction: Boolean,
        forceEnableSync: Boolean,
        quickSync: Boolean,
        jsSelected: Boolean
    ): Boolean = refreshAction && !forceEnableSync && !quickSync && !jsSelected

    /** The JS runtime also needs the screen: its provider wakes on clipboard events only. */
    fun shouldRunJsSync(jsSelected: Boolean, screenInteractive: Boolean): Boolean =
        jsSelected && screenInteractive

    /** Cloud loops and the JS runtime share the foreground notification. */
    fun shouldRunInForeground(
        quickSync: Boolean,
        jsSelected: Boolean,
        screenInteractive: Boolean
    ): Boolean = (quickSync || jsSelected) && screenInteractive

    fun shouldStartJsTick(shouldRunJsSync: Boolean, tickAlreadyActive: Boolean): Boolean =
        shouldRunJsSync && !tickAlreadyActive

    /** The health monitor survives on either runtime; the JS side has no endpoint to check. */
    fun shouldRunHealthMonitor(shouldRunSyncLoops: Boolean, shouldRunJsSync: Boolean): Boolean =
        shouldRunSyncLoops || shouldRunJsSync

    fun usesJsOnlyNotification(cloudSyncEnabled: Boolean): Boolean = !cloudSyncEnabled
}
