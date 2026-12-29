/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.core.InputMethodSubMode
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Calls the real getLayout path, including its early returns and cached row definitions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class])
class TextKeyboardCandidateFilterFallbackTest {
    private fun obj(raw: String) = Json.parseToJsonElement(raw) as JsonObject
    private fun rows(letter: String) = """[[{"type":"AlphabetKey","main":"$letter","alt":"!"}]]"""
    private val ime = InputMethodEntry("Display").copy(
        uniqueName = "rime", subMode = InputMethodSubMode("schema", "label", "fcitx-rime:schema")
    )

    private fun expectedSource(
        layout: JsonObject,
        mode: CandidateFilterMode,
        base: String = "rime",
        child: String = ""
    ): CandidateFilterSource {
        val container = layout[base]
        val owner = if (child.isEmpty()) container else (container as JsonObject)[child]
        val profile = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.getValue()
        return CandidateFilterSource("$profile|$base|$child|${owner.hashCode()}", mode)
    }

    private fun withLayout(layout: JsonObject, block: (TextKeyboardLayoutState) -> Unit) {
        val numeric = TextKeyboard.snapshotNumericLayoutOverride()
        val password = TextKeyboard.isPasswordDefaultLayout()
        TextKeyboard.dismissNumericLayoutOverride()
        TextKeyboard.setPasswordDefaultLayout(false)
        try {
            TextKeyboard.withPreviewLayout(layout) { block(TextKeyboardLayoutState(ime)) }
        } finally {
            TextKeyboard.setPasswordDefaultLayout(password)
            TextKeyboard.restoreNumericLayoutOverride(numeric)
        }
    }

    private fun assertRows(state: TextKeyboardLayoutState, variant: LayoutVariant, first: String) {
        val keys = state.getLayout(variant)
        assertEquals(first, (keys.first().first() as AlphabetKey).character)
    }

    @Test fun explicitLayersNeverAliasSchemasAndTheActiveChildOwnsHeightEvenWithoutRows() {
        val layout = obj("""{"rime":{"__meta__":{"keyboard_height_percent":38},"default":${rows("q")},
            "schema":{"__meta__":{"keyboard_height_percent":51,"aux_bar":null}},
            "数字":${rows("a")},"__layer__:数字":{"__meta__":{"keyboard_height_percent":44},"default":${rows("b")}}},
            "default":{"__meta__":{"keyboard_height_percent":21},"default":${rows("c")}}}""")
        val previous = TextKeyboard.ime
        try {
            TextKeyboard.ime = ime
            withLayout(layout) { state ->
                assertRows(state, LayoutVariant.Docked, "q")
                assertEquals(51, TextKeyboard.currentLayoutHeightPercentOverride())
                assertEquals("rime:__layer__:数字", TextKeyboard.resolveLayerTargetKey("__layer__:数字"))
                assertEquals("rime:数字", TextKeyboard.resolveLayerTargetKey("rime:数字"))
                assertNull(TextKeyboard.resolveLayerTargetKey("rime:__variant__:split"))
                TextKeyboard.setPasswordDefaultLayout(true)
                assertEquals(38, TextKeyboard.currentLayoutHeightPercentOverride())
                TextKeyboard.setForcedLayoutKey("rime:__layer__:数字")
                assertRows(state, LayoutVariant.Docked, "b")
                assertEquals(44, TextKeyboard.currentLayoutHeightPercentOverride())
            }
        } finally { TextKeyboard.ime = previous }
    }

