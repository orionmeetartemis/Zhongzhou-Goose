/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.security.spec.InvalidKeySpecException
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Small, secret-field based signing helper used by clipboard-sync transports. */
internal object JsClipboardSyncCrypto {
    const val MAX_SECRET_FIELD_LENGTH = 128
    const val MAX_PAYLOAD_BYTES = 1 * 1024 * 1024

    private const val MIN_PBKDF2_ROUNDS = 1
    private const val MAX_PBKDF2_ROUNDS = 1_000_000
    private const val MIN_KEY_LENGTH_BYTES = 16
    private const val MAX_KEY_LENGTH_BYTES = 64
    private const val KEY_LENGTH_STEP = 8
    private const val MIN_AES_KEY_BYTES = 16
    private const val MAX_AES_KEY_BYTES = 32
    private const val MIN_GCM_NONCE_BYTES = 8
    private const val MAX_GCM_NONCE_BYTES = 16
    private const val MIN_GCM_TAG_BYTES = 12
    private const val MAX_GCM_TAG_BYTES = 16
    private const val PBKDF2 = "PBKDF2WithHmacSHA256"
    private const val AES = "AES"
    private const val AES_GCM = "AES/GCM/NoPadding"
    private val AES_KEY_BYTES = setOf(MIN_AES_KEY_BYTES, 24, MAX_AES_KEY_BYTES)

    fun sha256Hex(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }

