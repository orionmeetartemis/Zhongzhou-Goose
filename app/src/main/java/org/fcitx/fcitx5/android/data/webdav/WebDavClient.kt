/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.fcitx.fcitx5.android.clipboardsync.network.HashUtils
import org.fcitx.fcitx5.android.data.RimeUserDictionaryFiles
import org.fcitx.fcitx5.android.utils.FileUtil

/** HTTP failure with the status code kept for user-facing messages. */
class WebDavException(val status: Int, message: String) : IOException(message)

/** Version observed by the preceding PROPFIND; every PUT must be conditional across devices. */
data class UploadPrecondition(
    val expectedEtag: String? = null,
    val expectedLastModified: Long = 0L,
    val requireMissing: Boolean = false
)

/**
 * Minimal WebDAV client covering what the Rime `sync` mirror needs:
 * PROPFIND (list / stat), MKCOL (create collection), PUT (upload) and GET (download).
 */
class WebDavClient(
    private val config: WebDavConfig,
    private val client: OkHttpClient = defaultClient()
) {
    data class Entry(
        val path: String,
        val isDirectory: Boolean,
        val size: Long,
        val lastModified: Long,
        val etag: String?
    )

    /** Check the collection selected for synchronization. */
    fun checkConnection() {
        val url = config.rootUrl
        val request = authorized(
            Request.Builder().url(url).method("PROPFIND", PROPFIND_BODY)
                .header("Depth", "0")
        )
        client.newCall(request).execute().use { response ->
            if (response.code !in 200..299) throw failure("PROPFIND", url, response.code, response.message)
            val entries = parseMultiStatus(response.body?.string().orEmpty())
            check(entries.singleOrNull { it.path.isEmpty() }?.isDirectory == true) {
                "未找到指定的 WebDAV 目录"
            }
        }
    }

    /** Depth: 1 listing of [relativeDir]; a missing collection is reported as empty. */
    fun list(relativeDir: String): List<Entry> {
        val url = config.directoryUrl(relativeDir)
        val request = authorized(
            Request.Builder().url(url).method("PROPFIND", PROPFIND_BODY).header("Depth", "1")
        )
        client.newCall(request).execute().use { response ->
            if (response.code == 404) return emptyList()
            if (response.code !in 200..299) throw failure("PROPFIND", url, response.code, response.message)
            val entries = parseMultiStatus(response.body?.string().orEmpty())
            val prefix = if (relativeDir.isEmpty()) "" else "$relativeDir/"
            val children = entries.filter { it.path != relativeDir && it.path.startsWith(prefix) }
            // Some servers omit the collection itself in Depth: 1 responses.
            check(children.isNotEmpty() || entries.any { it.path == relativeDir && it.isDirectory }) {
                "未找到指定的 WebDAV 目录"
            }
            return children
        }
    }

    /** Read completed snapshots directly inside each device collection. */
    fun listSnapshots(): List<Entry> = list("").asSequence()
        .filter { it.isDirectory && RimeUserDictionaryFiles.validSyncId(it.path) }
        .map { it.path }
        .distinct()
        .flatMap { device ->
            list(device).asSequence().filter {
                !it.isDirectory && it.path.substringBefore('/') == device &&
                    RimeUserDictionaryFiles.isSyncSnapshotPath(it.path)
            }
        }.toList()

    /** PROPFIND Depth: 0 for a single file, `null` when it does not exist. */
    fun stat(relativePath: String): Entry? {
        val url = config.fileUrl(relativePath)
        val request = authorized(
            Request.Builder().url(url).method("PROPFIND", PROPFIND_BODY).header("Depth", "0")
        )
        client.newCall(request).execute().use { response ->
            if (response.code == 404) return null
            if (response.code !in 200..299) throw failure("PROPFIND", url, response.code, response.message)
            return parseMultiStatus(response.body?.string().orEmpty()).singleOrNull {
                it.path == relativePath && !it.isDirectory
            } ?: throw WebDavException(0, "WebDAV 返回的文件路径不匹配")
        }
    }

    /** MKCOL the collection and every parent directory of [relativeDir]. */
    fun ensureDirectory(relativeDir: String) {
        createCollection(config.rootUrl)
        var current = ""
        relativeDir.trim().trim('/').split('/').filter { it.isNotEmpty() }.forEach { segment ->
            current = if (current.isEmpty()) segment else "$current/$segment"
            createCollection(config.directoryUrl(current))
        }
    }

    /** A layout backup uses a single guarded PUT; sync history additionally requires verification. */
    fun upload(local: File, relativePath: String, precondition: UploadPrecondition): String? {
        val url = config.fileUrl(relativePath)
        val builder = Request.Builder().url(url)
        if (precondition.requireMissing) {
            builder.header("If-None-Match", "*")
        } else if (!builder.applyVersion(precondition.expectedEtag, precondition.expectedLastModified)) {
            throw WebDavException(0, "Cannot safely update a remote file without a version")
        }
        val request = authorized(builder.put(local.asRequestBody(OCTET_STREAM)))
        client.newCall(request).execute().use { response ->
            if (response.code !in setOf(200, 201, 204)) throw failure("PUT", url, response.code, response.message)
            return response.header("ETag")?.trim()
        }
    }

    internal fun uploadSnapshot(
        local: File,
        relativePath: String,
        observed: RemoteSnapshot?,
        expectedHash: String
    ): RemoteSnapshot {
        val condition = if (observed == null) UploadPrecondition(requireMissing = true)
            else UploadPrecondition(observed.etag, observed.lastModified)
        val uploadedTag = upload(local, relativePath, condition)
        val current = checkNotNull(stat(relativePath)) { "上传后未找到远端快照，请重新同步" }
        check(current.size < 0 || current.size == local.length()) { "上传后远端快照长度不符，请重新同步" }
        val version = RemoteSnapshot(current.size, current.lastModified, current.etag)
        // A different device may have written the same URL between PUT and PROPFIND.
        if (isStrongEtag(uploadedTag) && isStrongEtag(current.etag)) {
            check(uploadedTag == current.etag) { "上传后远端快照版本已变化，请重新同步" }
        } else {
            check(snapshotHash(relativePath, version) == expectedHash) { "上传后远端快照内容不符，请重新同步" }
        }
        return version
    }

    private fun Request.Builder.applyVersion(etag: String?, modified: Long): Boolean {
        when {
            isStrongEtag(etag) -> header("If-Match", requireNotNull(etag))
            modified > 0L -> header("If-Unmodified-Since", formatHttpDate(modified))
            else -> return false
        }
        return true
    }

    private fun <T> readRemote(relativePath: String, observed: RemoteSnapshot?, read: (InputStream) -> T): T {
        val url = config.fileUrl(relativePath)
        val builder = Request.Builder().url(url).get().header("Accept-Encoding", "identity")
        if (observed != null) builder.applyVersion(observed.etag, observed.lastModified)
        client.newCall(authorized(builder)).execute().use { response ->
            if (response.code != 200) throw failure("GET", url, response.code, response.message)
            val tag = response.header("ETag")?.trim()
            check(observed?.etag.isNullOrBlank() || tag.isNullOrBlank() || observed.etag == tag) {
                "远端快照版本已变化，请重新同步"
            }
            val modified = parseHttpDate(response.header("Last-Modified"))
            if (observed != null && observed.lastModified > 0 && modified > 0) {
                check(observed.lastModified == modified) { "远端快照修改时间已变化，请重新同步" }
            }
            val body = response.body ?: throw WebDavException(response.code, "GET $url returned no body")
            return body.byteStream().use(read)
        }
    }

    internal fun snapshotHash(relativePath: String, observed: RemoteSnapshot): String =
        readRemote(relativePath, observed) { input ->
            val (size, hash) = HashUtils.sha256AndSize(input)
            check(observed.size < 0 || observed.size == size) { "远端快照长度不符，请重新同步" }
            hash
        }

    fun download(
        relativePath: String,
        target: File,
        trustedRoot: File,
        maxBytes: Long = Long.MAX_VALUE,
        observed: RemoteSnapshot? = null,
        expectedHash: String? = null,
        beforePublish: () -> Unit = {}
    ): String = readRemote(relativePath, observed) { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        lateinit var hash: String
        // Validate the complete response before replacing the previous copy, including for
        // chunked GETs whose HTTP headers don't contain a length.
        FileUtil.writeAtomically(target, trustedRoot) { output ->
            val snapshot = if (RimeUserDictionaryFiles.isSyncSnapshotPath(relativePath)) {
                UserDictionarySnapshotValidator(relativePath.substringAfter('/'))
            } else null
            val expectedSize = observed?.size ?: -1L
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count == -1) break
                if (count > maxBytes - total) throw IOException("文件超过下载上限")
                total += count
                check(expectedSize < 0 || total <= expectedSize) { "远端快照长度不符，请重新同步" }
                snapshot?.accept(buffer, count)
                digest.update(buffer, 0, count)
                output.write(buffer, 0, count)
            }
            check(expectedSize < 0 || total == expectedSize) { "远端快照长度不符，请重新同步" }
            snapshot?.finish()
            hash = digest.digest().toHexString()
            // This server may lack both a strong ETag and a modification date. Only
            // publish the bytes that the preceding content comparison actually chose.
            check(expectedHash == null || hash == expectedHash) { "远端快照内容已变化，请重新同步" }
            beforePublish()
        }
        hash
    }

    private fun createCollection(url: String) {
        val request = authorized(Request.Builder().url(url).method("MKCOL", EMPTY_BODY))
        client.newCall(request).execute().use { response ->
            when (response.code) {
                200, 201, 204, 301, 302, 405 -> Unit
                else -> throw failure("MKCOL", url, response.code, response.message)
            }
        }
    }

    private fun authorized(builder: Request.Builder): Request {
        if (config.username.isNotBlank()) {
            builder.header(
                "Authorization",
                Credentials.basic(config.username, config.password, StandardCharsets.UTF_8)
            )
        }
        return builder.build()
    }

    private fun failure(method: String, url: String, code: Int, message: String): WebDavException =
        WebDavException(code, "$method $url -> $code ${message.trim()}")

    private fun formatHttpDate(timestamp: Long): String =
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }.format(java.util.Date(timestamp))

    // region PROPFIND parsing

    private fun parseMultiStatus(xml: String): List<Entry> {
        if (xml.isBlank()) throw WebDavException(0, "WebDAV 返回空响应")
        val document = runCatching {
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(StandardCharsets.UTF_8)))
        }.getOrElse { throw WebDavException(0, "Cannot parse PROPFIND response: ${it.message}") }

        val root = document.documentElement
        check(root.namespaceURI == DAV_NS && root.localName == "multistatus") { "无效的 WebDAV 目录响应" }
        val responses = document.getElementsByTagNameNS(DAV_NS, "response")
        val entries = mutableListOf<Entry>()
        for (index in 0 until responses.length) {
            val response = responses.item(index) as? Element ?: continue
            val href = childText(response, "href") ?: continue
            val path = config.relativePathOf(href.trim(), includeRoot = true) ?: continue
            val props = successfulProps(response)
            check(props.isNotEmpty()) { "无法读取 WebDAV 资源属性，请检查访问权限" }
            fun property(name: String) = props.firstNotNullOfOrNull { childText(it, name)?.trim() }
            val isDirectory = props.any { it.getElementsByTagNameNS(DAV_NS, "collection").length > 0 }
            val size = property("getcontentlength")?.toLongOrNull()?.takeIf { it >= 0 } ?: -1L
            val lastModified = parseHttpDate(property("getlastmodified"))
            val etag = property("getetag")?.takeIf(String::isNotEmpty)
            entries.add(Entry(path, isDirectory, size, lastModified, etag))
        }
        return entries
    }

    private fun successfulProps(response: Element): List<Element> = buildList {
        val propstats = response.getElementsByTagNameNS(DAV_NS, "propstat")
        for (index in 0 until propstats.length) {
            val propstat = propstats.item(index) as? Element ?: continue
            val status = childText(propstat, "status")?.trim() ?: continue
            if (status.split(STATUS_WHITESPACE, limit = 3).getOrNull(1) != "200") continue
            val props = propstat.getElementsByTagNameNS(DAV_NS, "prop").item(0)
            if (props is Element) add(props)
        }
    }

    private fun childText(parent: Node?, localName: String): String? {
        if (parent == null) return null
        val children = parent.childNodes
        for (index in 0 until children.length) {
            val child = children.item(index) as? Element ?: continue
            if (child.namespaceURI == DAV_NS && child.localName == localName) return child.textContent
        }
        return null
    }

    private fun parseHttpDate(value: String?): Long {
        if (value.isNullOrBlank()) return 0L
        val formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss 'GMT'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        formats.forEach { pattern ->
            val format = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
                isLenient = true
            }
            try {
                return format.parse(value.trim())?.time ?: 0L
            } catch (_: ParseException) {
                // try the next pattern
            }
        }
        return 0L
    }

    // endregion

    companion object {
        private const val DAV_NS = "DAV:"
        private val STATUS_WHITESPACE = Regex("\\s+")
        private val XML_MEDIA = "application/xml; charset=utf-8".toMediaType()
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
        private val PROPFIND_BODY = ("""
            <?xml version="1.0" encoding="utf-8"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop>
                <d:resourcetype/>
                <d:getcontentlength/>
                <d:getlastmodified/>
                <d:getetag/>
              </d:prop>
            </d:propfind>
        """.trimIndent()).toRequestBody(XML_MEDIA)
        private val EMPTY_BODY = "".toRequestBody(null)

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
