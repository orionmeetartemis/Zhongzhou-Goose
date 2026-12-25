/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import java.io.File
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebDavSyncStateStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun stateFilesAreScopedToDestinationAndAccountButNotPassword() {
        val directory = File("state")
        val first = WebDavConfig("https://example.com/dav/", "sync", "alice", "old-password")
        val otherDirectory = first.copy(remoteDir = "other")
        val otherAccount = first.copy(username = "bob")

        val firstFile = WebDavSyncStateStore.fileForTarget(directory, first)
        assertNotEquals(firstFile, WebDavSyncStateStore.fileForTarget(directory, otherDirectory))
        assertNotEquals(firstFile, WebDavSyncStateStore.fileForTarget(directory, otherAccount))
        assertEquals(
            firstFile,
            WebDavSyncStateStore.fileForTarget(directory, first.copy(password = "new-password"))
        )
        assertTrue(firstFile.name.startsWith("webdav-sync-state-"))
        assertTrue(firstFile.name.endsWith(".json"))
    }

    @Test
    fun onlyAMissingStateFileStartsWithEmptyHistory() {
        val directory = temporary.newFolder("state")
        val file = File(directory, "state.json")

        assertEquals(WebDavSyncState(), WebDavSyncStateStore(file).load())

        val expected = mapOf("device/file.txt" to SyncRecord(12, 34, "etag", 56, "sha"))
        WebDavSyncStateStore(file).save(WebDavSyncState(files = expected, pendingMerge = true))
        assertEquals(WebDavSyncState(files = expected, pendingMerge = true), WebDavSyncStateStore(file).load())
        WebDavSyncStateStore(file).markMerged()
        assertEquals(WebDavSyncState(files = expected), WebDavSyncStateStore(file).load())
    }

    @Test
    fun malformedStateFailsInsteadOfResettingMergeHistory() {
        val file = File(temporary.newFolder("corrupt"), "state.json")
        file.writeText("{not valid json")

        val error = assertThrows(IOException::class.java) { WebDavSyncStateStore(file).load() }
        assertTrue(error.message.orEmpty().contains("invalid"))
    }

    @Test
    fun statePathThatIsNotAReadableFileFailsClosed() {
        val directory = File(temporary.newFolder("directory-state"), "state.json")
        assertTrue(directory.mkdir())

        val error = assertThrows(IOException::class.java) { WebDavSyncStateStore(directory).load() }
        assertTrue(error.message.orEmpty().contains("cannot be read"))
    }
}
