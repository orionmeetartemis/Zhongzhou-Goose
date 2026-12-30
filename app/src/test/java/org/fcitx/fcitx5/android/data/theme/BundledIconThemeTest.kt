/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.theme

import java.io.File
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class BundledIconThemeTest {
    private val assets = File("src/main/assets/bundled")
    private val directory = File(assets, "icon_themes")
    private val forestNames = listOf("松影线稿", "林间手札", "苔色漫游", "秋林拾色")

    private fun readTheme(name: String): IconTheme =
        Json.decodeFromString<IconTheme>(File(directory, "$name.json").readText())

    @Test fun allBundledThemesAndThumbnailsParseWithTheRuntimeRenderer() {
        val files = requireNotNull(directory.listFiles { file -> file.extension == "json" })
        assertTrue(files.isNotEmpty())
        for (file in files) {
            val theme = readTheme(file.nameWithoutExtension)
            assertEquals(file.nameWithoutExtension, theme.name)
            assertTrue(theme.name, theme.icons.isNotEmpty())
            assertTrue("${theme.name}/thumbnail", IconThemeManager.isInlineSvg(requireNotNull(theme.thumbnailSvg)))
            for ((slot, value) in theme.icons) {
                val label = "${theme.name}/$slot"
                // isInlineSvg uses AndroidSVG with the same normalization as the keyboard, including svg: prefixes.
                if (label == "无题/toolbar.one_handed_keyboard") {
                    assertTrue(label, IconThemeManager.isInlineDrawableXml(value))
                } else {
                    assertTrue(label, IconThemeManager.isInlineSvg(value))
                }
            }
        }
    }

    @Test fun forestThemesCoverTheSharedSlotsAndProvideDistinctLettersAndDigits() {
        val localOnly = setOf(
            "keys.language_ascii", "keys.left_bracket", "keys.right_bracket", "keys.semicolon",
            "keys.semicolon_alt", "keys.slash", "text_editor.end", "text_editor.home", "text_editor.return",
            "text_editor.select", "text_editor.select_locked", "text_editor.space", "toolbar.floating_toggle_active",
            "toolbar.js_app.baidu_baike", "toolbar.js_app.bilibili_translate", "toolbar.js_app.today",
            "toolbar.js_app.youdao_translate", "toolbar.js_app.zdic_lookup", "toolbar.language_switch_ascii",
            "toolbar.one_handed_keyboard_active", "toolbar.split_keyboard_active", "toolbar.voice_input",
            "toolbar.voice_input_active", "toolbar.emoji",
        )
        // These packs ship one drawing per letter. The live face resolves both cases to it.
        val shared = IconTheme.ALL_SLOTS.toSet() - localOnly - IconTheme.LOWERCASE_LETTER_SLOTS
        for (name in forestNames) {
            for (theme in listOf(readTheme(name), readTheme("${name}·文楷版"))) {
                val icons = theme.icons
                assertEquals(theme.name, shared + "toolbar.rime_sync", icons.keys)
                for (letter in 'a'..'z') {
                    val lower = requireNotNull(IconTheme.letterSlotOf(letter.toString()))
                    val upper = requireNotNull(IconTheme.letterSlotOf(letter.uppercase()))
                    assertEquals("${theme.name}/$letter", icons.getValue(upper), theme.resolveEnabledIcon(lower))
                }
                assertEquals(theme.name, 26, IconTheme.LETTER_SLOTS.map { icons.getValue(it) }.distinct().size)
                assertEquals(theme.name, 10, (0..9).map { icons.getValue("keys.numpad.$it") }.distinct().size)
                for (digit in 1..3) {
                    assertTrue(theme.name, "id=\"digit-$digit\"" in icons.getValue("keys.numpad"))
                }
            }
        }
    }

    @Test fun wenKaiVariantsOnlyReplaceTheLicensedGlyphs() {
        val glyphs = IconTheme.LETTER_SLOTS.toSet() + (0..9).map { "keys.numpad.$it" } + setOf(
            "keys.comma", "keys.period", "keys.numpad", "keys.numpad.decimal", "keys.numpad.at",
            "keys.numpad.add", "keys.numpad.multiply", "keys.numpad.divide", "keys.numpad.equal", "keys.numpad.percent",
        )
        for (name in forestNames) {
            val original = readTheme(name)
            val variant = readTheme("${name}·文楷版")
            assertTrue(name, "LXGW WenKai Mono Latin" in variant.author)
            assertEquals(name, glyphs, original.icons.keys.filter { original.icons[it] != variant.icons[it] }.toSet())
            for (slot in glyphs) {
                val svg = variant.icons.getValue(slot)
                assertTrue("$name/$slot", "<path" in svg && "<text" !in svg && "<image" !in svg)
            }
        }
        assertTrue("SIL OPEN FONT LICENSE Version 1.1" in File(assets, "icon-licenses/LXGW-WenKai-OFL.txt").readText())
        assertTrue("LXGW WenKai Mono Latin" in File(assets, "icon-licenses/README.txt").readText())
    }
}
