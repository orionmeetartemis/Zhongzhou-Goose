/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

/**
 * Foxy 947 official clipboard-sync.js from js插件/js插件/clipboard-sync.js.
 * The classpath fixture preserves the supplied source. Its canonical UTF-8/LF SHA-256 is pinned
 * below so the test also works with a Windows checkout that expands LF to CRLF.
 *
 * Import and describe evaluate declarations with JsVoiceStubNatives. These tests never start a
 * sync provider, open an App, invoke backend polling, or attempt an external connection.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class JsClipboardSyncFoxySampleTest {
    private val locale = "zh-CN"

    private fun sample(): String = requireNotNull(javaClass.getResourceAsStream(FIXTURE)) {
        "Missing classpath fixture $FIXTURE"
    }.use { it.readBytes().toString(Charsets.UTF_8).replace("\r\n", "\n") }

    private suspend fun inspect(
        script: String,
        target: JsVoiceProviders.Spec? = null,
    ): JsVoiceImportResult = JsVoiceImporter.inspect(
        script = script,
        locale = locale,
        builtInIds = JsVoiceProviders.builtInIds(),
        targetPluginId = target?.id,
        targetSpec = target,
    )

    private fun success(result: JsVoiceImportResult): JsVoiceImportResult.Success =
        result as? JsVoiceImportResult.Success ?: error("Expected import success, got $result")

    private fun assertFailure(
        reason: JsVoiceImportResult.Failure.Reason,
        result: JsVoiceImportResult,
    ): JsVoiceImportResult.Failure {
        val failure = result as? JsVoiceImportResult.Failure
            ?: error("Expected $reason, got $result")
        assertEquals(reason, failure.reason)
        return failure
    }

    private fun builtIn(id: String): JsVoiceProviders.Spec {
        assertTrue("Expected a current bundled provider $id", id in JsVoiceProviders.builtInIds())
        return requireNotNull(JsVoiceProviders.builtInSpecOf(id)).also {
            assertTrue(it.builtIn)
            assertFalse(it.hasVoice)
            assertTrue(it.apps.isNotEmpty())
        }
    }

    @Test
    fun fixtureMatchesTheOfficialFoxy947Source() {
        val bytes = sample().toByteArray(Charsets.UTF_8)
        assertEquals(70_677, bytes.size)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        assertEquals(OFFICIAL_SHA256, digest)
    }

    @Test
    fun officialSampleImportsAndDescribesAllTwentyProfiles() = runBlocking {
        val script = sample()
        val imported = success(inspect(script))
        assertEquals("foxy.clipboard.sync", imported.meta.id)
        assertEquals("js:foxy.clipboard.sync", imported.meta.providerId)
        assertEquals("1.0.0", imported.meta.version)
        assertNull(imported.meta.voiceAsr)
        assertTrue(imported.meta.hosts.isEmpty())
        assertFalse(imported.replacesExisting)

        val fields = JsVoiceScript.describe(script, locale)
        assertEquals(342, imported.fieldCount)
        assertEquals(imported.fieldCount, fields.size)
        assertEquals(fields.map { it.key }.toSet(), imported.meta.clipboardSyncSettings)
        assertEquals(20, fields.single { it.key == "profileEditor" }.options.size)
        for (slot in 1..20) {
            val prefix = "profile${slot}_"
            assertEquals(
                setOf("syncclipboard", "oneclip", "clipcascade", "kdeconnect"),
                fields.single { it.key == prefix + "backend" }.options.map { it.value }.toSet(),
            )
            assertTrue(fields.single { it.key == prefix + "password" }.isSecret)
            assertTrue(fields.any { it.key == prefix + "endpointClipCascade" })
        }
    }

    @Test
    fun officialSyncRegistrationInfersItsBackgroundRequestFromOnTick() = runBlocking {
        val imported = success(inspect(sample()))
        val sync = imported.meta.clipboardSync.single()
        assertEquals("default", sync.id)
        assertEquals(
            setOf("onStart", "onLocalEntry", "onTick", "onRemoteDeleted", "onStop"),
            sync.callbacks,
        )
        assertEquals(setOf("background.task"), sync.inferredPermissions)
        assertEquals(
            setOf("clipboard.read", "clipboard.write", "network.request", "network.lan", "media.read"),
            sync.permissions - sync.inferredPermissions,
        )
        assertTrue("background.task" in sync.permissions)
        val endpoints = (1..20).flatMap { slot ->
            listOf("endpoint", "endpointOneClip", "endpointClipCascade").map { "profile${slot}_$it" }
        }.toSet()
        assertEquals(60, sync.endpointSettings.size)
        assertEquals(endpoints, sync.endpointSettings.map { it.key }.toSet())
        assertTrue(endpoints.all { it in imported.meta.clipboardSyncSettings })
    }

    @Test
    fun officialConnectionCheckAppRetainsItsDeclaredPermissionsWithoutRunningIt() = runBlocking {
        val apps = success(inspect(sample())).meta.apps.associateBy { it.id }
        assertEquals(setOf("clipboard-sync-check", "clipboard-sync-kdeconnect"), apps.keys)
        assertEquals(
            setOf("clipboard.write", "network.request", "credentials.list"),
            apps.getValue("clipboard-sync-check").permissions,
        )
        assertEquals(
            setOf("network.lan", "background.task"),
            apps.getValue("clipboard-sync-kdeconnect").permissions,
        )
    }

    @Test
    fun realBundledBaiduTodayAndZdicSourcesCanReplaceTheirExactTargets() = runBlocking {
        for (id in BUNDLED_TOOL_IDS) {
            val target = builtIn(id)
            val imported = success(inspect(JsVoiceProviders.readScript(target), target))
            assertTrue(imported.replacesExisting)
            assertEquals(target.id, imported.meta.providerId)
            assertEquals(target.apps.map { it.id }.toSet(), imported.meta.apps.map { it.id }.toSet())
        }
    }

    @Test
    fun realBundledSourcesRequireTheirOwnExplicitReplacementTarget(): Unit = runBlocking {
        val targets = BUNDLED_TOOL_IDS.map(::builtIn)
        for ((index, target) in targets.withIndex()) {
            val script = JsVoiceProviders.readScript(target)
            assertFailure(JsVoiceImportResult.Failure.Reason.RESERVED_ID, inspect(script))
            assertFailure(
                JsVoiceImportResult.Failure.Reason.TARGET_MISMATCH,
                inspect(script, targets[(index + 1) % targets.size]),
            )
        }
        assertFailure(
            JsVoiceImportResult.Failure.Reason.TARGET_MISMATCH,
            inspect(sample(), targets.first()),
        )
    }

    @Test
    fun exactBundledTargetSpecStillProtectsItsOriginalAppEntrypoint() = runBlocking {
        for (id in BUNDLED_TOOL_IDS) {
            val target = builtIn(id)
            val script = "foxy.plugin.register({id:'${id.removePrefix("js:")}',features:[]," +
                "configure(ui){ui.text('fixture','Synthetic replacement','');}});"
            assertFailure(
                JsVoiceImportResult.Failure.Reason.INCOMPATIBLE_TARGET,
                inspect(script, target),
            )
        }
    }

    @Test
    fun embeddedAutoXRhinoXmlFixtureFailsToLoad(): Unit = runBlocking {
        // Synthetic AutoX/Rhino-only XML syntax. No external AutoX source is imported.
        val autoXFixture = """
            "ui";
            ui.layout(<vertical><text text="AutoX negative fixture" /></vertical>);
        """.trimIndent()
        assertFailure(JsVoiceImportResult.Failure.Reason.LOAD_FAILED, inspect(autoXFixture))
    }

    @Test
    fun sourceSizeBoundaryUsesUtf8BytesBeforeEvaluation() = runBlocking {
        // Build bounded synthetic source in memory. The official resource stays unchanged.
        val smallScript = "foxy.plugin.register({id:'size-boundary',features:[]," +
            "configure(ui){ui.text('value','边界','');}});\n//"
        val limit = JsVoicePluginMeta.MAX_SCRIPT_BYTES
        val atLimit = smallScript + "x".repeat(limit - smallScript.toByteArray(Charsets.UTF_8).size)
        assertEquals(limit, atLimit.toByteArray(Charsets.UTF_8).size)
        assertTrue(atLimit.length < limit)
        assertEquals("size-boundary", success(inspect(atLimit)).meta.id)
        val overLimit = assertFailure(
            JsVoiceImportResult.Failure.Reason.TOO_LARGE,
            inspect(atLimit + "x"),
        )
        assertEquals((limit + 1).toString(), overLimit.detail)
    }

    private companion object {
        const val FIXTURE = "/js/clipboard-sync.js"
        const val OFFICIAL_SHA256 = "070938ce0076cc97881d3a612c4d71c34538571141f3ac7ce10cefe4ac89492f"

        // Exact plugin IDs from the current bundled manifests and JsVoiceProviders catalog.
        val BUNDLED_TOOL_IDS = listOf("js:baidu-baike-foxy", "js:today-foxy", "js:zdic-foxy")
    }
}