    @Test fun wanxiangSchemesHaveDistinctCaseAndDoNotUseTheFallbackOrTemporaryAscii() {
        val file = java.io.File("src/main/assets/bundled/keyboard_layouts/TextKeyboardLayout.万象IME.json")
        val catalog = obj(file.readText())
        val rime = catalog.getValue("rime") as kotlinx.serialization.json.JsonObject
        val cache = org.fcitx.fcitx5.android.core.DirectRimeInputMethodEntryCache()
        val english = "qwertyuiopasdfghjklzxcvbnm"
        // Replace both fallbacks with unmistakable sentinels, leaving just the two schema layouts intact.
        val changed = kotlinx.serialization.json.JsonObject(catalog + mapOf(
            "rime" to kotlinx.serialization.json.JsonObject(rime + ("default" to obj("""{"r":${rows("x")}}""").getValue("r"))),
            "keyboard-us" to obj("""{"r":${rows("y")}}""").getValue("r")
        ))
        withLayout(changed) { state ->
            for (variant in listOf(LayoutVariant.Docked, LayoutVariant.Split)) {
                for (schema in listOf("wanxiang", "wanxiang_english", "wanxiang")) {
                    state.ime = cache.get(false, schema, "同名", "中州韵")
                    val keys = state.getLayout(variant).take(3).flatten().filter { it is AlphabetKey || it is MacroKey }
                    val faces = keys.map { (it.appearance as KeyDef.Appearance.AltText).displayText }
                    assertEquals(if (schema == "wanxiang") english.uppercase() else english, faces.joinToString(""))
                    assertEquals(26, keys.size)
                }
                state.ime = cache.get(false, "other", "同名", "中州韵")
                assertRows(state, variant, "x")
                state.ime = cache.get(true, "wanxiang_english", "同名", "中州韵")
                assertRows(state, variant, "y")
            }
        }
    }

    @Test fun wanxiangSuiteUsesFxKeysAndOneSymbolEntry() {
        val file = java.io.File("src/main/assets/bundled/keyboard_layouts/TextKeyboardLayout.万象IME.json")
        val catalog = obj(file.readText())
        val cache = org.fcitx.fcitx5.android.core.DirectRimeInputMethodEntryCache()
        val expected = mapOf(9 to listOf(4,4,4,4), 14 to listOf(10,5,5,6,6),
            17 to listOf(10,6,6,6,7), 18 to listOf(10,7,6,7,7), 26 to listOf(10,11,9,7))
        withLayout(catalog) { state ->
            for (variant in listOf(LayoutVariant.Docked, LayoutVariant.Split)) {
                for ((n, counts) in expected) {
                    val id = if (n == 26) "wanxiang" else "wanxiang_${n}key"
                    state.ime = cache.get(false, id, "万象", "中州韵")
                    val rows = state.getLayout(variant)
                    assertEquals(id, counts, rows.map { it.size })
                    val t9 = n == 9 || n == 14
                    assertEquals(id, t9, state.isAuxBarT9)
                    val aux = state.getAuxBarKeyDefs()
                    assertEquals(id, if (t9) 1 else 0, aux.size)
                    val switches = (rows.flatten() + aux).filterIsInstance<LayoutSwitchKey>()
                    assertEquals(id, 1, switches.count { it.to == "Symbol" })
                    assertEquals(id, 1, switches.count { it.to == "Number" })
                    if (t9) assertEquals("Symbol", (aux.single() as LayoutSwitchKey).to)
                    if (t9) assertEquals(4f, requireNotNull(state.auxBarConfig).tabVisibleCount, 0f)
                    if (t9) assertEquals("theme:altKeyBackgroundColor", state.auxBarConfig?.t9?.backgroundColorRef)
                    if (n == 9 || n == 18 || n == 26) {
                        val labels = when (n) { 9 -> "123456789"; 18 -> "全复贴切首"; else -> "全切复贴撤重首" }
                        val keys = rows.flatten().filterIsInstance<MacroKey>().filter { it.swipeUpLabel in labels.map(Char::toString) }
                        assertEquals(id, labels, keys.joinToString("") { it.swipeUpLabel.orEmpty() })
                        assertTrue(keys.all { it.swipeDown == null && it.swipeUp != null })
                    }
                    if (n == 17) {
                        val letters = rows.subList(1, 4).flatten().dropLast(1)
                        val labels = letters.map { (it.appearance as KeyDef.Appearance.AltText).displayText }
                        assertEquals("HP Sh Zh B X MS L D Y WZ JK NR Ch Q G CF T".split(" "), labels)
                        val codes = letters.map { key ->
                            when (val a = key.behaviors.filterIsInstance<KeyDef.Behavior.Press>().single().action) {
                                is KeyAction.FcitxKeyAction -> a.act
                                is MacroAction -> ((a.steps.single() as MacroStep.Tap).keys.single() as KeyRef.Fcitx).code
                                else -> error("Unexpected tap: $a")
                            }
                        }
                        assertEquals("hszbxmldywjncqgft", codes.joinToString(""))
                        val map = labels.zip(codes).toMap()
                        assertEquals("njhbztgm", "NR JK HP B Zh T G MS".split(" ").joinToString("") { map.getValue(it) })
                        state.ime = cache.get(false, "wanxiang_17key_ordered", "正序17", "中州韵")
                        val ordered = state.getLayout(variant)
                        assertEquals(counts, ordered.map { it.size })
                        assertEquals(9, ordered.flatten().count { it.sharedLetters.size > 1 })
                        assertEquals(listOf("q", "w"), ordered[1][0].sharedLetters)
                    }
                    assertEquals(id, when (n) { 9 -> 8; 17 -> 0; else -> 26 - n },
                        rows.flatten().count { it.sharedLetters.size > 1 })
                }
                state.ime = cache.get(true, "wanxiang_9key", "万象", "中州韵")
                assertEquals(expected.getValue(26), state.getLayout(variant).map { it.size })
                assertTrue(state.getAuxBarKeyDefs().isEmpty())
                TextKeyboard.setForcedLayoutKey("数字")
                try {
                    assertEquals(listOf(4,4,4,4), state.getLayout(variant).map { it.size })
                    assertEquals("Symbol", (state.getAuxBarKeyDefs().single() as LayoutSwitchKey).to)
                    assertEquals("theme:altKeyBackgroundColor", state.auxBarConfig?.t9?.backgroundColorRef)
                    assertEquals(17, state.auxBarConfig?.t9?.symbols?.size)
                } finally { TextKeyboard.setForcedLayoutKey(null) }
            }
        }
    }

