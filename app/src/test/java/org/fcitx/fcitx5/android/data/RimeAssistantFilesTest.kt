/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import org.fcitx.fcitx5.android.core.DirectRimeConfig
import org.fcitx.fcitx5.android.core.DirectRimeMaintenanceFiles
import org.fcitx.fcitx5.android.core.RawConfig
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.testing.FilesystemFixtures
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class RimeAssistantFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private fun target(user: File) = RimeAssistantFiles.Target("rime", user.canonicalPath)
    private fun put(user: File, name: String, content: String) = File(user, name).apply {
        parentFile!!.mkdirs(); writeText(content)
    }
    private fun rejects(operation: () -> Unit) = assertTrue("Expected rejection", runCatching(operation).isFailure)

    @Test fun inventoryReadsOnlyRootConfigurationYaml() {
        val user = temp.newFolder()
        put(user, "test.schema.yaml", "schema: {schema_id: test}\n")
        listOf("user.yaml", "installation.yaml", "shared_data_version.yaml", "aux_code.yaml", "a.dict.yaml", "build/a.yaml",
            "sync/a.yaml", "lua/a.lua", ".hidden.yaml", "data.userdb.yaml").forEach { put(user, it, "private data") }
        File(user, "aux_code.yaml").writeBytes(ByteArray(RimeAssistantFiles.MAX_FILE_BYTES + 1) { 'a'.code.toByte() })
        val snapshot = RimeAssistantFiles.capture(target(user))
        assertEquals(setOf("test.schema.yaml"), snapshot.files.keys)
        listOf("../a.yaml", "a/b.yaml", "a\\b.yaml", "D:a.yaml", "/a.yaml", ".a.yaml", "a.yaml ", "a\u0000.yaml",
            "USER.YAML", "installation.yaml", "shared_data_version.yaml", "AUX_CODE.YAML",
            "a.DICT.YAML").forEach { assertFalse(it, RimeAssistantFiles.allowed(it)) }
    }

    @Test fun hashesUseTheOriginalUtf8BytesIncludingBomAndCrlf() {
        val user = temp.newFolder()
        val raw = "\uFEFF# 注释\r\npatch:\r\n  menu/page_size: 6\r\n".toByteArray(Charsets.UTF_8)
        File(user, "test.custom.yaml").writeBytes(raw)
        val document = RimeAssistantFiles.capture(target(user)).files.getValue("test.custom.yaml")
        val independent = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it.toInt() and 255) }
        assertEquals(independent, document.sha256)
        assertEquals(raw.size, document.bytes)
        assertEquals(raw.toString(Charsets.UTF_8), document.content)
        assertNotEquals(RimeAssistantFiles.digest(document.content.replace("\r\n", "\n").toByteArray()), document.sha256)
    }

    @Test fun inventoryAndContentDriftRejectTheEntireBatchWithoutLiveWrites() {
        val user = temp.newFolder()
        val first = put(user, "first.yaml", "value: old\n")
        put(user, "second.yaml", "value: untouched\n")
        val snapshot = RimeAssistantFiles.capture(target(user))
        first.writeText("value: new\n")
        rejects { RimeAssistantFiles.stage(temp.newFolder(), snapshot, mapOf("second.yaml" to "value: proposed\n")) }
        assertEquals("value: untouched\n", File(user, "second.yaml").readText())
        first.writeText("value: old\n")
        val added = put(user, "added.yaml", "value: added\n")
        rejects { RimeAssistantFiles.verify(user, snapshot.expected) }
        added.delete()
        File(user, "second.yaml").delete()
        rejects { RimeAssistantFiles.verify(user, snapshot.expected) }
    }

    @Test fun redirectedAndDanglingConfigurationFilesAreNeverReadOrWritten() {
        val user = temp.newFolder()
        val outside = put(temp.newFolder(), "outside.yaml", "private: keep\n")
        FilesystemFixtures.symbolicLink(File(user, "link.yaml").toPath(), outside.toPath())
        rejects { RimeAssistantFiles.capture(target(user)) }
        assertEquals("private: keep\n", outside.readText())
        val danglingUser = temp.newFolder()
        FilesystemFixtures.symbolicLink(File(danglingUser, "missing.yaml").toPath(), File(outside.parentFile, "absent.yaml").toPath())
        rejects { RimeAssistantFiles.capture(target(danglingUser)) }
    }

    @Test fun malformedUtf8AndOversizedFilesAreRejected() {
        val user = temp.newFolder()
        val file = File(user, "bad.yaml")
        file.writeBytes(byteArrayOf(0xC3.toByte(), 0x28))
        rejects { RimeAssistantFiles.capture(target(user)) }
        file.writeBytes(ByteArray(RimeAssistantFiles.MAX_FILE_BYTES + 1) { 'a'.code.toByte() })
        rejects { RimeAssistantFiles.capture(target(user)) }
    }

    @Test(timeout = 10_000) fun proposalsRejectUnsafeYamlGraphsAndNonMappingDocuments() {
        val user = temp.newFolder()
        val snapshot = RimeAssistantFiles.capture(target(user))
        val aliases = buildString {
            append("a0: &a0 [seed]\n")
            for (i in 1..25) append("a$i: &a$i [*a${i - 1}, *a${i - 1}]\n")
        }
        val deep = "value: " + "[".repeat(43) + "leaf" + "]".repeat(43)
        listOf("[one, two]", "scalar", "one: 1\n---\ntwo: 2\n", "one: 1\none: 2\n",
            "cycle: &cycle [*cycle]\n", "value: !!java/object {}\n", aliases, deep).forEach { yaml ->
            rejects { RimeAssistantFiles.validateChanges(snapshot, mapOf("new.yaml" to yaml)) }
        }
        RimeAssistantFiles.validateChanges(snapshot, mapOf("new.yaml" to "base: &base {enabled: true}\ncopy: {<<: *base}\n"))
    }

    @Test fun stagedPayloadIsDetachedAndTamperOrSourceDriftRejectsIt() {
        val user = temp.newFolder()
        put(user, "test.custom.yaml", "patch: {menu/page_size: 6}\n")
        val snapshot = RimeAssistantFiles.capture(target(user))
        val root = temp.newFolder()
        val id = RimeAssistantFiles.stage(root, snapshot, mapOf("test.custom.yaml" to "patch: {menu/page_size: 8}\n"))
        val job = File(root, id.toString())
        val plan = RimeAssistantFiles.readPlan(job)
        assertEquals("patch: {menu/page_size: 6}\n", File(user, "test.custom.yaml").readText())
        assertEquals("patch: {menu/page_size: 8}\n", File(RimeAssistantFiles.validatedPayload(job, user, plan), "test.custom.yaml").readText())
        put(job, "payload/test.custom.yaml", "patch: {menu/page_size: 9}\n")
        rejects { RimeAssistantFiles.validatedPayload(job, user, plan) }
        put(job, "payload/test.custom.yaml", "patch: {menu/page_size: 8}\n")
        put(user, "other.yaml", "value: external\n")
        rejects { RimeAssistantFiles.validatedPayload(job, user, plan) }
        assertEquals("patch: {menu/page_size: 6}\n", File(user, "test.custom.yaml").readText())
    }

    @Test fun ownerRechecksResultingFileCountAndTotalBytesEvenForForgedPlans() {
        for (exceedFiles in listOf(true, false)) {
            val user = temp.newFolder()
            val count = if (exceedFiles) RimeAssistantFiles.MAX_FILES else RimeAssistantFiles.MAX_TOTAL_BYTES / RimeAssistantFiles.MAX_FILE_BYTES
            val content = if (exceedFiles) "value: existing\n" else "value: " + "a".repeat(RimeAssistantFiles.MAX_FILE_BYTES - 8) + "\n"
            repeat(count) { put(user, "file-$it.yaml", content) }
            val snapshot = RimeAssistantFiles.capture(target(user))
            val job = temp.newFolder()
            val addition = "value: new\n"
            put(job, "payload/new.yaml", addition)
            val plan = RimeAssistantFiles.Plan(snapshot.target, snapshot.expected + ("new.yaml" to null),
                mapOf("new.yaml" to RimeAssistantFiles.digest(addition.toByteArray())))
            rejects { RimeAssistantFiles.validatedPayload(job, user, plan) }
            assertFalse(File(user, "new.yaml").exists())
        }
    }

    @Test fun maintenanceOwnerRejectsCapturedProfileAndDirectoryDriftBeforeInstalling() {
        val files = temp.newFolder()
        val external = temp.newFolder()
        val noBackup = temp.newFolder()
        val context: Context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir() = files
            override fun getExternalFilesDir(type: String?) = external
            override fun getNoBackupFilesDir() = noBackup
        }
        val config = DirectRimeConfig(context).apply { load() }
        put(config.user, "test.custom.yaml", "patch: {menu/page_size: 6}\n")
        val snapshot = RimeAssistantFiles.capture(RimeAssistantFiles.Target(config.current, config.user.canonicalPath))
        val root = File(noBackup, RimeAssistantFiles.DIRECTORY)
        val id = RimeAssistantFiles.stage(root, snapshot, mapOf("test.custom.yaml" to "patch: {menu/page_size: 8}\n"))
        val job = File(root, id.toString())
        val original = RimeAssistantFiles.readPlan(job)
        val request = RawConfig(arrayOf(RawConfig("RequestId", id.toString())))
        rejects { DirectRimeMaintenanceFiles.prepareAssistant(context, config, request, evo = true) }
        val prepared = DirectRimeMaintenanceFiles.prepareAssistant(context, config, request, evo = false)
        assertEquals(RimeInstallPolicy.CUSTOM_UPDATE, prepared.policy)
        listOf(original.target.copy(profile = "other"), original.target.copy(path = temp.newFolder().canonicalPath)).forEach { altered ->
            File(job, "plan.json").writeText(Json.encodeToString(original.copy(target = altered)))
            rejects { DirectRimeMaintenanceFiles.prepareAssistant(context, config, request, evo = false) }
        }
        assertEquals("patch: {menu/page_size: 6}\n", File(config.user, "test.custom.yaml").readText())
    }

    @Test fun recoveringAnEarlierInstallInvalidatesTheConfirmedSnapshotBeforeAnyNewWrite() {
        val files = temp.newFolder()
        val external = temp.newFolder()
        val noBackup = temp.newFolder()
        val context: Context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir() = files
            override fun getExternalFilesDir(type: String?) = external
            override fun getNoBackupFilesDir() = noBackup
        }
        val config = DirectRimeConfig(context).apply { load() }
        val stable = "left: stable\nright: old\n"
        val partial = "left: failed\nright: old\n"
        val proposed = "left: failed\nright: new\n"
        val source = put(config.user, "a.yaml", partial)
        val recovery = File(config.user, ".wanxiang-update")
        put(recovery, "owner", WanxiangUpdateTransaction.OWNER)
        put(recovery, "old/a.yaml", stable)
        put(recovery, "journal.json", Json.encodeToString(WanxiangUpdateTransaction.Journal(
            listOf(WanxiangUpdateTransaction.Entry("a.yaml", true)), generic = true,
        )))
        val snapshot = RimeAssistantFiles.capture(RimeAssistantFiles.Target(config.current, config.user.canonicalPath))
        val root = File(noBackup, RimeAssistantFiles.DIRECTORY)
        val id = RimeAssistantFiles.stage(root, snapshot, mapOf("a.yaml" to proposed))
        val prepared = DirectRimeMaintenanceFiles.prepareAssistant(
            context, config, RawConfig(arrayOf(RawConfig("RequestId", id.toString()))), evo = false,
        )
        // Preparation must not recover files while the engine is still running.
        assertEquals(partial, source.readText())
        assertTrue(recovery.isDirectory)
        val calls = mutableListOf<String>()

        val error = runCatching {
            RimeProfileUpdateInstaller.install(prepared, stop = { calls += "stop" }, restart = {
                calls += "restart:${source.readText()}"
            })
        }.exceptionOrNull()

        assertTrue("Expected stale snapshot conflict, got $error", error is WanxiangEditConflict)
        assertEquals(listOf("stop", "restart:$stable"), calls)
        assertEquals(stable, source.readText())
        assertFalse(recovery.exists())
        assertEquals(proposed, File(root, "$id/payload/a.yaml").readText())
    }

    @Test fun aFailedConfirmedDeploymentRollsBackEveryOldAndNewFile() {
        val user = temp.newFolder()
        val old = "patch: {menu/page_size: 6}\n"
        put(user, "test.custom.yaml", old)
        val root = temp.newFolder()
        val snapshot = RimeAssistantFiles.capture(target(user))
        val id = RimeAssistantFiles.stage(root, snapshot, mapOf("test.custom.yaml" to "patch: {menu/page_size: 8}\n", "new.yaml" to "value: new\n"))
        val job = File(root, id.toString())
        val payload = RimeAssistantFiles.validatedPayload(job, user, RimeAssistantFiles.readPlan(job))
        var starts = 0
        var stops = 0
        rejects { RimeProfileUpdateInstaller.install(PreparedRimeInstall(user, payload, RimeInstallPolicy.CUSTOM_UPDATE),
            stop = { stops++ }, restart = {
                starts++
                if (starts == 1) {
                    assertEquals("patch: {menu/page_size: 8}\n", File(user, "test.custom.yaml").readText())
                    assertTrue(File(user, "new.yaml").exists())
                    error("deployment failed")
                }
            }) }
        assertTrue(stops >= 2)
        assertEquals(2, starts)
        assertEquals(old, File(user, "test.custom.yaml").readText())
        assertFalse(File(user, "new.yaml").exists())
    }
}
