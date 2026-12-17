package org.groschen.app

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.groschen.core.barcode.SparCodeGenerator

/**
 * Test-only counterpart of [SparCodeGenerator.decryptUserSecret]: encrypts a plaintext secret into the
 * exact `"<iv_b64>]<cipher_b64>"` envelope (this used to live in SparCodeGenerator itself).
 */
fun SparCodeGenerator.Companion.encryptUserSecretForTesting(
    plaintextSecret: String,
    aesKeyUtf8: String,
    ivBytes: ByteArray,
): String {
    val keyBytes = aesKeyUtf8.toByteArray(Charsets.UTF_8)
    require(keyBytes.size == EXPECTED_AES_KEY_BYTES) { "Expected 32-byte key" }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, ivBytes))
    val ct = cipher.doFinal(plaintextSecret.toByteArray(Charsets.UTF_8))
    return Base64.getEncoder().encodeToString(ivBytes) + "]" + Base64.getEncoder().encodeToString(ct)
}