    @Test fun asciiModeUsesItsOwnRowsWithoutLeavingTheSuite() {
        val cache = org.fcitx.fcitx5.android.core.DirectRimeInputMethodEntryCache()
        val latin = cache.get(true, "schema", "同名", "中州韵")
        val chinese = cache.get(false, "schema", "同名", "中州韵")
        val english = """"keyboard-us":{"__meta__":{"candidate_filter_mode":"stroke"},"default":${rows("e")}}"""
        for (explicit in listOf(false, true)) {
            val child = if (explicit) """, "abc":${rows("a")}""" else ""
            val layout = obj("""{"rime":{"default":${rows("d")},"schema":${rows("c")}$child},$english}""")
            withLayout(layout) { state ->
                state.ime = chinese
                assertRows(state, LayoutVariant.Docked, "c")
                state.ime = latin
                assertRows(state, LayoutVariant.Docked, if (explicit) "a" else "e")
                assertEquals(if (explicit) CandidateFilterMode.PINYIN else CandidateFilterMode.STROKE,
                    state.candidateFilterSource.mode)
                state.ime = chinese
                assertRows(state, LayoutVariant.Split, "c")
            }
        }
    }

    @Test fun fallbackDefaultUsesTheCurrentIdForBothRowsAndDisplayText() {
        val layout = obj("""{"default":{"one":[[{"type":"AlphabetKey","main":"a","alt":"1",
            "displayText":{"one":"甲","two":"乙"}}]],"two":${rows("b")}}}""")
        val cache = org.fcitx.fcitx5.android.core.DirectRimeInputMethodEntryCache()
        withLayout(layout) { state ->
            repeat(2) {
                state.ime = cache.get(false, "one", "同名", "中州韵")
                assertRows(state, LayoutVariant.Docked, "a")
                assertEquals("甲", (state.getLayout(LayoutVariant.Docked).first().first() as AlphabetKey).displayText)
                state.ime = cache.get(false, "two", "同名", "中州韵")
                assertRows(state, LayoutVariant.Docked, "b")
            }
        }
    }

