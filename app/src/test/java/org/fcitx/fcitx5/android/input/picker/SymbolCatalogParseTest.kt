/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.picker

import kotlinx.serialization.json.Json
import org.junit.Assert
import org.junit.Test
import java.io.File

class SymbolCatalogParseTest {

    private val sample = """
        {
          "multiLine": false,
          "groups": [
            {
              "names": { "zh": "英文标点", "zh-Hant": "英文標點", "en": "Western Punctuation" },
              "symbols": ["1", "2", "3"]
            },
            {
              "names": { "zh": "数学符号", "zh-Hant": "數學符號", "en": "Mathematical Symbols" },
              "symbols": ["\u00b1", "\u00d7"]
            }
          ]
        }
    """.trimIndent()

    @Test fun exactScriptAndRegionalLabelsWin() {
        val names = mapOf("zh-Hant" to "繁體", "zh-Hans" to "简体", "zh-TW" to "臺灣")
        Assert.assertEquals("简体", SymbolCatalogs.resolveName(names, "zh-Hans"))
        Assert.assertEquals("臺灣", SymbolCatalogs.resolveName(names, "zh-TW"))
        Assert.assertEquals("繁體", SymbolCatalogs.resolveName(names, "zh-HK"))
    }

    @Test
    fun bundledGroupsHaveDistinctNamesAndDistinctNonblankKeys() {
        for (type in SymbolCatalogType.entries) {
            val groups = bundledCatalog(type).groups
            Assert.assertEquals(groups.size, groups.distinctBy { it.name }.size)
            for ((name, symbols) in groups) {
                Assert.assertFalse(name, symbols.any { it.isBlank() })
                Assert.assertEquals(name, symbols.size, symbols.distinct().size)
            }
        }
    }

    private fun bundledCatalog(type: SymbolCatalogType) =
        SymbolCatalogs.parse(File("src/main/assets", type.assetPath).readText(), "zh-CN")

    @Test
    fun bundledSymbolsKeepDistinctCharactersAndCompleteSequences() {
        val groups = bundledCatalog(SymbolCatalogType.Symbols).groups.associate { it.name to it.symbols }
        val punctuation = groups.getValue("中文标点")
        Assert.assertTrue(punctuation.containsAll(listOf("〝", "〞", "〟", "﹖", "﹗", "﹤", "﹥")))
        Assert.assertFalse("∶" in punctuation)
        Assert.assertTrue("∶" in groups.getValue("数学"))
        val currency = groups.getValue("货币")
        Assert.assertTrue(currency.containsAll(listOf("￥", "¥", "$", "₹", "₽")))
        Assert.assertFalse("र₹" in currency || "Ұ" in currency)
        Assert.assertFalse(groups.getValue("日文").any { it == "\u3097" || it == "\u3098" })
        Assert.assertTrue(groups.getValue("音标").containsAll(listOf("ː", "iː", "ɛə", "ɵ")))
        Assert.assertTrue(groups.getValue("角标").joinToString("").contains("ᵖ𐞥ʳ"))
        for ((name, range) in listOf("序号" to 'Ⓐ'..'Ⓩ', "制表" to '─'..'╿', "方块" to '▀'..'▟')) {
            Assert.assertTrue(name, groups.getValue(name).containsAll(range.map { it.toString() }))
        }
    }

