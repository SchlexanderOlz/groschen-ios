package org.groschen.spar.vault

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class FakeKeyStore : VaultKeyStore {
    var stored: ByteArray? = null
    var readStatus: Int? = null
    var addStatus: Int? = null
    /** Somebody else stores this key between our read and our add. */
    var racingKey: ByteArray? = null
    var reads = 0
    var adds = 0

    override fun read(): KeyReadResult {
        reads++
        readStatus?.let { return KeychainStatus.readResult(it, null) }
        return stored?.let { KeyReadResult.Found(it) } ?: KeyReadResult.NotFound
    }

    override fun add(key: ByteArray): KeyAddResult {
        adds++
        racingKey?.let { stored = it; racingKey = null; return KeyAddResult.Duplicate }
        addStatus?.let { return KeychainStatus.addResult(it) }
        stored = key
        return KeyAddResult.Added
    }
}

class StoredVaultKeyTest {
    private fun key(seed: Int) = ByteArray(32) { (it + seed).toByte() }

    @Test
    fun `first access creates one key and stores it`() {
        val store = FakeKeyStore()
        val resolver = StoredVaultKey(store, generateKey = { key(1) })

        assertContentEquals(key(1), resolver.get())
        assertContentEquals(key(1), store.stored)
        assertEquals(1, store.adds)
    }

    @Test
    fun `an existing key is used and nothing is added`() {
        val store = FakeKeyStore().apply { stored = key(5) }

        assertContentEquals(key(5), StoredVaultKey(store, generateKey = { key(1) }).get())
        assertEquals(0, store.adds)
    }

    @Test
    fun `the key is read once per instance`() {
        val store = FakeKeyStore().apply { stored = key(5) }
        val resolver = StoredVaultKey(store)
        resolver.get()
        resolver.get()
        assertEquals(1, store.reads)
    }

    @Test
    fun `two first accesses at once end with the key that was stored first`() {
        val store = FakeKeyStore().apply { racingKey = key(9) }

        assertContentEquals(key(9), StoredVaultKey(store, generateKey = { key(1) }).get())
        assertContentEquals(key(9), store.stored)
        assertEquals(2, store.reads)
    }

    @Test
    fun `a duplicate answer without a stored key is an error`() {
        val store = object : VaultKeyStore {
            override fun read(): KeyReadResult = KeyReadResult.NotFound
            override fun add(key: ByteArray): KeyAddResult = KeyAddResult.Duplicate
        }
        val error = assertFailsWith<VaultKeyStoreException> { StoredVaultKey(store).get() }
        assertEquals(StoredVaultKey.DUPLICATE_BUT_MISSING, error.status)
    }

    @Test
    fun `a read error is an error with its status and never creates a key`() {
        for (status in listOf(KeychainStatus.MISSING_ENTITLEMENT, -25308, -25293, -108, 1)) {
            val store = FakeKeyStore().apply { readStatus = status }
            val error = assertFailsWith<VaultKeyStoreException> { StoredVaultKey(store).get() }
            assertEquals(status, error.status)
            assertEquals(0, store.adds, "status $status must not create a key")
            assertTrue(error.message!!.contains(status.toString()))
        }
    }

    @Test
    fun `an add error is an error with its status`() {
        val store = FakeKeyStore().apply { addStatus = KeychainStatus.MISSING_ENTITLEMENT }
        val error = assertFailsWith<VaultKeyStoreException> { StoredVaultKey(store).get() }
        assertEquals(KeychainStatus.MISSING_ENTITLEMENT, error.status)
        assertEquals(null, store.stored)
    }

    @Test
    fun `a stored key of the wrong size is an error and is not replaced`() {
        val store = FakeKeyStore().apply { stored = ByteArray(16) }
        val error = assertFailsWith<VaultKeyStoreException> { StoredVaultKey(store).get() }
        assertEquals(StoredVaultKey.WRONG_KEY_SIZE, error.status)
        assertEquals(0, store.adds)
    }

    @Test
    fun `an error is not cached so a later access can succeed`() {
        val store = FakeKeyStore().apply { readStatus = -25308 }
        val resolver = StoredVaultKey(store, generateKey = { key(1) })
        assertFailsWith<VaultKeyStoreException> { resolver.get() }

        store.readStatus = null
        assertContentEquals(key(1), resolver.get())
    }

    @Test
    fun `status codes map to found not found duplicate and failure`() {
        assertIs<KeyReadResult.Found>(KeychainStatus.readResult(0, ByteArray(32)))
        assertEquals(KeychainStatus.SUCCESS_WITHOUT_DATA, assertIs<KeyReadResult.Failure>(KeychainStatus.readResult(0, null)).status)
        assertIs<KeyReadResult.NotFound>(KeychainStatus.readResult(-25300, null))
        assertEquals(-25308, assertIs<KeyReadResult.Failure>(KeychainStatus.readResult(-25308, null)).status)
        assertIs<KeyAddResult.Added>(KeychainStatus.addResult(0))
        assertIs<KeyAddResult.Duplicate>(KeychainStatus.addResult(-25299))
        assertEquals(-34018, assertIs<KeyAddResult.Failure>(KeychainStatus.addResult(-34018)).status)
    }

    @Test
    fun `the cipher provider fetches the key lazily and shares the envelope with the common one`() {
        val store = FakeKeyStore().apply { stored = key(3) }
        val provider = StoredKeyAesGcmCipherProvider(store)
        assertEquals(0, store.reads)

        val envelope = provider.encrypt("geheim".encodeToByteArray())
        assertEquals(1, store.reads)

        assertEquals("geheim", RawKeyAesGcmCipherProvider(key(3)).decrypt(envelope).decodeToString())
        assertEquals("geheim", provider.decrypt(RawKeyAesGcmCipherProvider(key(3)).encrypt("geheim".encodeToByteArray())).decodeToString())
        assertNotNull(envelope)
    }

    @Test
    fun `without a usable key encrypt fails and writes nothing`() {
        val store = FakeKeyStore().apply { readStatus = KeychainStatus.MISSING_ENTITLEMENT }
        assertFailsWith<VaultKeyStoreException> { StoredKeyAesGcmCipherProvider(store).encrypt(ByteArray(1)) }
        assertEquals(0, store.adds)
    }
}
