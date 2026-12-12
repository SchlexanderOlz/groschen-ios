package org.groschen.spar.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.groschen.core.model.AccountMode
import org.groschen.core.model.Redactor

/**
 * Encrypted persistent payload for the user's currently configured SPAR identity & interop overrides.
 *
 * Never logged or exposed via [toString]. Stored exclusively in Android's `noBackupFilesDir`
 * encrypted with a 256-bit `AES/GCM/NoPadding` key held in `AndroidKeyStore`.
 */
@Serializable
data class StoredVaultPayload(
    val localInstallId: String = UUID.randomUUID().toString(),
    val localIdentityRecordId: String = "",
    val identityLabel: String = "",
    val accountMode: AccountMode = AccountMode.GUEST,
    val createdAtEpochMs: Long = 0L,
    val lastActiveAtEpochMs: Long = 0L,
    val username: String = "",
    val password: String = "",
    val tempUsername: String = "",
    val tempPassword: String = "",
    val cdcUid: String = "",
    val isAnonymous: Boolean = true,
    val isVerified: Boolean? = null,
    val sessionToken: String = "",
    val sessionSecret: String = "",
    val gmid: String? = null,
    val ucid: String? = null,
    val gmidRefreshTimeMs: Long = 0L,
    val auid: String = "",
    val userSecret: String = "",
    val sparIdAppId: String = "at.spar.mapp",
    // Optional user-configured runtime interop overrides (kept inside the encrypted vault)
    val overrideCdcApiKey: String = "",
    val overrideCdcJwtApiKey: String = "",
    val overrideCdcDomain: String = "",
    val overrideTotpAesKey: String = "",
    val overrideTotpPepper: String = "",
    val sparNetworkEnabled: Boolean = true,
) {
    val hasCommittedCredentials: Boolean
        get() = username.isNotBlank() && password.isNotBlank()

    val hasStagedTempCredentials: Boolean
        get() = tempUsername.isNotBlank() && tempPassword.isNotBlank()

    val hasActiveSessionTokens: Boolean
        get() = cdcUid.isNotBlank() && sessionToken.isNotBlank() && sessionSecret.isNotBlank()

    val hasSparIdProvisioned: Boolean
        get() = auid.isNotBlank() && userSecret.isNotBlank()

    /**
     * Clears only the active SAP CDC session tokens (local logout), retaining stored credentials
     * and user interop settings so the user can re-authenticate explicitly later.
     */
    fun clearedActiveSessionOnly(): StoredVaultPayload = copy(
        sessionToken = "",
        sessionSecret = "",
    )

    /**
     * Clears all SPAR account credentials, staged UUIDs, session secrets, and SPAR ID (`auid`/`userSecret`)
     * for an explicit local identity reset, while preserving the local installation ID and interop config.
     */
    fun clearedIdentityKeepInteropSettings(): StoredVaultPayload = StoredVaultPayload(
        localInstallId = localInstallId,
        overrideCdcApiKey = overrideCdcApiKey,
        overrideCdcJwtApiKey = overrideCdcJwtApiKey,
        overrideCdcDomain = overrideCdcDomain,
        overrideTotpAesKey = overrideTotpAesKey,
        overrideTotpPepper = overrideTotpPepper,
        sparNetworkEnabled = sparNetworkEnabled,
    )

    override fun toString(): String =
        "StoredVaultPayload(mode=$accountMode, hasCredentials=$hasCommittedCredentials, " +
            "hasTemp=$hasStagedTempCredentials, hasSession=$hasActiveSessionTokens, " +
            "hasSparId=$hasSparIdProvisioned, secrets=${Redactor.REDACTED})"
}

interface VaultCipherProvider {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(envelope: ByteArray): ByteArray
}

/**
 * Production `AndroidKeyStore`-backed 256-bit AES-GCM cipher provider (fixes hardening issue S1).
 */
