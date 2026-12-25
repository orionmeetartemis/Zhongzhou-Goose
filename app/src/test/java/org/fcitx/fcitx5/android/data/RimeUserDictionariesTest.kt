/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RimeUserDictionariesTest {
    @get:Rule val temporary = TemporaryFolder()

    private val snapshot = "#@/db_type\tuserdb\r\n#@/user_id\told\r\n#@/record_count\t1\r\n" +
        "old\t碼表\tc=1 t=2 d=0 r=0 p=0\r\n"

    @Test fun backupDiscoveryOnlyOffersMatchingDeviceSnapshots() {
        val workspace = temporary.newFolder("profile")
        File(workspace, "zc.userdb").mkdir()
        File(workspace, ".userdb_sync_staging.userdb").mkdir()
        File(workspace, "others.userdb").writeText("")
        assertEquals(listOf("zc"), RimeUserDictionaryFiles.dictionaries(workspace))

        val root = File(workspace, "sync").apply { mkdir() }
        val own = File(root, "phone").apply { mkdir() }
        val other = File(root, "电脑").apply { mkdir() }
        val ownSnapshot = File(own, "zc.userdb.tsv").apply { writeText(snapshot) }
        val otherSnapshot = File(other, "zc.userdb.tsv").apply { writeText(snapshot) }
        File(other, "zc.pending.userdb.tsv").writeText(snapshot)
        val english = File(other, "en.userdb.tsv").apply { writeText(snapshot) }
        File(root, "standalone.userdb.tsv").writeText(snapshot)
        File(own, "notes.tsv").writeText("notes")
        File(own, "settings.yaml").writeText("settings")
        File(other, ".hidden.userdb.tsv").writeText(snapshot)
        val nested = File(own, "archive").apply { mkdir() }
        File(nested, "old.userdb.tsv").writeText(snapshot)
        assertEquals(listOf(ownSnapshot, otherSnapshot), RimeUserDictionaryFiles.snapshots(root, "zc"))
        assertEquals(setOf(ownSnapshot, otherSnapshot, english),
            RimeUserDictionaryFiles.syncSnapshots(root).toSet())
    }

    @Test fun renameUpdatesOnlyTheCompletedSnapshotOwner() {
        val root = temporary.newFolder("sync")
        val source = File(root, "old").apply { mkdir() }
        File(source, "zc.userdb.tsv").writeText(snapshot)
        File(source, "zc.pending.userdb.tsv").writeText("incomplete")
        val target = File(root, "新设备")
        var saved = false
        RimeUserDictionaryFiles.renameLocalDevice(root, "old", target.name) {
            assertTrue(File(target, "zc.userdb.tsv").isFile)
            saved = true
        }
        assertTrue(saved)
        assertFalse(source.exists())
        val expected = snapshot.replace("#@/user_id\told", "#@/user_id\t新设备")
        assertArrayEquals(expected.toByteArray(), File(target, "zc.userdb.tsv").readBytes())
        assertEquals("incomplete", File(target, "zc.pending.userdb.tsv").readText())
    }

    @Test fun legacyTextSnapshotsRemainAvailableForBackupAndSyncIdChanges() {
        val root = temporary.newFolder("sync")
        val source = File(root, "old").apply { mkdir() }
        val legacy = File(source, "zc.userdb.txt").apply { writeText(snapshot) }
        assertEquals(listOf(legacy), RimeUserDictionaryFiles.snapshots(root, "zc"))
        RimeUserDictionaryFiles.renameLocalDevice(root, "old", "new") {}
        assertFalse(source.exists())
        assertEquals(
            snapshot.replace("#@/user_id\told", "#@/user_id\tnew"),
            File(root, "new/zc.userdb.txt").readText()
        )
        assertTrue(RimeUserDictionaryFiles.isSyncSnapshotPath("new/zc.userdb.txt"))
    }

    @Test fun renameRollsBackFilesIfUpdatingTheInstallationFails() {
        val root = temporary.newFolder("sync")
        val source = File(root, "old").apply { mkdir() }
        val original = File(source, "zc.userdb.tsv").apply { writeText(snapshot) }
        assertThrows(IllegalStateException::class.java) {
            RimeUserDictionaryFiles.renameLocalDevice(root, "old", "new") {
                error("cannot write installation.yaml")
            }
        }
        assertArrayEquals(snapshot.toByteArray(), original.readBytes())
        assertFalse(File(root, "new").exists())
        assertEquals(setOf("sync"), temporary.root.list().orEmpty().toSet())
    }

    @Test fun renameRejectsAnExistingIdEvenIfOnlyTheCaseDiffers() {
        val root = temporary.newFolder("sync")
        val source = File(root, "old").apply { mkdir() }
        val existing = File(root, "Other").apply { mkdir() }
        val original = File(source, "zc.userdb.tsv").apply { writeText(snapshot) }
        val untouched = File(existing, "zc.userdb.tsv").apply { writeText("other device") }
        assertThrows(IllegalArgumentException::class.java) {
            RimeUserDictionaryFiles.renameLocalDevice(root, "old", "other") { error("configuration changed") }
        }
        assertEquals(snapshot, original.readText())
        assertEquals("other device", untouched.readText())
        assertFalse(RimeUserDictionaryFiles.validSyncId("../device"))
        assertFalse(RimeUserDictionaryFiles.validSyncId("COM1"))
        assertTrue(RimeUserDictionaryFiles.validSyncId("我的手机"))
    }
}
