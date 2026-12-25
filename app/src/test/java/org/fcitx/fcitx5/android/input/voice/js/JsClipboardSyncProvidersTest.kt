/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.voice.VoiceInputProviderRegistry
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class JsClipboardSyncProvidersTest {
    private val touchedIds = linkedSetOf<String>()
    private var previousDirectBoot = false

    @Before fun setUp() {
        val application = FcitxApplication.getInstance()
        previousDirectBoot = application.isDirectBootMode
        ReflectionHelpers.setField(application, "isDirectBootMode", false)
    }

    @After fun cleanup() {
        val application = FcitxApplication.getInstance()
        ReflectionHelpers.setField(application, "isDirectBootMode", false)
        try {
            touchedIds.forEach { assertTrue(JsVoicePluginStore.delete(it)) }
            if (touchedIds.isNotEmpty()) JsVoiceProviders.reload()
        } finally {
            ReflectionHelpers.setField(application, "isDirectBootMode", previousDirectBoot)
        }
    }

    @Test fun directoryUsesOnlySyncDeclarationsWithoutRequiringVoiceOrApps() {
        val ordinary = spec("js:ordinary").copy(
            hasVoice = true, apps = listOf(JsPluginApp("tool", "Tool", emptySet())),
        )
        val sync = spec("js:sync-only", listOf(registration(), registration("secondary")))
        val entries = JsClipboardSyncProviders.all({ listOf(ordinary, sync) }, directBoot = false)
        assertEquals(listOf("js:sync-only/default", "js:sync-only/secondary"), entries.map { it.id })
        assertTrue(entries.all { !it.spec.hasVoice && it.spec.apps.isEmpty() })
        assertSame(sync, entries.first().spec)
    }

    @Test fun defaultEndpointSettingsAreAvailableToThePermissionCatalog() {
        val registration = JsClipboardSyncMeta(
            id = "default",
            label = "Default endpoint",
            permissions = setOf("network.request"),
            endpointSettings = listOf(JsClipboardSyncEndpointSetting("endpoint", buildJsonObject {
                put("key", "enabled")
                put("value", "true")
            })),
            callbacks = setOf("onStart", "onStop", "onTick"),
        )
        val metadata = meta("sync-defaults", listOf(registration), setOf("enabled", "endpoint")).copy(
            clipboardSyncDefaults = JsVoiceFields.syncDefaults(listOf(
                JsVoiceField("switch", "enabled", "", "", "true"),
                JsVoiceField("text", "endpoint", "", "", "wss://sync.example/socket"),
            )),
        )
        save(metadata, script = "throw new Error('catalog must not execute JavaScript');")
        JsVoiceProviders.reload()

        val candidate = JsClipboardSyncSelection.current.available().single {
            it.identity.pluginId == metadata.providerId
        }
        assertEquals(setOf("sync.example"), candidate.declaration.hosts)
    }

    @Test fun removingAndReimportingTheSameBytesRequiresSelectionAndConsentAgain() {
        val metadata = meta("sync-reimport", listOf(registration()))
        save(metadata)
        JsVoiceProviders.reload()
        val store = JsClipboardSyncSelection.current
        val identity = store.available().single { it.identity.pluginId == metadata.providerId }.identity
        assertTrue(store.select(identity))
        assertTrue(store.approve(requireNotNull(store.beginApproval(identity, setOf("clipboard.read")))))
        assertEquals(setOf("clipboard.read"), store.grants(identity)?.permissions)
        assertTrue(JsVoicePluginStore.delete(metadata.id))
        save(metadata)
        JsVoiceProviders.reload()
        assertNull(store.selected())
        assertEquals(emptySet<String>(), store.grants(identity)?.permissions)
    }

    @Test fun stableIdsContainBothPluginAndRegistrationAndIgnoreDisplayMetadata() {
        val first = spec("js:first", listOf(registration(label = "Same label")))
        val second = spec("js:second", listOf(registration(label = "Same label")))
        val entries = JsClipboardSyncProviders.all({ listOf(first, second) }, directBoot = false)
        assertEquals(listOf("js:first/default", "js:second/default"), entries.map { it.id })
        assertEquals("js:first/default", JsClipboardSyncProviders.idOf("js:first", "default"))
        val renamed = first.copy(label = "Renamed", version = "2", originName = "new.js",
            source = JsVoiceProviders.Source.Asset("not-read.js"),
            clipboardSync = listOf(registration(label = "Renamed registration")))
        assertEquals(entries.first().id,
            JsClipboardSyncProviders.all({ listOf(renamed) }, directBoot = false).single().id)
        assertEquals("default", entries.first().registrationId)
        assertEquals("js:first", entries.first().pluginId)
    }

    @Test fun eachResolutionUsesTheCurrentSourceAndNeverKeepsRemovedRegistrations() {
        val original = spec("js:changing", listOf(registration(), registration("removed")))
        var current = listOf(original)
        val supplier = { current }
        fun resolve(id: String) = JsClipboardSyncProviders.resolve(id, true, false, supplier)
        assertSame(original, resolve("js:changing/default")!!.spec)
        val replacement = original.copy(hosts = setOf("new.example"), version = "2",
            source = JsVoiceProviders.Source.Asset("new-not-read.js"),
            clipboardSync = listOf(registration(label = "New declaration")),
            clipboardSyncSettings = setOf("newSetting"))
        current = listOf(replacement)
        val resolved = resolve("js:changing/default")!!
        assertSame(replacement, resolved.spec)
        assertEquals("New declaration", resolved.registration.label)
        assertEquals(setOf("newSetting"), resolved.declaredSettings)
        assertNull(resolve("js:changing/removed"))
        current = emptyList()
        assertNull(resolve("js:changing/default"))
        current = listOf(original)
        assertSame(original, resolve("js:changing/default")!!.spec)
    }

    @Test fun duplicatePluginIdentityCannotSelectAnArbitrarySource() {
        val first = spec("js:duplicate", listOf(registration()))
        val second = first.copy(source = JsVoiceProviders.Source.Asset("other-not-read.js"))
        val unrelated = spec("js:unrelated", listOf(registration()))
        val supplier = { listOf(first, second, unrelated) }
        assertNull(JsClipboardSyncProviders.resolve("js:duplicate/default", true, false, supplier))
        assertEquals(listOf("js:unrelated/default"),
            JsClipboardSyncProviders.all(supplier, directBoot = false).map { it.id })
    }

    @Test fun duplicateRegistrationIdentityFailsClosedWithoutHidingOtherUniqueEntries() {
        val plugin = spec("js:duplicate", listOf(registration(), registration(), registration("unique")))
        val supplier = { listOf(plugin) }
        assertNull(JsClipboardSyncProviders.resolve("js:duplicate/default", true, false, supplier))
        assertEquals(listOf("js:duplicate/unique"),
            JsClipboardSyncProviders.all(supplier, directBoot = false).map { it.id })
    }

    @Test fun disabledAndMalformedSelectionsRejectBeforeLoadingAnyPluginMetadata() {
        val mustNotLoad: () -> List<JsVoiceProviders.Spec> = { error("Must not load the catalog") }
        assertNull(JsClipboardSyncProviders.resolve("js:example/default", false, false, mustNotLoad))
        for (selection in listOf("", "default", "js:example", "example/default",
            "js:example/", "js:example/default/extra", " js:example/default",
            "js:example/default ", "js:example/../default", "js:bad:id/default")) {
            assertNull(selection, JsClipboardSyncProviders.resolve(selection, true, false, mustNotLoad))
        }
    }

    @Test fun directBootRejectsBeforeLoadingCredentialProtectedMetadata() {
        val mustNotLoad: () -> List<JsVoiceProviders.Spec> = { error("Protected storage was accessed") }
        assertTrue(JsClipboardSyncProviders.all(mustNotLoad, directBoot = true).isEmpty())
        assertNull(JsClipboardSyncProviders.resolve("js:example/default", true, true, mustNotLoad))
    }

    @Test fun unknownPluginOrRegistrationNeverFallsBackToTheOnlyAvailableEntry() {
        val supplier = { listOf(spec("js:example", listOf(registration()))) }
        for (selection in listOf("js:missing/default", "js:example/missing")) {
            assertNull(JsClipboardSyncProviders.resolve(selection, true, false, supplier))
        }
        assertNotNull(JsClipboardSyncProviders.resolve("js:example/default", true, false, supplier))
    }

    @Test fun invalidIdentityComponentsCannotCreateAnAmbiguousSavedSelection() {
        for (pluginId in listOf("example", "js:", "js:example/other", "js:bad:id")) {
            assertThrows(IllegalArgumentException::class.java) {
                JsClipboardSyncProviders.idOf(pluginId, "default")
            }
        }
        for (registrationId in listOf("", "bad/id", "bad:id", " default")) {
            assertThrows(IllegalArgumentException::class.java) {
                JsClipboardSyncProviders.idOf("js:example", registrationId)
            }
        }
        val invalid = spec("invalid", listOf(registration()))
        val invalidRegistration = spec("js:valid", listOf(registration("bad/id")))
        assertTrue(JsClipboardSyncProviders.all({ listOf(invalid, invalidRegistration) }, false).isEmpty())
    }

    @Test fun importedSpecsCarryPersistedSyncMetadataWithoutEvaluatingTheScript() {
        val rawId = "clipboard-catalog-imported"
        val declaration = registration(endpoint = true)
        val metadata = meta(rawId, listOf(declaration), setOf("mode", "endpoint"))
        save(metadata)
        JsVoiceProviders.reload()
        val spec = requireNotNull(JsVoiceProviders.specOf(metadata.providerId))
        assertEquals(listOf(declaration), spec.clipboardSync)
        assertEquals(metadata.clipboardSyncSettings, spec.clipboardSyncSettings)
        assertFalse(spec.hasVoice)
        assertTrue(spec.apps.isEmpty())
        assertNull(VoiceInputProviderRegistry.get(metadata.providerId))
        val entry = requireNotNull(JsClipboardSyncProviders.resolve("${metadata.providerId}/default"))
        assertSame(spec, entry.spec)
        assertEquals(declaration, entry.registration)
        assertEquals(metadata.clipboardSyncSettings, entry.declaredSettings)
        assertTrue(entry.spec.source is JsVoiceProviders.Source.Imported)
        assertNull(JsClipboardSyncProviders.resolve(entry.id, enabled = false))
    }

    @Test fun importedSourceReplacementUpdatesMetadataAndDropsOldRegistrations() {
        val rawId = "clipboard-catalog-replacement"
        val first = meta(rawId, listOf(registration(), registration("removed")))
        save(first)
        JsVoiceProviders.reload()
        val key = "${first.providerId}/default"
        val old = requireNotNull(JsClipboardSyncProviders.resolve(key))
        assertNotNull(JsClipboardSyncProviders.resolve("${first.providerId}/removed"))
        val changed = first.copy(version = "2", hosts = listOf("new.example"),
            clipboardSync = listOf(registration(label = "Replacement", endpoint = true)),
            clipboardSyncSettings = setOf("mode", "endpoint"))
        save(changed, script = "throw new Error('replacement must not execute');")
        JsVoiceProviders.reload()
        val current = requireNotNull(JsClipboardSyncProviders.resolve(key))
        assertEquals(key, current.id)
        assertEquals("Replacement", current.registration.label)
        assertEquals(setOf("new.example"), current.spec.hosts)
        assertEquals(changed.clipboardSyncSettings, current.declaredSettings)
        assertNotEquals((old.spec.source as JsVoiceProviders.Source.Imported).file,
            (current.spec.source as JsVoiceProviders.Source.Imported).file)
        assertNull(JsClipboardSyncProviders.resolve("${first.providerId}/removed"))
    }

    @Test fun inactiveBuiltInImportCannotExposeSyncUntilExplicitlyEnabledAndRestoreHidesIt() {
        val rawId = "llm-assistant"
        val bundled = requireNotNull(JsVoiceProviders.builtInSpecOf("js:$rawId"))
        val metadata = meta(rawId, listOf(registration())).copy(apps = bundled.apps)
        val key = "${metadata.providerId}/default"
        save(metadata)
        JsVoiceProviders.reload()
        assertTrue(JsVoiceProviders.specOf(metadata.providerId)!!.builtIn)
        assertNull(JsClipboardSyncProviders.resolve(key))
        save(metadata, overridesBuiltIn = true)
        JsVoiceProviders.reload()
        val activeOverride = requireNotNull(JsClipboardSyncProviders.resolve(key))
        assertFalse(activeOverride.spec.builtIn)
        assertTrue(activeOverride.spec.overridesBuiltIn)
        assertEquals(bundled.apps, activeOverride.spec.apps)
        assertEquals(bundled.hasVoice, activeOverride.spec.hasVoice)
        assertTrue(JsVoicePluginStore.restoreBuiltIn(rawId))
        JsVoiceProviders.reload()
        assertNull(JsClipboardSyncProviders.resolve(key))
        assertTrue(JsVoiceProviders.specOf(metadata.providerId)!!.builtIn)
        assertEquals(metadata.clipboardSync, JsVoicePluginStore.recordOf(rawId)!!.meta.clipboardSync)
        assertTrue(JsVoicePluginStore.delete(rawId))
        JsVoiceProviders.reload()
        assertNull(JsClipboardSyncProviders.resolve(key))
        assertTrue(JsVoiceProviders.specOf(metadata.providerId)!!.builtIn)
    }

    @Test fun removalMakesAnImportedStableSelectionUnavailable() {
        val rawId = "clipboard-catalog-removed"
        val metadata = meta(rawId, listOf(registration()))
        save(metadata)
        JsVoiceProviders.reload()
        val key = "${metadata.providerId}/default"
        assertNotNull(JsClipboardSyncProviders.resolve(key))
        assertTrue(JsVoicePluginStore.delete(rawId))
        JsVoiceProviders.reload()
        assertNull(JsClipboardSyncProviders.resolve(key))
        assertNull(JsVoiceProviders.specOf(metadata.providerId))
    }

    @Test fun productionDirectBootHidesPreviouslyCachedSyncSources() {
        val metadata = meta("clipboard-catalog-direct-boot", listOf(registration()))
        save(metadata)
        JsVoiceProviders.reload()
        val key = "${metadata.providerId}/default"
        assertNotNull(JsClipboardSyncProviders.resolve(key))
        ReflectionHelpers.setField(FcitxApplication.getInstance(), "isDirectBootMode", true)
        assertTrue(JsClipboardSyncProviders.all().isEmpty())
        assertNull(JsClipboardSyncProviders.resolve(key))
    }

    @Test fun bundledSidecarDecodingPreservesCurrentAppAndVoiceMetadata() {
        val appSpecs = JsVoiceProviders.builtInIds().mapNotNull(JsVoiceProviders::builtInSpecOf)
            .filter { (it.source as? JsVoiceProviders.Source.Asset)?.path?.startsWith("bundled/js-apps/") == true }
        assertTrue(appSpecs.isNotEmpty())
        for (spec in appSpecs) {
            val path = (spec.source as JsVoiceProviders.Source.Asset).path.removeSuffix(".js") + ".json"
            val json = appContext.assets.open(path).bufferedReader().use { it.readText() }
            val legacy = requireNotNull(JsVoicePluginMeta.parse(json))
            val saved = requireNotNull(JsVoicePluginRecord.decode(json)).meta
            assertEquals(legacy.copy(clipboardSync = saved.clipboardSync,
                clipboardSyncSettings = saved.clipboardSyncSettings), saved)
            assertEquals(saved.apps.map { it.id }, spec.apps.map { it.id })
            assertEquals(saved.voiceAsr != null, spec.hasVoice)
        }
        for (id in listOf(JsVoiceProviders.QWEN_ASR_ID, JsVoiceProviders.DOUBAO_ASR_ID, JsVoiceProviders.TENCENT_ASR_ID)) {
            val voice = requireNotNull(JsVoiceProviders.builtInSpecOf(id))
            assertTrue(voice.hasVoice)
            assertTrue(voice.clipboardSync.isEmpty())
        }
    }

    private fun registration(
        id: String = "default",
        label: String = "Clipboard",
        endpoint: Boolean = false,
    ) = JsClipboardSyncMeta(
        id = id, label = label,
        permissions = setOf("clipboard.read", "clipboard.write", "network.request"),
        endpointSettings = if (endpoint) listOf(JsClipboardSyncEndpointSetting("endpoint",
            buildJsonObject { put("key", "mode"); put("value", "remote") })) else emptyList(),
        callbacks = setOf("onStart", "onStop"),
    )

    private fun spec(id: String, registrations: List<JsClipboardSyncMeta> = emptyList()) = JsVoiceProviders.Spec(
        id = id, label = "Plugin", version = "1", hosts = emptySet(), sampleRate = 16000,
        source = JsVoiceProviders.Source.Imported(object : File("must-not-read-script.js") {
            override fun isFile(): Boolean = error("Catalog must not inspect script source")
        }),
        builtIn = false, originName = "fixture.js", hasVoice = false, clipboardSync = registrations,
    )

    private fun meta(id: String, registrations: List<JsClipboardSyncMeta>, settings: Set<String> = emptySet()) =
        JsVoicePluginMeta(id = id, name = "Sync fixture", version = "1", hosts = emptyList(),
            rejectedHosts = emptyList(), features = emptyList(), clipboardSync = registrations,
            clipboardSyncSettings = settings)

    private fun save(
        metadata: JsVoicePluginMeta,
        script: String = "throw new Error('catalog must not execute JavaScript');",
        overridesBuiltIn: Boolean = false,
    ) {
        touchedIds += metadata.id
        assertTrue(JsVoicePluginStore.save(JsVoicePluginRecord(metadata, "${metadata.id}.js", 1L,
            overridesBuiltIn = overridesBuiltIn), script))
    }
}
