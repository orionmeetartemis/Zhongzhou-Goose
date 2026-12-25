/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.data.RimeInstallPolicy
import org.fcitx.fcitx5.android.data.RimeProfileUpdateInstaller
import org.fcitx.fcitx5.android.data.RimeSchemeTask
import org.fcitx.fcitx5.android.data.WanxiangAdvancedFiles
import org.fcitx.fcitx5.android.ui.main.rimeupdate.RimeSchemeRequest
import org.fcitx.fcitx5.android.ui.main.rimeupdate.RimeSchemeUpdates
import org.fcitx.fcitx5.android.ui.main.wanxiang.WanxiangSelection
import org.fcitx.fcitx5.android.ui.main.wanxiang.WanxiangTarget
import org.fcitx.fcitx5.android.ui.main.wanxiang.WanxiangUpdates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class DirectRimeMaintenanceFilesTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun context(): Context {
        val files = temporary.newFolder("files")
        val external = temporary.newFolder("external")
        val noBackup = temporary.newFolder("no-backup")
        return object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir() = files
            override fun getExternalFilesDir(type: String?) = external
            override fun getNoBackupFilesDir() = noBackup
        }
    }

    private fun request(id: UUID) = RawConfig(arrayOf(RawConfig("RequestId", id.toString())))

    private fun settingsJob(
        context: Context,
        config: DirectRimeConfig,
        id: UUID,
        payloadText: String? = "schema_list:\n  - schema: wanxiang\n",
    ) {
        val job = File(context.noBackupFilesDir, "wanxiang-settings/$id").apply { mkdirs() }
        val original = File(config.user, "default.yaml").apply { writeText("menu: {page_size: 5}\n") }
        val expected = mapOf("default.yaml" to WanxiangAdvancedFiles.hash(original))
        File(job, "plan.json").writeText(Json.encodeToString(
            WanxiangAdvancedFiles.Plan(config.current, config.user.canonicalPath, expected),
        ))
        payloadText?.let { text ->
            File(job, "payload/default.yaml").apply { parentFile!!.mkdirs(); writeText(text) }
        } ?: File(job, "payload").mkdirs()
    }

    private fun customJob(context: Context, config: DirectRimeConfig, id: UUID, withFile: Boolean) {
        val job = RimeSchemeUpdates.directory(context, id).apply { mkdirs() }
        val task = RimeSchemeTask(name = "fixture", source = "/scheme.zip", fileName = "scheme.zip")
        File(job, "request.json").writeText(Json.encodeToString(
            RimeSchemeRequest(WanxiangTarget(config.current, config.user.canonicalPath), listOf(task)),
        ))
        File(job, "prepared").writeText("1")
        File(job, "payload").mkdirs()
        if (withFile) File(job, "payload/ice.schema.yaml").writeText("schema: {schema_id: ice}\n")
    }

    private fun wanxiangJob(context: Context, id: UUID, withFile: Boolean) {
        val job = WanxiangUpdates.directory(context, id).apply { mkdirs() }
        File(job, "selection.json").writeText(Json.encodeToString(WanxiangSelection()))
        File(job, "payload").mkdirs()
        if (withFile) File(job, "payload/wanxiang.schema.yaml").writeText("schema: {schema_id: wanxiang}\n")
    }

    @Test fun threePreparationPathsReturnTheCapturedProfileAndExactInstallPolicies() {
        val context = context()
        val config = DirectRimeConfig(context).apply { load() }

        val settingsId = UUID.randomUUID()
        settingsJob(context, config, settingsId)
        val settings = DirectRimeMaintenanceFiles.prepareSettings(context, config, request(settingsId))

        val customId = UUID.randomUUID()
        customJob(context, config, customId, withFile = true)
        val custom = DirectRimeMaintenanceFiles.prepareCustomUpdate(context, config, request(customId))

        val wanxiangId = UUID.randomUUID()
        wanxiangJob(context, wanxiangId, withFile = true)
        val wanxiang = DirectRimeMaintenanceFiles.prepareWanxiangUpdate(context, config, RawConfig(arrayOf(
            RawConfig("Profile", config.current),
            RawConfig("Path", config.user.canonicalPath),
            RawConfig("RequestId", wanxiangId.toString()),
        )))

        assertEquals(RimeInstallPolicy.SETTINGS, settings.policy)
        assertEquals(RimeInstallPolicy.CUSTOM_UPDATE, custom?.policy)
        assertEquals(RimeInstallPolicy.WANXIANG_UPDATE, wanxiang?.policy)
        assertNotNull(custom)
        assertNotNull(wanxiang)
        listOf(settings, custom!!, wanxiang!!).forEach {
            assertEquals(config.user, it.user)
        }
    }

    @Test fun emptyPreparedUpdatesKeepTheExistingNoOpBoundaries() {
        val context = context()
        val config = DirectRimeConfig(context).apply { load() }

        val settingsId = UUID.randomUUID()
        settingsJob(context, config, settingsId, payloadText = null)
        // The settings branch historically lets the transaction report an empty payload after
        // stopping native; only worker-prepared update branches short-circuit before that point.
        assertNotNull(DirectRimeMaintenanceFiles.prepareSettings(context, config, request(settingsId)))

        val customId = UUID.randomUUID()
        customJob(context, config, customId, withFile = false)
        assertNull(DirectRimeMaintenanceFiles.prepareCustomUpdate(context, config, request(customId)))

        val wanxiangId = UUID.randomUUID()
        wanxiangJob(context, wanxiangId, withFile = false)
        assertNull(DirectRimeMaintenanceFiles.prepareWanxiangUpdate(context, config, RawConfig(arrayOf(
            RawConfig("Profile", config.current),
            RawConfig("Path", config.user.canonicalPath),
            RawConfig("RequestId", wanxiangId.toString()),
        ))))
    }
    @Test fun automaticMountIsOptInForQueuedJobsAndProtectionIsAppliedBeforeMounting() {
        val context = context()
        val config = DirectRimeConfig(context).apply { load() }
        File(config.user, "wanxiang.schema.yaml").writeText(
            "schema: {schema_id: wanxiang}\nbuild: {\$wanxiang: {type: dictionary}}\n")
        for (enabled in listOf(null, false, true)) {
            val id = UUID.randomUUID()
            val job = WanxiangUpdates.directory(context, id).apply { mkdirs() }
            File(job, "selection.json").writeText(Json.encodeToString(WanxiangSelection(
                scheme = WanxiangSelection.Scheme.EVO, evoComponents = emptyList(), extraDictionaries = listOf("yixue"), autoMountExtras = enabled)))
            File(job, "payload/dicts/yixue.dict.yaml").apply {
                parentFile!!.mkdirs()
                writeText("---\nname: yixue\n...\n女儿\tnǚ ér\t100\n")
            }
            val plan = requireNotNull(DirectRimeMaintenanceFiles.prepareWanxiangUpdate(context, config,
                RawConfig(arrayOf(RawConfig("Profile", config.current), RawConfig("Path", config.user.canonicalPath),
                    RawConfig("RequestId", id.toString())))))
            assertEquals(enabled == true, plan.extraMount != null)
            assertEquals(enabled == true, File(plan.payload, "wanxiang.custom.yaml").isFile)
            assertEquals(enabled == true, File(plan.payload, "resource_imports/manifest.json").isFile)
            assertEquals(true, File(plan.payload, "dicts/yixue.dict.yaml").isFile)
        }
    }

    @Test fun evoFreshInstallWithAutoMountedExtrasInstallsTemplateAbbrevAndRecoversInterruptions() {
        val context = context()
        val config = DirectRimeConfig(context).apply { load() }
        val id = UUID.randomUUID()
        val job = WanxiangUpdates.directory(context, id).apply { mkdirs() }
        File(job, "selection.json").writeText(Json.encodeToString(WanxiangSelection(
            scheme = WanxiangSelection.Scheme.EVO,
            evoComponents = WanxiangSelection.EVO_COMPONENTS,
            extraDictionaries = listOf("shici"),
            autoMountExtras = true,
        )))
        File(job, "payload/wanxiang.schema.yaml").apply {
            parentFile!!.mkdirs()
            writeText("schema: {schema_id: wanxiang}\nbuild: {\$wanxiang: {type: dictionary}}\n")
        }
        File(job, "payload/wanxiang_abbrev.dict.yaml").writeText("---\nname: wanxiang_abbrev\n...\n")
        File(job, "payload/dicts/shici.dict.yaml").apply {
            parentFile!!.mkdirs()
            writeText("---\nname: shici\n...\n明月\tmíng yuè\t10\n")
        }
        val plan = requireNotNull(DirectRimeMaintenanceFiles.prepareWanxiangUpdate(context, config,
            RawConfig(arrayOf(RawConfig("Profile", config.current), RawConfig("Path", config.user.canonicalPath),
                RawConfig("RequestId", id.toString())))))
        assertEquals(RimeInstallPolicy.WANXIANG_UPDATE, plan.policy)
        assertNotNull(plan.extraMount)
        var restarted = false
        RimeProfileUpdateInstaller.install(plan, stop = {}, restart = { restarted = true })
        assertEquals(true, restarted)
        assertEquals("---\nname: wanxiang_abbrev\n...\n", File(config.user, "wanxiang_abbrev.dict.yaml").readText())
        assertEquals(true, File(config.user, "dicts/shici.dict.yaml").isFile)
        assertEquals(true, File(config.user, "wanxiang.custom.yaml").readText().contains("dicts/shici"))
        assertEquals(true, File(config.user, "resource_imports/manifest.json").isFile)
    }


    @Test fun cleanDeploymentRemovesOnlyBuildWithoutFollowingLinks() {
        val user = temporary.newFolder("workspace")
        val shared = temporary.newFolder("shared")
        val source = File(user, "wanxiang.schema.yaml").apply { writeText("schema: {}") }
        val database = File(user, "wanxiang.userdb/CURRENT").apply {
            parentFile!!.mkdirs(); writeText("user data")
        }
        val sync = File(user, "sync/user.yaml").apply {
            parentFile!!.mkdirs(); writeText("sync data")
        }
        val prebuilt = File(shared, "prebuilt.bin").apply { writeText("shared data") }
        val build = File(user, "build").apply { mkdirs() }
        File(build, "wanxiang.schema.yaml").writeText("compiled config")
        File(build, "wanxiang.table.bin").writeText("compiled dictionary")
        java.nio.file.Files.createSymbolicLink(File(build, "linked").toPath(), shared.toPath())
        java.nio.file.Files.createSymbolicLink(File(build, "missing").toPath(), File(shared, "missing").toPath())
        DirectRimeMaintenanceFiles.clearCompiledResources(user, shared)
        assertEquals(false, build.exists())
        assertEquals("schema: {}", source.readText())
        assertEquals("user data", database.readText())
        assertEquals("sync data", sync.readText())
        assertEquals("shared data", prebuilt.readText())
        // Clearing an absent build directory is harmless.
        DirectRimeMaintenanceFiles.clearCompiledResources(user, shared)
    }

    @Test fun cleanDeploymentRejectsRedirectedBuildDirectory() {
        val user = temporary.newFolder("workspace")
        val shared = temporary.newFolder("shared")
        val protected = File(shared, "protected.bin").apply { writeText("keep") }
        java.nio.file.Files.createSymbolicLink(File(user, "build").toPath(), shared.toPath())
        assertEquals(true, runCatching {
            DirectRimeMaintenanceFiles.clearCompiledResources(user, shared)
        }.isFailure)
        assertEquals("keep", protected.readText())
    }

}
