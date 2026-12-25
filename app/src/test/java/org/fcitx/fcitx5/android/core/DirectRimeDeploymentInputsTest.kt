/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DirectRimeDeploymentInputsTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun restoredPatchOlderThanCompiledOutputInvalidatesItButFreshEditsUseIncrementalDeployment() {
        val user = temp.newFolder("user")
        val shared = temp.newFolder("shared")
        val tracker = DirectRimeDeploymentInputs(temp.newFolder("records"))
        val source = File(shared, "main.schema.yaml").apply { writeText("schema") }
        val patch = File(user, "main.custom.yaml").apply { writeText("old patch") }
        val before = 1_700_000_000_000L
        assertTrue(patch.setLastModified(before))
        val output = File(user, "build/${source.name}").apply { parentFile!!.mkdir(); writeText("compiled") }
        assertTrue(output.setLastModified(before + 10_000))
        tracker.inspect(user, shared).completed()
        assertTrue(patch.setLastModified(before + 1_000))
        assertFalse(tracker.inspect(user, shared).needsRecheck)
        patch.writeText("restored content")
        assertTrue(patch.setLastModified(before + 2_000))
        val restored = tracker.inspect(user, shared)
        assertTrue(restored.needsRecheck)
        restored.invalidateSourceBackedConfigs()
        assertFalse(output.exists())
        restored.completed()
        output.writeText("rebuilt")
        assertTrue(output.setLastModified(before + 20_000))
        patch.writeText("fresh edit")
        assertTrue(patch.setLastModified(before + 21_000))
        tracker.inspect(user, shared).invalidateSourceBackedConfigs()
        assertTrue(output.isFile)
    }

    @Test fun unchangedTimeContentEditRecompilesSourceBackedConfigsAndKeepsOtherArtifacts() {
        val user = temp.newFolder("user")
        val shared = temp.newFolder("shared")
        val state = temp.newFolder("records")
        val source = File(user, "test.schema.yaml").apply { writeText("old") }
        val build = File(user, "build").apply { mkdir() }
        val output = File(build, source.name).apply { writeText("compiled") }
        val orphan = File(build, "only.schema.yaml").apply { writeText("only copy") }
        val table = File(build, "test.table.bin").apply { writeText("dictionary") }
        val first = DirectRimeDeploymentInputs(state)
        first.inspect(user, shared).completed()
        first.inspect(user, shared).invalidateSourceBackedConfigs()
        assertTrue(output.exists())
        val originalTime = source.lastModified()
        source.writeText("new")
        assertTrue(source.setLastModified(originalTime))
        val reopened = DirectRimeDeploymentInputs(state)
        val edit = reopened.inspect(user, shared)
        edit.invalidateSourceBackedConfigs()
        assertFalse(output.exists())
        assertEquals("only copy", orphan.readText())
        assertEquals("dictionary", table.readText())
        assertTrue(reopened.inspect(user, shared).needsRecheck)
        edit.completed()
        assertFalse(reopened.inspect(user, shared).needsRecheck)
        assertTrue(runCatching { DirectRimeMaintenanceFiles.clearCompiledResources(user, shared) }.isFailure)
        assertTrue(orphan.exists() && table.exists())
    }
}
