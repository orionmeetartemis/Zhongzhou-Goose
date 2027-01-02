/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavSyncPlannerTest {
    private val localOnly = mapOf("local.txt" to LocalSnapshot(10, 1000))
    private val remoteOnly = mapOf("remote.txt" to RemoteSnapshot(10, 1000, "\"r\""))
    private val noRecords = emptyMap<String, SyncRecord>()

    private fun actions(items: List<SyncPlanItem>) = items.associate { it.path to it.action }

    @Test
    fun copiesFilesThatOnlyExistOnOneSide() {
        val plan = WebDavSyncPlanner.plan(localOnly, remoteOnly, noRecords)
        assertEquals(SyncAction.UPLOAD, actions(plan)["local.txt"])
        assertEquals(SyncAction.DOWNLOAD, actions(plan)["remote.txt"])
    }

    @Test
    fun skipsFilesThatMatchTheLastSync() {
        val local = mapOf("a.txt" to LocalSnapshot(10, 111))
        val remote = mapOf("a.txt" to RemoteSnapshot(10, 111, "\"e1\""))
        val record = mapOf("a.txt" to SyncRecord(10, 111, "\"e1\"", 111))
        assertTrue(WebDavSyncPlanner.plan(local, remote, record).isEmpty())
    }

    @Test
    fun uploadsWhenOnlyTheLocalCopyChanged() {
        val local = mapOf("a.txt" to LocalSnapshot(12, 200))
        val remote = mapOf("a.txt" to RemoteSnapshot(10, 111, "\"e1\""))
        val record = mapOf("a.txt" to SyncRecord(10, 111, "\"e1\"", 111))
        assertEquals(SyncAction.UPLOAD, WebDavSyncPlanner.plan(local, remote, record).single().action)
    }

    @Test
    fun downloadsWhenOnlyTheRemoteCopyChanged() {
        val local = mapOf("a.txt" to LocalSnapshot(10, 111))
        val remote = mapOf("a.txt" to RemoteSnapshot(11, 300, "\"e2\""))
        val record = mapOf("a.txt" to SyncRecord(10, 111, "\"e1\"", 111))
        assertEquals(SyncAction.DOWNLOAD, WebDavSyncPlanner.plan(local, remote, record).single().action)
    }

    @Test
    fun newerCopyWinsWhenBothSidesChanged() {
        val local = mapOf("a.txt" to LocalSnapshot(12, 500))
        val remote = mapOf("a.txt" to RemoteSnapshot(11, 300, "\"e2\""))
        val record = mapOf("a.txt" to SyncRecord(10, 111, "\"e1\"", 111))
        assertEquals(SyncAction.CONFLICT_UPLOAD, WebDavSyncPlanner.plan(local, remote, record).single().action)

        val olderLocal = mapOf("a.txt" to LocalSnapshot(12, 200))
        assertEquals(SyncAction.CONFLICT_DOWNLOAD, WebDavSyncPlanner.plan(olderLocal, remote, record).single().action)
    }

    @Test
    fun firstSyncMergesByModificationTime() {
        val local = mapOf("a.txt" to LocalSnapshot(10, 900))
        val remote = mapOf("a.txt" to RemoteSnapshot(10, 100, "\"e1\""))
        assertEquals(SyncAction.CONFLICT_UPLOAD, WebDavSyncPlanner.plan(local, remote, noRecords).single().action)
    }

    @Test
    fun mtimeOnlyChangeWithIdenticalContentIsSkipped() {
        val local = mapOf("a.txt" to LocalSnapshot(10, 500, "h1"))
        val remote = mapOf("a.txt" to RemoteSnapshot(10, 111, "\"e1\""))
        val record = mapOf("a.txt" to SyncRecord(10, 111, "\"e1\"", 111, "h1"))
        assertTrue(WebDavSyncPlanner.plan(local, remote, record).isEmpty())
    }

    @Test
    fun contentChangeWithIdenticalMetadataUploads() {
        val local = mapOf("a.txt" to LocalSnapshot(10, 111, "h2"))
        val remote = mapOf("a.txt" to RemoteSnapshot(10, 111, "\"e1\""))
        val record = mapOf("a.txt" to SyncRecord(10, 111, "\"e1\"", 111, "h1"))
        assertEquals(SyncAction.UPLOAD, WebDavSyncPlanner.plan(local, remote, record).single().action)
    }

    @Test
    fun oldRecordWithoutHashFallsBackToMetadata() {
        val local = mapOf("a.txt" to LocalSnapshot(10, 500, "h1"))
        val remote = mapOf("a.txt" to RemoteSnapshot(10, 111, "\"e1\""))
        val record = mapOf("a.txt" to SyncRecord(10, 111, "\"e1\"", 111))
        assertEquals(SyncAction.UPLOAD, WebDavSyncPlanner.plan(local, remote, record).single().action)
    }

    @Test
    fun sizeDetectsRemoteChangesWhenTheTagAndTimestampAreReused() {
        val local = mapOf("a" to LocalSnapshot(10, 20, "digest"))
        val record = SyncRecord(10, 20, "tag", 30, "digest", remoteSize = 10)
        fun plan(size: Long, baseline: SyncRecord = record) = WebDavSyncPlanner.plan(
            local, mapOf("a" to RemoteSnapshot(size, 30, "tag")), mapOf("a" to baseline)
        )
        assertTrue(plan(-1).isEmpty())
        assertTrue(plan(10).isEmpty())
        assertEquals(SyncAction.DOWNLOAD, plan(11).single().action)
        assertEquals(SyncAction.DOWNLOAD, plan(0, record.copy(remoteSize = null)).single().action)
    }

    @Test
    fun weakOrMissingVersionsAndUndatedConflictsRequireContentComparison() {
        fun actions(tag: String?, time: Long, local: String, recorded: String? = tag) = WebDavSyncPlanner.plan(
            mapOf("a" to LocalSnapshot(10, 20, local)), mapOf("a" to RemoteSnapshot(10, time, tag)),
            mapOf("a" to SyncRecord(10, 20, recorded, time, "old"))
        ).map { it.action }
        for (weak in listOf(null, "W/\"v1\"", "v1", "\"v1\", \"v2\"")) {
            assertEquals(listOf(SyncAction.VERIFY), actions(weak, 0, "old"))
            assertEquals(listOf(SyncAction.VERIFY), actions(weak, 10, "changed"))
        }
        assertEquals(listOf(SyncAction.VERIFY), actions("\"v2\"", 0, "changed", "\"v1\""))
        assertEquals(listOf(SyncAction.UPLOAD), actions("\"v1\"", 0, "changed"))
        assertTrue(actions("\"v1\"", 0, "old").isEmpty())
    }

    @Test
    fun planIsSortedByPath() {
        val local = mapOf("b.txt" to LocalSnapshot(1, 1), "a.txt" to LocalSnapshot(1, 1))
        val plan = WebDavSyncPlanner.plan(local, emptyMap(), noRecords)
        assertEquals(listOf("a.txt", "b.txt"), plan.map { it.path })
    }
}
