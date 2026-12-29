/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.webeditor

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.config.UserConfigFiles
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.Socket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class BridgePhoneSaveTest {
    private val validLayout = """{"rime":[[{"type":"AlphabetKey","main":"a"}]]}"""

    private fun layoutBody(layout: String) = Json.encodeToString(mapOf("profile" to "paired-pc", "json" to layout))

    private fun request(session: ImeWebEditorBridgeServer.Session, method: String, path: String,
                        body: String = "", cookie: String? = null): String = Socket("127.0.0.1", session.port).use { socket ->
        socket.soTimeout = 5000
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = "$method $path HTTP/1.1\r\nHost: 127.0.0.1:${session.port}\r\n" +
            "Content-Length: ${bytes.size}\r\n" + (cookie?.let { "Cookie: $it\r\n" } ?: "") + "\r\n"
        socket.getOutputStream().apply { write(headers.toByteArray()); write(bytes) }
        socket.getInputStream().bufferedReader().readText()
    }

    private fun withServer(block: (ImeWebEditorBridgeServer.Session, File) -> Unit) {
        ImeWebEditorBridgeServer.stop()
        val file = UserConfigFiles.textKeyboardLayoutJson("paired-pc")!!
        file.delete()
        try {
            block(ImeWebEditorBridgeServer.start(), file)
        } finally {
            ImeWebEditorBridgeServer.stop()
            file.delete()
        }
    }

    private fun pair(session: ImeWebEditorBridgeServer.Session): String {
        val paired = request(session, "POST", "/pair", "code=${session.pairingCode}")
        assertTrue(paired.startsWith("HTTP/1.1 303"))
        return paired.lineSequence().first { it.startsWith("Set-Cookie: ") }
            .removePrefix("Set-Cookie: ").substringBefore(';')
    }

    @Test fun aPairedBrowserSavesDirectlyToThePhonesLayoutFile() = withServer { session, file ->
        val body = layoutBody(validLayout)
        assertTrue(request(session, "PUT", "/api/v1/layout", body).startsWith("HTTP/1.1 401"))
        assertFalse(file.exists())
        val cookie = pair(session)
        val saved = request(session, "PUT", "/api/v1/layout", body, cookie)
        assertTrue(saved, saved.startsWith("HTTP/1.1 200"))
        val expected = Json.parseToJsonElement(validLayout)
        assertEquals(expected, Json.parseToJsonElement(file.readText()))
        val read = request(session, "GET", "/api/v1/layout?profile=paired-pc", cookie = cookie)
        assertTrue(read.startsWith("HTTP/1.1 200"))
        val result = Json.parseToJsonElement(read.substringAfter("\r\n\r\n")).jsonObject
        assertEquals(JsonPrimitive("paired-pc"), result["profile"])
        assertEquals(expected, Json.parseToJsonElement(result.getValue("json").jsonPrimitive.content))
    }

    @Test fun emptyRowsAreRejectedWithoutOverwritingThePhonesLayout() = withServer { session, file ->
        file.parentFile!!.mkdirs()
        file.writeText(validLayout)
        val rejected = request(session, "PUT", "/api/v1/layout", layoutBody("""{"rows":[]}"""), pair(session))
        assertTrue(rejected, rejected.substringAfter(' ').substringBefore(' ').toInt() in 400..599)
        val result = Json.parseToJsonElement(rejected.substringAfter("\r\n\r\n")).jsonObject
        assertEquals(JsonPrimitive(false), result["ok"])
        assertTrue(result.getValue("error").jsonPrimitive.content.contains("rows"))
        assertEquals(validLayout, file.readText())
    }
}
