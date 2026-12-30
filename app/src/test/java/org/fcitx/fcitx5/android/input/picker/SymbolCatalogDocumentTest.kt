/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.picker

import kotlinx.serialization.SerializationException
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.CharacterCodingException

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [30], qualifiers = "w360dp-h640dp-mdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class],
)
class SymbolCatalogDocumentTest {

    private val createdFiles = mutableListOf<File>()

    @After
    fun cleanup() {
        createdFiles.forEach { it.delete() }
        createdFiles.clear()
    }

    @Test
    fun longDocumentNameDoesNotSplitASupplementaryCharacter() {
        val type = SymbolCatalogType.Emoji
        val prefix = "长".repeat(59)
        val json = """{"groups":[{"names":{"zh":"表情"},"symbols":["🙂"]}]}"""
        val name = SymbolCatalogs.importDocument(type, "$prefix🙂.json", json.byteInputStream())
        createdFiles += requireNotNull(UserConfigFiles.symbolCatalogFile(type.subDir, name))
        assertEquals("$prefix.json", name)
        assertEquals(json, SymbolCatalogs.openDocument(type, name).bufferedReader().use { it.readText() })
    }

    @Test
    fun importsAllThreeCatalogTypesIndependentlyAndExportsTheirExactContent() {
        val samples = mapOf(
            SymbolCatalogType.Symbols to """{"groups":[{"names":{"zh":"符号"},"symbols":["★"]}]}""",
            SymbolCatalogType.Emoji to """{"groups":[{"names":{"zh":"表情"},"symbols":["🙂"]}]}""",
            SymbolCatalogType.Kaomoji to """{"groups":[{"names":{"zh":"颜文字"},"symbols":["(^_^)"]}]}"""
        )
        samples.forEach { (type, content) ->
            val displayName = "independent_${type.subDir}.json"
            val file = requireNotNull(UserConfigFiles.symbolCatalogFile(type.subDir, displayName))
            file.delete()
            val imported = SymbolCatalogs.importDocument(type, displayName, content.byteInputStream())
            createdFiles += requireNotNull(UserConfigFiles.symbolCatalogFile(type.subDir, imported))

            assertEquals(displayName, imported)
            assertEquals(content, SymbolCatalogs.openDocument(type, imported).bufferedReader().use { it.readText() })
            assertTrue(imported in SymbolCatalogs.availableFiles(type))
            for (other in SymbolCatalogType.entries.filter { it != type }) {
                assertFalse(imported in SymbolCatalogs.availableFiles(other))
            }
        }
    }

    @Test
    fun duplicateImportNamesReceiveSuffixesWithoutOverwritingExistingFiles() {
        val type = SymbolCatalogType.Symbols
        val base = "duplicate_symbol_catalog"
        val previous = listOf("$base.json", "$base-1.json", "$base-2.json").mapNotNull {
            UserConfigFiles.symbolCatalogFile(type.subDir, it)
        }
        previous.forEach { it.delete() }
        val firstText = """{"groups":[{"names":{"zh":"第一份"},"symbols":["★"]}]}"""
        val secondText = """{"groups":[{"names":{"zh":"第二份"},"symbols":["☆"]}]}"""

        val first = SymbolCatalogs.importDocument(type, "$base.json", firstText.byteInputStream())
        val second = SymbolCatalogs.importDocument(type, "$base.json", secondText.byteInputStream())
        val firstFile = requireNotNull(UserConfigFiles.symbolCatalogFile(type.subDir, first))
        val secondFile = requireNotNull(UserConfigFiles.symbolCatalogFile(type.subDir, second))
        createdFiles += firstFile
        createdFiles += secondFile

        assertEquals("$base.json", first)
        assertEquals("$base-1.json", second)
        assertEquals(firstText, firstFile.readText())
        assertEquals(secondText, secondFile.readText())
    }

    @Test
    fun rejectsInvalidJsonInvalidUtf8AndEmptyGroupsWithoutWritingFiles() {
        val type = SymbolCatalogType.Emoji
        val before = SymbolCatalogs.availableFiles(type).toSet()

        assertThrows(SerializationException::class.java) {
            SymbolCatalogs.importDocument(type, "broken.json", """{"groups":[""".byteInputStream())
        }
        assertThrows(CharacterCodingException::class.java) {
            SymbolCatalogs.importDocument(
                type, "bad_utf8.json", byteArrayOf(0xC3.toByte(), 0x28).inputStream()
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SymbolCatalogs.importDocument(
                type, "empty.json",
                """{"groups":[{"names":{"zh":"空组"},"symbols":[]}]}""".byteInputStream()
            )
        }

        assertEquals(before, SymbolCatalogs.availableFiles(type).toSet())
    }

    @Test
    fun enforcesExactFourMiBImportLimit() {
        val type = SymbolCatalogType.Kaomoji
        val limit = 4 * 1024 * 1024
        val json = """{"groups":[{"names":{"zh":"边界"},"symbols":["(^_^)"]}]}"""
        val jsonBytes = json.toByteArray(Charsets.UTF_8)
        val atLimit = jsonBytes + ByteArray(limit - jsonBytes.size) { ' '.code.toByte() }
        val name = SymbolCatalogs.importDocument(type, "at_limit.json", atLimit.inputStream())
        val file = requireNotNull(UserConfigFiles.symbolCatalogFile(type.subDir, name))
        createdFiles += file

        assertEquals(limit.toLong(), file.length())
        assertArrayEquals(atLimit, file.readBytes())
        val before = SymbolCatalogs.availableFiles(type).toSet()
        assertThrows(IOException::class.java) {
            SymbolCatalogs.importDocument(type, "over_limit.json", ByteArray(limit + 1).inputStream())
        }
        assertEquals(before, SymbolCatalogs.availableFiles(type).toSet())
    }

    @Test
    fun opensBundledTemplatesAndRejectsInvalidSourceNames() {
        for (type in SymbolCatalogType.entries) {
            val expected = appContext.assets.open(type.assetPath).use { it.readBytes() }
            val actual = SymbolCatalogs.openDocument(
                type, UserConfigFiles.SYMBOL_CATALOG_BUILTIN
            ).use { it.readBytes() }
            assertArrayEquals(type.name, expected, actual)
        }
        assertThrows(FileNotFoundException::class.java) {
            SymbolCatalogs.openDocument(SymbolCatalogType.Symbols, "../outside.json")
        }
        assertThrows(FileNotFoundException::class.java) {
            SymbolCatalogs.openDocument(SymbolCatalogType.Symbols, "missing.json")
        }
    }
}
