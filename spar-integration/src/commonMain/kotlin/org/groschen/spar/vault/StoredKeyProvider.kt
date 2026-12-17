package org.groschen.spar.vault

import dev.whyoleg.cryptography.random.CryptographyRandom
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** The one place the platform keeps the vault's AES key (iOS: a generic password in the Keychain). */
internal interface VaultKeyStore {
    fun read(): KeyReadResult
    fun add(key: ByteArray): KeyAddResult
}

internal sealed interface KeyReadResult {
    class Found(val key: ByteArray) : KeyReadResult
    data object NotFound : KeyReadResult
    class Failure(val status: Int) : KeyReadResult
}

internal sealed interface KeyAddResult {
    data object Added : KeyAddResult

    /** Somebody stored a key between our read and our add (two first accesses at once). */
    data object Duplicate : KeyAddResult
    class Failure(val status: Int) : KeyAddResult
}

/** The key store answered with something other than success or not found. Never turned into a new key. */
class VaultKeyStoreException(val status: Int, message: String) : IllegalStateException(message)

/**
 * Finds the vault key, or creates it exactly once. A new key is created only when the store says "not found":
 * every other answer is an error, because a second key would make everything already stored unreadable.
 */
internal class StoredVaultKey(
    private val store: VaultKeyStore,
    private val generateKey: () -> ByteArray = { CryptographyRandom.nextBytes(RawKeyAesGcmCipherProvider.KEY_BYTES) },
) {
    private val lock = SynchronizedObject()
    private var cached: ByteArray? = null

    fun get(): ByteArray = synchronized(lock) {
        cached ?: resolve().also { cached = it }
    }

    private fun resolve(): ByteArray {
        when (val first = store.read()) {
            is KeyReadResult.Found -> return validated(first.key)
            is KeyReadResult.Failure -> throw readFailure(first.status)
            KeyReadResult.NotFound -> Unit
        }
        val fresh = generateKey()
        require(fresh.size == RawKeyAesGcmCipherProvider.KEY_BYTES) { "Expected 32-byte AES-256 key" }
        when (val added = store.add(fresh)) {
            KeyAddResult.Added -> return fresh
            is KeyAddResult.Failure ->
                throw VaultKeyStoreException(added.status, "Vault key could not be stored (status ${added.status})")
            KeyAddResult.Duplicate -> Unit
        }
        // Lost the race: the key that is stored now is the one that counts.
        return when (val again = store.read()) {
            is KeyReadResult.Found -> validated(again.key)
            is KeyReadResult.Failure -> throw readFailure(again.status)
            KeyReadResult.NotFound ->
                throw VaultKeyStoreException(DUPLICATE_BUT_MISSING, "Vault key store reported a duplicate but holds no key")
        }
    }

    private fun readFailure(status: Int) =
        VaultKeyStoreException(status, "Vault key could not be read (status $status)")

    private fun validated(key: ByteArray): ByteArray {
        if (key.size != RawKeyAesGcmCipherProvider.KEY_BYTES) {
            throw VaultKeyStoreException(WRONG_KEY_SIZE, "Stored vault key has ${key.size} bytes instead of 32")
        }
        return key
    }

    companion object {
        /** Pseudo status: not a Keychain code. */
        const val DUPLICATE_BUT_MISSING = -1
        const val WRONG_KEY_SIZE = -2
    }
}

/** [VaultCipherProvider] whose key lives in a [VaultKeyStore]. The key is fetched on first use, not at construction. */
internal class StoredKeyAesGcmCipherProvider(store: VaultKeyStore) : VaultCipherProvider {
    private val key = StoredVaultKey(store)
    private val delegate by lazy { RawKeyAesGcmCipherProvider(key.get()) }

    override fun encrypt(plaintext: ByteArray): ByteArray = delegate.encrypt(plaintext)
    override fun decrypt(envelope: ByteArray): ByteArray = delegate.decrypt(envelope)
}

/** The Security framework status codes the key handling distinguishes (`errSecSuccess` and friends). */
internal object KeychainStatus {
    const val SUCCESS = 0
    const val ITEM_NOT_FOUND = -25300
    const val DUPLICATE_ITEM = -25299
    const val MISSING_ENTITLEMENT = -34018

    fun readResult(status: Int, data: ByteArray?): KeyReadResult = when (status) {
        SUCCESS -> if (data != null) KeyReadResult.Found(data) else KeyReadResult.Failure(SUCCESS_WITHOUT_DATA)
        ITEM_NOT_FOUND -> KeyReadResult.NotFound
        else -> KeyReadResult.Failure(status)
    }

    fun addResult(status: Int): KeyAddResult = when (status) {
        SUCCESS -> KeyAddResult.Added
        DUPLICATE_ITEM -> KeyAddResult.Duplicate
        else -> KeyAddResult.Failure(status)
    }

    /** Pseudo status: the Keychain said success but returned no data. */
    const val SUCCESS_WITHOUT_DATA = -3
}