    fun sha256Base64(value: String): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8)))

    fun hmacSha1(secretField: String, payload: String, secretFor: (String) -> String?): ByteArray =
        hmac("HmacSHA1", secretField, payload, secretFor)

    fun hmacSha256(secretField: String, payload: String, secretFor: (String) -> String?): ByteArray =
        hmac("HmacSHA256", secretField, payload, secretFor)

    fun hmacSha1Base64(secretField: String, payload: String, secretFor: (String) -> String?): String =
        Base64.getEncoder().encodeToString(hmacSha1(secretField, payload, secretFor))

    fun hmacSha256Base64(secretField: String, payload: String, secretFor: (String) -> String?): String =
        Base64.getEncoder().encodeToString(hmacSha256(secretField, payload, secretFor))

    /**
     * SHA3-512 digest of a host-provided secret field, formatted as lowercase hexadecimal.
     *
     * The digest covers the decrypted secret value itself; the field name is only used to look the
     * secret up and never becomes part of the input.
     */
    fun sha3_512Secret(secretField: String, secretFor: (String) -> String?): String {
        val field = requireSecretField(secretField)
        val secret = requireSecret(field, secretFor)
        return hex(sha3_512(secret.toByteArray(StandardCharsets.UTF_8)))
    }

    /** Foxy exposes SHA3-512 text hashes as lowercase hexadecimal. */
    fun sha3_512Hex(value: String): String {
        require(value.length <= MAX_PAYLOAD_BYTES) { "SHA3 input exceeds its limit" }
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= MAX_PAYLOAD_BYTES) { "SHA3 input exceeds its limit" }
        return hex(sha3_512(bytes))
    }

    /**
     * PBKDF2-HMAC-SHA256 derivation over a host-provided secret field, returned as standard Base64.
     *
     * The salt follows the host semantics: UTF-8(username) ‖ UTF-8(secret) ‖ UTF-8(saltText) ‖
     * Base64-decoded(salt). `salt` therefore carries Base64-encoded bytes and `keyLength` counts
     * bytes (16..64, multiple of 8), so the PBE key size is `keyLength * 8` bits.
     */
    fun derivePbkdf2Base64(
        secretField: String,
        salt: String,
        rounds: Int,
        keyLength: Int,
        username: String,
        saltText: String,
        secretFor: (String) -> String?
    ): String {
        require(rounds in MIN_PBKDF2_ROUNDS..MAX_PBKDF2_ROUNDS) { "Invalid key derivation rounds" }
        require(keyLength in MIN_KEY_LENGTH_BYTES..MAX_KEY_LENGTH_BYTES && keyLength % KEY_LENGTH_STEP == 0) {
            "Invalid key length"
        }
        val saltBytes = decodeBase64(salt, MAX_PAYLOAD_BYTES, "salt")
        val field = requireSecretField(secretField)
        val secret = requireSecret(field, secretFor)
        val charset = StandardCharsets.UTF_8
        val usernameBytes = username.toByteArray(charset)
        val saltTextBytes = saltText.toByteArray(charset)
        val secretBytes = secret.toByteArray(charset)
        require(
            usernameBytes.size <= MAX_PAYLOAD_BYTES &&
                saltTextBytes.size <= MAX_PAYLOAD_BYTES &&
                secretBytes.size <= MAX_PAYLOAD_BYTES
        ) { "Key derivation input exceeds its limit" }
        val material = usernameBytes + secretBytes + saltTextBytes + saltBytes
        val password = secret.toCharArray()
        val spec = PBEKeySpec(password, material, rounds, keyLength * 8)
        return try {
            encodeBase64(SecretKeyFactory.getInstance(PBKDF2).generateSecret(spec).encoded)
        } finally {
            spec.clearPassword()
        }
    }

    /** AES-GCM encryption; the returned Base64 value is ciphertext ‖ tag, as produced by the JCE cipher. */
    fun aesGcmEncryptBase64(keyBase64: String, payloadBase64: String, nonceBase64: String, tagLength: Int): String {
        require(tagLength in MIN_GCM_TAG_BYTES..MAX_GCM_TAG_BYTES) { "Invalid GCM tag length" }
        val key = decodeAesKey(keyBase64)
        val nonce = decodeNonce(nonceBase64)
        val payload = decodeBase64(payloadBase64, MAX_PAYLOAD_BYTES, "payload")
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, AES), GCMParameterSpec(tagLength * 8, nonce))
        return encodeBase64(cipher.doFinal(payload))
    }

    /**
     * AES-GCM decryption; the returned Base64 value is the plaintext.
     *
     * The authentication tag is passed as real ciphertext tail, not as AAD: when `tagBase64` is
     * blank the ciphertext already ends with a 16-byte tag, otherwise the two are concatenated.
     */
    fun aesGcmDecryptBase64(
        keyBase64: String,
        nonceBase64: String,
        ciphertextBase64: String,
        tagBase64: String
    ): String {
        val key = decodeAesKey(keyBase64)
        val nonce = decodeNonce(nonceBase64)
        val ciphertext = decodeBase64(ciphertextBase64, MAX_PAYLOAD_BYTES, "ciphertext")
        val tag = if (tagBase64.isBlank()) null else decodeBase64(tagBase64, MAX_GCM_TAG_BYTES, "tag")
        if (tag != null) require(tag.size in MIN_GCM_TAG_BYTES..MAX_GCM_TAG_BYTES) { "Invalid GCM tag length" }
        val tagBits = tag?.size?.times(8) ?: (MAX_GCM_TAG_BYTES * 8)
        val sealed = if (tag == null) ciphertext else ciphertext + tag
        require(sealed.size >= tagBits / 8) { "Ciphertext is too short" }
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, AES), GCMParameterSpec(tagBits, nonce))
        return encodeBase64(cipher.doFinal(sealed))
    }

    private fun requireSecretField(secretField: String): String {
        val field = secretField.trim()
        require(field.isNotEmpty() && field.length <= MAX_SECRET_FIELD_LENGTH && FIELD.matches(field)) {
            "Invalid secret field"
        }
        return field
    }

    private fun requireSecret(field: String, secretFor: (String) -> String?): String {
        val secret = secretFor(field)?.takeIf { it.isNotEmpty() } ?: throw JsClipboardSyncSecretMissingException(field)
        require(secret.toByteArray(StandardCharsets.UTF_8).size <= MAX_PAYLOAD_BYTES) { "Secret exceeds its limit" }
        return secret
    }

    private fun decodeBase64(value: String, maxBytes: Int, what: String): ByteArray {
        val trimmed = value.trim()
        require(trimmed.length <= (maxBytes + 2) / 3 * 4) { "Invalid base64 $what" }
        val decoded = try {
            Base64.getDecoder().decode(trimmed)
        } catch (invalid: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid base64 $what")
        }
        require(decoded.size <= maxBytes) { "Invalid base64 $what" }
        return decoded
    }

    private fun encodeBase64(value: ByteArray): String = Base64.getEncoder().encodeToString(value)

    private fun decodeAesKey(keyBase64: String): ByteArray {
        val key = decodeBase64(keyBase64, MAX_AES_KEY_BYTES, "key")
        require(key.size in AES_KEY_BYTES) { "Invalid AES key length" }
        return key
    }

    private fun decodeNonce(nonceBase64: String): ByteArray {
        val nonce = decodeBase64(nonceBase64, MAX_GCM_NONCE_BYTES, "nonce")
        require(nonce.size in MIN_GCM_NONCE_BYTES..MAX_GCM_NONCE_BYTES) { "Invalid GCM nonce length" }
        return nonce
    }

    private fun hmac(algorithm: String, secretField: String, payload: String, secretFor: (String) -> String?): ByteArray {
        val field = secretField.trim()
        require(field.isNotEmpty() && field.length <= MAX_SECRET_FIELD_LENGTH && FIELD.matches(field)) { "Invalid secret field" }
        require(payload.length <= MAX_PAYLOAD_BYTES) { "Signing payload exceeds its limit" }
        val payloadBytes = payload.toByteArray(StandardCharsets.UTF_8)
        require(payloadBytes.size <= MAX_PAYLOAD_BYTES) { "Signing payload exceeds its limit" }
        val secret = secretFor(field)?.takeIf { it.isNotEmpty() } ?: throw JsClipboardSyncSecretMissingException(field)
        require(secret.length <= MAX_PAYLOAD_BYTES) { "Signing secret exceeds its limit" }
        val secretBytes = secret.toByteArray(StandardCharsets.UTF_8)
        require(secretBytes.isNotEmpty() && secretBytes.size <= MAX_PAYLOAD_BYTES) { "Signing secret exceeds its limit" }
        return Mac.getInstance(algorithm).run {
            init(SecretKeySpec(secretBytes, algorithm))
            doFinal(payloadBytes)
        }
    }

    /**
     * SHA3-512 of [bytes], computed in-process by [Keccak512].
     *
     * No Android provider implements SHA3: the platform Conscrypt only registers MD5, SHA-1,
     * SHA-224/256/384/512 and SHAKE256-512, and the trimmed platform BouncyCastle only ships
     * MD5/SHA-1/SHA-2 digests. `MessageDigest.getInstance("SHA3-512")` therefore throws
     * NoSuchAlgorithmException on every API level (23 included) rather than only on old ones,
     * so the digest is computed here instead of trusting the device provider.
     */
    internal fun sha3_512(bytes: ByteArray): ByteArray = Keccak512.digest(bytes)

    /** FIPS 202 Keccak-f[1600] with the SHA3-512 rate and padding. */
    @OptIn(ExperimentalUnsignedTypes::class)
    private object Keccak512 {
        private const val RATE_BYTES = 72
        private const val OUTPUT_BYTES = 64
        private const val LANES = 25

        private val ROUND_CONSTANTS = ulongArrayOf(
            0x0000000000000001uL, 0x0000000000008082uL, 0x800000000000808auL,
            0x8000000080008000uL, 0x000000000000808buL, 0x0000000080000001uL,
            0x8000000080008081uL, 0x8000000000008009uL, 0x000000000000008auL,
            0x0000000000000088uL, 0x0000000080008009uL, 0x000000008000000auL,
            0x000000008000808buL, 0x800000000000008buL, 0x8000000000008089uL,
            0x8000000000008003uL, 0x8000000000008002uL, 0x8000000000000080uL,
            0x000000000000800auL, 0x800000008000000auL, 0x8000000080008081uL,
            0x8000000000008080uL, 0x0000000080000001uL, 0x8000000080008008uL,
        )

        private val ROTATION = intArrayOf(
            0, 1, 62, 28, 27,
            36, 44, 6, 55, 20,
            3, 10, 43, 25, 39,
            41, 45, 15, 21, 8,
            18, 2, 61, 56, 14,
        )

        fun digest(input: ByteArray): ByteArray {
            val state = LongArray(LANES)
            val padded = pad(input)
            var offset = 0
            while (offset < padded.size) {
                for (lane in 0 until RATE_BYTES / 8) {
                    state[lane] = state[lane] xor readLong(padded, offset + lane * 8)
                }
                permute(state)
                offset += RATE_BYTES
            }
            // The 64-byte output is shorter than the 72-byte rate, so one squeeze suffices.
            val out = ByteArray(OUTPUT_BYTES)
            for (lane in 0 until OUTPUT_BYTES / 8) {
                writeLong(out, lane * 8, state[lane])
            }
            return out
        }

        private fun pad(input: ByteArray): ByteArray {
            val remainder = input.size % RATE_BYTES
            val padded = input.copyOf(input.size + RATE_BYTES - remainder)
            padded[input.size] = 0x06
            padded[padded.size - 1] = (padded[padded.size - 1].toInt() or 0x80).toByte()
            return padded
        }

        private fun permute(state: LongArray) {
            val column = LongArray(5)
            val moved = LongArray(LANES)
            for (round in ROUND_CONSTANTS.indices) {
                for (x in 0 until 5) {
                    column[x] = state[x] xor state[x + 5] xor state[x + 10] xor
                        state[x + 15] xor state[x + 20]
                }
                for (x in 0 until 5) {
                    val delta = column[(x + 4) % 5] xor column[(x + 1) % 5].rotateLeft(1)
                    for (y in 0 until 5) {
                        state[x + 5 * y] = state[x + 5 * y] xor delta
                    }
                }
                for (x in 0 until 5) {
                    for (y in 0 until 5) {
                        val target = y + 5 * ((2 * x + 3 * y) % 5)
                        moved[target] = state[x + 5 * y].rotateLeft(ROTATION[x + 5 * y])
                    }
                }
                for (x in 0 until 5) {
                    for (y in 0 until 5) {
                        val next = moved[(x + 1) % 5 + 5 * y]
                        val afterNext = moved[(x + 2) % 5 + 5 * y]
                        state[x + 5 * y] = moved[x + 5 * y] xor (next.inv() and afterNext)
                    }
                }
                state[0] = state[0] xor ROUND_CONSTANTS[round].toLong()
            }
        }

        private fun readLong(source: ByteArray, offset: Int): Long {
            var value = 0L
            for (index in 0 until 8) {
                value = value or ((source[offset + index].toLong() and 0xFFL) shl (8 * index))
            }
            return value
        }

        private fun writeLong(target: ByteArray, offset: Int, value: Long) {
            for (index in 0 until 8) {
                target[offset + index] = (value ushr (8 * index)).toByte()
            }
        }
    }

    private val FIELD = Regex("^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

    /**
     * PBKDF2-HMAC-SHA256 derivation over a host-provided secret, returned as standard Base64.
     *
     * The parameters mirror ClipCascade, which feeds other clients a salt made of
     * `utf8(username) + utf8(password) + utf8(salt)` and uses the password as the PBE password.
     * [saltBase64] carries the server salt as Base64; when it decodes to nothing the UTF-8 bytes of
     * [saltText] are used instead. [keyLengthBits] is the derived key size in bits (128, 256, 512).
     */
    fun derivePbkdf2(
        secretField: String,
        saltBase64: String,
        rounds: Int,
        keyLengthBits: Int,
        username: String,
        saltText: String,
        secretFor: (String) -> String?
    ): String {
        // The reference implementation clamps instead of rejecting, so out-of-range script values
        // still derive a key rather than failing a whole sync round.
        val safeRounds = rounds.coerceIn(1, MAX_DERIVE_ROUNDS)
        // The reference host does not round the bit length down to whole bytes; the provider
        // implementations in use derive floor(bits/8) bytes for unaligned lengths instead.
        val safeBits = keyLengthBits.coerceIn(MIN_DERIVE_BITS, MAX_DERIVE_BITS)
        // Each character is at least one UTF-8 byte, so the character bound is checked first to
        // keep an oversized script value from being copied before the byte bound rejects it.
        require(username.length <= MAX_DERIVE_TEXT_BYTES && saltText.length <= MAX_DERIVE_TEXT_BYTES) {
            "Key derivation text exceeds its limit"
        }
        val charset = StandardCharsets.UTF_8
        val usernameBytes = username.toByteArray(charset)
        val saltTextBytes = saltText.toByteArray(charset)
        require(usernameBytes.size <= MAX_DERIVE_TEXT_BYTES && saltTextBytes.size <= MAX_DERIVE_TEXT_BYTES) {
            "Key derivation text exceeds its limit"
        }
        val saltBytes = decodeBase64(saltBase64, MAX_PAYLOAD_BYTES, "salt")
        val field = requireSecretField(secretField)
        val secret = requireSecret(field, secretFor)
        val secretBytes = secret.toByteArray(charset)
        val password = secret.toCharArray()
        // Salt material is utf8(username) | secret | utf8(saltText) | decoded(saltBase64); the
        // encoded salt is appended even when empty so the layout never depends on its content.
        val material = usernameBytes + secretBytes + saltTextBytes + saltBytes
        val spec = PBEKeySpec(password, material, safeRounds, safeBits)
        val derived = try {
            SecretKeyFactory.getInstance(PBKDF2).generateSecret(spec).encoded
        } catch (unavailable: NoSuchAlgorithmException) {
            throw IllegalStateException("PBKDF2 is unavailable")
        } catch (invalid: InvalidKeySpecException) {
            throw IllegalStateException("Key derivation failed")
        } finally {
            // Clear the copies once the factory is done with them; some providers keep the
            // PBEKeySpec arrays until generateSecret returns.
            spec.clearPassword()
            password.fill('\u0000')
            material.fill(0)
        }
        return try {
            encodeBase64(derived)
        } finally {
            derived.fill(0)
        }
    }

    /**
     * AES-GCM decryption; the returned Base64 value is the plaintext.
     *
     * [tagBase64] is passed as the tail of the ciphertext, never as AAD, and the GCM tag length is
     * fixed at 128 bits. Authentication failures are reported without repeating any input.
     */
    fun aesGcmDecrypt(
        keyBase64: String,
        nonceBase64: String,
        ciphertextBase64: String,
        tagBase64: String
    ): String {
        val key = decodeAesKey(keyBase64)
        val nonce = decodeGcmNonce(nonceBase64)
        val combined = tagBase64.isEmpty()
        val limit = if (combined) MAX_PAYLOAD_BYTES + GCM_TAG_BYTES else MAX_PAYLOAD_BYTES
        val ciphertext = decodeBase64(ciphertextBase64, limit, "ciphertext")
        val tag = decodeBase64(tagBase64, GCM_TAG_BYTES, "tag")
        if (combined) require(ciphertext.size >= GCM_TAG_BYTES) { "Ciphertext is too short" }
        else require(tag.size == GCM_TAG_BYTES) { "Invalid GCM tag length" }
        return try {
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, AES), GCMParameterSpec(GCM_TAG_BITS, nonce))
            val plaintext = cipher.doFinal(if (combined) ciphertext else ciphertext + tag)
            encodeBase64(plaintext).also { plaintext.fill(0) }
        } catch (tagFailure: AEADBadTagException) {
            throw IllegalStateException("AES-GCM authentication failed")
        } catch (failure: GeneralSecurityException) {
            throw IllegalStateException("AES-GCM decryption failed")
        } finally {
            key.fill(0)
        }
    }

    /**
     * Foxy returns both sealed and split ciphertext. The generated nonce length is in bytes,
     * independent of the fixed 128-bit authentication tag.
     */
    fun aesGcmEncrypt(keyBase64: String, payloadBase64: String, nonceBase64: String, nonceLength: Int): String {
        require(nonceLength in GCM_NONCE_BYTES..MAX_GCM_NONCE_BYTES) { "Invalid GCM nonce length" }
        val key = decodeAesKey(keyBase64)
        val nonce = if (nonceBase64.isBlank()) {
            ByteArray(nonceLength).also { secureRandom.nextBytes(it) }
        } else {
            decodeGcmNonce(nonceBase64)
        }
        val payload = decodeBase64(payloadBase64, MAX_PAYLOAD_BYTES, "payload")
        val sealed = try {
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, AES), GCMParameterSpec(GCM_TAG_BITS, nonce))
            cipher.doFinal(payload)
        } catch (failure: GeneralSecurityException) {
            throw IllegalStateException("AES-GCM encryption failed")
        } finally {
            key.fill(0)
        }
        val split = sealed.size - GCM_TAG_BYTES
        // Canonical Base64 never contains a quote or a backslash, so the fragment needs no
        // escaping even though the whole result is consumed by JSON.parse on the script side.
        return "{\"nonce\":\"${encodeBase64(nonce)}\",\"sealed\":\"${encodeBase64(sealed)}\"," +
            "\"ciphertext\":\"${encodeBase64(sealed.copyOfRange(0, split))}\"," +
            "\"tag\":\"${encodeBase64(sealed.copyOfRange(split, sealed.size))}\"}"
    }

    private fun decodeGcmNonce(nonceBase64: String): ByteArray {
        val nonce = decodeBase64(nonceBase64, MAX_GCM_NONCE_BYTES, "nonce")
        require(nonce.size in GCM_NONCE_BYTES..MAX_GCM_NONCE_BYTES) { "Invalid GCM nonce length" }
        return nonce
    }

    private val secureRandom: SecureRandom by lazy { SecureRandom() }

    private const val GCM_NONCE_BYTES = 12
    private const val GCM_TAG_BYTES = 16
    private const val GCM_TAG_BITS = GCM_TAG_BYTES * 8
    private const val MAX_DERIVE_ROUNDS = 2_000_000
    private const val MAX_DERIVE_TEXT_BYTES = 512
    private const val MIN_DERIVE_BITS = 128
    private const val MAX_DERIVE_BITS = 512
}

internal class JsClipboardSyncSecretMissingException(val field: String) :
    IllegalStateException("Secret is unavailable for field '$field'")

internal fun ByteArray.constantTimeEquals(other: ByteArray): Boolean = MessageDigest.isEqual(this, other)
