package org.groschen.app

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import kotlinx.io.files.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.groschen.app.ui.GroschenViewModel
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.barcode.SparCodeGenerator
import org.groschen.core.ledger.InMemoryLedgerStore
import org.groschen.core.ledger.PersonalSavingsLedgerRepository
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.SparCodeReadiness
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.diagnostics.ResearchDiagnosticRecorder
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.id.SparIdServiceClient
import org.groschen.spar.identity.IdentityArchiveBridge
import org.groschen.spar.identity.IdentityLifecycleManager
import org.groschen.spar.promotions.PromotionIntelligenceRepository
import org.groschen.spar.promotions.SparPromotionsService
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import org.junit.After
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GroschenAppIntegrationTest {

    private val testAesKey32 = "0123456789ABCDEF0123456789ABCDEF"
    private val testPepper16 = "PEPPER_16_CHARS!"
    private val testIv12 = byteArrayOf(11, 22, 33, 44, 55, 66, 77, 88, 99, 10, 20, 30)
    private val mockSecretB64 = Base64.getEncoder()
        .encodeToString("integration-test-cdc-secret-32by".toByteArray(StandardCharsets.UTF_8))

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun makeJwt(uid: String, expSec: Long = 1_900_000_000L): String {
        val header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("""{"alg":"RS256","typ":"JWT"}""".toByteArray())
        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(
                buildJsonObject {
                    put("UID", uid)
                    put("exp", expSec)
                    put("iat", 1_750_000_000L)
                }.toString().toByteArray()
            )
        return "$header.$payload.SIG"
    }

    @Test
    fun `full application workflow preserves lifetime savings and receipts across identity reset and redacts diagnostics`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)

        val tempDir = Files.createTempDirectory("groschen-app-int").toFile()
        val nowMs = 1_796_905_365_000L
        val clock = ServerTimeClock({ nowMs })
        val codeGen = SparCodeGenerator(clock)
        val diagnostics = ResearchDiagnosticRecorder(clockEpochMs = { nowMs })
        val ledgerRepo = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { nowMs })

        val encryptedUserSecret = SparCodeGenerator.encryptUserSecretForTesting(
            plaintextSecret = "SPAR_INTEGRATION_SECRET_267",
            aesKeyUtf8 = testAesKey32,
            ivBytes = testIv12,
        )

        val baseConfig = SparInteropConfig(
            cdcApiKey = "TEST_KEY_A",
            cdcJwtApiKey = "TEST_KEY_B",
            totpAesKeyUtf8 = testAesKey32,
            totpPepperUtf8 = testPepper16,
            sparNetworkEnabled = true,
        )

        val vault = EncryptedFileCredentialVault(Path(File(tempDir, "vault.bin").path), RawKeyAesGcmCipherProvider())
        val bridge = object : IdentityArchiveBridge {
            override suspend fun upsertIdentityHistory(record: IdentityHistoryRecord) {
                ledgerRepo.upsertIdentityHistory(record)
            }

            override suspend fun updateIdentityStatus(
                localIdentityId: String,
                status: IdentityArchiveStatus,
                lastActiveAtEpochMs: Long,
                endedAtEpochMs: Long?,
            ) {
                ledgerRepo.updateIdentityStatus(localIdentityId, status, lastActiveAtEpochMs, endedAtEpochMs)
            }
        }

        val liveJwt = makeJwt("cdc-app-77")
        lateinit var idMgrRef: IdentityLifecycleManager
        val cdcClient = SapCdcClient(
            configProvider = { idMgrRef.effectiveInteropConfig() },
            serverClock = clock,
            diagnostics = diagnostics,
            transport = { url, _, _ ->
                when {
                    url.endsWith("/socialize.getIDs") ->
                        RawHttpResponse(200, emptyMap(), """{"errorCode":0,"gcid":"g1","ucid":"u1","refreshTime":1999999999000}""")
                    url.endsWith("/accounts.initRegistration") ->
                        RawHttpResponse(200, emptyMap(), """{"errorCode":0,"regToken":"reg-1"}""")
                    url.endsWith("/accounts.register") ->
                        RawHttpResponse(
                            200,
                            emptyMap(),
                            """{"errorCode":0,"UID":"cdc-app-77","isVerified":false,"sessionInfo":{"sessionToken":"st-1","sessionSecret":"$mockSecretB64"}}""",
                        )
                    url.endsWith("/accounts.getJWT") ->
                        RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"$liveJwt"}""")
                    url.endsWith("/accounts.logout") ->
                        RawHttpResponse(200, emptyMap(), """{"errorCode":0}""")
                    else -> RawHttpResponse(404, emptyMap(), "{}")
                }
            },
        )
        idMgrRef = IdentityLifecycleManager(vault, baseConfig, clock, cdcClient, bridge, { nowMs })

        var returnEmptyReceipts = false
        val sparHttp = AuthenticatedSparHttpClient(
            configProvider = { idMgrRef.effectiveInteropConfig() },
            tokenManager = idMgrRef.tokenManager,
            serverClock = clock,
            diagnostics = diagnostics,
            transport = { method, url, headers, body ->
                // Privacy invariant: SP-Device-Id is NEVER transmitted
                assertThat(headers.keys.map { it.lowercase() }).doesNotContain("sp-device-id")
                when {
                    url.contains("/ids/") && method == "GET" -> RawHttpResponse(404, emptyMap(), "{}")
                    url.contains("/ids/") && method == "POST" ->
                        RawHttpResponse(200, emptyMap(), """{"auid":"9A8b7C","userSecret":"$encryptedUserSecret"}""")
                    url.endsWith("/features") ->
                        RawHttpResponse(200, emptyMap(), """{"eanCodeScan":true,"designV2Enabled":true}""")
                    url.endsWith("/properties") && method == "GET" ->
                        RawHttpResponse(200, emptyMap(), """{"printBon":true,"promoAutoRedemption":true,"numberOfSelectedJokers":0,"digitalRabattmarkerl":false}""")
                    url.endsWith("/properties") && method == "POST" ->
                        RawHttpResponse(200, emptyMap(), body ?: "{}")
                    url.endsWith("/jokers") ->
                        RawHttpResponse(
                            200,
                            emptyMap(),
                            """{"jokers":[{"id":"j_1","validFrom":"2026-12-06T23:00:00Z","validTo":"2026-12-12T22:59:59Z","promotionType":"joker4","isScratched":false,"redeemed":false,"transferType":1}]}""",
                        )
                    url.endsWith("/promotions/vouchers") ->
                        RawHttpResponse(
                            200,
                            emptyMap(),
                            """{"items":[{"id":"v_1","title":"Bio Kaffee -20%","validFrom":"2026-12-06T23:00:00Z","validTo":"2026-12-12T22:59:59Z","validAtType":["spar"]}]}""",
                        )
                    url.endsWith("/rabattmarkerl/details") ->
                        RawHttpResponse(404, emptyMap(), """{"errors":[{"code":"404","text":"Artikel nicht gefunden."}]}""")
                    url.contains("public/rabattmarkerl/info") ->
                        RawHttpResponse(204, emptyMap(), "")
                    url.contains("public/joker/terms/0") ->
                        RawHttpResponse(200, emptyMap(), """{"terms":"<p>Maximal 4 Joker pro Tag.</p>"}""")
                    url.endsWith("/receiptsanddeposits") -> {
                        assertThat(method).isEqualTo("GET")
                        if (returnEmptyReceipts) {
                            RawHttpResponse(200, emptyMap(), """{"receipt":[],"banners":[]}""")
                        } else {
                            RawHttpResponse(
                                200,
                                emptyMap(),
                                """{"receipt":[{"bonId":"BON-INT-1","purchaseDate":"2026-12-10T10:00:00Z","storeName":"SPAR Wien","totalAmount":"25,00","totalSavings":"3,50"}],"banners":[]}""",
                            )
                        }
                    }
                    else -> RawHttpResponse(404, emptyMap(), "{}")
                }
            },
        )
        val sparIdClient = SparIdServiceClient(sparHttp) { idMgrRef.effectiveInteropConfig() }
        val promoService = SparPromotionsService(sparHttp, { idMgrRef.effectiveInteropConfig() }, clock)
        val promoRepo = PromotionIntelligenceRepository(Path(File(tempDir, "promos.json").path), promoService, clock)
        val receiptCoordinator = ReceiptSyncCoordinator(promoService, ledgerRepo, idMgrRef)

        val container = GroschenAppContainer(
            serverClock = clock,
            sparCodeGenerator = codeGen,
            diagnosticsRecorder = diagnostics,
            ledgerRepository = ledgerRepo,
            identityManager = idMgrRef,
            sparHttpClient = sparHttp,
            sparIdClient = sparIdClient,
            promotionsService = promoService,
            promotionsRepository = promoRepo,
            receiptSyncCoordinator = receiptCoordinator,
        )

        val vm = GroschenViewModel(container, ioDispatcher = dispatcher, autoResumeOnStart = false)

        // 1. Before connecting any SPAR identity, SPAR-Code refuses to display a barcode, while ledger works!
        assertThat(vm.evaluateSparCodeReadiness()).isInstanceOf(SparCodeReadiness.NotAuthenticated::class.java)
        vm.addManualSavingsEntry("2,50", BenefitCategory.JOKER, "EUROSPAR Wien", "-25% Joker", "", "Manuell vor Login")
        advanceUntilIdle()
        assertThat(ledgerRepo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(250L)

        // 2. Explicit onboarding -> SPAR-Code becomes Ready with alphanumeric AUID, promotions load!
        vm.onboardAnonymousIdentity(termsAccepted = true, customLabel = "Wien Konto")
        advanceUntilIdle()
        assertThat(vm.identityStatus.value.lifecycleState).isEqualTo(AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED)
        val ready = vm.evaluateSparCodeReadiness() as SparCodeReadiness.Ready
        assertThat(ready.displayAuid).isEqualTo("9A8b7C")
        assertThat(ready.scannablePayload).startsWith("2679A8b7C")
        assertThat(vm.promotionsState.value.unredeemedActiveJokerCount).isEqualTo(1)
        assertThat(vm.promotionsState.value.activeVouchers).hasSize(1)

        // 3. Receipt sync imports BON-INT-1 (+3,50 EUR -> 6,00 EUR lifetime)
        vm.syncReceiptsFromServer()
        advanceUntilIdle()
        assertThat(ledgerRepo.receipts.first()).hasSize(1)
        assertThat(ledgerRepo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(600L)

        // 4. Subsequent empty GET receiptsanddeposits NEVER wipes the local receipt archive!
        returnEmptyReceipts = true
        vm.syncReceiptsFromServer()
        advanceUntilIdle()
        assertThat(ledgerRepo.receipts.first()).hasSize(1)
        assertThat(ledgerRepo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(600L)

        // 5. Resetting local identity clears SPAR-Code readiness & active session, but 100% preserves personal savings & receipts!
        vm.resetLocalIdentityConfirmed()
        advanceUntilIdle()
        assertThat(vm.identityStatus.value.lifecycleState).isEqualTo(AuthLifecycleState.UNCONNECTED_GUEST)
        assertThat(vm.evaluateSparCodeReadiness()).isInstanceOf(SparCodeReadiness.NotAuthenticated::class.java)
        assertThat(ledgerRepo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(600L)
        assertThat(ledgerRepo.receipts.first()).hasSize(1)
        assertThat(ledgerRepo.enrichedIdentityHistory.first().single().status)
            .isEqualTo(IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET)

        // 6. Diagnostics recorder captured API calls and NEVER leaked raw JWT, userSecret, AUID, or CDC UID!
        val allDiagText = diagnostics.entries.value.joinToString("\n") {
            "${it.redactedEndpointUrl} | ${it.redactedResponseSummary} | ${it.authAndTokenStatusSummary}"
        }
        assertThat(diagnostics.entries.value).isNotEmpty()
        assertThat(allDiagText).doesNotContain(liveJwt)
        assertThat(allDiagText).doesNotContain("cdc-app-77")
        assertThat(allDiagText).doesNotContain("9A8b7C")
        assertThat(allDiagText).doesNotContain(encryptedUserSecret)
        assertThat(allDiagText).doesNotContain("TEST_KEY_A")
        assertThat(allDiagText).doesNotContain("TEST_KEY_B")

        tempDir.deleteRecursively()
    }
}
