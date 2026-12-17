package org.groschen.spar.storage

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.io.files.Path
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import org.groschen.spar.vault.StoredVaultPayload

/** What only the JVM can check: the old reading logic (javax.crypto), permissions and leftovers on disk. */
class AndroidStorageCompatibilityTest {

    /** The decrypt logic of the old `JvmAesGcmCipherProvider` / `AndroidKeyStoreAesGcmCipherProvider`, with a raw key. */
    private fun oldDecrypt(key: ByteArray, envelope: ByteArray): ByteArray {
        val ivLen = envelope[0].toInt() and 0xFF
        require(ivLen in 12..16 && envelope.size > 1 + ivLen + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, envelope.copyOfRange(1, 1 + ivLen)),
        )
        return cipher.doFinal(envelope.copyOfRange(1 + ivLen, envelope.size))
    }

    /** The encrypt logic of the old `JvmAesGcmCipherProvider`. */
    private fun oldEncrypt(key: ByteArray, plaintext: ByteArray): ByteArray {
        val iv = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plaintext)
        return byteArrayOf(iv.size.toByte()) + iv + ct
    }

    @Test
    fun `the old reading logic opens an envelope made by the new code`() {
        val key = LegacyStorageFixtures.testKey
        val envelope = RawKeyAesGcmCipherProvider(key).encrypt("neu \u00e4\u00f6\u00fc \uD83D\uDE00".encodeToByteArray())
        assertEquals("neu \u00e4\u00f6\u00fc \uD83D\uDE00", oldDecrypt(key, envelope).decodeToString())
    }

    @Test
    fun `the new code opens an envelope made by the old writing logic`() {
        val key = LegacyStorageFixtures.testKey
        val envelope = oldEncrypt(key, "alt".encodeToByteArray())
        assertEquals("alt", RawKeyAesGcmCipherProvider(key).decrypt(envelope).decodeToString())
    }

    @Test
    fun `the vault file is owner only and no temp file stays behind`() {
        val dir = Files.createTempDirectory("groschen-vault-perm").toFile()
        try {
            val file = File(dir, "vault.bin")
            val vault = EncryptedFileCredentialVault(Path(file.path), RawKeyAesGcmCipherProvider())
            vault.save(StoredVaultPayload(username = "u", password = "p"))
            vault.save(StoredVaultPayload(username = "u2", password = "p2"))

            assertEquals(
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                Files.getPosixFilePermissions(file.toPath()),
            )
            assertFalse(File(dir, "vault.bin.tmp").exists())
            assertEquals(listOf("vault.bin"), dir.list()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `the vault creates a missing directory`() {
        val dir = Files.createTempDirectory("groschen-vault-dir").toFile()
        try {
            val file = File(File(dir, "a/b"), "vault.bin")
            EncryptedFileCredentialVault(Path(file.path), RawKeyAesGcmCipherProvider()).save(StoredVaultPayload(username = "u"))
            assertEquals(true, file.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
