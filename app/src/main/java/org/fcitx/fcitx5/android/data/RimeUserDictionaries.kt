/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.Locale

data class RimeUserDictionaryState(
    val workspace: File,
    val syncRoot: File,
    val syncId: String,
    val dictionaries: List<String>
)

enum class RimeUserDictionaryOperation(val nativeCode: Int) {
    BACKUP(0), RESTORE(1), EXPORT(2), IMPORT(3)
}

internal object RimeUserDictionaryFiles {
    const val SNAPSHOT_SUFFIX = ".userdb.tsv"
    const val LEGACY_SNAPSHOT_SUFFIX = ".userdb.txt"
    private const val DB_SUFFIX = ".userdb"
    private val reserved = Regex("CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(?:COM|LPT)[1-9¹²³]")

    fun validSyncId(id: String): Boolean =
        id.isNotEmpty() && id.toByteArray(Charsets.UTF_8).size <= 255 &&
            !id.startsWith(' ') && !id.endsWith(' ') && !id.endsWith('.') &&
            id.none { it.isISOControl() || it in "\\/:*?\"<>|" } &&
            !reserved.matches(id.substringBefore('.').trimEnd().uppercase(Locale.ROOT))

    fun dictionaries(workspace: File): List<String> = workspace.listFiles().orEmpty()
        .filter { Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) && it.name.endsWith(DB_SUFFIX) }
        .map { it.name.removeSuffix(DB_SUFFIX) }
        .filter { !it.startsWith('.') && validSyncId(it) }
        .sorted()

    fun snapshotName(dictionary: String) = "$dictionary$SNAPSHOT_SUFFIX"

    fun snapshotNames(dictionary: String): List<String> = listOf(
        snapshotName(dictionary), "$dictionary$LEGACY_SNAPSHOT_SUFFIX"
    )

    fun snapshots(root: File, dictionary: String): List<File> = devices(root)
        .flatMap { device -> snapshotNames(dictionary).map { File(device, it) } }
        .filter { Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }
        .sortedBy { it.parentFile?.name }

    fun syncSnapshots(root: File): List<File> = devices(root).flatMap { device ->
        device.listFiles().orEmpty().filter {
            isSyncSnapshotName(it.name) && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS)
        }
    }

    fun isSyncSnapshotPath(path: String): Boolean =
        validSyncId(path.substringBefore('/', "")) && isSyncSnapshotName(path.substringAfter('/'))

    private fun isSyncSnapshotName(name: String): Boolean {
        val suffix = when {
            name.endsWith(SNAPSHOT_SUFFIX) -> SNAPSHOT_SUFFIX
            name.endsWith(LEGACY_SNAPSHOT_SUFFIX) -> LEGACY_SNAPSHOT_SUFFIX
            else -> return false
        }
        return !name.startsWith('.') && !name.endsWith(".pending$suffix") && validSyncId(name)
    }

    private fun devices(root: File): List<File> = root.listFiles().orEmpty()
        .filter { validSyncId(it.name) && Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) }

    fun renameLocalDevice(root: File, previous: String, next: String, writeId: () -> Unit) {
        require(validSyncId(previous) && validSyncId(next))
        if (previous == next) return
        require(!previous.equals(next, ignoreCase = true)) { "Sync IDs must differ by more than case" }
        val source = root.toPath().resolve(previous)
        val target = root.toPath().resolve(next)
        require(!Files.exists(target, NOFOLLOW_LINKS) &&
            root.listFiles().orEmpty().none { it.name.equals(next, ignoreCase = true) }) {
            "The new sync ID is already in use"
        }
        if (Files.notExists(source, NOFOLLOW_LINKS)) {
            writeId()
            return
        }
        check(Files.isDirectory(source, NOFOLLOW_LINKS)) { "Invalid device snapshot directory" }

        val parent = checkNotNull(root.canonicalFile.parentFile) { "Invalid sync root" }
        val stage = Files.createTempDirectory(parent.toPath(), "rime-sync-id-")
        var moved = false
        var cleanup = true
        val originals = mutableListOf<String>()
        try {
            val oldFiles = Files.createDirectory(stage.resolve("original"))
            val newFiles = Files.createDirectory(stage.resolve("updated"))
            val names = Files.newDirectoryStream(source).use { stream ->
                stream.map { it.fileName.toString() }.filter {
                    isSyncSnapshotName(it)
                }
            }
            for (name in names) {
                val original = source.resolve(name)
                check(Files.isRegularFile(original, NOFOLLOW_LINKS)) { "Invalid snapshot $name" }
                rewriteOwner(original.toFile(), newFiles.resolve(name).toFile(), next)
            }

            Files.move(source, target)
            moved = true
            for (name in names) {
                Files.move(target.resolve(name), oldFiles.resolve(name))
                originals.add(name)
                Files.move(newFiles.resolve(name), target.resolve(name))
            }
            writeId()
        } catch (error: Throwable) {
            if (moved) {
                for (name in originals.asReversed()) {
                    try {
                        Files.move(stage.resolve("original").resolve(name), target.resolve(name), REPLACE_EXISTING)
                    } catch (recovery: IOException) {
                        cleanup = false
                        error.addSuppressed(recovery)
                    }
                }
                try {
                    Files.move(target, source)
                } catch (recovery: IOException) {
                    cleanup = false
                    error.addSuppressed(recovery)
                }
            }
            if (!cleanup) throw IOException("Sync ID rollback failed; original snapshots remain in $stage", error)
            throw error
        } finally {
            if (cleanup) stage.toFile().deleteRecursively()
        }
    }

    private fun rewriteOwner(source: File, target: File, owner: String) {
        val key = "#@/user_id\t"
        source.inputStream().buffered().use { input ->
            target.outputStream().buffered().use { output ->
                var hasOwner = false
                var userDb = false
                var headerSize = 0
                var byte = input.read()
                while (byte == '#'.code || byte == '\r'.code || byte == '\n'.code) {
                    val line = ByteArrayOutputStream()
                    while (byte != -1) {
                        check(++headerSize <= 256 * 1024) { "Invalid snapshot header" }
                        line.write(byte)
                        val end = byte == '\n'.code
                        byte = input.read()
                        if (end) break
                    }
                    val bytes = line.toByteArray()
                    val raw = String(bytes, Charsets.UTF_8)
                    val value = raw.trimEnd('\r', '\n')
                    check(!value.startsWith("# sync_complete")) { "Incomplete snapshot" }
                    when {
                        value.startsWith(key) -> {
                            check(!hasOwner && value.length > key.length &&
                                '\t' !in value.substring(key.length)) { "Invalid snapshot owner" }
                            output.write((key + owner + raw.substring(value.length)).toByteArray(Charsets.UTF_8))
                            hasOwner = true
                        }
                        value.startsWith("#@/db_type\t") -> {
                            check(!userDb && value == "#@/db_type\tuserdb") { "Invalid snapshot type" }
                            output.write(bytes)
                            userDb = true
                        }
                        else -> output.write(bytes)
                    }
                }
                check(hasOwner && userDb) { "Invalid user dictionary snapshot" }
                if (byte != -1) output.write(byte)
                input.copyTo(output)
            }
        }
    }
}
