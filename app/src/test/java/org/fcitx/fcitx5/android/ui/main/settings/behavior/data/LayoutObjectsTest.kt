/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.content.ContextWrapper
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.input.keyboard.AuxBarT9Config
import org.fcitx.fcitx5.android.input.keyboard.CandidateFilterMode
import org.junit.Assert.*
import org.junit.Test

class LayoutObjectsTest {
    private fun manager() = LayoutDataManager(ContextWrapper(null))
    private fun key(target: String = "") = mutableMapOf<String, Any?>(
        "type" to "AlphabetKey", "main" to "q", "alt" to "1",
        "iconSlot" to "keys.letter.lowercase.q",
        "displayText" to mapOf("九键" to "q", "default" to "Q"),
    ).also { if (target.isNotEmpty()) it["composeOverride"] = mapOf("swipeUp" to mapOf(
        "macro" to listOf(mapOf("type" to "layer", "mode" to "to", "target" to target)))) }
    private fun rows(target: String = "") = mutableListOf(mutableListOf(key(target)))
    private fun fixture() = manager().apply {
        entries["rime"] = rows("rime:九键")
        entries["rime:九键"] = rows("数字")
        entries["rime:九键:__variant__:split"] = rows("__layer__:小写")
        entries["rime:__layer__:小写"] = rows()
        entries["数字"] = rows()
        entries["旁观者"] = rows("rime:九键")
        layoutHeightPercentOverrides["rime"] = 46
        layoutHeightPercentOverridesLandscape["rime:九键"] = 35
        layoutAuxBarConfigs["rime"] = AuxBarConfig(AuxBarPosition.Left, 16f, t9 = AuxBarT9Config(keys = listOf(key("数字"))))
        layoutAuxBarKeys["rime"] = mutableListOf(key("数字"))
        setLayoutCandidateFilterMode("rime", CandidateFilterMode.STROKE)
    }
    private fun empty() = LayoutDocument.capture(manager())

    @Test fun doubleRenameRewritesScopedAliasesAndAllInboundMacrosInOneUndo() {
        val m = fixture()
        val before = LayoutDocument.capture(m)
        val after = LayoutObjects.rename(LayoutObjects.rename(before, "rime:九键", "fx_t9"), "rime:fx_t9", "wanxiang_t9")
        assertTrue("rime:wanxiang_t9:__variant__:split" in after.entries)
        assertEquals(35, after.landscapeHeights["rime:wanxiang_t9"])
        assertTrue(after.entries.getValue("rime:wanxiang_t9").first().first()["displayText"].toString().contains("wanxiang_t9"))
        assertEquals(setOf("rime:wanxiang_t9"), LayoutObjects.targets(after, "旁观者")["旁观者"])
        assertFalse(after.entries.getValue("旁观者").first().first()["displayText"].toString().contains("wanxiang_t9"))
        val history = LayoutEditHistory()
        val target = LayoutEditTarget("rime", "九键", true)
        history.reset(before, target); history.record(after, target.copy(subMode = "wanxiang_t9"))
        history.undo()!!.document.restore(m)
        assertEquals(before, LayoutDocument.capture(m))
        history.redo()!!.document.restore(m)
        assertEquals(after, LayoutDocument.capture(m))
    }

    @Test fun sharedAndParentClipboardCopiesDoNotRetainSourceRowsOrForeignParents() {
        val source = fixture()
        val original = LayoutDocument.capture(source)
        val clip = LayoutClipboard.capture("Sandy", original, "rime")
        source.entries.clear()
        val pasted = clip.paste(empty(), "", "输入法", false)
        assertEquals(setOf("输入法", "输入法:九键", "输入法:九键:__variant__:split", "输入法:__layer__:小写", "数字"), pasted.entries.keys)
        // The parent owns a layer switch in its rows and numeric shortcuts in both auxiliary bars.
        assertEquals(setOf("输入法:九键", "数字"), LayoutObjects.targets(pasted, "输入法")["输入法"])
        assertEquals(setOf("数字"), LayoutObjects.targets(pasted, "输入法")["输入法:九键"])
        val target = manager()
        pasted.restore(target)
        target.entries.getValue("输入法")[0][0]["main"] = "x"
        assertEquals("q", original.entries.getValue("rime")[0][0]["main"])
        val shared = LayoutClipboard.capture("Sandy", original, "数字").paste(empty(), "", "123", false)
        assertEquals(setOf("123"), shared.entries.keys)
        val renamed = LayoutObjects.rename(original, "数字", "数字面板")
        assertEquals(setOf("数字面板", "rime:九键"), LayoutObjects.targets(renamed, "rime")["rime"])
        assertTrue(renamed.auxConfigs.getValue("rime")!!.t9!!.keys.toString().contains("数字面板"))
    }

