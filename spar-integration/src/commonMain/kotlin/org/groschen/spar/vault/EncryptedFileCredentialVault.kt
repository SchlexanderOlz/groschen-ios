package org.groschen.spar.vault

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.groschen.spar.storage.deleteStoredFile
import org.groschen.spar.storage.readStoredFile
import org.groschen.spar.storage.storedFileSizeOrNull
import org.groschen.spar.storage.writeStoredFileAtomically

/**
 * Atomic, encrypted, owner-only file vault. A missing or empty file is a fresh start. A file that does not
 * decrypt or parse makes [load] throw; the callers decide (the identity manager starts from an empty payload).
 * A file or key that cannot be read at the moment is a [VaultUnavailableException] instead.
 */
class EncryptedFileCredentialVault(
    private val vaultFile: Path,
    private val cipherProvider: VaultCipherProvider,
) : CredentialVault {

    private val lock = SynchronizedObject()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun load(): StoredVaultPayload = synchronized(lock) {
        val size = storedFileSizeOrNull(vaultFile)
        if (size == null || size == 0L) {
            return StoredVaultPayload()
        }
        val encrypted = try {
            readStoredFile(vaultFile)
        } catch (exc: IOException) {
            throw VaultUnavailableException(exc)
        }
        val plaintext = try {
            cipherProvider.decrypt(encrypted).decodeToString()
        } catch (exc: VaultKeyStoreException) {
            throw VaultUnavailableException(exc)
        }
        return json.decodeFromString<StoredVaultPayload>(plaintext)
    }

    override fun save(payload: StoredVaultPayload): Unit = synchronized(lock) {
        val plaintextBytes = json.encodeToString(payload).encodeToByteArray()
        val encryptedBytes = cipherProvider.encrypt(plaintextBytes)
        writeStoredFileAtomically(vaultFile, encryptedBytes, ownerOnly = true)
    }

    override fun wipeIdentityPreservingInteropSettings(): StoredVaultPayload = synchronized(lock) {
        val current = runCatching { load() }.getOrElse { exc ->
            if (exc is VaultUnavailableException) throw exc
            StoredVaultPayload()
        }
        val cleaned = current.clearedIdentityKeepInteropSettings()
        save(cleaned)
        cleaned
    }

    override fun wipeAll(): Unit = synchronized(lock) {
        deleteStoredFile(vaultFile)
    }
}
