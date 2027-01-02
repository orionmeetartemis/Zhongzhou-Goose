/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class WanxiangPayloadTest {
    @get:Rule val temp = TemporaryFolder()
    private fun zip(vararg entries: Pair<String, String>): File = temp.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { out -> entries.forEach { (path, body) ->
            out.putNextEntry(ZipEntry(path)); out.write(body.toByteArray()); out.closeEntry()
        } }
    }

    @Test fun schemeArchiveExcludesUserStateAndUnrelatedFiles() {
        val payload = temp.newFolder()
        WanxiangPayload.extract(zip("wanxiang.schema.yaml" to "schema", "default.yaml" to "default",
            "lua/wanxiang/userdb.lua" to "code", "lua/module.lua" to "code", "AGENTS.md" to "instructions",
            "wanxiang.custom.yaml" to "patch", "sync/user/data" to "sync", "wanxiang.userdb/data" to "db",
            "custom_phrase.dict.yaml" to "personal", "build/compiled.yaml" to "compiled"), payload, false)
        assertEquals(setOf("wanxiang.schema.yaml", "default.yaml", "lua/module.lua", "lua/wanxiang/userdb.lua"),
            payload.walkTopDown().filter { it.isFile }.map { it.relativeTo(payload).invariantSeparatorsPath }.toSet())
    }

    @Test fun dictionaryArchivesWithAndWithoutDirectoryWrappersHaveTheSameDestination() {
        for (prefix in listOf("", "dicts/", "release/")) {
            val payload = temp.newFolder()
            WanxiangPayload.extract(zip("${prefix}zi.dict.yaml" to "dictionary"), payload, true)
            assertEquals("dictionary", File(payload, "dicts/zi.dict.yaml").readText())
            assertFalse(File(payload, "dicts/dicts").exists())
        }
    }

    @Test fun maliciousArchivePathsCannotEscapeOrBecomeAbsolute() {
        for (path in listOf("../escape.lua", "/escape.lua", "C:/escape.lua", "lua/../../escape.lua", "lua\\escape.lua")) {
            assertTrue(path, runCatching { WanxiangPayload.extract(zip(path to "bad"), temp.newFolder(), false) }.isFailure)
        }
    }

    @Test fun htmlDownloadsAndUnrelatedArchivesAreRejected() {
        val html = temp.newFile().apply { writeText("<html>download error</html>") }
        assertTrue(runCatching { WanxiangPayload.extract(html, temp.newFolder(), false) }.isFailure)
        assertTrue(runCatching { WanxiangPayload.extract(zip("random.yaml" to "x"), temp.newFolder(), false) }.isFailure)
    }

    @Test fun evoArchiveSeparatesSchemeAndDictionaryAndKeepsUserStateOut() {
        val archive = zip(
            "rime-wanxiang-evo/wanxiang.schema.yaml" to "runtime_settings:\n  input_types: {}",
            "rime-wanxiang-evo/wanxiang.dict.yaml" to "dictionary header",
            "rime-wanxiang-evo/wanxiang_reverse.dict.yaml" to "reverse",
            "rime-wanxiang-evo/data/mapping.txt" to "mapping",
            "rime-wanxiang-evo/dicts/base.dict.yaml" to "base",
            "rime-wanxiang-evo/user.yaml" to "user",
        )
        val payload = temp.newFolder()
        WanxiangPayload.extractEvo(archive, payload, dictionary = false)
        assertTrue(File(payload, "data/mapping.txt").isFile)
        assertTrue(File(payload, "wanxiang.schema.yaml").isFile)
        assertFalse(File(payload, "dicts/base.dict.yaml").exists())
        assertFalse(File(payload, "wanxiang.dict.yaml").exists())
        assertFalse(File(payload, "user.yaml").exists())
        WanxiangPayload.extractEvo(archive, payload, dictionary = true)
        assertEquals("base", File(payload, "dicts/base.dict.yaml").readText())
        assertEquals("dictionary header", File(payload, "wanxiang.dict.yaml").readText())
        assertEquals("reverse", File(payload, "wanxiang_reverse.dict.yaml").readText())
    }

    @Test fun evoSchemeRequiresOnlyItsDeclaredLookupAndSymbolResources() {
        val prefix = "rime-wanxiang-evo/"
        val schema = """
            runtime_settings:
              input_types: {}
            build:
              tips: {files: ['data/tips.txt']}
            punctuator:
              __patch: [wanxiang_symbols:/symbols]
        """.trimIndent()
        val files = mapOf(
            "wanxiang.schema.yaml" to schema,
            "wanxiang_symbols.yaml" to "symbol_table: {emoji: {__include: 'wanxiang_emoji:/emoji'}}",
            "wanxiang_emoji.yaml" to "emoji: {}",
            "data/tips.txt" to "example",
            "wanxiang.dict.yaml" to "dictionary"
        )
        fun archive(contents: Map<String, String>) = zip(*contents.map { (path, body) -> prefix + path to body }.toTypedArray())
        val payload = temp.newFolder()
        WanxiangPayload.extractEvo(archive(files), payload, dictionary = false)
        for (path in listOf("data/tips.txt", "wanxiang_symbols.yaml", "wanxiang_emoji.yaml")) {
            // Previous staged files are still present. This package must supply its own dependencies.
            val incomplete = archive(files - path)
            val error = assertThrows(IllegalArgumentException::class.java) {
                WanxiangPayload.extractEvo(incomplete, payload, dictionary = false)
            }
            assertTrue(error.message.orEmpty().contains(path))
            WanxiangPayload.extractEvo(incomplete, payload, dictionary = true)
            assertEquals("dictionary", File(payload, "wanxiang.dict.yaml").readText())
        }
    }

    @Test fun oldEvoArchivesCanUseEmbeddedSymbolsWithoutLookupTables() {
        val archive = zip(
            "rime-wanxiang-evo/wanxiang.schema.yaml" to """
                input_types:
                  # files: [data/tips.txt]
                punctuator: {__include: 'wanxiang_symbols:/symbol_table'}
            """.trimIndent(),
            "rime-wanxiang-evo/wanxiang_symbols.yaml" to "symbol_table: {} # __include: wanxiang_emoji:/emoji"
        )
        WanxiangPayload.extractEvo(archive, temp.newFolder(), dictionary = false)
    }

    @Test fun modelHeaderIsCheckedBeforeStaging() {
        val payload = temp.newFolder()
        val html = temp.newFile().apply { writeText("<html>not a grammar model</html>") }
        assertTrue(runCatching { WanxiangPayload.model(html, payload) }.isFailure)
        assertFalse(File(payload, "wanxiang-lts-zh-hans.gram").exists())
        val model = temp.newFile().apply { writeBytes("Rime::Grammar/1.0\u0000fixture".toByteArray()) }
        WanxiangPayload.model(model, payload)
        assertArrayEquals(model.readBytes(), File(payload, "wanxiang-lts-zh-hans.gram").readBytes())
    }
}
