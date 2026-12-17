package org.groschen.spar.storage

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import org.groschen.core.model.AccountMode
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.PromotionChangeKind
import org.groschen.core.model.RabattmarkerlState
import org.groschen.core.model.StatusAuthority
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.promotions.PromotionArchiveState
import org.groschen.spar.promotions.PromotionIntelligenceRepository
import org.groschen.spar.promotions.SparPromotionsService
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import org.groschen.spar.vault.StoredVaultPayload

/**
 * The files an Android install already has on disk (written by the code before the storage moved to common
 * code) must open completely with the new code. If one of these tests ever fails, real users' stored
 * credentials would not open: fix the code, never the fixture.
 */
class LegacyStorageCompatibilityTest {

    private val cipher = RawKeyAesGcmCipherProvider(LegacyStorageFixtures.testKey)

    private val expectedPayload = StoredVaultPayload(
        localInstallId = "11111111-2222-3333-4444-555555555555",
        localIdentityRecordId = "ID-FIXTURE01",
        identityLabel = "Fixture Identit\u00e4t \uD83D\uDE00",
        accountMode = AccountMode.entries.last(),
        createdAtEpochMs = 1_700_000_000_000L,
        lastActiveAtEpochMs = 1_796_905_365_000L,
        username = "fixture.user@example.invalid",
        password = "fixture-p\u00e4ssword-1",
        tempUsername = "temp.user@example.invalid",
        tempPassword = "temp-passwort-2",
        cdcUid = "fixture-cdc-uid",
        isAnonymous = false,
        isVerified = true,
        sessionToken = "fixture-session-token",
        sessionSecret = "Zml4dHVyZS1zZXNzaW9uLXNlY3JldA==",
        gmid = "fixture-gmid",
        ucid = "fixture-ucid",
        gmidRefreshTimeMs = 1_796_000_000_000L,
        auid = "fixture-auid",
        userSecret = "fixture-user-secret",
        sparIdAppId = "fixture.app.id",
        overrideCdcApiKey = "fixture-api-key",
        overrideCdcJwtApiKey = "fixture-jwt-key",
        overrideCdcDomain = "fixture.invalid",
        overrideTotpAesKey = "fixture-aes",
        overrideTotpPepper = "fixture-pepper",
        sparNetworkEnabled = false,
    )

    @Test
    fun `pinned envelope from the old code opens with the new code`() {
        val envelope = Base64.decode(LegacyStorageFixtures.ENVELOPE_BASE64)
        assertEquals(12, envelope[0].toInt())
        assertEquals(LegacyStorageFixtures.ENVELOPE_PLAINTEXT, cipher.decrypt(envelope).decodeToString())
    }

    @Test
    fun `new envelopes have the shape the old code reads`() {
        val envelope = cipher.encrypt("abc".encodeToByteArray())
        assertEquals(1 + 12 + 3 + 16, envelope.size)
        assertEquals(12, envelope[0].toInt())
        assertContentEquals("abc".encodeToByteArray(), cipher.decrypt(envelope))
        // a fresh IV every time
        assertFalse(envelope.contentEquals(cipher.encrypt("abc".encodeToByteArray())))
    }

    @Test
    fun `a tampered or short envelope is rejected`() {
        val envelope = Base64.decode(LegacyStorageFixtures.ENVELOPE_BASE64)
        val tampered = envelope.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertFailsWith<Throwable> { cipher.decrypt(tampered) }
        assertFailsWith<IllegalArgumentException> { cipher.decrypt(ByteArray(10)) }
        assertFailsWith<IllegalArgumentException> { cipher.decrypt(envelope.copyOf().also { it[0] = 7 }) }
        assertFailsWith<Throwable> { RawKeyAesGcmCipherProvider(ByteArray(16)) }
    }

    @Test
    fun `the old vault file opens completely`() = withTempDir { dir ->
        val file = Path(dir, "vault.bin")
        writeStoredFile(file, Base64.decode(LegacyStorageFixtures.VAULT_FILE_BASE64))

        val loaded = EncryptedFileCredentialVault(file, cipher).load()

        assertEquals(expectedPayload, loaded)
    }

