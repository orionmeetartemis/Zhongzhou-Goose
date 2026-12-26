/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsClipboardSyncSessionTest {
    @Test fun dispatchesEventsDuringStartAndWhileIdle() = runBlocking {
        val signals = Channel<Unit>(Channel.CONFLATED)
        lateinit var notify: (List<JsonObject>) -> Unit
        val event = listOf(buildJsonObject { put("type", "image") })
        val watcher = object : JsClipboardSyncMediaWatcherAdapter {
            override fun start(onEvents: (List<JsonObject>) -> Unit): Boolean {
                notify = onEvents
                notify(event)
                return true
            }
            override fun stop() {}
        }
        val source = """
            foxy.plugin.register({id:'demo',name:'Demo'});
            foxy.clipboardSync.register({id:'p',label:'P',permissions:['media.read'],
              async onStart(){
                const ready = new Promise(resolve => foxy.media.onEvents(resolve));
                await foxy.media.watchImages();
                await ready;
                foxy.media.onEvents(events => __observed(events[0].type));
              }, onStop(){}});
        """.trimIndent()
        val meta = JsClipboardSyncMeta("p", "P", setOf("media.read"), emptyList(), setOf("onStart", "onStop"))
        val received = CompletableDeferred<String>()
        var bindings: JsClipboardSyncBindings? = null
        try {
            val session = JsClipboardSyncSession.open(source, meta, emptySet(), "en",
                ensureCurrent = {}, callbackTimeoutMs = 2000, eventSignals = signals,
            ) { js, _ ->
                js.hostFunction("__observed") { args -> received.complete(args[0].toString()) }
                bindings = installJsClipboardSyncBindings(js, JsClipboardSyncBindingAccess(
                    ensureCurrent = {}, requirePermission = {}, mediaWatcher = watcher,
                    notifyEvents = { signals.trySend(Unit) },
                ))
            }
            try {
                notify(event)
                assertEquals("image", withTimeout(2000) { received.await() })
            } finally { session.close() }
        } finally { bindings?.close() }
    }

    @Test fun retainsRegistrationStateAndPreservesCallbackArguments() = runBlocking {
        val session = open()
        try {
            assertEquals(JsonPrimitive("a|b"), session.dispatch(
                JsClipboardSyncSession.Callback.ON_LOCAL_ENTRY, args("a", "b")))
            assertEquals(JsonPrimitive("start,a|b"), session.dispatch(JsClipboardSyncSession.Callback.ON_TICK))
            val value = buildJsonObject { put("id", "remote-1") }
            assertEquals(value, session.dispatch(JsClipboardSyncSession.Callback.ON_REMOTE_DELETED, JsonArray(listOf(value))))
        } finally { session.close() }
        assertTrue(session.isClosed)
        session.close()
    }

    @Test fun serializesConcurrentCallbacksOnTheSameRegistration() = runBlocking {
        val session = open()
        try {
            (1..12).map { index -> async {
                session.dispatch(JsClipboardSyncSession.Callback.ON_LOCAL_ENTRY, args(index.toString()))
            } }.forEach { it.await() }
            assertEquals(JsonPrimitive("start," + (1..12).joinToString(",")),
                session.dispatch(JsClipboardSyncSession.Callback.ON_TICK))
        } finally { session.close() }
    }

    @Test fun missingOptionalCallbackIsAnInertNullResult() = runBlocking {
        val descriptor = declaration.copy(permissions = emptySet(), inferredPermissions = emptySet(), callbacks = setOf("onStart", "onStop"))
        val source = source("delete __clipboardSyncs[0].onTick; delete __clipboardSyncs[0].onLocalEntry; delete __clipboardSyncs[0].onRemoteDeleted;")
        val session = JsClipboardSyncSession.open(source, descriptor, emptySet(), "en", ensureCurrent = {})
        try { assertEquals(JsonNull, session.dispatch(JsClipboardSyncSession.Callback.ON_TICK)) }
        finally { session.close() }
    }

    @Test fun rejectsChangedDeclarationBeforeStartingAnyCallback() = runBlocking {
        val result = runCatching {
            JsClipboardSyncSession.open(source(), declaration.copy(permissions = setOf("clipboard.read")),
                emptySet(), "en", ensureCurrent = {})
        }
        assertTrue(result.exceptionOrNull().toString(), result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun rejectsChangedConfigureKeys() = runBlocking {
        val result = runCatching {
            JsClipboardSyncSession.open(source(), declaration, setOf("unexpected"), "en", ensureCurrent = {})
        }
        assertTrue(result.exceptionOrNull().toString(), result.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun refusesStaleSourcesAndClosesTheirEngine() = runBlocking {
        var current = true
        val session = open(guard = { check(current) { "stale source" } })
        current = false
        val result = runCatching { session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) }
        assertTrue(result.isFailure)
        assertTrue(session.isClosed)
        session.close()
    }

    @Test fun explicitRetirementRejectsQueuedAndFutureCalls() = runBlocking {
        val session = open()
        session.retire()
        assertTrue(runCatching { session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) }.isFailure)
        session.close()
        assertTrue(session.isClosed)
    }

    @Test fun concurrentCloseRunsOnStopExactlyOnceBeforeNativeDisposal() = runBlocking {
        val observed = openObserved("""__clipboardSyncs[0].onStop = function() { __testObserve("stop"); };""")
        try {
            withTimeout(3_000) {
                List(8) { async { observed.session.close() } }.forEach { it.await() }
            }
            assertEquals(listOf("stop"), observed.events.toList())
            assertTrue(observed.js.isClosed)
        } finally { observed.session.close() }
    }

    @Test fun sourceInvalidationWhilePendingNeverCallsMutablePluginCleanupOrStop() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val current = java.util.concurrent.atomic.AtomicBoolean(true)
        val observed = openObserved("""
            __cancelInvocation = function() { __testObserve("cleanup"); };
            __clipboardSyncs[0].onTick = function() {
              __testObserve("entered"); return new Promise(function() {});
            };
            __clipboardSyncs[0].onStop = function() { __testObserve("stop"); };
        """.trimIndent(), guard = { check(current.get()) { "stale source" } },
            onEvent = { if (it == "entered") entered.complete(Unit) })
        try {
            val callback = async { runCatching { observed.session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) } }
            withTimeout(2_000) { entered.await() }
            current.set(false)
            observed.session.retire()
            withTimeout(2_000) { assertTrue(callback.await().isFailure) }
            observed.session.close()
            assertEquals(listOf("entered"), observed.events.toList())
            assertTrue(observed.js.isClosed)
        } finally { observed.session.retire(); observed.session.close() }
    }

    @Test fun retirementCancelsAnActiveCallbackAndAnActuallyQueuedCallback() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val observed = openObserved("""
            __cancelInvocation = function() { __testObserve("cleanup"); };
            __clipboardSyncs[0].onTick = function() {
              __testObserve("entered"); return new Promise(function() {});
            };
            __clipboardSyncs[0].onLocalEntry = function() { __testObserve("queued"); };
            __clipboardSyncs[0].onStop = function() { __testObserve("stop"); };
        """.trimIndent(), onEvent = { if (it == "entered") entered.complete(Unit) })
        try {
            val active = async { runCatching { observed.session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) } }
            withTimeout(2_000) { entered.await() }
            val queued = async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { observed.session.dispatch(JsClipboardSyncSession.Callback.ON_LOCAL_ENTRY) }
            }
            observed.session.retire()
            withTimeout(2_000) {
                assertTrue(active.await().isFailure)
                assertTrue(queued.await().isFailure)
                observed.session.close()
            }
            assertEquals(listOf("entered"), observed.events.toList())
            assertTrue(observed.js.isClosed)
        } finally { observed.session.retire(); observed.session.close() }
    }

    @Test fun cancellingOnlyAQueuedCallerDoesNotPoisonTheActiveSession() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val activeResult = CompletableDeferred<String>()
        lateinit var engine: com.dokar.quickjs.QuickJs
        val session = JsClipboardSyncSession.open(source("""
            __clipboardSyncs[0].onTick = async function() { return await __testWait(); };
        """.trimIndent()), declaration, emptySet(), "en", ensureCurrent = {}, installBindings = { js, _ ->
            engine = js
            js.hostAsyncFunction("__testWait") { entered.complete(Unit); activeResult.await() }
        })
        try {
            val active = async { session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) }
            withTimeout(2_000) { entered.await() }
            val queued = async(start = CoroutineStart.UNDISPATCHED) {
                session.dispatch(JsClipboardSyncSession.Callback.ON_LOCAL_ENTRY)
            }
            queued.cancelAndJoin()
            assertFalse(session.isClosed)
            activeResult.complete("finished")
            assertEquals(JsonPrimitive("finished"), withTimeout(2_000) { active.await() })
            assertFalse(engine.isClosed)
        } finally { activeResult.complete("release"); session.close() }
        assertTrue(engine.isClosed)
    }

    @Test fun throwingOrNeverSettlingOnStopStillDisposesTheNativeEngine() = runBlocking {
        for (body in listOf("throw new Error('stop failure');", "return new Promise(function() {});")) {
            val observed = openObserved("""__clipboardSyncs[0].onStop = function() { __testObserve("stop"); $body };""")
            withTimeout(3_000) { observed.session.close() }
            assertEquals(listOf("stop"), observed.events.toList())
            assertTrue(observed.js.isClosed)
        }
    }

    @Test fun closeFromACancelledOwnerStillDisposesTheEngine() = runBlocking {
        val observed = openObserved("""__clipboardSyncs[0].onStop = function() { __testObserve("stop"); };""")
        val owner = launch(start = CoroutineStart.UNDISPATCHED) {
            try { kotlinx.coroutines.awaitCancellation() } finally { observed.session.close() }
        }
        withTimeout(3_000) { owner.cancelAndJoin() }
        assertEquals(listOf("stop"), observed.events.toList())
        assertTrue(observed.js.isClosed)
    }

    @Test fun boundsUtf8PayloadWithoutPoisoningAValidSession() = runBlocking {
        val session = open()
        try {
            val result = runCatching { session.dispatch(JsClipboardSyncSession.Callback.ON_LOCAL_ENTRY,
                args("é".repeat(JsClipboardSyncSession.MAX_ARGUMENT_BYTES / 2))) }
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
            assertFalse(session.isClosed)
            assertEquals(JsonPrimitive("start"), session.dispatch(JsClipboardSyncSession.Callback.ON_TICK))
        } finally { session.close() }
    }

    @Test fun callbackErrorsCloseInsteadOfReusingPartiallyMutatedState() = runBlocking {
        val session = open("__clipboardSyncs[0].onTick = function() { throw new Error('failure'); };")
        assertTrue(runCatching { session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) }.isFailure)
        assertTrue(session.isClosed)
        session.close()
    }

    @Test fun neverSettlingPromisesReachTheWallTimeoutAndClose() = runBlocking {
        val session = open("__clipboardSyncs[0].onTick = function() { return new Promise(function() {}); };", timeout = 150)
        withTimeout(3_000) {
            assertTrue(runCatching { session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) }.isFailure)
        }
        assertTrue(session.isClosed)
        session.close()
    }

    @Test fun cancellationClosesThePendingInvocation() = runBlocking {
        val session = open("__clipboardSyncs[0].onTick = function() { return new Promise(function() {}); };")
        val callback = async { session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) }
        delay(50)
        callback.cancelAndJoin()
        assertTrue(session.isClosed)
        session.close()
    }

    @Test fun callbackQueueHasARejectingCapacityAndCloseDrainsWaiters() = runBlocking {
        val session = open("__clipboardSyncs[0].onTick = function() { return new Promise(function() {}); };")
        val callbacks = (1..JsClipboardSyncSession.MAX_OUTSTANDING_CALLBACKS).map {
            async(start = CoroutineStart.UNDISPATCHED) {
                runCatching { session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) }
            }
        }
        try {
            val overflow = runCatching { session.dispatch(JsClipboardSyncSession.Callback.ON_TICK) }
            assertTrue(overflow.exceptionOrNull().toString(), overflow.exceptionOrNull() is IllegalStateException)
            assertTrue(overflow.exceptionOrNull()?.message.orEmpty().contains("queue is full"))
        } finally {
            withTimeout(3_000) { session.close() }
            callbacks.forEach { runCatching { it.await() } }
        }
        assertTrue(session.isClosed)
    }

    @Test fun ordinaryDescribeSessionCannotDispatchSyncCallbacks() = runBlocking {
        val js = JsVoiceRuntime.create()
        try {
            JsVoiceStubNatives.install(js, "en")
            JsVoiceRuntime.initialize(js, JsVoicePrelude.SOURCE + 10.toChar() + source())
            val context = buildJsonObject {
                put("providerId", "default"); put("callback", "onStart"); put("args", JsonArray(emptyList()))
            }
            val outcome = JsVoiceInvoker.call({ js.evaluate<String>(it) }, "clipboardSync", context.toString(), 1_000)
            assertEquals("Clipboard sync session required", outcome.error)
        } finally { js.close() }
    }

    private data class ObservedSession(
        val session: JsClipboardSyncSession,
        val js: com.dokar.quickjs.QuickJs,
        val events: java.util.concurrent.CopyOnWriteArrayList<String>,
    )

    private suspend fun openObserved(
        extra: String, guard: () -> Unit = {}, onEvent: (String) -> Unit = {},
    ): ObservedSession {
        val events = java.util.concurrent.CopyOnWriteArrayList<String>()
        lateinit var engine: com.dokar.quickjs.QuickJs
        val session = JsClipboardSyncSession.open(source(extra), declaration, emptySet(), "en",
            ensureCurrent = guard, callbackTimeoutMs = 2_000, installBindings = { js, _ ->
                engine = js
                js.hostFunction("__testObserve") { arguments ->
                    val event = arguments[0].toString()
                    events += event
                    onEvent(event)
                    null
                }
            })
        return ObservedSession(session, engine, events)
    }

    private suspend fun open(
        extra: String = "", timeout: Long = 2_000, guard: () -> Unit = {},
    ) = JsClipboardSyncSession.open(source(extra), declaration, emptySet(), "en",
        ensureCurrent = guard, callbackTimeoutMs = timeout)

    private fun args(vararg values: String) = JsonArray(values.map(::JsonPrimitive))

    private val declaration = JsClipboardSyncMeta("default", "Sync fixture", setOf("background.task"), emptyList(),
        setOf("onStart", "onStop", "onLocalEntry", "onTick", "onRemoteDeleted"),
        inferredPermissions = setOf("background.task"))

    private fun source(extra: String = ""): String = """
        var order = [];
        foxy.plugin.register({id:"sync-fixture", name:"Sync fixture", version:"1", configure:function() {}});
        foxy.clipboardSync.register({
          id:"default", label:"Sync fixture", permissions:[], endpointSettings:[],
          onStart:function() { order.push("start"); },
          onLocalEntry:async function() {
            var value = Array.prototype.join.call(arguments, "|");
            await Promise.resolve(); order.push(value); return value;
          },
          onTick:function() { return order.join(","); },
          onRemoteDeleted:function(value) { return value; },
          onStop:function() { order.push("stop"); }
        });
        $extra
    """.trimIndent()
}