    @Test fun crossFileChildFreezesInheritedSettingsAndRoundTripsLowercaseSlot() {
        val original = LayoutDocument.capture(fixture())
        val clip = LayoutClipboard.capture("A", original, "rime:九键:__variant__:split")
        val dest = LayoutDocument.capture(manager().apply { entries["新父级"] = rows() })
        val pasted = clip.paste(dest, "新父级", "fx_t9", false)
        val key = "新父级:fx_t9"
        assertEquals(46, pasted.heights[key]); assertEquals(35, pasted.landscapeHeights[key])
        assertEquals(CandidateFilterMode.STROKE, pasted.filterModes[key])
        assertTrue("新父级:__layer__:小写" in pasted.entries)
        assertTrue("数字" in pasted.entries)
        assertEquals(1, pasted.auxKeys.getValue(key).size)
        val writer = manager(); pasted.restore(writer)
        val reader = manager()
        assertTrue(reader.loadSharedLayout(writer.exportCurrentJsonCompact()))
        assertEquals("keys.letter.lowercase.q", reader.entries.getValue(key)[0][0]["iconSlot"])
        assertTrue(reader.entries.containsKey("$key:__variant__:split"))
        assertEquals(CandidateFilterMode.STROKE, reader.getLayoutCandidateFilterMode(key))
        assertEquals(1, reader.getLayoutAuxBarT9Config(key).keys.size)
    }

    @Test fun conflictsAreAtomicAndDependencyReuseIsExplicit() {
        val m = fixture()
        val original = LayoutDocument.capture(m)
        for (bad in listOf("", " ", "default", "__meta__", "x:y", "q/1", "\\", "__layer__:x", "q\n")) {
            assertFalse(bad, m.renameSubLayout("rime", "九键", bad))
            assertFalse(bad, m.renameLayout("数字", bad))
        }
        assertFalse(m.renameLayout("数字", "rime"))
        assertEquals(original, LayoutDocument.capture(m))
        val clip = LayoutClipboard.capture("A", original, "rime:九键")
        assertThrows(IllegalArgumentException::class.java) { clip.paste(original, "rime", "另一个", false) }
        val result = clip.paste(original, "rime", "另一个", true)
        assertTrue("rime:另一个" in result.entries)
        assertSame(original.entries["数字"], result.entries["数字"])
        assertFalse(original.entries.containsKey("rime:另一个"))
    }

    @Test fun layerRenameAndPasteKeepLayerNamespaceAndDoNotRenameTheLikeNamedSchema() {
        val source = fixture().apply {
            entries["rime:小写"] = rows()
            entries["rime:__layer__:小写:__variant__:split"] = rows()
            entries["rime"] = rows("小写")
        }
        assertTrue(source.renameSubLayout("rime", "__layer__:小写", "字母"))
        val after = LayoutDocument.capture(source)
        assertTrue("rime:小写" in after.entries)
        assertTrue("rime:__layer__:字母:__variant__:split" in after.entries)
        assertEquals(setOf("__layer__:字母"), LayoutObjects.targets(after, "rime")["rime:九键:__variant__:split"])
        assertTrue("__layer__:字母" in LayoutObjects.targets(after, "rime").getValue("rime"))
        val clip = LayoutClipboard.capture("原件", after, "rime:__layer__:字母")
        assertEquals("字母", clip.name)
        val dest = LayoutDocument.capture(manager().apply { entries["中文"] = rows(); entries["text_editor"] = rows() })
        assertThrows(IllegalArgumentException::class.java) { clip.paste(dest, "text_editor", "字母", false) }
        val copy = clip.paste(dest, "中文", "拉丁", false)
        assertTrue("中文:__layer__:拉丁" in copy.entries)
        assertTrue("中文:__layer__:拉丁:__variant__:split" in copy.entries)
        assertFalse("中文:拉丁" in copy.entries)
    }