    @Test
    fun `saving over the old vault file keeps every field`() = withTempDir { dir ->
        val file = Path(dir, "vault.bin")
        writeStoredFile(file, Base64.decode(LegacyStorageFixtures.VAULT_FILE_BASE64))
        val vault = EncryptedFileCredentialVault(file, cipher)

        vault.save(vault.load().copy(lastActiveAtEpochMs = 5L))

        assertEquals(expectedPayload.copy(lastActiveAtEpochMs = 5L), EncryptedFileCredentialVault(file, cipher).load())
        assertFalse(SystemFileSystem.exists(Path(dir, "vault.bin.tmp")))
    }

    @Test
    fun `a missing or empty vault file is a fresh start`() = withTempDir { dir ->
        val file = Path(dir, "vault.bin")
        val vault = EncryptedFileCredentialVault(file, cipher)
        val fresh = vault.load()
        assertFalse(fresh.hasCommittedCredentials)
        assertEquals(AccountMode.GUEST, fresh.accountMode)

        writeStoredFile(file, ByteArray(0))
        assertFalse(vault.load().hasCommittedCredentials)
    }

    @Test
    fun `an unreadable vault file makes load throw and leaves the file alone until the next save`() = withTempDir { dir ->
        val file = Path(dir, "vault.bin")
        val garbage = ByteArray(64) { it.toByte() }
        writeStoredFile(file, garbage)
        val vault = EncryptedFileCredentialVault(file, cipher)

        assertFailsWith<Throwable> { vault.load() }
        assertContentEquals(garbage, readStoredFile(file))

        // The identity manager falls back to an empty payload and its next save overwrites the file.
        vault.save(StoredVaultPayload(username = "a", password = "b"))
        assertEquals("a", vault.load().username)
    }

    @Test
    fun `a vault encrypted with another key is unreadable`() = withTempDir { dir ->
        val file = Path(dir, "vault.bin")
        writeStoredFile(file, Base64.decode(LegacyStorageFixtures.VAULT_FILE_BASE64))
        assertFailsWith<Throwable> { EncryptedFileCredentialVault(file, RawKeyAesGcmCipherProvider(ByteArray(32))).load() }
    }

    @Test
    fun `wipeAll removes the file and wipeIdentity keeps the interop settings`() = withTempDir { dir ->
        val file = Path(dir, "vault.bin")
        writeStoredFile(file, Base64.decode(LegacyStorageFixtures.VAULT_FILE_BASE64))
        val vault = EncryptedFileCredentialVault(file, cipher)

        val cleaned = vault.wipeIdentityPreservingInteropSettings()
        assertEquals("", cleaned.username)
        assertEquals("fixture-api-key", cleaned.overrideCdcApiKey)
        assertEquals(expectedPayload.localInstallId, cleaned.localInstallId)
        assertEquals(cleaned, vault.load())

        vault.wipeAll()
        assertFalse(SystemFileSystem.exists(file))
        vault.wipeAll()
    }

