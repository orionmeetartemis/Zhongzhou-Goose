/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import org.fcitx.fcitx5.android.utils.FilePathGuard
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** Only scheme resources enter the live directory. User state is never an update asset. */
internal object WanxiangPayload {
    const val MAX_BYTES = 2L * 1024 * 1024 * 1024
    const val MAX_ENTRIES = 20_000
    private val resourceDirectories = setOf("lua", "opencc", "dicts", "custom", "data")

    fun relative(path: String): String {
        require(path.isNotEmpty() && !path.startsWith('/') && '\\' !in path && '\u0000' !in path &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." || ':' in it }) { "Invalid update path: $path" }
        return path
    }

    fun protected(path: String): Boolean {
        val parts = relative(path).lowercase(Locale.ROOT).split('/')
        val name = parts.last()
        return parts.any { it.startsWith('.') || it == "build" || it == "sync" || ".userdb" in it } ||
            name.endsWith(".custom.yaml") || name in setOf("user.yaml", "installation.yaml", "custom_phrase.txt",
                "custom_phrase.dict.yaml", "wanxiang_abbrev.dict.yaml") ||
            (name.startsWith("sequence") && name.endsWith(".txt"))
    }

    fun runtimeState(path: String): Boolean {
        val parts = relative(path).lowercase(Locale.ROOT).split('/')
        return parts.any { it.startsWith('.') || it == "build" || it == "sync" || ".userdb" in it } ||
            parts.last() in setOf("user.yaml", "installation.yaml")
    }

    fun resource(path: String, allowOverrides: Boolean = false): Boolean {
        if (if (allowOverrides) runtimeState(path) else protected(path)) return false
        val parts = path.split('/')
        return if (parts.size > 1) parts.first() in resourceDirectories
        else path.endsWith(".yaml") || path.endsWith(".lua") || path.endsWith(".gram") || path.endsWith(".dlm") || path == "version.txt" ||
            allowOverrides && path.endsWith(".txt")
    }

    fun child(root: File, path: String): File {
        relative(path)
        val file = File(root, path)
        require(!FilePathGuard.isRedirected(file)) { "Update path is redirected: $path" }
        require(file.exists() || file.parentFile?.list()?.contains(file.name) != true) { "Update path is a dangling symbolic link: $path" }
        return file
    }

    fun extract(archive: File, payload: File, dictionary: Boolean, allowOverrides: Boolean = false, checkActive: () -> Unit = {}) {
        check(payload.isDirectory || payload.mkdirs())
        val names = ZipFile(archive).use { zip ->
            zip.entries().asSequence().map { entry ->
                checkActive()
                relative(entry.name.trimEnd('/'))
            }.take(MAX_ENTRIES + 1).toList()
        }
        require(names.isNotEmpty() && names.size <= MAX_ENTRIES) { "Invalid update archive entry count" }
        val roots = names.map { it.substringBefore('/') }.distinct()
        val wrapper = roots.singleOrNull()?.takeIf { it !in resourceDirectories && names.all { n -> n == it || n.startsWith("$it/") } &&
            names.any { n -> n.startsWith("$it/") } }
        val seen = HashSet<String>()
        var bytes = payload.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        var accepted = 0
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            var count = 0
            while (true) {
                checkActive()
                val entry = zip.nextEntry ?: break
                require(++count <= MAX_ENTRIES)
                val original = relative(entry.name.trimEnd('/'))
                require(seen.add(original)) { "Duplicate archive path: $original" }
                val stripped = if (wrapper != null) original.removePrefix("$wrapper/") else original
                val path = if (dictionary && !stripped.startsWith("dicts/")) "dicts/$stripped" else stripped
                val install = !entry.isDirectory && resource(path, allowOverrides) && (!dictionary || path.endsWith(".dict.yaml"))
                val target = if (install) child(payload, path) else null
                if (target != null) check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                val output = target?.outputStream()?.buffered()
                try {
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        checkActive()
                        val n = zip.read(buffer)
                        if (n < 0) break
                        bytes += n
                        require(bytes <= MAX_BYTES) { "Update archive exceeds extraction limit" }
                        output?.write(buffer, 0, n)
                    }
                } finally { output?.close() }
                if (install) accepted++
                zip.closeEntry() // Validate CRC even for excluded entries.
            }
        }
        require(accepted > 0) { "Archive contains no scheme resources" }
        if (!dictionary) require(payload.listFiles().orEmpty().any { it.name.startsWith("wanxiang") && it.name.endsWith(".schema.yaml") }) {
            "Archive contains no Wanxiang scheme"
        }
    }

    /** Extract only the selected part of the EVO branch archive. */
    fun extractEvo(archive: File, payload: File, dictionary: Boolean, checkActive: () -> Unit = {}) {
        check(payload.isDirectory || payload.mkdirs())
        ZipFile(archive).use { zip ->
            val entries = zip.entries().asSequence().take(MAX_ENTRIES + 1).toList()
            require(entries.size in 1..MAX_ENTRIES)
            val paths = entries.map { relative(it.name.trimEnd('/')) }
            require(paths.distinct().size == paths.size) { "Duplicate archive path" }
            val wrapper = paths.map { it.substringBefore('/') }.distinct().singleOrNull()
                ?.takeIf { it.startsWith("rime-wanxiang-") }
                ?: error("Not the Wanxiang branch archive")
            val prefix = "$wrapper/"
            val schema = zip.getEntry(prefix + "wanxiang.schema.yaml") ?: error("Missing Wanxiang schema")
            require(schema.size in 1..1024 * 1024)
            require(zip.getInputStream(schema).bufferedReader().use {
                it.lineSequence().any { line -> line == "runtime_settings:" || line == "input_types:" }
            }) { "Not the EVO scheme" }
            var bytes = payload.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            var accepted = 0
            for (entry in entries) {
                checkActive()
                if (entry.isDirectory) continue
                val path = relative(entry.name.removePrefix(prefix))
                if (!resource(path, allowOverrides = true) || path.endsWith(".gram") || path.endsWith(".dlm")) continue
                val template = path in setOf("custom_phrase.dict.yaml", "wanxiang_abbrev.dict.yaml")
                val dict = path.endsWith(".dict.yaml") && !template && ('/' !in path || path.startsWith("dicts/"))
                val scheme = !path.startsWith("dicts/") &&
                    !dict && (('/' !in path && (path.endsWith(".yaml") || path == "version.txt")) ||
                     (path.substringBefore('/') in resourceDirectories &&
                      path.substringAfterLast('.').lowercase(Locale.ROOT) in setOf("lua", "yaml", "txt", "json", "bin")))
                if (if (dictionary) !dict else !scheme) continue
                val target = child(payload, path)
                check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                val crc = java.util.zip.CRC32()
                var written = 0L
                zip.getInputStream(entry).use { input ->
                    target.outputStream().buffered().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        while (true) {
                            checkActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytes += count
                            written += count
                            require(bytes <= MAX_BYTES) { "Update archive exceeds extraction limit" }
                            crc.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                    }
                }
                require(written == entry.size && crc.value == entry.crc) { "Corrupt update entry: $path" }
                accepted++
            }
            require(accepted > 0) { "No selected EVO resources in archive" }
            if (!dictionary) validateEvoDependencies(zip, prefix, payload, checkActive)
        }
    }

    /** Only follow references in this archive. Old files in a combined update must not satisfy them. */
    private fun validateEvoDependencies(zip: ZipFile, prefix: String, payload: File, checkActive: () -> Unit) {
        val yaml = WanxiangYaml()
        val required = mutableSetOf<String>()
        fun collect(key: String, node: Node) {
            when (node) {
                is MappingNode -> node.value.forEach { collect(yaml.key(it.keyNode), it.valueNode) }
                is SequenceNode -> node.value.forEach { collect(key, it) }
                is ScalarNode -> when (key) {
                    "__include", "__patch" -> when (node.value.substringBefore(":/", "")) {
                        "wanxiang_symbols" -> required += "wanxiang_symbols.yaml"
                        "wanxiang_emoji" -> required += "wanxiang_emoji.yaml"
                    }
                    "files" -> when (node.value) {
                        "data/abbrev.txt", "data/emoji.txt", "data/tips.txt" -> required += node.value
                    }
                }
            }
        }
        fun inspect(path: String) {
            checkActive()
            collect("", yaml.rimeDocument(WanxiangAdvancedFiles.read(child(payload, path))))
        }
        for (path in WanxiangAdvancedSession.mainSchemaFiles) {
            if (zip.getEntry(prefix + path)?.isDirectory == false) inspect(path)
        }
        fun requireResource(path: String) {
            val entry = zip.getEntry(prefix + path)
            require(entry != null && !entry.isDirectory && entry.size > 0) { "Missing EVO resource: $path" }
        }
        if ("wanxiang_symbols.yaml" in required) {
            requireResource("wanxiang_symbols.yaml")
            inspect("wanxiang_symbols.yaml")
        }
        required.forEach(::requireResource)
    }

    fun validateEvoModel(download: File) {
        val header = "Rime::EvoGrammar/2\u0000".toByteArray(Charsets.US_ASCII)
        if (download.length() !in 88L..MAX_BYTES) throw IOException("Invalid EVO model size")
        val actual = download.inputStream().use { input ->
            ByteArray(header.size).also { java.io.DataInputStream(input).readFully(it) }
        }
        if (!actual.contentEquals(header)) throw IOException("Invalid EVO DLM model")
    }

    fun evoModel(download: File, payload: File) {
        validateEvoModel(download)
        check(payload.isDirectory || payload.mkdirs())
        val model = child(payload, "wanxiang-lts-zh-hans.dlm")
        val stagedBytes = payload.walkTopDown().filter { it.isFile && it != model }.sumOf { it.length() }
        require(stagedBytes + download.length() <= MAX_BYTES) { "Update payload exceeds extraction limit" }
        download.copyTo(model, overwrite = true)
    }

    fun model(download: File, payload: File) {
        val header = "Rime::Grammar/1.0".toByteArray(Charsets.US_ASCII)
        val actual = download.inputStream().use { input -> ByteArray(header.size).also { require(input.read(it) == it.size) } }
        if (!actual.contentEquals(header)) throw IOException("Invalid Rime grammar model")
        check(payload.isDirectory || payload.mkdirs())
        download.copyTo(child(payload, "wanxiang-lts-zh-hans.gram"), overwrite = true)
    }
}
