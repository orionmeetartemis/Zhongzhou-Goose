/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.assistant.rime

import android.app.Application
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.data.RimeAssistantFiles
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class RimeAssistantKnowledgeTest {
    private fun request(path: String = "foxy/example.md", offset: JsonElement = JsonPrimitive(0), limit: JsonElement = JsonPrimitive(16384)) =
        buildJsonObject { put("type", "read_knowledge"); put("path", path); put("offset", offset); put("limit", limit) }

    private fun manifest(path: String, bytes: ByteArray) = buildJsonObject {
        put("version", 1); put("files", buildJsonObject { put(path, RimeAssistantFiles.digest(bytes)) })
    }.toString().toByteArray()

    @Test fun everyBundledOriginalReferenceAndLinkedAssetCanBeReassembledExactly() {
        val context: Application = RuntimeEnvironment.getApplication()
        fun asset(path: String) = context.assets.open("assistants/rime/$path").use { it.readBytes() }
        val files = Json.parseToJsonElement(asset("source-manifest.json").toString(Charsets.UTF_8)).jsonObject.getValue("files").jsonObject
        val index = asset("index.md").toString(Charsets.UTF_8)
        assertEquals(25, files.size)
        assertEquals(8, files.keys.count { it.endsWith("/SKILL.md") })
        val knowledge = RimeAssistantKnowledge(context)
        files.forEach { (path, hash) ->
            assertTrue("Missing index route: $path", path in index)
            val original = asset(path)
            val expected = original.toString(Charsets.UTF_8)
            val assembled = StringBuilder()
            var offset = 0
            var pages = 0
            do {
                val page = knowledge.read(request(path, JsonPrimitive(offset)))
                val text = page.getValue("content").jsonPrimitive.content
                val next = page.getValue("nextOffset").jsonPrimitive.int
                assertEquals(path, page.getValue("path").jsonPrimitive.content)
                assertEquals(hash, page.getValue("sha256"))
                assertEquals(original.size, page.getValue("bytes").jsonPrimitive.int)
                assertEquals(expected.length, page.getValue("totalCharacters").jsonPrimitive.int)
                assertEquals(offset, page.getValue("offset").jsonPrimitive.int)
                assertEquals(offset + text.length, next)
                assertTrue(text.length <= RimeAssistantKnowledge.MAX_PAGE_CHARACTERS)
                assertTrue(text.isEmpty() || !text.first().isLowSurrogate())
                assertTrue(text.isEmpty() || !text.last().isHighSurrogate())
                assertTrue("Page must make progress", next > offset || next == expected.length)
                assertEquals(next == expected.length, page.getValue("complete").jsonPrimitive.boolean)
                assembled.append(text)
                offset = next
                pages++
            } while (!page.getValue("complete").jsonPrimitive.boolean)
            assertTrue("Reference exceeds four rounds of four pages: $path", pages <= 16)
            assertArrayEquals("Body changed or skipped: $path", original, assembled.toString().toByteArray(Charsets.UTF_8))
        }
        val archive = Json.parseToJsonElement(asset("foxy/foxy-prompts.json").toString(Charsets.UTF_8)).jsonObject
        val literals = archive.getValue("literals").jsonArray.map { it.jsonObject }
        assertEquals(setOf("qs1.smali", "kz1.smali"), literals.map { it.getValue("source").jsonPrimitive.content }.toSet())
        assertEquals(3, literals.map { it.getValue("method").jsonPrimitive.content }.toSet().size)
        assertTrue(literals.any { "Preserve unrelated settings" in it.getValue("text").jsonPrimitive.content })
        assertTrue(literals.any { "Return exactly one complete JSON object" in it.getValue("text").jsonPrimitive.content })
    }

    @Test fun evoBundlePinsUpstreamBytesAndExposesTheIndexedSkillResources() {
        val context: Application = RuntimeEnvironment.getApplication()
        fun asset(path: String) = context.assets.open("${RimeAssistantKnowledge.EVO_ROOT}/$path").use { it.readBytes() }
        val manifest = Json.parseToJsonElement(asset("source-manifest.json").toString(Charsets.UTF_8)).jsonObject
        assertEquals(
            "amzxyz/librime-evo@2073e667bdcdccf6cf7aaffb95aee791e42cd9ac:.agents/skills/rime-evo",
            manifest.getValue("source").jsonPrimitive.content
        )
        assertEquals("BSD-3-Clause", manifest.getValue("license").jsonPrimitive.content)
        val files = manifest.getValue("files").jsonObject
        val index = asset("index.md").toString(Charsets.UTF_8)
        val indexed = files.keys.filter {
            it == "SKILL.md" || it.startsWith("references/") || it.startsWith("assets/")
        }
        assertEquals(26, files.size)
        assertEquals(24, indexed.size)
        assertTrue(indexed.all { it in index })

        val knowledge = RimeAssistantKnowledge(context, RimeAssistantKnowledge.EVO_ROOT)
        val pageSize = JsonPrimitive(RimeAssistantKnowledge.DEFAULT_PAGE_CHARACTERS)
        files.forEach { (path, hash) ->
            val original = asset(path)
            val expected = original.toString(Charsets.UTF_8)
            val assembled = StringBuilder()
            var offset = 0
            var pages = 0
            do {
                val page = knowledge.read(request(path, JsonPrimitive(offset), pageSize))
                val text = page.getValue("content").jsonPrimitive.content
                assertEquals(hash, page.getValue("sha256"))
                assertEquals(original.size, page.getValue("bytes").jsonPrimitive.int)
                assertEquals(expected.length, page.getValue("totalCharacters").jsonPrimitive.int)
                assertEquals(offset, page.getValue("offset").jsonPrimitive.int)
                assembled.append(text)
                offset = page.getValue("nextOffset").jsonPrimitive.int
                pages++
                assertEquals(offset == expected.length, page.getValue("complete").jsonPrimitive.boolean)
            } while (offset < expected.length)
            if (path in indexed && path != "SKILL.md") {
                val entry = "`$path` | ${original.size} | ${expected.length} | $pages / "
                assertTrue("Stale EVO index entry: $path", entry in index)
            }
            assertArrayEquals("EVO source changed or skipped: $path", original, assembled.toString().toByteArray(Charsets.UTF_8))
        }
    }

    @Test fun pagesKeepBomCrLfAndNonBmpCharactersWithContinuousOffsets() {
        val text = "\uFEFFA\r\n𠮷尾\r\n"
        val bytes = text.toByteArray()
        val knowledge = RimeAssistantKnowledge { path -> if (path == "source-manifest.json") manifest("foxy/example.md", bytes) else bytes }
        val first = knowledge.read(request(limit = JsonPrimitive(5)))
        assertEquals("\uFEFFA\r\n", first.getValue("content").jsonPrimitive.content)
        assertEquals(4, first.getValue("nextOffset").jsonPrimitive.int)
        assertFalse(first.getValue("complete").jsonPrimitive.boolean)
        assertTrue(runCatching { knowledge.read(request(offset = JsonPrimitive(5))) }.isFailure)
        assertTrue(runCatching { knowledge.read(request(offset = JsonPrimitive(4), limit = JsonPrimitive(1))) }.isFailure)
        val second = knowledge.read(request(offset = JsonPrimitive(4), limit = JsonPrimitive(2)))
        assertEquals("𠮷", second.getValue("content").jsonPrimitive.content)
        val last = knowledge.read(request(offset = second.getValue("nextOffset")))
        assertEquals("尾\r\n", last.getValue("content").jsonPrimitive.content)
        assertTrue(last.getValue("complete").jsonPrimitive.boolean)
        val eof = knowledge.read(request(offset = JsonPrimitive(text.length)))
        assertEquals("", eof.getValue("content").jsonPrimitive.content)
        assertTrue(eof.getValue("complete").jsonPrimitive.boolean)
    }

    @Test fun allowlistRejectsProfilePathsEscapesUnknownFieldsAndNonIntegerRanges() {
        val bytes = "example\n".toByteArray()
        val opened = mutableListOf<String>()
        val knowledge = RimeAssistantKnowledge { path ->
            opened += path
            when (path) {
                "source-manifest.json" -> manifest("foxy/example.md", bytes)
                "foxy/example.md" -> bytes
                else -> error("Unlisted path must never be opened: $path")
            }
        }
        listOf("../example.md", "/foxy/example.md", "foxy/../example.md", "foxy//example.md", "foxy/unknown.md", "test.yaml", "system.md", "source-manifest.json", "foxy\\example.md")
            .forEach { path -> assertTrue(path, runCatching { knowledge.read(request(path)) }.isFailure) }
        assertEquals(listOf("source-manifest.json"), opened)
        listOf(JsonPrimitive("1"), JsonPrimitive(1.5), JsonPrimitive(true), JsonNull, JsonPrimitive(-1), JsonPrimitive(2147483648L))
            .forEach { number -> assertTrue(runCatching { knowledge.read(request(offset = number)) }.isFailure) }
        listOf(JsonPrimitive("1"), JsonPrimitive(1.5), JsonPrimitive(true), JsonNull, JsonPrimitive(0), JsonPrimitive(16385), JsonPrimitive(2147483648L))
            .forEach { number -> assertTrue(runCatching { knowledge.read(request(limit = number)) }.isFailure) }
        assertTrue(runCatching { knowledge.read(request(offset = JsonPrimitive(100))) }.isFailure)
        assertTrue(runCatching { knowledge.read(JsonObject(request() + ("startLine" to JsonPrimitive(1)))) }.isFailure)
        assertTrue(runCatching { knowledge.read(JsonObject(request() + ("type" to JsonPrimitive("read_file")))) }.isFailure)
    }

    @Test fun changedBytesMalformedUtf8AndInvalidManifestCannotProduceAPage() {
        val original = "original\n".toByteArray()
        val changed = RimeAssistantKnowledge { path -> if (path == "source-manifest.json") manifest("foxy/example.md", original) else "changed\n".toByteArray() }
        assertTrue(runCatching { changed.read(request()) }.isFailure)
        val invalidUtf8 = byteArrayOf(0xc3.toByte(), 0x28)
        val malformed = RimeAssistantKnowledge { path -> if (path == "source-manifest.json") manifest("foxy/example.md", invalidUtf8) else invalidUtf8 }
        assertTrue(runCatching { malformed.read(request()) }.isFailure)
        listOf(
            "{\"version\":\"1\",\"files\":{}}",
            "{\"version\":2,\"files\":{}}",
            manifest("foxy/../example.md", original).toString(Charsets.UTF_8),
            "{\"version\":1,\"files\":{\"foxy/example.md\":\"invalid\"}}",
        ).forEach { source ->
            val knowledge = RimeAssistantKnowledge { source.toByteArray() }
            assertTrue(runCatching { knowledge.read(request()) }.isFailure)
        }
    }
}