    @Test fun emojiSearchIndexCoversEveryBundledKeyIncludingSequencesAndComponents() {
        val catalog = bundledCatalog(SymbolCatalogType.Emoji)
        val keys = catalog.groups.flatMap { it.symbols }
        val file = File("src/main/assets/bundled/symbols/emoji-search.json")
        val annotations = Json.decodeFromString<Map<String, List<String>>>(file.readText())
        Assert.assertEquals(keys.size, keys.distinct().size)
        Assert.assertEquals(keys.toSet(), annotations.keys)
        Assert.assertTrue(annotations.values.all { words -> words.any { it.isNotBlank() } })
        Assert.assertTrue(keys.containsAll(listOf("❤️‍🔥", "🧑‍🤝‍🧑", "🏴‍☠️")))
        for ((term, emoji) in mapOf(
            "陨石" to "🪋", "Meteor" to "🪋", "中等肤色" to "🏽", "空心心形" to "♡",
            "家庭" to "👨‍👧", "情侣" to "👩‍❤️‍👨", "面向右边" to "🚶‍➡️",
            "女行人" to "🚶‍♀️‍➡️", "男生跑步" to "🏃‍♂️‍➡️", "跪下的女人" to "🧎‍♀️‍➡️",
            "坐电动轮椅的女人" to "👩‍🦼‍➡️"
        )) {
            Assert.assertTrue(term, emoji in searchCatalog(catalog, term, annotations))
        }
        Assert.assertEquals(setOf("👱", "👱‍♀️", "👱‍♂️"), searchCatalog(catalog, "金发", annotations).toSet())
        Assert.assertTrue(searchCatalog(catalog, "摇黑棋", annotations).isEmpty())
        Assert.assertEquals(listOf("🏴"), searchCatalog(catalog, "摇黑旗", annotations))
        Assert.assertFalse("🚶‍➡️" in searchCatalog(catalog, "向右箭头", annotations))
    }

    @Test fun kaomojiKeepIntentionalSpacingAndCanAppearInMultipleGroups() {
        val catalog = bundledCatalog(SymbolCatalogType.Kaomoji)
        val keys = catalog.groups.flatMap { it.symbols }
        Assert.assertTrue(keys.none { it != it.trim() || '\u200B' in it })
        Assert.assertTrue("( ˙꒳˙ )♡" in searchCatalog(catalog, "爱心"))
        Assert.assertTrue("(ﾟДﾟ≡ﾟдﾟ)!?" in searchCatalog(catalog, "其他"))
        val shared = "(=^▽^=)"
        Assert.assertTrue(shared in searchCatalog(catalog, "开心"))
        Assert.assertTrue(shared in searchCatalog(catalog, "小猫"))
        Assert.assertEquals(1, searchCatalog(catalog, shared).count { it == shared })
    }

    @Test
    fun testParseGroupsAndSymbols() {
        val catalog = SymbolCatalogs.parse(sample, "zh-Hans-CN")
        Assert.assertEquals(2, catalog.groups.size)
        Assert.assertEquals("英文标点", catalog.groups[0].name)
        Assert.assertEquals(listOf("1", "2", "3"), catalog.groups[0].symbols)
        Assert.assertEquals("数学符号", catalog.groups[1].name)
        Assert.assertFalse(catalog.multiLine)
    }

    @Test
    fun readsUtf8BomAndPreservesSlashesInsideStrings() {
        val text = "\uFEFF" + """
            // A custom catalog
            {"groups":[{"names":{"en":"Common"},"symbols":["//","。"]}]} // End
        """.trimIndent()
        val catalog = SymbolCatalogs.parse(text, "en")
        Assert.assertEquals(SymbolGroup("Common", listOf("//", "。")), catalog.groups.single())
    }

    @Test
    fun testMultiLineFlagIsRead() {
        val text = """{ "multiLine": true, "groups": [
            { "names": { "zh": "生气" }, "symbols": ["(=A=)"] } ] }"""
        val catalog = SymbolCatalogs.parse(text, "zh-Hans")
        Assert.assertTrue(catalog.multiLine)
        Assert.assertEquals(1, catalog.groups.size)
    }

    @Test
    fun testTraditionalChinesePrefersZhHant() {
        // zh-TW 走 zh-Hant 专线，而不是简体的 zh
        val catalog = SymbolCatalogs.parse(sample, "zh-TW")
        Assert.assertEquals("英文標點", catalog.groups[0].name)
    }