class AndroidKeyStoreAesGcmCipherProvider(
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : VaultCipherProvider {

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(keyAlias, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        require(iv.size in 12..16) { "Unexpected GCM IV length: ${iv.size}" }
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(1 + iv.size + ciphertext.size).also { out ->
            out[0] = iv.size.toByte()
            System.arraycopy(iv, 0, out, 1, iv.size)
            System.arraycopy(ciphertext, 0, out, 1 + iv.size, ciphertext.size)
        }
    }

    override fun decrypt(envelope: ByteArray): ByteArray {
        require(envelope.size > 14) { "Encrypted vault envelope is too short" }
        val ivLen = envelope[0].toInt() and 0xFF
        require(ivLen in 12..16 && envelope.size > 1 + ivLen + 16) { "Malformed GCM envelope" }
        val iv = envelope.copyOfRange(1, 1 + ivLen)
        val ciphertext = envelope.copyOfRange(1 + ivLen, envelope.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "groschen_identity_vault_aes256_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Pure JVM 256-bit AES-GCM cipher provider for offline unit tests where hardware AndroidKeyStore is absent.
 */
class JvmAesGcmCipherProvider(
    keyBytes: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) },
) : VaultCipherProvider {
    private val secretKey: SecretKey = SecretKeySpec(keyBytes, "AES")
    private val random = SecureRandom()

    init {
        require(keyBytes.size == 32) { "Expected 32-byte AES-256 key" }
    }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val ct = cipher.doFinal(plaintext)
        return ByteArray(1 + iv.size + ct.size).also { out ->
            out[0] = iv.size.toByte()
            System.arraycopy(iv, 0, out, 1, iv.size)
            System.arraycopy(ct, 0, out, 1 + iv.size, ct.size)
        }
    }

    override fun decrypt(envelope: ByteArray): ByteArray {
        require(envelope.size > 29) { "Encrypted vault envelope is too short" }
        val ivLen = envelope[0].toInt() and 0xFF
        val iv = envelope.copyOfRange(1, 1 + ivLen)
        val ct = envelope.copyOfRange(1 + ivLen, envelope.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }
}

interface CredentialVault {
    fun load(): StoredVaultPayload
    fun save(payload: StoredVaultPayload)
    fun wipeIdentityPreservingInteropSettings(): StoredVaultPayload
    fun wipeAll()
}

/**
 * Atomic, encrypted, `0600`-permissioned file vault stored under `noBackupFilesDir`.
 */
class EncryptedFileCredentialVault(
    private val vaultFile: File,
    private val cipherProvider: VaultCipherProvider,
) : CredentialVault {

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): StoredVaultPayload = synchronized(lock) {
        if (!vaultFile.exists() || vaultFile.length() == 0L) {
            return StoredVaultPayload()
        }
        val encrypted = vaultFile.readBytes()
        val plaintext = cipherProvider.decrypt(encrypted).toString(Charsets.UTF_8)
        return json.decodeFromString<StoredVaultPayload>(plaintext)
    }

    override fun save(payload: StoredVaultPayload): Unit = synchronized(lock) {
        val parent = vaultFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val plaintextBytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val encryptedBytes = cipherProvider.encrypt(plaintextBytes)

        val tmpFile = File(vaultFile.parentFile, "${vaultFile.name}.tmp")
        tmpFile.writeBytes(encryptedBytes)
        enforceOwnerOnlyPermissions(tmpFile)
        if (!tmpFile.renameTo(vaultFile)) {
            vaultFile.writeBytes(encryptedBytes)
            tmpFile.delete()
        }
        enforceOwnerOnlyPermissions(vaultFile)
    }

    override fun wipeIdentityPreservingInteropSettings(): StoredVaultPayload = synchronized(lock) {
        val current = runCatching { load() }.getOrDefault(StoredVaultPayload())
        val cleaned = current.clearedIdentityKeepInteropSettings()
        save(cleaned)
        cleaned
    }

    override fun wipeAll(): Unit = synchronized(lock) {
        if (vaultFile.exists()) {
            vaultFile.delete()
        }
    }

    private fun enforceOwnerOnlyPermissions(file: File) {
        try {
            Files.setPosixFilePermissions(
                file.toPath(),
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
            )
        } catch (_: Exception) {
            file.setReadable(false, false)
            file.setWritable(false, false)
            file.setExecutable(false, false)
            file.setReadable(true, true)
            file.setWritable(true, true)
        }
    }
}
