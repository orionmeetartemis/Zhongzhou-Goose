/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.app.Application
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * App 会话的 foxy.lan / foxy.background / foxy.timing / foxy.crypto 桥。
 *
 * 为什么要有：这三个命名空间原先只存在于剪贴板同步会话里，附件的前台 App（KDE Connect 配对面板）
 * 声明了 network.lan 与 background.task 却拿不到任何实现。这里钉住三件事——权限决定能力表、
 * 宿主函数被真正调用、缺桥时插件看到的仍是 undefined 而不是半个对象。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class JsAppLanBridgeTest {
    private fun parse(value: String): JsonObject = Json.parseToJsonElement(value).jsonObject

    /**
     * 等一个异步宿主调用落地。
     *
     * quickjs-kt 的 evaluate 只等求值那一刻仍未落地的 Promise：`foxy.lan.identity()` 的 then 在微任务里
     * 才 resolve，直接 evaluate 拿回来的是 `Promise { <state>: "fulfilled" }` 文本。这里照 JsVoiceInvoker
     * 的做法反复求值把微任务队列推到底，直到哨兵被赋值。
     */
    private suspend fun settle(js: com.dokar.quickjs.QuickJs, sentinel: String, timeoutMs: Long = 10_000): String {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (System.nanoTime() < deadline) {
            val value = js.evaluate<String>("String($sentinel)")
            if (value != "null" && value != "undefined") return value
            kotlinx.coroutines.delay(4)
        }
        error("Timed out waiting for $sentinel")
    }

    /** 只装被断言的宿主函数，其余保持缺省，用来验证能力表跟着桥走。 */
    private fun installAppBridges(
        js: com.dokar.quickjs.QuickJs,
        onIdentity: suspend () -> String = { "" },
        onWake: () -> Boolean = { false },
        onHash: (String, String) -> String = { _, _ -> "" },
        onSendLine: suspend (String, String) -> Unit = { _, _ -> },
    ) {
        JsVoiceStubNatives.install(js, "en", JsHostSession.APP)
        js.hostAsyncFunction("__n_appLanIdentity") { onIdentity() }
        js.hostFunction("__n_appLanTakeEvents") { "[]" }
        js.hostFunction("__n_appLanClose") { null }
        js.hostAsyncFunction("__n_appLanSendLine") { args -> onSendLine(args[0].toString(), args[1].toString()) }
        js.hostFunction("__n_appBackgroundWake") { onWake() }
        js.hostFunction("__n_appCryptoHash") { args -> onHash(args[0].toString(), args[1].toString()) }
        js.hostFunction("__n_appSleep") { null }
    }

    @Test
    fun declaredLanAndBackgroundPermissionsAreAccepted() {
        // 附件的前台 App 声明就是这两个：导入阶段曾被白名单直接拒掉。
        assertTrue(JsPluginApp.PERMISSIONS.containsAll(setOf("network.lan", "background.task")))
        val meta = JsVoicePluginMeta.parse(
            """{"id":"demo","hosts":[],"apps":[{"id":"kde","label":"KDE","permissions":["network.lan","background.task"]}]}"""
        )
        assertEquals(setOf("network.lan", "background.task"), meta!!.apps.single().permissions)
        // 未登记的权限仍必须在导入阶段被拒，不能因为加了两个新名字就整体放宽。
        assertNull(JsVoicePluginMeta.parse(
            """{"id":"demo","hosts":[],"apps":[{"id":"bad","permissions":["root.everything"]}]}"""
        ))
    }

    @Test
    fun capabilitiesFollowTheInstalledBridges() = runBlocking {
        val withBridges = JsVoiceRuntime.create()
        try {
            installAppBridges(withBridges)
            JsVoiceRuntime.initialize(withBridges, JsVoicePrelude.SOURCE)
            val caps = parse(withBridges.evaluate("JSON.stringify(foxy.capabilities)"))
            assertEquals("true", caps["lan"]!!.jsonObject["identity"]!!.jsonPrimitive.content)
            assertEquals("true", caps["background"]!!.jsonObject["wake"]!!.jsonPrimitive.content)
            assertEquals("true", caps["timing"]!!.jsonObject["sleep"]!!.jsonPrimitive.content)
            assertEquals("true", caps["crypto"]!!.jsonObject["sha256"]!!.jsonPrimitive.content)
            assertEquals("true", caps["network"]!!.jsonObject["lanAllowed"]!!.jsonPrimitive.content)
        } finally { withBridges.close() }

        val without = JsVoiceRuntime.create()
        try {
            JsVoiceStubNatives.install(without, "en", JsHostSession.APP)
            JsVoiceRuntime.initialize(without, JsVoicePrelude.SOURCE)
            val caps = parse(without.evaluate("JSON.stringify(foxy.capabilities)"))
            assertEquals("null", caps["lan"]!!.toString())
            assertEquals("null", caps["background"]!!.toString())
            // timing 不跟着这三座桥走：JsVoiceStubNatives 总会注册 __n_appSleep（describe 里调用会抛错）。
            assertEquals("true", caps["timing"]!!.jsonObject["sleep"]!!.jsonPrimitive.content)
            assertEquals("false", caps["crypto"]!!.jsonObject["sha256"]!!.jsonPrimitive.content)
            assertEquals("undefined", without.evaluate("typeof foxy.lan"))
            assertEquals("undefined", without.evaluate("typeof foxy.background"))
            // timing 例外：stub 总会注册 __n_appSleep，所以它是 object 而不是 undefined。
            assertEquals("object", without.evaluate("typeof foxy.timing"))
        } finally { without.close() }
    }

    @Test
    fun describeSessionNeverAdvertisesAppOnlyBridges() = runBlocking {
        // describe 会走 App 分支，但当时一个 __n_app* 桥都没装：能力表必须为 false 而不是抛错。
        val js = JsVoiceRuntime.create()
        try {
            JsVoiceStubNatives.install(js, "en")
            JsVoiceRuntime.initialize(js, JsVoicePrelude.SOURCE)
            val caps = parse(js.evaluate("JSON.stringify(foxy.capabilities)"))
            assertEquals("null", caps["lan"]!!.toString())
            assertFalse(caps["crypto"]!!.jsonObject["sha256"]!!.jsonPrimitive.content.toBoolean())
            assertEquals("undefined", js.evaluate("typeof foxy.lan"))
        } finally { js.close() }
    }

    @Test
    fun lanCallsReachTheHostAndDecodeJsonReplies() = runBlocking {
        val js = JsVoiceRuntime.create()
        try {
            installAppBridges(js, onIdentity = { """{"id":"peer","fingerprint":"AA:BB"}""" })
            JsVoiceRuntime.initialize(js, JsVoicePrelude.SOURCE)
            js.evaluationTimeoutMillis = 10_000
            js.evaluate<Any?>(
                "globalThis.__lanIdentity = null; foxy.lan.identity().then(function (v) { globalThis.__lanIdentity = JSON.stringify(v); }); 0"
            )
            assertEquals("peer", parse(settle(js, "__lanIdentity"))["id"]!!.jsonPrimitive.content)
            assertEquals("function", js.evaluate("typeof foxy.lan.onEvents"))
            assertEquals("function", js.evaluate("typeof foxy.lan.dispatchPending"))
            // onEvents 存起来的处理器要能被 __invoke("lan") 调到。
            js.evaluate<Any?>("foxy.lan.onEvents(function (events) { globalThis.__lanSeen = events.length; }); 0")
            val reply = parse(js.evaluate(
                """(function () { var r = __run('lan', JSON.stringify({events:[{type:'line',id:'a-1'}]}));
                   return JSON.stringify({ error: (r.error === undefined || r.error === null) ? null : String(r.error),
                                           seen: (typeof __lanSeen === 'number') ? __lanSeen : -1 }); })()"""
            ))
            assertEquals("null", reply["error"]!!.toString())
            assertEquals("1", reply["seen"]!!.jsonPrimitive.content)
        } finally { js.close() }
    }

    @Test
    fun backgroundWakeAndHashForwardToTheHost() = runBlocking {
        val wakes = mutableListOf<Boolean>()
        val hashes = mutableListOf<Pair<String, String>>()
        val js = JsVoiceRuntime.create()
        try {
            installAppBridges(
                js,
                onWake = { wakes += true; true },
                onHash = { algorithm, text -> hashes += algorithm to text; "h" },
            )
            JsVoiceRuntime.initialize(js, JsVoicePrelude.SOURCE)
            assertEquals("true", js.evaluate("String(foxy.background.wake())"))
            assertEquals(listOf(true), wakes)
            assertEquals("h", js.evaluate("foxy.crypto.sha256('abc')"))
            assertEquals("h", js.evaluate("foxy.crypto.sha256Base64('abc')"))
            assertEquals(listOf("sha256" to "abc", "sha256Base64" to "abc"), hashes)
            // timing.now 走本地时钟，sleep 交给宿主（宿主自己限 0..10s）。
            assertEquals("number", js.evaluate("typeof foxy.timing.now()"))
        } finally { js.close() }
    }

    @Test
    fun hashHelperMatchesThePlatformVectors() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", JsClipboardSyncCrypto.sha256Hex("abc"))
        assertEquals("ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=", JsClipboardSyncCrypto.sha256Base64("abc"))
    }
}
