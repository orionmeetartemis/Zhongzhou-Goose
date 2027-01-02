/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core.engine

import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.fcitx.directrime.Native
import org.fcitx.directrime.ProfileArchive
import org.fcitx.fcitx5.android.core.data.DataManager
import org.fcitx.fcitx5.android.daemon.FcitxDaemon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class RimeEngineVariantDeviceTest {
    @Test fun importedEnginePassesDisposableProbeAndRunsThroughDirectBridge(): Unit = runBlocking {
        withImportedEngine { root ->
            DataManager.sync()
            val user = File(root, "user").apply { check(mkdir()) }
            Native.start(File(DataManager.dataDir, "usr/share/rime-data").absolutePath,
                user.absolutePath, "device-test", fullCheck = true)
        }
    }

    @Test fun externalEvoSupportsSettingsAuxiliaryAndSpelling(): Unit = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assertEquals("Run the external EVO test in its own instrumentation process",
            RimeEngineVariantDeviceTest::class.java.name + "#externalEvoSupportsSettingsAuxiliaryAndSpelling",
            arguments.getString("class"))
        assertNull("An IME client already owns Native", FcitxDaemon.getFirstConnectionOrNull())
        val digest = requireNotNull(arguments.getString("engineSha256"))
        require(digest.matches(Regex("[0-9A-Fa-f]{64}"))) { "Pass -e engineSha256 <SHA-256>" }
        withImportedEngine(digest.lowercase()) { root ->
            val shared = File(root, "shared").apply { check(mkdir()) }
            val user = File(root, "user").apply { check(mkdir()) }
            writeEvoProfile(user)
            Native.start(shared.absolutePath, user.absolutePath, "external-evo", fullCheck = true)
            assertEquals(setOf("direct_smoke", "ordered_tabs"), Native.schemas().toSet())
            val generation = System.nanoTime().coerceAtLeast(1L)
            val initial = Native.beginInput(generation, "external-evo", noLearning = false)
            try {
                assertTrue(initial.gateMessage, initial.ready)
                assertEquals("direct_smoke", initial.schema)
                assertTrue(Native.nativeSettingsAvailable())
                assertEquals("6", selectedPageSize())
                assertTrue(Native.selectRuntimeSetting("direct_smoke", "page_size", arrayOf("3")))
                assertEquals("3", selectedPageSize())

                Native.key(generation, 'n'.code, 0, false)
                val panel = Native.key(generation, 'i'.code, 0, false)
                assertEquals("你", panel.candidates.first())
                assertNotEquals(0L, panel.panelRevision)
                val entries = requireNotNull(panel.auxiliaryCandidates).asList().chunked(3)
                assertEquals(listOf("你好呀", "你好吗"), entries.map { it[1] })
                val selected = Native.action(generation, panel.revision, 19, 1, "")
                assertTrue(selected.handled)
                assertEquals("你好吗", selected.commit)
                assertNull(selected.auxiliaryCandidates)

                var state = Native.action(generation, selected.revision, 3, 0, "ordered_tabs")
                assertEquals("ordered_tabs", state.schema)
                for (key in "986") state = Native.key(generation, key.code, 0, false)
                assertEquals(setOf("xun", "yun", "zun", "zuo"), state.tabs.toSet())
                assertEquals("986", Native.rawInput(generation, state.revision)?.text)
                val index = state.tabs.indexOf("zuo")
                val choice = Native.action(generation, state.revision, 4, index, "")
                assertTrue(choice.handled)
                assertEquals("", choice.commit)
                assertEquals("zuo'", Native.rawInput(generation, choice.revision)?.text)
                assertEquals(setOf("做", "左"), choice.candidates.toSet())
            } finally {
                Native.end(generation)
            }
        }
    }

    private fun selectedPageSize(): String {
        val row = Native.runtimeSettings("direct_smoke").single { it.first() == "page_size" }
        // Four group fields, then (value, label, selected) triples.
        return row.drop(4).chunked(3).single { it[2] == "1" }.first()
    }

    private fun writeEvoProfile(user: File) {
        val syncPath = File(user, "sync").absolutePath.replace("'", "''")
        File(user, "installation.yaml").writeText("installation_id: external_evo\nsync_dir: '$syncPath'\n")
        File(user, "default.yaml").writeText("""
            config_version: '1.0'
            schema_list:
              - schema: direct_smoke
              - schema: ordered_tabs
        """.trimIndent() + "\n")
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        assets.open("smoke/direct_smoke.dict.yaml").use { input ->
            File(user, "direct_smoke.dict.yaml").outputStream().use { input.copyTo(it) }
        }
        val smoke = assets.open("smoke/direct_smoke.schema.yaml").bufferedReader().use { it.readLines() }
            .joinToString("\n").replace("engine:\n", "engine:\n  filters: [rewriter@shortcuts]\n")
        // The bundled smoke schema ends in build:, where the rewrite table also belongs.
        File(user, "direct_smoke.schema.yaml").writeText(smoke.trimEnd() + "\n" + """
              ${'$'}shortcuts:
                type: rewrite
                files: [data/shortcuts.txt]
            shortcuts:
              data: ${'$'}shortcuts
              mode: lookup
              option: true
              match_source: input
              output: aux_menu
              candidate_type: shortcut
            menu:
              page_size: ${'$'}{page_size}
            runtime_settings:
              page_size:
                label: 候选数量
                mode: single
                default: '6'
                values:
                  - {value: '6', label: '6 个'}
                  - {value: '3', label: '3 个'}
        """.trimIndent() + "\n")
        check(File(user, "data").mkdir())
        File(user, "data/shortcuts.txt").writeText("ni\t你好呀\nni\t你好吗\n")
        File(user, "ordered_tabs.schema.yaml").writeText("""
            schema:
              schema_id: ordered_tabs
              name: Nine-key spelling test
              version: '1.0'
            engine:
              processors: [speller]
              segmentors: [abc_segmentor]
              translators: [script_translator]
            speller:
              alphabet: 'abcdefghijklmnopqrstuvwxyz23456789'
              delimiter: " '"
            translator:
              dictionary: ${'$'}ordered_tabs
              prism: ${'$'}choices
              user_dict_mode: off
              enable_completion: false
            build:
              ${'$'}ordered_tabs:
                type: dictionary
                prism:
                  ${'$'}choices:
                    - derive/^(.*)$/\U${'$'}1/
                    - xlit/ABCDEFGHIJKLMNOPQRSTUVWXYZ/22233344455566677778889999/
            menu:
              page_size: 20
        """.trimIndent() + "\n")
        File(user, "ordered_tabs.dict.yaml").writeText(
            "---\nname: ordered_tabs\nversion: '1.0'\nsort: by_weight\n...\n" +
                "巡\txun\t100\n云\tyun\t100\n尊\tzun\t100\n做\tzuo\t100\n左\tzuo\t90\n"
        )
    }

    private suspend fun withImportedEngine(expectedSha256: String? = null, verify: (File) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val source = InstrumentationRegistry.getArguments().getString("enginePath")
            ?: error("Pass -e enginePath /data/local/tmp/<file>.so")
        require(source.matches(Regex("/data/local/tmp/[A-Za-z0-9._-]+\\.so")))
        val root = File(context.cacheDir, "device-imported-engine-${System.nanoTime()}")
        val repositoryRoot = File(root, "repository")
        val executionRoot = File(context.codeCacheDir, "device-imported-exec-${System.nanoTime()}")
        val engine = File(root, "device-rime-engine.so")
        check(root.mkdir())
        var executionOwned = false
        var configured = false
        try {
            check(executionRoot.mkdir())
            executionOwned = true
            instrumentation.uiAutomation.executeShellCommand("cat $source").use { descriptor ->
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                    FileOutputStream(engine).use { output -> input.copyTo(output); output.fd.sync() }
                }
            }
            val staticInfo = RimeEngineElf.inspect(engine)
            if (expectedSha256 != null) assertEquals("Imported engine SHA-256", expectedSha256, staticInfo.sha256)
            val runtime = RimeEngineProbeService.probe(context, engine, staticInfo)
            assertTrue(runtime.apiDataSize > 0)
            assertTrue(runtime.librimeVersion.isNotBlank())
            assertTrue("探测未运行在 Android 隔离 UID", "isolated-uid" in runtime.capabilities)
            assertTrue("探测未使用 sealed memfd", "sealed-memfd" in runtime.capabilities)

            val repository = RimeEngineRepository(repositoryRoot, executionRoot)
            val record = repository.installImported(engine, "Device imported engine", staticInfo,
                runtime, "device-profile")
            val selection = RimeEngineSelection(RimeEngineKind.IMPORTED, record.id)
            repository.select(selection, "rime")
            repository.beginActivation()
            var resolved = repository.resolveActive(emptyList()) as ResolvedRimeEngine.External
            assertNotEquals(engine.canonicalPath, File(resolved.filePath).canonicalPath)
            assertEquals(staticInfo.sha256, RimeEngineElf.sha256(File(resolved.filePath)))
            // A damaged code-cache copy is never trusted; it is republished from the immutable
            // managed payload before native loading.
            assertTrue(File(resolved.filePath).setWritable(true))
            File(resolved.filePath).writeBytes(byteArrayOf(0, 1, 2, 3))
            resolved = repository.resolveActive(emptyList()) as ResolvedRimeEngine.External
            assertEquals(staticInfo.sha256, RimeEngineElf.sha256(File(resolved.filePath)))
            if (expectedSha256 != null) {
                assertTrue("The imported library must belong to the EVO family", resolved.evoFamily)
                assertNull("An IME client connected during the probe", FcitxDaemon.getFirstConnectionOrNull())
            }

            // From activation through teardown, all Native calls stay on one thread.
            ParcelFileDescriptor.open(File(resolved.filePath), ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                val actual = Native.configureExternal(descriptor.fd, resolved.entrySymbol, resolved.payloadSha256)
                configured = true
                assertEquals(runtime.librimeVersion, actual[0])
                if (expectedSha256 != null) {
                    assertTrue(RimeEngineFamily.EVO_CAPABILITY in actual[2].split(','))
                }
            }
            verify(root)
        } finally {
            if (configured) {
                Native.stop()
                Native.selectBuiltin()
            }
            if (executionOwned) assertTrue(executionRoot.deleteRecursively())
            assertTrue(root.deleteRecursively())
        }
    }

    @Test fun installedProviderIsDiscoveredProbedAndRunsThroughDirectBridge(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val packageName = InstrumentationRegistry.getArguments().getString("providerPackage")
            ?: "org.rime.plugin.sandyyur.librime_evo"
        val profileSource = InstrumentationRegistry.getArguments().getString("profilePath")
            ?: error("Pass -e profilePath /data/local/tmp/<profile>.zip")
        require(profileSource.matches(Regex("/data/local/tmp/[A-Za-z0-9._-]+\\.zip")))
        val candidate = RimeEnginePlugins.discover(context)
            .singleOrNull { it.packageName == packageName }
            ?: error("Provider was not discovered: $packageName")
        assertEquals(1, candidate.apiVersion)
        assertEquals(1, candidate.rimeApiAbi)
        assertTrue(candidate.certificateSha256.isNotBlank())
        assertTrue(candidate.staticInfo.sha256.isNotBlank())

        val engine = File(candidate.libraryPath)
        val runtime = RimeEngineProbeService.probe(context, engine, candidate.staticInfo)
        assertTrue(runtime.apiDataSize > 0)
        assertTrue(runtime.librimeVersion.isNotBlank())
        assertTrue("探测未运行在 Android 隔离 UID", "isolated-uid" in runtime.capabilities)
        assertTrue("探测未使用 sealed memfd", "sealed-memfd" in runtime.capabilities)
        val verified = RimeEnginePlugins.requireCurrent(context, candidate)
        val repositoryRoot = File(context.cacheDir, "device-provider-engine-${System.nanoTime()}")
        val executionRoot = File(context.codeCacheDir, "device-provider-exec-${System.nanoTime()}")
        var user: File? = null
        var started = false
        try {
            val repository = RimeEngineRepository(repositoryRoot, executionRoot)
            val authorization = PluginRimeEngineAuthorization(
                packageName = verified.packageName,
                displayName = verified.displayName,
                providerId = verified.providerId,
                certificateSha256 = verified.certificateSha256,
                payloadSha256 = verified.staticInfo.sha256,
                soname = verified.soname,
                staticInfo = verified.staticInfo,
                runtimeInfo = runtime,
                profile = "device-provider-profile",
                authorizedAt = System.currentTimeMillis()
            )
            repository.authorizePlugin(authorization)
            val selection = RimeEngineSelection(RimeEngineKind.PLUGIN, verified.packageName)
            repository.select(selection, "rime")
            repository.beginActivation()
            val resolved = repository.resolveActive(listOf(verified)) as ResolvedRimeEngine.External
            assertNotEquals(engine.canonicalPath, File(resolved.filePath).canonicalPath)
            assertTrue(File(resolved.filePath).canonicalPath.startsWith(executionRoot.canonicalPath + File.separator))
            assertEquals(verified.staticInfo.sha256, RimeEngineElf.sha256(File(resolved.filePath)))

            DataManager.sync()
            val profile = File(context.cacheDir, "provider-rime-profile-${System.nanoTime()}")
            user = profile
            instrumentation.uiAutomation.executeShellCommand("cat $profileSource").use { descriptor ->
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                    ProfileArchive.extract(input, profile)
                }
            }
            ParcelFileDescriptor.open(File(resolved.filePath), ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                val configured = Native.configureExternal(descriptor.fd,
                    resolved.entrySymbol, resolved.payloadSha256)
                assertEquals(runtime.librimeVersion, configured[0])
            }
            Native.start(File(DataManager.dataDir, "usr/share/rime-data").absolutePath,
                profile.absolutePath, "provider-device-test", fullCheck = true)
            started = true
            assertTrue("万象 EVO 方案没有部署成功", "wanxiang" in Native.schemas())
            val generation = System.nanoTime()
            var snapshot = Native.beginInput(generation, "provider-wanxiang-evo-test", noLearning = true)
            assertTrue("万象 EVO 会话不可用：${snapshot.gateMessage}", snapshot.ready)
            assertEquals("wanxiang", snapshot.schema)
            "ni".forEach { snapshot = Native.key(generation, it.code, 0, release = false) }
            assertTrue("输入 ni 后没有候选", snapshot.candidates.isNotEmpty())
            val firstCandidate = snapshot.candidates.first()
            var selected = Native.action(generation, snapshot.revision, 1, 0, "")
            if (selected.commit.isEmpty()) {
                selected = Native.action(generation, selected.revision, 10, 0, "")
            }
            assertTrue("首选候选没有上屏：$firstCandidate", selected.commit.isNotEmpty())
            Native.end(generation)
            assertThrows("运行中的引擎不能被另一槽位替换", IllegalStateException::class.java) {
                Native.selectBuiltin()
            }

            // Stop/finalize destroys the external session before selecting the retained built-in
            // slot. Neither direction may require killing the Android process.
            Native.stop()
            started = false
            Native.selectBuiltin()
            Native.start(File(DataManager.dataDir, "usr/share/rime-data").absolutePath,
                profile.absolutePath, "provider-builtin-switch-test", fullCheck = false)
            started = true
            Native.stop()
            started = false

            // The authorized DSO and its Engine slot remain reusable after the built-in round
            // trip, so setup stays process-once while initialize/finalize remain per activation.
            ParcelFileDescriptor.open(File(resolved.filePath), ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                val configured = Native.configureExternal(descriptor.fd,
                    resolved.entrySymbol, resolved.payloadSha256)
                assertEquals(runtime.librimeVersion, configured[0])
            }
            Native.start(File(DataManager.dataDir, "usr/share/rime-data").absolutePath,
                profile.absolutePath, "provider-device-restart-test", fullCheck = false)
            started = true
            val restartedGeneration = System.nanoTime()
            val restarted = Native.beginInput(restartedGeneration,
                "provider-wanxiang-evo-restart", noLearning = true)
            assertTrue("外部引擎进程内重启后会话不可用：${restarted.gateMessage}", restarted.ready)
            assertEquals("wanxiang", restarted.schema)
            Native.end(restartedGeneration)
        } finally {
            if (started) Native.stop()
            user?.deleteRecursively()
            repositoryRoot.deleteRecursively()
            executionRoot.deleteRecursively()
        }
    }
}
