/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import java.nio.charset.StandardCharsets
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pure-JVM checks for the clipboard-sync crypto primitives.
 *
 * The SHA3-512 vectors are the published FIPS 202 digests; the PBKDF2 vector was produced by an
 * independent PBKDF2-HMAC-SHA256 implementation for the exact ClipCascade layout
 * (`utf8(username) + utf8(password) + utf8(salt)` as salt material, password as PBE password). No
 * test prints a key, a secret or a plaintext.
 */
class JsClipboardSyncCryptoTest {
    private val secretField = "token"
    private val secret = "correct horse battery staple"
    private val key = base64(ByteArray(32) { index -> (index * 7 + 1).toByte() })
    private val nonce = base64(ByteArray(12) { index -> (index * 11 + 3).toByte() })
    private val payload = "clipboard text with ünïcode 剪贴板"
    private val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)

    @Test fun sha3512MatchesOfficialVectors() {
        // FIPS 202 SHA3-512 of the empty string, Base64 of the 64 digest bytes. The expectation is
        // a literal because Android has no SHA3-512 provider: the host carries its own Keccak-512.
        assertEquals(
            "pp9zzKI6msXItWfcGFp1bpfJghZP4lhZ4NHcwUdcgKYVshI68fX5TBHj6UAsOsVY9QAZnZW20+MBdYWGKB3NJg==",
            base64(JsClipboardSyncCrypto.sha3_512(ByteArray(0)))
        )
        // FIPS 202 SHA3-512 of "abc", reached through the host helper.
        assertEquals(
            "b751850b1a57168a5693cd924b6b096e08f621827444f70d884f5d0240d2712e" +
                "10e116e9192af3c91a7ec57647e3934057340b4cf408d5a56592f8274eec53f0",
            JsClipboardSyncCrypto.sha3_512Secret(secretField) { "abc" }
        )
        assertEquals(128, JsClipboardSyncCrypto.sha3_512Hex("abc").length)
        assertNotEquals(
            JsClipboardSyncCrypto.sha3_512Secret(secretField) { "abc" },
            JsClipboardSyncCrypto.sha3_512Secret(secretField) { "abd" }
        )
        // The empty vector is unreachable through the helper by design: a blank secret is reported
        // as missing, never digested into the well-known empty-input digest.
        val error = assertThrows { JsClipboardSyncCrypto.sha3_512Secret(secretField) { "" } }
        assertTrue(error is JsClipboardSyncSecretMissingException)
    }

    @Test fun pbkdf2MatchesKnownVector() {
        // password "password"; salt material is
        // utf8("user") + utf8("password") + utf8("salt") + decode(base64("salt")).
        assertEquals("vcZx27wOHNgVTqQvNsKqrl6bXyKOTCK0nzXKndpVbO8=", derive())
        assertEquals(derive(), derive())
    }

    @Test fun pbkdf2KeyLengthSelectsDerivedSize() {
        assertEquals("vcZx27wOHNgVTqQvNsKqrg==", derive(keyLengthBits = 128))
        assertEquals("vcZx27wOHNgVTqQvNsKqrl6bXyKOTCK0nzXKndpVbO8=", derive(keyLengthBits = 256))
        assertEquals(
            "vcZx27wOHNgVTqQvNsKqrl6bXyKOTCK0nzXKndpVbO9Fy5+0onBufwqceHc6UipExlV2etmgIaidQLxvH8cALQ==",
            derive(keyLengthBits = 512)
        )
        assertEquals(16, Base64.getDecoder().decode(derive(keyLengthBits = 128)).size)
        assertEquals(32, Base64.getDecoder().decode(derive(keyLengthBits = 256)).size)
        assertEquals(64, Base64.getDecoder().decode(derive(keyLengthBits = 512)).size)
    }

    @Test fun pbkdf2BlankSaltFallsBackToSaltText() {
        // An empty or whitespace-only Base64 salt means "no server salt": no salt bytes are
        // appended, so the material ends after saltText.
        assertEquals("o5x5tAl9x9cXV4dDOnP5if7RgerpgZhR8ewI0Qb4KVE=", derive(saltBase64 = ""))
        assertEquals(derive(saltBase64 = ""), derive(saltBase64 = "   "))
        // A decoded server salt is appended after saltText, so it changes the result.
        assertNotEquals(derive(saltBase64 = ""), derive())
        assertNotEquals(derive(), derive(saltBase64 = base64(ByteArray(8) { 1 })))
        assertNotEquals(derive(), derive(saltText = "other"))
        // Non-empty base64 that decodes to zero bytes falls back as well.
        assertThrows { derive(saltBase64 = "not base64!!") }
    }

    @Test fun pbkdf2ClampsRoundsIntoRange() {
        // The official implementation clamps instead of rejecting, so out-of-range requests must
        // still derive a key: everything at or below 1 collapses to one round, everything above
        // 2_000_000 collapses to the ceiling.
        assertEquals(derive(rounds = 1), derive(rounds = 0))
        assertEquals(derive(rounds = 1), derive(rounds = -1))
        assertEquals(derive(rounds = 2_000_000), derive(rounds = 2_000_001))
        assertEquals(derive(rounds = 2_000_000), derive(rounds = Int.MAX_VALUE))
        assertEquals(derive(rounds = 2_000_000), derive(rounds = 4_000_000))
        // In-range values are not clamped, including the documented plugin default region.
        assertNotEquals(derive(rounds = 2_000_000), derive(rounds = 600_001))
        listOf(0, -1, 999, 600_001, Int.MAX_VALUE).forEach { rounds ->
            assertEquals("rounds=$rounds", 32, Base64.getDecoder().decode(derive(rounds = rounds)).size)
        }
        // In-range values keep their own derivation and differ from the clamped neighbours.
        assertNotEquals(derive(rounds = 999), derive(rounds = 1_000))
        assertNotEquals(derive(rounds = 1), derive(rounds = 2))
        assertNotEquals(derive(rounds = 1_000), derive(rounds = 1_001))
        assertEquals(32, Base64.getDecoder().decode(derive(rounds = 600_000)).size)
    }

    @Test fun pbkdf2ClampsKeyLengthIntoRange() {
        // Bits are clamped to 128..512 without further rounding; the providers in use derive
        // floor(bits/8) bytes for unaligned lengths and PBKDF2 output is prefix-stable, so the
        // byte count below is the whole observable contract.
        assertEquals(16, Base64.getDecoder().decode(derive(keyLengthBits = 0)).size)
        assertEquals(16, Base64.getDecoder().decode(derive(keyLengthBits = 64)).size)
        assertEquals(16, Base64.getDecoder().decode(derive(keyLengthBits = 127)).size)
        assertEquals(16, Base64.getDecoder().decode(derive(keyLengthBits = -256)).size)
        assertEquals(31, Base64.getDecoder().decode(derive(keyLengthBits = 255)).size)
        assertEquals(48, Base64.getDecoder().decode(derive(keyLengthBits = 384)).size)
        assertEquals(64, Base64.getDecoder().decode(derive(keyLengthBits = 512)).size)
        assertEquals(64, Base64.getDecoder().decode(derive(keyLengthBits = 1024)).size)
        assertEquals(64, Base64.getDecoder().decode(derive(keyLengthBits = Int.MAX_VALUE)).size)
        assertNotEquals(derive(keyLengthBits = 256), derive(keyLengthBits = 128))
    }

    @Test fun pbkdf2RejectsOversizedTextInputs() {
        val limit = 512
        assertThrows { derive(username = "u".repeat(limit + 1)) }
        assertThrows { derive(saltText = "s".repeat(limit + 1)) }
        // 512 bytes built from three-byte characters is accepted, 513 bytes is not.
        assertEquals(32, Base64.getDecoder().decode(derive(saltText = "盐".repeat(170) + "ab")).size)
        assertThrows { derive(saltText = "盐".repeat(171)) }
        // The secret itself is bounded separately.
        assertThrows {
            JsClipboardSyncCrypto.derivePbkdf2(secretField, "", 1_000, 256, "user", "salt") {
                "s".repeat(JsClipboardSyncCrypto.MAX_PAYLOAD_BYTES + 1)
            }
        }
    }

    @Test fun invalidSecretFieldIsRejectedBeforeAnyLookup() {
        var looked = false
        val error = assertThrows {
            JsClipboardSyncCrypto.sha3_512Secret("bad field with spaces") { field ->
                looked = true
                field
            }
        }
        assertTrue(error is IllegalArgumentException)
        assertFalse(looked)
        // The rejection names the kind of field but never echoes what the script passed in.
        assertFalse(error.message.orEmpty().contains("bad field"))
        assertThrows {
            JsClipboardSyncCrypto.sha3_512Secret("a".repeat(JsClipboardSyncCrypto.MAX_SECRET_FIELD_LENGTH + 1)) {
                "secret"
            }
        }
    }

    @Test fun missingSecretIsReportedByFieldOnly() {
        val digestError = assertThrows { JsClipboardSyncCrypto.sha3_512Secret(secretField) { null } }
        assertTrue(digestError is JsClipboardSyncSecretMissingException)
        assertEquals(secretField, (digestError as JsClipboardSyncSecretMissingException).field)
        val deriveError = assertThrows {
            JsClipboardSyncCrypto.derivePbkdf2(secretField, "", 1_000, 256, "user", "salt") { null }
        }
        assertTrue(deriveError is JsClipboardSyncSecretMissingException)
        assertEquals(secretField, (deriveError as JsClipboardSyncSecretMissingException).field)
        // The message names the field, never the secret.
        assertFalse(digestError.message.orEmpty().contains(secret))
        assertTrue(digestError.message.orEmpty().contains(secretField))
    }

    @Test fun aesGcmRoundTripThroughJsonEnvelope() {
        val envelope = JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), nonce, 16)
        assertTrue(envelope.startsWith("{\"nonce\":\""))
        assertTrue(envelope.endsWith("\"}"))
        assertTrue(envelope.contains("\",\"ciphertext\":\""))
        assertTrue(envelope.contains("\",\"tag\":\""))
        assertEquals(2, envelope.split("\"nonce\":").size)
        assertEquals(nonce, jsonField(envelope, "nonce"))
        val ciphertext = jsonField(envelope, "ciphertext")
        val tag = jsonField(envelope, "tag")
        assertEquals(payloadBytes.size, Base64.getDecoder().decode(ciphertext).size)
        assertEquals(16, Base64.getDecoder().decode(tag).size)
        val sealed = jsonField(envelope, "sealed")
        assertEquals(payload, utf8(JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, sealed, "")))
        assertEquals(payload, utf8(JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, ciphertext, tag)))
        // A fixed nonce makes the envelope deterministic.
        assertEquals(envelope, JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), nonce, 16))
        // An empty plaintext seals to a tag only and still round-trips.
        val empty = JsClipboardSyncCrypto.aesGcmEncrypt(key, "", nonce, 16)
        assertEquals("", jsonField(empty, "ciphertext"))
        assertEquals("", JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, "", jsonField(empty, "tag")))
    }

    @Test fun aesGcmBlankNonceIsRandomPerCall() {
        val first = JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), "", 12)
        val second = JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), "", 16)
        val firstNonce = jsonField(first, "nonce")
        val secondNonce = jsonField(second, "nonce")
        assertEquals(12, Base64.getDecoder().decode(firstNonce).size)
        assertEquals(16, Base64.getDecoder().decode(secondNonce).size)
        assertNotEquals(firstNonce, secondNonce)
        assertNotEquals(jsonField(first, "ciphertext"), jsonField(second, "ciphertext"))
        // Each generated nonce is reported back and decrypts its own envelope.
        assertEquals(
            payload,
            utf8(JsClipboardSyncCrypto.aesGcmDecrypt(key, firstNonce, jsonField(first, "ciphertext"), jsonField(first, "tag")))
        )
        assertEquals(
            payload,
            utf8(JsClipboardSyncCrypto.aesGcmDecrypt(key, secondNonce, jsonField(second, "ciphertext"), jsonField(second, "tag")))
        )
        // Whitespace is blank too, so it also asks for a random nonce.
        val blank = JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), "   ", 16)
        assertNotEquals(firstNonce, jsonField(blank, "nonce"))
    }

    @Test fun aesGcmRejectsNonceOutsideFoxyRange() {
        val envelope = JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), nonce, 16)
        listOf(8, 11, 17).forEach { size ->
            assertTrue("nonce=$size", assertThrows {
                JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), base64(ByteArray(size)), 16)
            } is IllegalArgumentException)
            assertTrue("nonce=$size", assertThrows {
                JsClipboardSyncCrypto.aesGcmDecrypt(
                    key,
                    base64(ByteArray(size)),
                    jsonField(envelope, "ciphertext"),
                    jsonField(envelope, "tag")
                )
            } is IllegalArgumentException)
        }
    }

    @Test fun aesGcmChecksGeneratedNonceLengthAndKeepsFullTag() {
        listOf(0, 11, 17, 32).forEach { size ->
            assertTrue("nonce=$size", assertThrows {
                JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), "", size)
            } is IllegalArgumentException)
        }
        val envelope = JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), nonce, 16)
        val ciphertext = jsonField(envelope, "ciphertext")
        // Only a full 128-bit tag is accepted on the decrypt path.
        listOf(12, 15, 17).forEach { size ->
            assertTrue("tag=$size", assertThrows {
                JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, ciphertext, base64(ByteArray(size)))
            } is IllegalArgumentException)
        }
    }

    @Test fun aesGcmRejectsIllegalKeyLengths() {
        val envelope = JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), nonce, 16)
        val ciphertext = jsonField(envelope, "ciphertext")
        val tag = jsonField(envelope, "tag")
        listOf(0, 8, 15, 17, 20, 31, 33, 64).forEach { size ->
            val candidate = base64(ByteArray(size) { 4 })
            assertTrue("key=$size", assertThrows {
                JsClipboardSyncCrypto.aesGcmEncrypt(candidate, utf8Base64(payload), nonce, 16)
            } is IllegalArgumentException)
            assertTrue("key=$size", assertThrows {
                JsClipboardSyncCrypto.aesGcmDecrypt(candidate, nonce, ciphertext, tag)
            } is IllegalArgumentException)
        }
        // The three AES key sizes stay usable end to end.
        listOf(16, 24, 32).forEach { size ->
            val candidate = base64(ByteArray(size) { 4 })
            val sealed = JsClipboardSyncCrypto.aesGcmEncrypt(candidate, utf8Base64(payload), nonce, 16)
            assertEquals(
                payload,
                utf8(
                    JsClipboardSyncCrypto.aesGcmDecrypt(
                        candidate, nonce, jsonField(sealed, "ciphertext"), jsonField(sealed, "tag")
                    )
                )
            )
        }
    }

    @Test fun aesGcmRejectsOversizedCiphertext() {
        val limit = JsClipboardSyncCrypto.MAX_PAYLOAD_BYTES
        val oversized = base64(ByteArray(limit + 1))
        assertThrows { JsClipboardSyncCrypto.aesGcmEncrypt(key, oversized, nonce, 16) }
        val envelope = JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), nonce, 16)
        val ciphertext = jsonField(envelope, "ciphertext")
        val tag = jsonField(envelope, "tag")
        // Too large to decode at all.
        assertThrows { JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, oversized, tag) }
        // A full-size plaintext must decrypt in both formats including its authentication tag.
        val maximum = base64(ByteArray(limit))
        val full = JsClipboardSyncCrypto.aesGcmEncrypt(key, maximum, nonce, 12)
        assertEquals(maximum, JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, jsonField(full, "sealed"), ""))
        assertEquals(maximum, JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, jsonField(full, "ciphertext"), jsonField(full, "tag")))
        assertThrows { JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, ciphertext, oversized) }
        assertEquals(payload, utf8(JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, ciphertext, tag)))
    }

    @Test fun aesGcmRejectsTamperedInputWithoutEchoingIt() {
        val envelope = JsClipboardSyncCrypto.aesGcmEncrypt(key, utf8Base64(payload), nonce, 16)
        val ciphertext = Base64.getDecoder().decode(jsonField(envelope, "ciphertext"))
        val tag = Base64.getDecoder().decode(jsonField(envelope, "tag"))
        val tamperedCiphertext = ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        val tamperedTag = tag.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x01).toByte() }
        val ciphertextError = assertThrows {
            JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, base64(tamperedCiphertext), base64(tag))
        }
        val tagError = assertThrows {
            JsClipboardSyncCrypto.aesGcmDecrypt(key, nonce, base64(ciphertext), base64(tamperedTag))
        }
        val keyError = assertThrows {
            JsClipboardSyncCrypto.aesGcmDecrypt(base64(ByteArray(32) { 9 }), nonce, base64(ciphertext), base64(tag))
        }
        listOf(ciphertextError, tagError, keyError).forEach { error ->
            assertTrue(error is IllegalStateException)
            assertFalse(error is JsClipboardSyncSecretMissingException)
        }
        // Failure messages never repeat the key, the plaintext or its Base64 form.
        listOf(ciphertextError, tagError, keyError).forEach { error ->
            val message = error.message.orEmpty()
            assertFalse(message.contains(key))
            assertFalse(message.contains(payload))
            assertFalse(message.contains(utf8Base64(payload)))
            assertFalse(message.contains(secret))
        }
    }

    private fun derive(
        saltBase64: String = base64("salt".toByteArray(StandardCharsets.UTF_8)),
        rounds: Int = 1_000,
        keyLengthBits: Int = 256,
        username: String = "user",
        saltText: String = "salt",
        password: String = "password"
    ): String = JsClipboardSyncCrypto.derivePbkdf2(secretField, saltBase64, rounds, keyLengthBits, username, saltText) {
        password
    }

    private fun utf8Base64(value: String): String = base64(value.toByteArray(StandardCharsets.UTF_8))

    private fun utf8(value: String): String = String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)

    private fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun jsonField(envelope: String, name: String): String {
        val marker = "\"" + name + "\":\""
        val start = envelope.indexOf(marker)
        assertTrue("missing $name in envelope", start >= 0)
        val valueStart = start + marker.length
        val end = envelope.indexOf('"', valueStart)
        assertTrue("unterminated $name in envelope", end >= valueStart)
        return envelope.substring(valueStart, end)
    }

    private fun assertThrows(block: () -> Unit): Throwable {
        try {
            block()
        } catch (expected: Throwable) {
            return expected
        }
        fail("expected an exception")
        throw IllegalStateException("unreachable")
    }
}