    @Test
    fun `the old promotions archive opens completely`() = withTempDir { dir ->
        val file = Path(dir, "promos.json")
        writeStoredFile(file, LegacyStorageFixtures.ARCHIVE_JSON.encodeToByteArray())

        val state = newRepository(file).state.value

        assertEquals(1, state.activeJokers.size)
        val joker = state.activeJokers.single()
        assertEquals("j_1", joker.id)
        assertTrue(joker.redeemed)
        assertTrue(joker.isScratched)
        assertEquals("2026-12-10T15:00:00Z", joker.redeemedDateIso)
        assertEquals("Fixture Joker \u00c4pfel", joker.detailTitle)
        assertEquals("Fixture Bedingungen f\u00fcr 1 St\u00fcck", joker.conditionsText)
        assertEquals(listOf("spar", "eurospar"), joker.validAtTypes)
        assertEquals(StatusAuthority.SERVER_CONFIRMED, joker.statusAuthority)

        val archived = state.historicalJokers.single()
        assertEquals("j_2", archived.id)
        assertEquals(StatusAuthority.LOCALLY_INFERRED, archived.statusAuthority)
        assertFalse(archived.redeemed)
        assertEquals("https://cdn.example.invalid/joker.png", archived.imageUrl)

        val voucher = state.activeVouchers.single()
        assertEquals("v1", voucher.id)
        assertEquals("Fixture Gutschein M\u00fcsli", voucher.title)
        assertEquals(100, voucher.redeemableCount)
        assertEquals(3, voucher.order)
        assertTrue(state.historicalVouchers.isEmpty())
        assertEquals("Fixture Hinweis", state.voucherHintSettings?.hintBoxTitle)

        val rabatt = state.rabattmarkerlState as RabattmarkerlState.NoActiveCampaign
        assertEquals(404, rabatt.httpStatus)
        assertTrue(rabatt.publicInfoReturned204)
        assertEquals(1_796_905_365_000L, rabatt.observedAtEpochMs)

        assertTrue(state.checkoutProperties.printBon)
        assertEquals(2, state.checkoutProperties.numberOfSelectedJokers)
        assertEquals("Fixture Joker-Bedingungen.", state.officialJokerTermsText)
        assertEquals(1_796_905_365_000L, state.lastRefreshedAtEpochMs)
        assertEquals("ID-FIXTURE01", state.lastRefreshIdentityFingerprint)
        assertFalse(state.qrCodeCheckoutFlag)

        val kinds = state.changeTimeline.map { it.changeKind }
        assertTrue(PromotionChangeKind.REDEEMED_SERVER_CONFIRMED in kinds)
        assertTrue(PromotionChangeKind.SCRATCH_STATE_CHANGED in kinds)
        assertTrue(PromotionChangeKind.DISAPPEARED_WITHOUT_REDEMPTION_EVIDENCE in kinds)
        assertTrue(PromotionChangeKind.NEWLY_OBSERVED in kinds)
        assertTrue(state.changeTimeline.all { it.identityFingerprint == "ID-FIXTURE01" })
        assertTrue(BenefitCategory.VOUCHER in state.changeTimeline.map { it.category })
    }

    @Test
    fun `a missing empty or broken archive file is an empty archive`() = withTempDir { dir ->
        val file = Path(dir, "promos.json")
        assertEquals(PromotionArchiveState(), newRepository(file).state.value)
        writeStoredFile(file, ByteArray(0))
        assertEquals(PromotionArchiveState(), newRepository(file).state.value)
        writeStoredFile(file, "{ not json".encodeToByteArray())
        assertEquals(PromotionArchiveState(), newRepository(file).state.value)
    }

    @Test
    fun `clearing the archive removes the file`() = runTest {
        withTempDir { dir ->
            val file = Path(dir, "promos.json")
            writeStoredFile(file, LegacyStorageFixtures.ARCHIVE_JSON.encodeToByteArray())
            val repo = newRepository(file)

            repo.clearPromotionCacheOnly()

            assertNull(storedFileSizeOrNull(file))
            assertEquals(PromotionArchiveState(), repo.state.value)
        }
    }

    @Test
    fun `file names are the ones Android always used`() {
        assertEquals("groschen_identity_vault.bin", StoredFileNames.VAULT)
        assertEquals("groschen_promotions_archive.json", StoredFileNames.PROMOTIONS_ARCHIVE)
    }

    private fun newRepository(file: Path): PromotionIntelligenceRepository {
        val clock = ServerTimeClock({ 1_796_905_365_000L })
        val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
        val cdc = SapCdcClient(configProvider = { cfg }, serverClock = clock, transport = { _, _, _ ->
            throw IllegalStateException("no network in this test")
        })
        val tm = SparTokenManager(cdc, clock, { CdcSession("cdc-f", "tok", "c2VjcmV0") })
        val http = AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = tm,
            serverClock = clock,
            transport = { _, _, _, _ -> throw IllegalStateException("no network in this test") },
        )
        return PromotionIntelligenceRepository(file, SparPromotionsService(http, { cfg }, clock), clock)
    }
}
