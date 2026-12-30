/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/**
 * Connection settings for the WebDAV collection that mirrors the Rime `sync` directory.
 *
 * [baseUrl] is what the server root (or a user collection) is, [remoteDir] is the directory
 * created below it, e.g. `https://dav.jianguoyun.com/dav/` + `中州鹅/rime-sync`.
 */
data class WebDavConfig(
    val baseUrl: String,
    val remoteDir: String,
    val username: String,
    val password: String
) {
    /** Base URL with exactly one trailing slash. */
    val normalizedBaseUrl: String
        get() = baseUrl.trim().trimEnd('/') + "/"

    /** Remote directory with no leading/trailing slash and no empty segments. */
    val normalizedRemoteDir: String
        get() = remoteDir.trim().split('/')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("/")

    /** URL of the remote collection that mirrors the local `sync` directory. */
    val rootUrl: String
        get() = if (normalizedRemoteDir.isEmpty()) normalizedBaseUrl
        else normalizedBaseUrl + encodePath(normalizedRemoteDir) + "/"

    /** Percent-encoded path component of [rootUrl], always ending with `/`. */
    val rootPath: String
        get() = runCatching { URI(rootUrl).rawPath }.getOrNull().orEmpty()
            .let { if (it.endsWith("/")) it else "$it/" }

    /** Absolute URL of a file inside the mirrored collection. */
    fun fileUrl(relativePath: String): String = rootUrl + encodePath(relativePath)

    /** Directory URL for a relative directory path, `""` meaning the collection itself. */
    fun directoryUrl(relativeDir: String): String {
        val path = relativeDir.trim().trim('/')
        return if (path.isEmpty()) rootUrl else rootUrl + encodePath(path) + "/"
    }

    fun isValid(): Boolean {
        val trimmed = baseUrl.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return false
        val host = runCatching { URI(normalizedBaseUrl).host }.getOrNull()
        return !host.isNullOrBlank()
    }

    /** Turns an absolute or path-only `href` from a PROPFIND response into a relative path. */
    fun relativePathOf(href: String): String? {
        if (href.isBlank()) return null
        val rawPath = runCatching { URI(href).rawPath }.getOrNull()
            ?: href.substringBefore('?').substringBefore('#')
        val root = rootPath
        val normalizedPath = normalizePercentEncoding(rawPath)
        val normalizedRoot = normalizePercentEncoding(root)
        if (!normalizedPath.startsWith(normalizedRoot)) return null
        val raw = normalizedPath.removePrefix(normalizedRoot).trimEnd('/')
        if (raw.isEmpty()) return null
        val rawSegments = raw.split('/')
        if (rawSegments.any(String::isEmpty)) return null
        val decodedSegments = ArrayList<String>(rawSegments.size)
        for (segment in rawSegments) {
            // URLDecoder implements form decoding, where '+' means a space. In a URI path it is
            // a literal plus, so escape it before decoding percent-encoded UTF-8 bytes.
            val decoded = runCatching {
                URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8")
            }.getOrNull() ?: return null
            // Encoded separators and dot segments must not become filesystem path traversal.
            if (decoded.isEmpty() || decoded == "." || decoded == ".." ||
                decoded.contains('/') || decoded.contains('\\') || decoded.contains('\u0000')
            ) {
                return null
            }
            decodedSegments.add(decoded)
        }
        return decodedSegments.joinToString("/")
    }

    companion object {
        private val encodedOctet = Regex("%[0-9a-fA-F]{2}")

        /** Hex digits in percent escapes are case-insensitive; URL path characters are not. */
        private fun normalizePercentEncoding(path: String): String =
            encodedOctet.replace(path) { it.value.uppercase(Locale.ROOT) }

        /** Percent-encodes every path segment, keeping `/` as separator. */
        fun encodePath(path: String): String = path.split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { segment ->
                URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }

        /** Decodes path segments while rejecting encoded separators and traversal. */
        fun decodePath(path: String): String? {
            val rawSegments = path.split('/')
            if (rawSegments.any(String::isEmpty)) return null
            val decodedSegments = rawSegments.map { segment ->
                runCatching { URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8") }
                    .getOrNull()?.takeIf { decoded ->
                        decoded.isNotEmpty() && decoded != "." && decoded != ".." &&
                            decoded.none { it == '/' || it == '\\' || it == '\u0000' }
                    } ?: return null
            }
            return decodedSegments.joinToString("/")
        }
    }
}

/** Editable server authority, optional base path and selected remote folder. */
internal data class WebDavAddress(
    val scheme: String = "https",
    val host: String = "",
    val port: String = "",
    val directory: String = "",
    val basePath: String = ""
) {
    val portHint: String
        get() = port.ifEmpty { if (scheme == "http") "80" else "443" }

    val origin: String
        get() = "$scheme://$host" + (if (port.isEmpty()) "" else ":$port") + "/" +
            WebDavConfig.encodePath(basePath) + if (basePath.isBlank()) "" else "/"

    fun relativeDirectory(): String? {
        val path = directory.trim().trim('/')
        if (directory.trim().startsWith('/')) return null
        if (path.isEmpty()) return ""
        val segments = path.split('/').map(String::trim)
        if (!segments.all { segment ->
            segment.isNotEmpty() && segment != "." && segment != ".." &&
                segment.none { it == '\\' || it.isISOControl() }
        }) return null
        return segments.joinToString("/")
    }

    fun resolve(): WebDavAddress? {
        val input = host.trim()
        val hasScheme = "://" in input
        val parsed = fromUrl(if (hasScheme) input else "$scheme://$input") ?: return null
        val requestedPort = if (hasScheme) parsed.port else port.trim().ifEmpty { parsed.port }
        val normalizedPort = if (requestedPort.isEmpty()) "" else {
            if (requestedPort.any { it !in '0'..'9' }) return null
            requestedPort.toIntOrNull()?.takeIf { it in 1..65535 }?.toString() ?: return null
        }
        return parsed.copy(
            port = normalizedPort,
            directory = directory,
            basePath = if (hasScheme) parsed.basePath else parsed.basePath.ifEmpty { basePath }
        )
    }

    companion object {
        fun fromUrl(url: String): WebDavAddress? {
            val parsed = runCatching { URI(url.trim()) }.getOrNull() ?: return null
            val scheme = parsed.scheme?.lowercase(Locale.ROOT) ?: return null
            val host = parsed.host ?: return null
            if ((scheme != "http" && scheme != "https") || parsed.rawUserInfo != null ||
                parsed.rawQuery != null || parsed.rawFragment != null || parsed.port == 0 ||
                parsed.port > 65535 || parsed.rawAuthority.endsWith(':')) return null
            val rawPath = parsed.rawPath.orEmpty().trim('/')
            val basePath = if (rawPath.isEmpty()) "" else WebDavConfig.decodePath(rawPath) ?: return null
            return WebDavAddress(
                scheme = scheme,
                host = host,
                port = parsed.port.takeIf { it >= 0 }?.toString().orEmpty(),
                basePath = basePath
            )
        }
    }
}