    @Test fun baseMetadataKeepsModeAndIdentityAcrossGlobalAndBuiltinRows() {
        val base = obj("""{"__meta__":{"candidate_filter_mode":"stroke",
            "aux_bar":{"position":"top","size_percent":20}}}""")
        val global = obj("""{"default":${rows("g")},
            "__meta__":{"candidate_filter_mode":"pinyin","aux_bar":null}}""")
        var source: CandidateFilterSource? = null
        listOf(global, null).forEach { fallback ->
            val layout = JsonObject(mapOf("rime" to base) +
                if (fallback != null) mapOf("default" to fallback) else emptyMap())
            withLayout(layout) { state ->
                LayoutVariant.entries.forEach { variant ->
                    repeat(2) { // Re-enter the cached global row path as well.
                        assertRows(state, variant, if (fallback == null) "Q" else "g")
                        assertEquals(expectedSource(layout, CandidateFilterMode.STROKE), state.candidateFilterSource)
                        source?.let { assertEquals(it, state.candidateFilterSource) }
                        source = state.candidateFilterSource
                        // A metadata-only IME must not restore its own configured aux bar.
                        assertNull(state.auxBarConfig)
                        assertTrue(state.auxBarKeys.isEmpty())
                    }
                }
            }
        }
    }

    @Test fun childMetadataKeepsIdentityWhileGlobalRowsChangeVariantOrDisappear() {
        val base = obj("""{"__meta__":{"candidate_filter_mode":"pinyin"},
            "schema":{"__meta__":{"candidate_filter_mode":"stroke","aux_bar":null}}}""")
        val global = obj("""{"default":${rows("g")},"__variant__:split":${rows("s")},
            "__meta__":{"candidate_filter_mode":"pinyin","aux_bar":{"position":"none"}}}""")
        var source: CandidateFilterSource? = null
        listOf(global, null).forEach { fallback ->
            val layout = JsonObject(mapOf("rime" to base) +
                if (fallback != null) mapOf("default" to fallback) else emptyMap())
            withLayout(layout) { state ->
                LayoutVariant.entries.forEach { variant ->
                    assertRows(state, variant, if (fallback == null) "Q" else if (variant.isSplit) "s" else "g")
                    assertEquals(expectedSource(layout, CandidateFilterMode.STROKE, child = "schema"),
                        state.candidateFilterSource)
                    source?.let { assertEquals(it, state.candidateFilterSource) }
                    source = state.candidateFilterSource
                    assertNull(state.auxBarConfig)
                    assertTrue(state.auxBarKeys.isEmpty())
                }
            }
        }
    }

    @Test fun absentFieldsUseActualFallbackNotAnUnselectedSiblingOrRowlessDefault() {
        val base = obj("""{"schema":{},"label":{"__meta__":{"candidate_filter_mode":"pinyin"}},
            "__meta__":{"aux_bar":null}}""")
        val global = obj("""{"default":${rows("g")},"__meta__":{"candidate_filter_mode":"stroke",
            "aux_bar":{"position":"top","size_percent":20}}}""")
        val layout = JsonObject(mapOf("rime" to base, "default" to global))
        withLayout(layout) { state ->
            assertRows(state, LayoutVariant.Docked, "g")
            assertEquals(expectedSource(layout, CandidateFilterMode.STROKE, base = "default"),
                state.candidateFilterSource)
            assertEquals(CandidateFilterMode.STROKE, state.auxBarConfig?.filterMode)
        }
        val rowlessDefault = obj("""{"__meta__":{"candidate_filter_mode":"stroke"}}""")
        withLayout(JsonObject(mapOf("rime" to base, "default" to rowlessDefault))) { state ->
            assertRows(state, LayoutVariant.Docked, "Q")
            assertEquals(CandidateFilterSource(), state.candidateFilterSource)
            assertNull(state.auxBarConfig)
            assertTrue(state.auxBarKeys.isEmpty())
        }
    }

