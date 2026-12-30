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
import java.nio.charset.StandardCharsets
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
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
            return parseMultiStatus(response.body?.string().orEmpty())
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
            return parseMultiStatus(response.body?.string().orEmpty()).firstOrNull()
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

    fun upload(local: File, relativePath: String, precondition: UploadPrecondition) {
        val url = config.fileUrl(relativePath)
        val builder = Request.Builder().url(url)
        when {
            precondition.requireMissing -> builder.header("If-None-Match", "*")
            !precondition.expectedEtag.isNullOrBlank() ->
                builder.header("If-Match", precondition.expectedEtag)
            precondition.expectedLastModified > 0L -> builder.header(
                "If-Unmodified-Since",
                formatHttpDate(precondition.expectedLastModified)
            )
            else -> throw WebDavException(0, "Cannot safely update a remote file without a version")
        }
        val request = authorized(builder.put(local.asRequestBody(OCTET_STREAM)))
        client.newCall(request).execute().use { response ->
            if (response.code !in 200..299) throw failure("PUT", url, response.code, response.message)
        }
    }

    fun download(relativePath: String, target: File, trustedRoot: File, maxBytes: Long = Long.MAX_VALUE) {
        val url = config.fileUrl(relativePath)
        val request = authorized(Request.Builder().url(url).get())
        client.newCall(request).execute().use { response ->
            if (response.code !in 200..299) throw failure("GET", url, response.code, response.message)
            val body = response.body ?: throw WebDavException(response.code, "GET $url returned no body")
            // Keep the previous snapshot intact until the whole response has arrived and its
            // atomic replacement succeeds. The root is also checked by the engine before this
            // call, then used here to reject redirected paths and unsafe temporary files.
            FileUtil.writeAtomically(target, trustedRoot) { output ->
                val snapshot = if (RimeUserDictionaryFiles.isSyncSnapshotPath(relativePath)) {
                    UserDictionarySnapshotValidator(relativePath.substringAfter('/'))
                } else null
                body.byteStream().use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var remaining = maxBytes
                    while (true) {
                        val count = input.read(buffer)
                        if (count == -1) break
                        if (count > remaining) throw IOException("文件超过下载上限")
                        snapshot?.accept(buffer, count)
                        output.write(buffer, 0, count)
                        remaining -= count
                    }
                    snapshot?.finish()
                }
            }
        }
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
        if (xml.isBlank()) return emptyList()
        val document = runCatching {
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            }.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray(StandardCharsets.UTF_8)))
        }.getOrElse { throw WebDavException(0, "Cannot parse PROPFIND response: ${it.message}") }

        val responses = document.getElementsByTagNameNS(DAV_NS, "response")
        val entries = mutableListOf<Entry>()
        for (index in 0 until responses.length) {
            val response = responses.item(index) as? Element ?: continue
            val href = childText(response, "href") ?: continue
            val path = config.relativePathOf(href) ?: continue
            val props = successfulProps(response)
            val isDirectory = (props?.getElementsByTagNameNS(DAV_NS, "collection")?.length ?: 0) > 0
            val size = childText(props, "getcontentlength")?.toLongOrNull() ?: 0L
            val lastModified = parseHttpDate(childText(props, "getlastmodified"))
            val etag = childText(props, "getetag")
            entries.add(Entry(path, isDirectory, size, lastModified, etag))
        }
        return entries
    }

    /** The `prop` element of the first propstat that reports success. */
    private fun successfulProps(response: Element): Element? {
        val propstats = response.getElementsByTagNameNS(DAV_NS, "propstat")
        for (index in 0 until propstats.length) {
            val propstat = propstats.item(index) as? Element ?: continue
            val status = childText(propstat, "status").orEmpty()
            if (status.isNotBlank() && !status.contains(" 200 ")) continue
            val props = propstat.getElementsByTagNameNS(DAV_NS, "prop")
            if (props.length > 0) return props.item(0) as? Element
        }
        return null
    }

    private fun childText(parent: Node?, localName: String): String? {
        if (parent == null) return null
        val children = parent.childNodes
        for (index in 0 until children.length) {
            val child = children.item(index) as? Element ?: continue
            if (child.localName == localName) return child.textContent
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
