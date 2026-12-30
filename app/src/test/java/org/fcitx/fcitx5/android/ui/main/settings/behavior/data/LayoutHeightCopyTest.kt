/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.content.ContextWrapper
import org.junit.Assert.*
import org.junit.Test

class LayoutHeightCopyTest {
    private fun manager() = LayoutDataManager(ContextWrapper(null))
    private fun rows() = mutableListOf(mutableListOf(mutableMapOf<String, Any?>("type" to "ReturnKey")))
    private fun document(p: Int?, l: Int?, cp: Int?, cl: Int?) = manager().apply {
        entries["src"] = rows(); entries["src:child"] = rows()
        p?.let { layoutHeightPercentOverrides["src"] = it }
        l?.let { layoutHeightPercentOverridesLandscape["src"] = it }
        cp?.let { layoutHeightPercentOverrides["src:child"] = it }
        cl?.let { layoutHeightPercentOverridesLandscape["src:child"] = it }
    }

    @Test fun clipboardAndOrdinaryMetadataCopyFreezeTheSameEffectiveHeightMatrix() {
        val values = listOf(null, 0, 9, 10, 40, 90, 91)
        val target = LayoutDocument.capture(manager().apply { entries["dest"] = rows() })
        fun Int?.valid() = this?.takeIf { it in 10..90 }
        for (p in values) for (l in values) for (cp in values) for (cl in values) {
            val m = document(p, l, cp, cl)
            val original = LayoutDocument.capture(m)
            val expectedP = cp.valid() ?: p.valid()
            val expectedL = cl.valid() ?: cp.valid() ?: l.valid() ?: p.valid()
            val tag = "parent=$p/$l child=$cp/$cl"
            val pasted = LayoutClipboard.capture("source", original, "src:child:__variant__:split")
                .paste(target, "dest", "copy", false)
            assertEquals(tag, expectedP, pasted.heights["dest:copy"])
            assertEquals(tag, expectedL, pasted.landscapeHeights["dest:copy"])
            m.copyLayoutOwnerMetadata("src:child:__variant__:split", "copy")
            assertEquals(tag, expectedP, m.layoutHeightPercentOverrides["copy"])
            assertEquals(tag, expectedL, m.layoutHeightPercentOverridesLandscape["copy"])
            assertEquals(original, LayoutDocument.capture(document(p, l, cp, cl)))
        }
    }

    @Test fun childPortraitWinsOverParentLandscapeAndBothCopiesStayFrozen() {
        val m = document(30, 60, 40, null)
        val clip = LayoutClipboard.capture("source", LayoutDocument.capture(m), "src:child")
        val target = LayoutDocument.capture(manager().apply {
            entries["dest"] = rows()
            layoutHeightPercentOverrides["dest"] = 70
            layoutHeightPercentOverridesLandscape["dest"] = 80
        })
        val pasted = clip.paste(target, "dest", "copy", false)
        assertEquals(40, pasted.heights["dest:copy"])
        assertEquals(40, pasted.landscapeHeights["dest:copy"])
        m.copyLayoutOwnerMetadata("src:child", "copy")
        m.layoutHeightPercentOverrides["src:child"] = 50
        assertEquals(40, m.layoutHeightPercentOverrides["copy"])
        assertEquals(40, m.layoutHeightPercentOverridesLandscape["copy"])
    }

    @Test fun ordinaryAddSubmodePreservesMetadataOnlyParentAndCopiedHeightsAtomically() {
        val m = manager().apply {
            entries["src:seed"] = rows()
            layoutHeightPercentOverrides["src"] = 30
            layoutHeightPercentOverridesLandscape["src"] = 60
            layoutHeightPercentOverrides["src:seed"] = 40
        }
        val before = LayoutDocument.capture(m)
        assertTrue(m.addSubModeLayout("src", "new"))
        assertEquals(40, m.layoutHeightPercentOverrides["src:new"])
        assertEquals(40, m.layoutHeightPercentOverridesLandscape["src:new"])
        assertEquals(before.entries["src:seed"], m.entries["src:new"])
        assertFalse(m.addSubModeLayout("src", "new"))
        assertTrue(m.addLayout("standalone", "src:seed"))
        assertEquals(40, m.layoutHeightPercentOverridesLandscape["standalone"])
    }

    @Test fun globalFollowingSourcesRefuseNewParentOverridesWithoutPartialChanges() {
        for (sourceLandscape in listOf<Int?>(null, 55)) {
            val m = document(null, sourceLandscape, null, null)
            val source = LayoutDocument.capture(m)
            for (parentPortrait in listOf<Int?>(null, 30)) for (parentLandscape in listOf<Int?>(null, 60)) {
                val destination = manager().apply {
                    entries["dest"] = rows()
                    parentPortrait?.let { layoutHeightPercentOverrides["dest"] = it }
                    parentLandscape?.let { layoutHeightPercentOverridesLandscape["dest"] = it }
                }
                val before = LayoutDocument.capture(destination)
                val clip = LayoutClipboard.capture("source", source, "src:child")
                val forbidden = parentPortrait != null || (sourceLandscape == null && parentLandscape != null)
                if (forbidden) assertThrows(IllegalArgumentException::class.java) {
                    clip.paste(before, "dest", "copy", false)
                } else {
                    val result = clip.paste(before, "dest", "copy", false)
                    assertFalse("dest:copy" in result.heights)
                    assertEquals(sourceLandscape, result.landscapeHeights["dest:copy"])
                }
                assertEquals(before, LayoutDocument.capture(destination))
                destination.entries.putAll(m.entries)
                destination.layoutHeightPercentOverridesLandscape.putAll(m.layoutHeightPercentOverridesLandscape)
                val prior = LayoutDocument.capture(destination)
                if (forbidden) assertThrows(IllegalArgumentException::class.java) {
                    destination.copyLayoutOwnerMetadata("src:child", "dest:copy")
                } else destination.copyLayoutOwnerMetadata("src:child", "dest:copy")
                if (forbidden) assertEquals(prior, LayoutDocument.capture(destination))
            }
            assertEquals(source, LayoutDocument.capture(m))
        }
        val source = LayoutDocument.capture(document(null, null, null, null))
        val target = LayoutDocument.capture(document(30, 60, null, null))
        assertThrows(IllegalArgumentException::class.java) {
            LayoutClipboard.capture("source", source, "src").forChild().paste(target, "src", "copy", false)
        }
    }
}
