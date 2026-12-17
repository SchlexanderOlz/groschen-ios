package org.groschen.spar.vault

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.random.CryptographyRandom

interface VaultCipherProvider {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(envelope: ByteArray): ByteArray
}

/**
 * 256-bit AES-GCM with a key held in memory (tests, and the iOS Keychain key). Envelope, the same as the
 * Android Keystore provider writes: `[iv length (1 byte)][iv][ciphertext + 16 byte tag]`, random 12-byte IV.
 */
@OptIn(DelicateCryptographyApi::class)
class RawKeyAesGcmCipherProvider(
    keyBytes: ByteArray = CryptographyRandom.nextBytes(KEY_BYTES),
) : VaultCipherProvider {
    private val cipher = run {
        require(keyBytes.size == KEY_BYTES) { "Expected 32-byte AES-256 key" }
        CryptographyProvider.Default.get(AES.GCM)
            .keyDecoder()
            .decodeFromByteArrayBlocking(AES.Key.Format.RAW, keyBytes.copyOf())
            .cipher()
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val iv = CryptographyRandom.nextBytes(IV_BYTES)
        val ciphertext = cipher.encryptWithIvBlocking(iv, plaintext)
        return ByteArray(1 + iv.size + ciphertext.size).also { out ->
            out[0] = iv.size.toByte()
            iv.copyInto(out, 1)
            ciphertext.copyInto(out, 1 + iv.size)
        }
    }

    override fun decrypt(envelope: ByteArray): ByteArray {
        require(envelope.size > MIN_ENVELOPE_BYTES) { "Encrypted vault envelope is too short" }
        val ivLen = envelope[0].toInt() and 0xFF
        require(ivLen == IV_BYTES) { "Malformed GCM envelope" }
        val iv = envelope.copyOfRange(1, 1 + ivLen)
        val ciphertext = envelope.copyOfRange(1 + ivLen, envelope.size)
        return cipher.decryptWithIvBlocking(iv, ciphertext)
    }

    companion object {
        const val KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val MIN_ENVELOPE_BYTES = 29
    }
}
