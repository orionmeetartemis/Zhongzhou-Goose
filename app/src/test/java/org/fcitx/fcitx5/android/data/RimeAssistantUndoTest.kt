/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.core.DirectRimeConfig
import org.fcitx.fcitx5.android.core.DirectRimeMaintenanceFiles
import org.fcitx.fcitx5.android.core.RawConfig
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class RimeAssistantUndoTest {
    @get:Rule val temp = TemporaryFolder()

    private inner class Fixture {
        private val files = temp.newFolder()
        private val external = temp.newFolder()
        private val noBackup = temp.newFolder()
        val context: Context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getFilesDir() = files
            override fun getExternalFilesDir(type: String?) = external
            override fun getNoBackupFilesDir() = noBackup
        }
        val config = DirectRimeConfig(context).apply { load() }
        val user: File get() = config.user
        fun put(name: String, text: String) = File(user, name).apply { parentFile!!.mkdirs(); writeText(text) }

        fun stage(changes: Map<String, String>): Pair<PreparedRimeInstall, RimeAssistantFiles.SaveReceipt> {
            val snapshot = RimeAssistantFiles.capture(RimeAssistantFiles.Target(config.current, user.canonicalPath))
            val id = RimeAssistantFiles.stage(File(context.noBackupFilesDir, RimeAssistantFiles.DIRECTORY), snapshot, changes)
            val receipt = RimeAssistantFiles.expectSave(id)
            try {
                return DirectRimeMaintenanceFiles.prepareAssistant(context, config, request(id), evo = false) to receipt
            } finally {
                RimeAssistantFiles.forgetSave(id)
            }
        }

        fun save(changes: Map<String, String>): RimeAssistantFiles.UndoRecord {
            val (plan, receipt) = stage(changes)
            RimeProfileUpdateInstaller.install(plan, {}, {})
            return receipt.undoRecord()
        }

        fun undo(record: RimeAssistantFiles.UndoRecord, evo: Boolean = false): PreparedRimeInstall {
            val id = RimeAssistantFiles.handoffUndo(record)
            try {
                return DirectRimeMaintenanceFiles.prepareAssistantUndo(context, config, request(id), evo)
            } finally {
                RimeAssistantFiles.forgetUndo(id)
            }
        }
    }

    private fun request(id: UUID) = RawConfig(arrayOf(RawConfig("RequestId", id.toString())))
    private fun rejects(action: () -> Unit) = assertTrue("Expected rejection", runCatching(action).isFailure)

    @Test fun replacementAndCreationUndoRestoresExactBytesAndLeavesProtectedFilesUntouched() {
        val fixture = Fixture()
        val original = "\uFEFF# 注释\r\npatch: {menu/page_size: 6}\r\n".toByteArray(Charsets.UTF_8)
        File(fixture.user, "test.custom.yaml").writeBytes(original)
        val protectedFiles = listOf("user.yaml", "installation.yaml", "shared_data_version.yaml", "words.dict.yaml", "build/keep.yaml")
            .associateWith { fixture.put(it, "private: keep\r\n").readBytes() }
        val record = fixture.save(mapOf("test.custom.yaml" to "patch: {menu/page_size: 8}\n", "created.yaml" to "value: added\n"))
        assertEquals(setOf("created.yaml"), record.created)
        assertEquals(setOf("test.custom.yaml", "created.yaml"), record.expectedAfter.keys)
        val calls = mutableListOf<String>()
        RimeProfileUpdateInstaller.install(fixture.undo(record), stop = { calls += "stop" }, restart = {
            calls += "restart"
            assertArrayEquals(original, File(fixture.user, "test.custom.yaml").readBytes())
            assertFalse(File(fixture.user, "created.yaml").exists())
        })
        assertEquals(listOf("stop", "restart"), calls)
        protectedFiles.forEach { (name, bytes) -> assertArrayEquals(bytes, File(fixture.user, name).readBytes()) }
        rejects { fixture.undo(record) }
    }

    @Test fun creationOnlyUndoUsesTheSameJournalAndCannotBeReplayed() {
        val fixture = Fixture()
        val record = fixture.save(mapOf("created.yaml" to "value: added\n"))
        rejects { fixture.undo(record, evo = true) }
        assertTrue(File(fixture.user, "created.yaml").isFile)
        val plan = fixture.undo(record)
        assertTrue(plan.payload.listFiles()!!.isEmpty())
        RimeProfileUpdateInstaller.install(plan, {}, {})
        assertFalse(File(fixture.user, "created.yaml").exists())
        rejects { fixture.undo(record) }
        rejects { DirectRimeMaintenanceFiles.prepareAssistantUndo(fixture.context, fixture.config, request(UUID.randomUUID()), evo = false) }
    }

    @Test fun failedSaveNeverProducesAnUndoReceiptOrDeleteCapability() {
        val fixture = Fixture()
        fixture.put("old.yaml", "value: old\n")
        val (plan, receipt) = fixture.stage(mapOf("old.yaml" to "value: new\n", "created.yaml" to "value: added\n"))
        var starts = 0
        rejects { RimeProfileUpdateInstaller.install(plan, {}, { if (++starts == 1) error("save deploy failed") }) }
        rejects { receipt.undoRecord() }
        assertEquals("value: old\n", File(fixture.user, "old.yaml").readText())
        assertFalse(File(fixture.user, "created.yaml").exists())
    }

    @Test fun anyConfigurationOrInventoryDriftRejectsUndoBeforeStoppingOrRemovingAnything() {
        for (change in listOf("created", "untouched", "added", "removed", "oversized", "directory")) {
            val fixture = Fixture()
            fixture.put("old.yaml", "value: old\n")
            fixture.put("untouched.yaml", "value: keep\n")
            val record = fixture.save(mapOf("old.yaml" to "value: saved\n", "created.yaml" to "value: created\n"))
            when (change) {
                "created" -> fixture.put("created.yaml", "value: external\n")
                "untouched" -> fixture.put("untouched.yaml", "value: external\n")
                "added" -> fixture.put("external.yaml", "value: external\n")
                "removed" -> assertTrue(File(fixture.user, "untouched.yaml").delete())
                "oversized" -> fixture.put("untouched.yaml", "a".repeat(RimeAssistantFiles.MAX_FILE_BYTES + 1))
                "directory" -> {
                    assertTrue(File(fixture.user, "created.yaml").delete())
                    assertTrue(File(fixture.user, "created.yaml").mkdir())
                }
            }
            rejects { fixture.undo(record) }
            assertEquals("value: saved\n", File(fixture.user, "old.yaml").readText())
            if (change != "directory") assertTrue(File(fixture.user, "created.yaml").isFile)
        }
    }

    @Test fun switchedProfileAndRedirectedCanonicalDirectoryRejectSavedReceipts() {
        val fixture = Fixture()
        val originalProfile = fixture.config.current
        val originalUser = fixture.user
        fixture.put("old.yaml", "value: old\n")
        val record = fixture.save(mapOf("old.yaml" to "value: saved\n", "created.yaml" to "value: created\n"))
        fixture.config.create("other")
        fixture.config.switch("other")
        rejects { fixture.undo(record) }
        assertEquals("value: saved\n", File(originalUser, "old.yaml").readText())
        fixture.config.switch(originalProfile)
        val moved = File(originalUser.parentFile, "moved-rime")
        assertTrue(originalUser.renameTo(moved))
        FilesystemFixtures.symbolicLink(originalUser.toPath(), moved.toPath())
        rejects { fixture.undo(record) }
        assertTrue(File(moved, "created.yaml").exists())
    }

    @Test fun previousJournalRecoveryIsFollowedByAnotherFullUndoVerification() {
        val fixture = Fixture()
        fixture.put("old.yaml", "value: old\n")
        val record = fixture.save(mapOf("old.yaml" to "value: saved\n", "created.yaml" to "value: created\n"))
        val transaction = File(fixture.user, ".wanxiang-update").apply { mkdir() }
        File(transaction, "owner").writeText(WanxiangUpdateTransaction.OWNER)
        File(transaction, "old/old.yaml").apply { parentFile!!.mkdirs(); writeText("value: earlier-recovered\n") }
        File(transaction, "journal.json").writeText(Json.encodeToString(WanxiangUpdateTransaction.Journal(
            listOf(WanxiangUpdateTransaction.Entry("old.yaml", true)), generic = true,
        )))
        val plan = fixture.undo(record)
        assertEquals("value: saved\n", File(fixture.user, "old.yaml").readText())
        val calls = mutableListOf<String>()
        val failure = runCatching { RimeProfileUpdateInstaller.install(plan, { calls += "stop" }, { calls += "restart" }) }.exceptionOrNull()
        assertTrue("Expected stale conflict, got $failure", failure is WanxiangEditConflict)
        assertEquals(listOf("stop", "restart"), calls)
        assertEquals("value: earlier-recovered\n", File(fixture.user, "old.yaml").readText())
        assertTrue(File(fixture.user, "created.yaml").exists())
    }

    @Test fun failedUndoDeploymentRestoresTheSuccessfulSaveAndAllowsASafeRetry() {
        val fixture = Fixture()
        val old = "\uFEFFvalue: old\r\n".toByteArray(Charsets.UTF_8)
        File(fixture.user, "old.yaml").writeBytes(old)
        val saved = "value: saved\n"
        val created = "value: created\n"
        val record = fixture.save(mapOf("old.yaml" to saved, "created.yaml" to created))
        var starts = 0
        var stops = 0
        rejects { RimeProfileUpdateInstaller.install(fixture.undo(record), { stops++ }, {
            if (++starts == 1) {
                assertArrayEquals(old, File(fixture.user, "old.yaml").readBytes())
                assertFalse(File(fixture.user, "created.yaml").exists())
                error("undo deploy failed")
            }
        }) }
        assertEquals(2, starts)
        assertTrue(stops >= 2)
        assertEquals(saved, File(fixture.user, "old.yaml").readText())
        assertEquals(created, File(fixture.user, "created.yaml").readText())
        RimeProfileUpdateInstaller.install(fixture.undo(record), {}, {})
        assertArrayEquals(old, File(fixture.user, "old.yaml").readBytes())
        assertFalse(File(fixture.user, "created.yaml").exists())
    }

    @Test fun sourceDriftAfterPreparationIsRejectedAndTamperedUndoBytesAreNeverInstalled() {
        for (tamperPayload in listOf(true, false)) {
            val fixture = Fixture()
            fixture.put("old.yaml", "value: old\n")
            val record = fixture.save(mapOf("old.yaml" to "value: saved\n", "created.yaml" to "value: created\n"))
            val plan = fixture.undo(record)
            if (tamperPayload) File(plan.payload, "old.yaml").writeText("value: malicious\n")
            else fixture.put("created.yaml", "value: external\n")
            rejects { RimeProfileUpdateInstaller.install(plan, {}, {}) }
            assertEquals("value: saved\n", File(fixture.user, "old.yaml").readText())
            assertEquals(if (tamperPayload) "value: created\n" else "value: external\n", File(fixture.user, "created.yaml").readText())
        }
    }
}