    @Test
    fun testEnglishLocaleFallsBackToEnglish() {
        val catalog = SymbolCatalogs.parse(sample, "en-US")
        Assert.assertEquals("Western Punctuation", catalog.groups[0].name)
    }

    @Test
    fun testUnknownLocaleFallsBackToFirstValue() {
        // 无匹配语言时兜底取字典第一个值，而不是丢组
        val catalog = SymbolCatalogs.parse(sample, "fr-FR")
        Assert.assertEquals(2, catalog.groups.size)
        Assert.assertEquals("英文标点", catalog.groups[0].name)
    }

    @Test
    fun testEmptyGroupIsDropped() {
        val text = """{ "multiLine": false, "groups": [
          { "names": { "zh": "空组" }, "symbols": [] },
          { "names": { "zh": "有内容" }, "symbols": ["a"] } ] }"""
        val catalog = SymbolCatalogs.parse(text, "zh-Hans")
        Assert.assertEquals(1, catalog.groups.size)
        Assert.assertEquals("有内容", catalog.groups[0].name)
    }

    @Test
    fun testUnknownKeysAreIgnored() {
        // 上游格式演进时不应导致整份 catalog 解析失败
        val text = """{ "multiLine": false, "extra": 42, "groups": [
          { "names": { "zh": "组" }, "symbols": ["a"], "future": true } ] }"""
        val catalog = SymbolCatalogs.parse(text, "zh-Hans")
        Assert.assertEquals(1, catalog.groups.size)
    }

    @Test
    fun testResolveNamePrefersExactTagOverLanguage() {
        // 组名解析按 Foxy 的回退链：完整标签 > 语言主标签
        val names = mapOf("zh" to "简", "zh-Hant" to "繁", "en" to "En")
        Assert.assertEquals("繁", SymbolCatalogs.resolveName(names, "zh-HK"))
        Assert.assertEquals("简", SymbolCatalogs.resolveName(names, "zh-CN"))
        Assert.assertEquals("En", SymbolCatalogs.resolveName(names, "en-US"))
    }

    @Test
    fun testResolveNameReturnsNullForEmptyMap() {
        Assert.assertNull(SymbolCatalogs.resolveName(emptyMap(), "zh-Hans"))
    }

    @Test fun searchUsesGroupNamesCatalogKeywordsAndAnnotationsWithoutAddingOtherSymbols() {
        val text = """{
            "groups": [
                {"names": {"zh": "笑脸", "en": "Faces"}, "symbols": ["😀", "😺"]},
                {"names": {"zh": "动物"}, "symbols": ["😺", "🐈"]}
            ],
            "keywords": {"😺": ["小猫"], "🐈": ["小猫"], "❌": ["小猫"]}
        }"""
        val catalog = SymbolCatalogs.parse(text)
        val annotations = mapOf("😀" to listOf("happy"), "😺" to listOf("happy"), "❌" to listOf("happy"))
        Assert.assertEquals(listOf("😀", "😺"), searchCatalog(catalog, " FACES ", annotations))
        Assert.assertEquals(listOf("😺", "🐈"), searchCatalog(catalog, "小猫", annotations))
        Assert.assertEquals(listOf("😀", "😺"), searchCatalog(catalog, "Happy", annotations))
        Assert.assertEquals(listOf("😺"), searchCatalog(catalog, "😺", annotations))
        Assert.assertTrue(searchCatalog(catalog, "no such symbol", annotations).isEmpty())
    }

    @Test fun invalidSearchMetadataDoesNotDiscardTheCustomCatalog() {
        val text = """{
            "groups": [{"names": {"zh": "自定义"}, "symbols": ["☺", "☹"]}],
            "keywords": {"☺": "old format", "☹": [13, null, "难过"]}
        }"""
        val catalog = SymbolCatalogs.parse(text)
        Assert.assertEquals(listOf("☺", "☹"), catalog.groups.single().symbols)
        Assert.assertEquals(listOf("☹"), searchCatalog(catalog, "难过"))
    }
}
