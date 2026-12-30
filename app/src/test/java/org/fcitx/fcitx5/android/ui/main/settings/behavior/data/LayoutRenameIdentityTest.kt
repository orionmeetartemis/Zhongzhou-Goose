/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.content.ContextWrapper
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.input.keyboard.AuxBarT9Config
import org.junit.Assert.*
import org.junit.Test

class LayoutRenameIdentityTest {
    private fun manager() = LayoutDataManager(ContextWrapper(null))
    private fun rows(key: Map<String, Any?> = mapOf("type" to "ReturnKey")) =
        mutableListOf(mutableListOf(key.toMutableMap()))
    private fun key(slot: String, target: String, compose: Boolean = false): Map<String, Any?> {
        val action = mapOf(slot to mapOf("macro" to listOf(mapOf("type" to "layer", "mode" to "to", "target" to target))))
        return mapOf("type" to "ReturnKey") + if (compose) mapOf("composeOverride" to action) else action
    }
    private fun fixture() = manager().apply {
        entries["src"] = rows()
        entries["src:__layer__:old"] = rows()
        entries["host"] = rows()
        entries["host:__layer__:new"] = rows()
    }

    @Test fun externalLayerCaptureIsRejectedAtomicallyInEveryMacroSlotAndAuxiliaryLocation() {
        for (slot in listOf("tap", "longPress", "swipe", "swipeUp", "swipeDown"))
            for (compose in listOf(false, true)) for (location in listOf("ordinary", "split", "aux", "t9")) {
                val m = fixture()
                val k = key(slot, "src:__layer__:old", compose)
                when (location) {
                    "ordinary" -> m.entries["host"] = rows(k)
                    "split" -> m.entries["host:__variant__:split"] = rows(k)
                    "aux" -> m.layoutAuxBarKeys["host"] = mutableListOf(k.toMutableMap())
                    "t9" -> m.layoutAuxBarConfigs["host"] = AuxBarConfig(AuxBarPosition.Left, 15f,
                        t9 = AuxBarT9Config(keys = listOf(k)))
                }
                val before = LayoutDocument.capture(m)
                assertEquals("src:__layer__:old", LayoutObjects.resolve("src:__layer__:old", "host", LayoutObjects.owners(before)))
                val failure = assertThrows(IllegalArgumentException::class.java) {
                    LayoutObjects.rename(before, "src:__layer__:old", "new")
                }
                assertTrue(failure.message.orEmpty().contains("宏引用对象"))
                assertFalse(m.renameSubLayout("src", "__layer__:old", "new"))
                assertEquals("$slot / $compose / $location", before, LayoutDocument.capture(m))
            }
    }

    @Test fun creatingGlobalNameMustNotCaptureAnUnchangedBareLocalReference() {
        val m = manager().apply {
            entries["src"] = rows()
            entries["host"] = rows(key("tap", "dest"))
            entries["host:__layer__:dest"] = rows()
        }
        val before = LayoutDocument.capture(m)
        assertEquals("host:__layer__:dest", LayoutObjects.resolve("dest", "host", LayoutObjects.owners(before)))
        assertFalse(m.renameLayout("src", "dest"))
        assertEquals(before, LayoutDocument.capture(m))
    }

    @Test fun rootWithoutDefaultRowsStillHasAnIdentityAndCanCaptureBareLocalTargets() {
        val m = manager().apply {
            entries["src:child"] = rows()
            entries["host"] = rows(key("tap", "dest"))
            entries["host:__layer__:dest"] = rows()
        }
        val before = LayoutDocument.capture(m)
        assertFalse(m.renameLayout("src", "dest"))
        assertEquals(before, LayoutDocument.capture(m))
        m.entries["host"] = rows(key("tap", "src"))
        assertTrue(m.renameLayout("src", "renamed"))
        assertEquals(setOf("renamed"), LayoutObjects.targets(LayoutDocument.capture(m), "host")["host"])
    }

    @Test fun safeRenameKeepsEveryPreviouslyResolvedObjectIncludingForeignAndLocalTargets() {
        val m = fixture().apply {
            entries.remove("host:__layer__:new")
            entries["host"] = rows(key("swipeDown", "src:__layer__:old", true))
            entries["src"] = rows(key("longPress", "__layer__:old"))
            layoutAuxBarConfigs["host"] = AuxBarConfig(AuxBarPosition.Left, 15f,
                t9 = AuxBarT9Config(keys = listOf(key("tap", "src:__layer__:old"))))
        }
        val original = LayoutDocument.capture(m)
        val renamed = LayoutObjects.rename(original, "src:__layer__:old", "new")
        val known = LayoutObjects.owners(renamed)
        for ((owner, targets) in LayoutObjects.targets(renamed, "host")) for (target in targets) {
            assertEquals("src:__layer__:new", LayoutObjects.resolve(target, "host", known))
        }
        assertEquals(setOf("__layer__:new"), LayoutObjects.targets(renamed, "src")["src"])
        assertEquals(original, LayoutDocument.capture(m))
    }

    @Test fun textEditorRootOperationsRejectAllKindsOfChildButAllowItsOwnSplit() {
        for (kind in listOf("schema", "layer", "meta", "aux")) {
            val m = manager().apply { entries["src"] = rows() }
            when (kind) {
                "schema" -> m.entries["src:schema"] = rows()
                "layer" -> m.entries["src:__layer__:child"] = rows()
                "meta" -> m.layoutHeightPercentOverrides["src:child"] = 40
                "aux" -> m.layoutAuxBarConfigs["src:child"] = null
            }
            val before = LayoutDocument.capture(m)
            assertFalse(kind, m.renameLayout("src", "text_editor"))
            assertEquals(before, LayoutDocument.capture(m))
            val empty = LayoutDocument.capture(manager())
            assertThrows(IllegalArgumentException::class.java) {
                LayoutClipboard.capture("source", before, "src").paste(empty, "", "text_editor", false)
            }
            assertTrue(empty.entries.isEmpty())
        }
        val m = manager().apply { entries["src"] = rows(); entries["src:__variant__:split"] = rows() }
        val before = LayoutDocument.capture(m)
        assertTrue("text_editor:__variant__:split" in LayoutObjects.rename(before, "src", "text_editor").entries)
        val pasted = LayoutClipboard.capture("source", before, "src")
            .paste(LayoutDocument.capture(manager()), "", "text_editor", false)
        assertEquals(setOf("text_editor", "text_editor:__variant__:split"), pasted.entries.keys)
    }
}
