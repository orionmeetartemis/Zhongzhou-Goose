/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.serialization.json.jsonPrimitive
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking

class JsClipboardSyncLanTest {

    @Test fun datagramsRequireAPrivateSourceAndCompletePayload() {
        val privatePeer = InetAddress.getByName("192.168.1.100")
        assertTrue(JsClipboardSyncLanHost.acceptsDatagram(privatePeer, 8192))
        assertTrue(!JsClipboardSyncLanHost.acceptsDatagram(privatePeer, 8193))
        assertTrue(!JsClipboardSyncLanHost.acceptsDatagram(InetAddress.getByName("203.0.113.1"), 40))
        assertTrue(!JsClipboardSyncLanHost.acceptsDatagram(InetAddress.getLoopbackAddress(), 40))
    }

    @Test
    fun privateIpv4IsLan() {
        listOf("10.0.0.1", "172.16.0.1", "172.31.255.254", "192.168.1.10").forEach { host ->
            assertEquals(host, JsClipboardSyncLanAddress.Kind.LAN, JsClipboardSyncLanAddress.classify(InetAddress.getByName(host)))
        }
    }

    @Test
    fun publicIpv4IsDenied() {
        listOf("8.8.8.8", "1.1.1.1", "172.32.0.1", "192.169.0.1").forEach { host ->
            assertEquals(host, JsClipboardSyncLanAddress.Kind.DENIED, JsClipboardSyncLanAddress.classify(InetAddress.getByName(host)))
        }
    }

    @Test
    fun loopbackMulticastAndAnyAreDenied() {
        listOf("127.0.0.1", "0.0.0.0", "224.0.0.1").forEach { host ->
            assertEquals(host, JsClipboardSyncLanAddress.Kind.DENIED, JsClipboardSyncLanAddress.classify(InetAddress.getByName(host)))
        }
    }

    @Test
    fun uniqueLocalIpv6IsLanAndGlobalIsDenied() {
        assertEquals(JsClipboardSyncLanAddress.Kind.LAN, JsClipboardSyncLanAddress.classify(InetAddress.getByName("fd00::1")))
        assertEquals(JsClipboardSyncLanAddress.Kind.LAN, JsClipboardSyncLanAddress.classify(InetAddress.getByName("fc00::1")))
        assertEquals(JsClipboardSyncLanAddress.Kind.DENIED, JsClipboardSyncLanAddress.classify(InetAddress.getByName("2001:4860:4860::8888")))
        assertEquals(JsClipboardSyncLanAddress.Kind.DENIED, JsClipboardSyncLanAddress.classify(InetAddress.getByName("::1")))
    }

    @Test
    fun requireLanRejectsMixedAnswers() {
        try {
            JsClipboardSyncLanAddress.requireLan("mixed.example") {
                arrayOf(InetAddress.getByName("192.168.0.5"), InetAddress.getByName("8.8.8.8"))
            }
            fail("mixed answer must be rejected")
        } catch (e: IllegalArgumentException) {
            assertNotNull(e.message)
        }
    }

    @Test
    fun requireLanRejectsEmptyAnswer() {
        try {
            JsClipboardSyncLanAddress.requireLan("empty.example") { emptyArray() }
            fail("empty answer must be rejected")
        } catch (e: IllegalArgumentException) {
            assertEquals("LAN host does not resolve", e.message)
        }
    }

    @Test
    fun requireLanRejectsNonHostText() {
        listOf("", "  ", "http://192.168.0.1", "192.168.0.1/x", "a b").forEach { host ->
            try {
                JsClipboardSyncLanAddress.requireLan(host) { arrayOf(InetAddress.getByName("192.168.0.1")) }
                fail("must reject " + host)
            } catch (e: IllegalArgumentException) {
                assertNotNull(e.message)
            }
        }
    }

    @Test
    fun requireLanReturnsNormalizedHost() {
        val resolved = JsClipboardSyncLanAddress.requireLan("Peer.Local.") {
            arrayOf(InetAddress.getByName("10.1.2.3"))
        }
        assertEquals("peer.local", resolved)
    }

    @Test
    fun resolveLanReturnsTheAddressThatPassedTheCheck() {
        val resolved = JsClipboardSyncLanAddress.resolveLan("peer.local") {
            arrayOf(InetAddress.getByName("192.168.0.7"))
        }
        assertEquals("peer.local", resolved.host)
        assertEquals("192.168.0.7", resolved.address.hostAddress)
    }

    @Test
    fun resolveLanRejectsWhenAnyAnswerEscapesTheLan() {
        try {
            JsClipboardSyncLanAddress.resolveLan("rebind.example") {
                arrayOf(InetAddress.getByName("192.168.0.7"), InetAddress.getByName("203.0.113.9"))
            }
            fail("a mixed answer must be rejected before any connection")
        } catch (e: IllegalArgumentException) {
            assertEquals("LAN access denied", e.message)
        }
    }

    @Test
    fun malformedResolutionIsRejected() {
        try {
            JsClipboardSyncLanAddress.requireLan("broken.example") { throw IllegalStateException("dns") }
            fail("resolution failure must be rejected")
        } catch (e: IllegalArgumentException) {
            assertEquals("LAN host does not resolve", e.message)
        }
    }

    @Test
    fun normalizeFingerprintAcceptsHexAndColonForms() {
        val bare = "AB".repeat(32)
        val colon = bare.chunked(2).joinToString(":")
        assertEquals(bare.lowercase(), JsClipboardSyncLanTls.normalizeFingerprint(colon))
        assertEquals(bare.lowercase(), JsClipboardSyncLanTls.normalizeFingerprint(bare))
        assertEquals(bare.lowercase(), JsClipboardSyncLanTls.normalizeFingerprint(bare.lowercase()))
        assertEquals("", JsClipboardSyncLanTls.normalizeFingerprint("not-a-fingerprint"))
        assertEquals("", JsClipboardSyncLanTls.normalizeFingerprint("AB:CD"))
    }