    @Test fun wholeToChildCopiesOnlyDefaultAndItsLocalDependenciesWithoutNesting() {
        val source = fixture().apply {
            entries["rime"] = rows("__layer__:小写")
            entries["rime:__variant__:split"] = rows("rime")
            entries["rime:无关"] = rows("不存在")
            layoutHeightPercentOverridesLandscape["rime"] = 42
        }
        val original = LayoutDocument.capture(source)
        val dest = LayoutDocument.capture(manager().apply { entries["中文"] = rows() })
        val clip = LayoutClipboard.capture("A", original, "rime").forChild()
        assertEquals("wanxiang", clip.label("wanxiang"))
        assertFalse(clip.describe("中文").contains("不存在"))
        val copy = clip.paste(dest, "中文", "wanxiang", false)
        val child = "中文:wanxiang"
        val split = "$child:__variant__:split"
        assertEquals(setOf("中文", child, split, "中文:__layer__:小写", "数字"), copy.entries.keys)
        assertEquals(setOf(child), LayoutObjects.targets(copy, child)[split])
        assertEquals(CandidateFilterMode.STROKE, copy.filterModes[child])
        assertEquals(46, copy.heights[child]); assertEquals(42, copy.landscapeHeights[child])
        assertEquals(1, copy.auxKeys.getValue(child).size)
        val writer = manager(); copy.restore(writer)
        val reader = manager(); assertTrue(reader.loadSharedLayout(writer.exportCurrentJsonCompact()))
        assertTrue(split in reader.entries)
        assertEquals(1, reader.getLayoutAuxBarT9Config(child).keys.size)
        assertEquals(original, LayoutDocument.capture(source))
    }

    @Test fun sharedToSchemaIsIndependentInSameFileAndRefusesCollisions() {
        val original = LayoutDocument.capture(fixture().apply {
            // This independence case has representable source overrides; global-following copies
            // into a height-owning parent are covered by LayoutHeightCopyTest's rejection matrix.
            layoutHeightPercentOverrides["数字"] = 40
        })
        val clip = LayoutClipboard.capture("A", original, "数字").forChild()
        val copy = clip.paste(original, "rime", "wanxiang_english", false)
        val key = "rime:wanxiang_english"
        assertEquals(original.entries["数字"], copy.entries[key])
        assertNotSame(original.entries["数字"], copy.entries[key])
        assertTrue(key in copy.auxConfigs && copy.auxConfigs[key] == null)
        assertEquals(CandidateFilterMode.PINYIN, copy.filterModes[key])
        assertThrows(IllegalArgumentException::class.java) { clip.paste(copy, "rime", "wanxiang_english", true) }
        for (parent in listOf("", "不存在", "rime:九键", "text_editor")) {
            assertThrows(IllegalArgumentException::class.java) { clip.paste(copy, parent, "new", false) }
        }
        assertFalse(key in original.entries)
    }

    @Test fun cycleAndDanglingTargetDoNotPartiallyPublish() {
        val m = manager().apply { entries["A"] = rows("B"); entries["B"] = rows("A") }
        val dest = empty()
        for (i in 0..1) {
            val clip = LayoutClipboard.capture("A", LayoutDocument.capture(m), "A")
            assertThrows(IllegalArgumentException::class.java) { clip.paste(dest, "", "C", false) }
            m.entries.remove("B")
        }
        assertTrue(dest.entries.isEmpty())
    }
}
