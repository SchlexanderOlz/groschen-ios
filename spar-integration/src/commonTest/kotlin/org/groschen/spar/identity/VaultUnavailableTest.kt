package org.groschen.spar.identity

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.AuthLifecycleState
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.id.SparIdServiceClient
import org.groschen.spar.storage.deleteRecursivelyQuietly
import org.groschen.spar.storage.newTempDir
import org.groschen.spar.storage.readStoredFile
import org.groschen.spar.storage.writeStoredFile
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import org.groschen.spar.vault.StoredVaultPayload
import org.groschen.spar.vault.VaultCipherProvider
import org.groschen.spar.vault.VaultKeyStoreException

/**
 * The key store (iOS Keychain) can refuse the key for a while, for example when the app is started while the
 * phone is locked. That must never end with an empty payload saved over valid credentials.
 */
class VaultUnavailableTest {

    /** A key store that is locked until [locked] is set to false. */
    private class LockableCipher(private val delegate: VaultCipherProvider) : VaultCipherProvider {
        var locked = true
        private fun check() {
            if (locked) throw VaultKeyStoreException(-25308, "Vault key could not be read (status -25308)")
        }
        override fun encrypt(plaintext: ByteArray): ByteArray { check(); return delegate.encrypt(plaintext) }
        override fun decrypt(envelope: ByteArray): ByteArray { check(); return delegate.decrypt(envelope) }
    }

    private val clock = ServerTimeClock({ 1_750_000_000_000L })
    private val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B", sparNetworkEnabled = false)
    private val raw = RawKeyAesGcmCipherProvider()
    private val stored = StoredVaultPayload(
        localIdentityRecordId = "rec-1",
        username = "user-1",
        password = "pass-1",
        cdcUid = "cdc-1",
        gmid = "g-1",
        ucid = "u-1",
        gmidRefreshTimeMs = 1_999_999_999_000L,
        overrideCdcApiKey = "own-key",
        sparNetworkEnabled = false,
    )
    private lateinit var dir: Path
    private lateinit var file: Path

    @BeforeTest
    fun setUp() {
        dir = newTempDir()
        file = Path(dir, "vault.enc")
        EncryptedFileCredentialVault(file, raw).save(stored)
    }

    @AfterTest
    fun tearDown() {
        deleteRecursivelyQuietly(dir)
    }

    private fun onDisk() = EncryptedFileCredentialVault(file, raw).load()

    private val cdc = SapCdcClient({ cfg }, clock, transport = { _, _, _ -> RawHttpResponse(500, emptyMap(), "{}") })

    private fun manager(cipher: VaultCipherProvider) =
        IdentityLifecycleManager(EncryptedFileCredentialVault(file, cipher), cfg, clock, cdc, null, { 1_750_000_000_000L })

    private fun sparId() = SparIdServiceClient(
        AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = SparTokenManager(cdc, clock, { CdcSession("u", "t", "s") }),
            serverClock = clock,
            transport = { _, _, _, _ -> error("no request expected") },
        ),
        { cfg },
    )

    @Test
    fun `a save after the key store came back keeps the stored credentials`() = runTest {
        val cipher = LockableCipher(raw)
        val manager = manager(cipher)
        cipher.locked = false

        manager.updateInteropSettings(totpPepper = "new-pepper")

        assertEquals(stored.copy(overrideTotpPepper = "new-pepper"), onDisk())
        assertEquals("own-key", manager.effectiveInteropConfig().cdcApiKey)
    }

    @Test
    fun `while the key store is locked every change fails and the file stays as it is`() = runTest {
        val before = readStoredFile(file)
        val manager = manager(LockableCipher(raw))

        assertFailsWith<IllegalStateException> { manager.updateInteropSettings(sparNetworkEnabled = true) }
        assertFailsWith<IllegalStateException> { manager.discardStagedOnboardingExplicitly() }
        assertFailsWith<IllegalStateException> { manager.onboardNewAnonymousIdentityExplicitly(sparId(), termsAccepted = true) }
        assertFailsWith<IllegalStateException> { manager.loginStoredCredentialsExplicitly(sparId()) }
        assertFailsWith<IllegalStateException> { manager.logoutActiveSessionExplicitly() }
        assertFailsWith<IllegalStateException> { manager.resetLocalIdentityExplicitly(confirmed = true) }

        assertContentEquals(before, readStoredFile(file))
    }

    @Test
    fun `onboarding after the key store came back sees the existing identity instead of replacing it`() = runTest {
        val cipher = LockableCipher(raw)
        val manager = manager(cipher)
        cipher.locked = false

        assertFailsWith<IllegalStateException> { manager.onboardNewAnonymousIdentityExplicitly(sparId(), termsAccepted = true) }

        assertEquals(stored, onDisk())
    }

    @Test
    fun `resuming reports the locked key store and picks the identity up once it is readable`() = runTest {
        val cipher = LockableCipher(raw)
        val manager = manager(cipher)

        val locked = manager.resumeExistingSessionIfAuthorized(sparId())
        assertNotNull(locked.lastErrorRedacted)

        cipher.locked = false
        val readable = manager.resumeExistingSessionIfAuthorized(sparId())
        assertEquals(AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED, readable.lifecycleState)
        assertEquals(null, readable.lastErrorRedacted)
        assertEquals("g-1", cdc.gmid)
        assertEquals(stored, onDisk())
    }

    @Test
    fun `a reset after the key store came back keeps the interop settings`() = runTest {
        val cipher = LockableCipher(raw)
        val manager = manager(cipher)
        cipher.locked = false

        manager.resetLocalIdentityExplicitly(confirmed = true)

        assertEquals("own-key", onDisk().overrideCdcApiKey)
        assertFalse(onDisk().hasCommittedCredentials)
    }

    /** As before: a file that is really broken does not lock the user out, the next save replaces it. */
    @Test
    fun `a corrupt vault file is still a fresh start`() = runTest {
        writeStoredFile(file, ByteArray(64) { it.toByte() })
        val manager = manager(raw)

        manager.updateInteropSettings(totpPepper = "p")

        assertEquals("p", onDisk().overrideTotpPepper)
        assertTrue(onDisk().username.isEmpty())
    }
}