    @Test
    fun generatedIdentityIsSelfSignedAndIdentifiable() {
        val identity = JsClipboardSyncLanTls.generateIdentity("foxy-lan")
        identity.certificate.verify(identity.certificate.publicKey)
        val id = JsClipboardSyncLanTls.publicKeyId(identity.certificate)
        assertEquals(64, id.length)
        assertEquals(id, id.lowercase())
        val fingerprint = JsClipboardSyncLanTls.fingerprint(identity.certificate)
        assertEquals(64, fingerprint.length)
        assertEquals(fingerprint, fingerprint.lowercase())
        assertEquals(fingerprint, JsClipboardSyncLanTls.normalizeFingerprint(fingerprint))
    }

    @Test fun layeredServerRequiresPeerCertificateAndNegotiatesWithClient() = runBlocking {
        val server = JsClipboardSyncLanTls.generateIdentity("server")
        val client = JsClipboardSyncLanTls.generateIdentity("client")
        val address = InetAddress.getLoopbackAddress()
        ServerSocket(0, 1, address).use { listener ->
            val accepted = async(Dispatchers.IO) {
                listener.accept().use { socket ->
                    val factory = JsClipboardSyncLanTls.serverSocketFactory(server)
                    (factory.createSocket(socket, address.hostAddress, socket.port, true) as SSLSocket).use { ssl ->
                        ssl.soTimeout = 5000
                        assertTrue(!ssl.useClientMode && ssl.needClientAuth)
                        ssl.startHandshake()
                        assertEquals(client.certificate, ssl.session.peerCertificates.first())
                    }
                }
            }
            Socket(address, listener.localPort).use { socket ->
                val factory = JsClipboardSyncLanTls.clientSocketFactory(client)
                (factory.createSocket(socket, address.hostAddress, socket.port, true) as SSLSocket).use { ssl ->
                    ssl.soTimeout = 5000
                    ssl.startHandshake()
                    assertEquals(server.certificate, ssl.session.peerCertificates.first())
                    accepted.await()
                }
            }
        }
    }

    @Test
    fun identitySurvivesKeystoreRoundTrip() {
        val identity = JsClipboardSyncLanTls.generateIdentity("foxy-lan")
        val out = ByteArrayOutputStream()
        JsClipboardSyncLanTls.saveIdentity(identity, out)
        val loaded = JsClipboardSyncLanTls.loadIdentity(out.toByteArray())
        assertEquals(
            JsClipboardSyncLanTls.publicKeyId(identity.certificate),
            JsClipboardSyncLanTls.publicKeyId(loaded.certificate),
        )
        assertEquals(
            JsClipboardSyncLanTls.fingerprint(identity.certificate),
            JsClipboardSyncLanTls.fingerprint(loaded.certificate),
        )
    }

    @Test
    fun pemWrapsAtSixtyFourColumns() {
        val identity = JsClipboardSyncLanTls.generateIdentity("foxy-lan")
        val text = JsClipboardSyncLanTls.pem(identity.certificate)
        assertTrue(text.startsWith("-----BEGIN CERTIFICATE-----\n"))
        assertTrue(text.trimEnd().endsWith("-----END CERTIFICATE-----"))
        val body = text.substringAfter("-----BEGIN CERTIFICATE-----\n").substringBefore("-----END CERTIFICATE-----")
        body.lines().filter { it.isNotEmpty() }.forEach { assertTrue(it.length <= 64) }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = android.app.Application::class)
class JsClipboardSyncLanHostTest {
    @Test fun waitingForIncomingLinesAllowsWritesAndEofDeliversClosed() = runBlocking {
        val host = JsClipboardSyncLanHost(RuntimeEnvironment.getApplication(), "js:fixture")
        val events = LinkedBlockingQueue<String>()
        host.setEventListener { events.offer(it.getValue("type").jsonPrimitive.content) }
        val waiting = CountDownLatch(1)
        val eof = CountDownLatch(1)
        val sent = ByteArrayOutputStream()
        val socket = object : Socket() {
            override fun getInetAddress(): InetAddress = InetAddress.getByName("192.168.1.10")
            override fun getOutputStream() = sent
            override fun getInputStream() = object : InputStream() {
                override fun read(): Int {
                    waiting.countDown()
                    eof.await(5, TimeUnit.SECONDS)
                    return -1
                }
            }
        }
        try {
            val id = host.registerStream(socket)
            host.watchLines(id)
            assertTrue(waiting.await(2, TimeUnit.SECONDS))
            val sending = async(Dispatchers.IO) { host.sendLine(id, "hello") }
            kotlinx.coroutines.withTimeout(2000) { sending.await() }
            assertEquals("hello\n", sent.toString("UTF-8"))
            eof.countDown()
            assertEquals("closed", events.poll(2, TimeUnit.SECONDS))
            assertTrue(socket.isClosed)
        } finally {
            eof.countDown()
            host.closeAll()
        }
    }

    @Test fun incomingStreamsAndOneShotTransfersEnforcePeerRequirements() = runBlocking {
        val host = JsClipboardSyncLanHost(RuntimeEnvironment.getApplication(), "js:fixture")
        try {
            val socket = object : Socket() {
                override fun getInetAddress(): InetAddress = InetAddress.getByName("203.0.113.1")
            }
            assertTrue(runCatching { host.registerStream(socket) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching {
                host.serveBytes(3000, 3000, byteArrayOf(1), "")
            }.exceptionOrNull() is IllegalArgumentException)
        } finally { host.closeAll() }
    }
}