    @Test fun explicitNullUnknownAndPinyinOverrideBaseAndFallbackModes() {
        listOf("null", "\"unknown\"", "\"pinyin\"", "{}").forEach { value ->
            listOf(false, true).forEach { child ->
                val base = if (child) obj("""{"__meta__":{"candidate_filter_mode":"stroke"},
                    "schema":{"__meta__":{"candidate_filter_mode":$value}}}""")
                else obj("""{"__meta__":{"candidate_filter_mode":$value}}""")
                val global = obj("""{"default":${rows("g")},"__meta__":{"candidate_filter_mode":"stroke",
                    "aux_bar":{"position":"top","size_percent":20}}}""")
                listOf(global, null).forEach { fallback ->
                    val layout = JsonObject(mapOf("rime" to base) +
                        if (fallback != null) mapOf("default" to fallback) else emptyMap())
                    withLayout(layout) { state ->
                        assertRows(state, LayoutVariant.Docked, if (fallback == null) "Q" else "g")
                        assertEquals(expectedSource(layout, CandidateFilterMode.PINYIN,
                            child = if (child) "schema" else ""), state.candidateFilterSource)
                        if (fallback != null) {
                            // Retain the existing fallback bar, but give it the effective mode.
                            assertEquals(AuxBarPosition.Top, state.auxBarConfig?.position)
                            assertEquals(CandidateFilterMode.PINYIN, state.auxBarConfig?.filterMode)
                        } else {
                            assertNull(state.auxBarConfig)
                            assertTrue(state.auxBarKeys.isEmpty())
                        }
                    }
                }
            }
        }
    }

    @Test fun missingChildFieldInheritsBaseAndDisplayNameOwnershipSurvivesBuiltinFallback() {
        val layout = obj("""{"Display":{"schema":{},
            "__meta__":{"candidate_filter_mode":"stroke"}}}""")
        withLayout(layout) { state ->
            assertRows(state, LayoutVariant.Docked, "Q")
            assertEquals(expectedSource(layout, CandidateFilterMode.STROKE, base = "Display", child = "schema"),
                state.candidateFilterSource)
        }
    }

    @Test fun existingRowsKeepModeIdentityAcrossDockedAndSplit() {
        val layout = obj("""{"rime":{"default":${rows("r")},
            "__variant__:split":{"default":${rows("s")},"__meta__":{"candidate_filter_mode":"pinyin"}},
            "schema":{"__meta__":{"candidate_filter_mode":"stroke","aux_bar":null}},
            "__meta__":{"candidate_filter_mode":"pinyin","aux_bar":{"position":"top","size_percent":20}}}}""")
        withLayout(layout) { state ->
            LayoutVariant.entries.forEach { variant ->
                assertRows(state, variant, if (variant.isSplit) "s" else "r")
                assertEquals(expectedSource(layout, CandidateFilterMode.STROKE, child = "schema"),
                    state.candidateFilterSource)
                assertNull(state.auxBarConfig)
                assertTrue(state.auxBarKeys.isEmpty())
            }
        }
    }

    @Test fun passwordIgnoresRowlessImeModeAndForcedLayerStillWins() {
        val layout = obj("""{"rime":{"__meta__":{"candidate_filter_mode":"stroke"}},
            "default":{"default":${rows("g")},"__meta__":{"candidate_filter_mode":"pinyin"}},
            "layer":{"default":${rows("f")},"__meta__":{"candidate_filter_mode":"stroke"}}}""")
        withLayout(layout) { state ->
            TextKeyboard.setPasswordDefaultLayout(true)
            assertRows(state, LayoutVariant.Docked, "g")
            val profile = AppPrefs.getInstance().keyboard.textKeyboardLayoutProfile.getValue()
            assertEquals(CandidateFilterSource("$profile|password:default||${layout["default"].hashCode()}",
                CandidateFilterMode.PINYIN), state.candidateFilterSource)
            TextKeyboard.setForcedLayoutKey("layer")
            assertRows(state, LayoutVariant.Docked, "f")
            assertEquals(expectedSource(layout, CandidateFilterMode.STROKE, base = "layer"),
                state.candidateFilterSource)
        }
        withLayout(obj("""{"rime":{"__meta__":{"candidate_filter_mode":"stroke"}}}""")) { state ->
            TextKeyboard.setPasswordDefaultLayout(true)
            assertRows(state, LayoutVariant.Docked, "Q")
            assertEquals(CandidateFilterSource(), state.candidateFilterSource)
            assertNull(state.auxBarConfig)
            assertTrue(state.auxBarKeys.isEmpty())
        }
    }
}
