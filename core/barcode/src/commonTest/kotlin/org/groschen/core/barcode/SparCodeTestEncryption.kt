package org.groschen.core.barcode

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Test-only counterpart of [SparCodeGenerator.decryptUserSecret]: encrypts a plaintext secret into the
 * exact `"<iv_b64>]<cipher_b64>"` envelope.
 */
@OptIn(ExperimentalEncodingApi::class, DelicateCryptographyApi::class)
fun SparCodeGenerator.Companion.encryptUserSecretForTesting(
    plaintextSecret: String,
    aesKeyUtf8: String,
    ivBytes: ByteArray,
): String {
    val keyBytes = aesKeyUtf8.encodeToByteArray()
    require(keyBytes.size == EXPECTED_AES_KEY_BYTES) { "Expected 32-byte key" }
    val key = CryptographyProvider.Default.get(AES.GCM).keyDecoder().decodeFromByteArrayBlocking(AES.Key.Format.RAW, keyBytes)
    val cipher = key.cipher()
    // The JDK refuses to encrypt twice in a row with the same key and IV on one (here: pooled) Cipher
    // instance. A throw-away encryption with a different IV in between keeps repeated calls working.
    val throwAway = cipher.encryptWithIvBlocking(ByteArray(ivBytes.size) { (ivBytes[it].toInt() xor 0xFF).toByte() }, ByteArray(0))
    check(throwAway.isNotEmpty()) // just the tag
    val cipherAndTag = cipher.encryptWithIvBlocking(ivBytes, plaintextSecret.encodeToByteArray())
    return Base64.Default.encode(ivBytes) + "]" + Base64.Default.encode(cipherAndTag)
}
