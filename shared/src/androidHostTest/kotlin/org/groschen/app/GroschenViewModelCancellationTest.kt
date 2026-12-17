package org.groschen.app

import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import kotlin.time.Duration.Companion.seconds
import kotlinx.io.files.Path
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.diagnostics.ResearchDiagnosticRecorder
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.id.SparIdServiceClient
import org.groschen.spar.identity.IdentityLifecycleManager
import org.groschen.spar.promotions.PromotionIntelligenceRepository
import org.groschen.spar.promotions.SparPromotionsService
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import org.groschen.spar.vault.StoredVaultPayload
import org.junit.After
import org.junit.Test

/** Leaving the screen (view model scope cancelled) while a request runs is not a failure to report to the user. */
@OptIn(ExperimentalCoroutinesApi::class)
class GroschenViewModelCancellationTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val secret = Base64.getEncoder()
        .encodeToString("integration-test-cdc-secret-32by".toByteArray(StandardCharsets.UTF_8))

    private fun jwt(): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val payload = enc.encodeToString(
            buildJsonObject {
                put("UID", "cdc-vm")
                put("exp", 1_900_000_000L)
            }.toString().toByteArray()
        )
        return "${enc.encodeToString("""{"alg":"RS256"}""".toByteArray())}.$payload.SIG"
    }

    @Test
    fun `cancelling the view model scope during a promotions refresh posts no failure message`() = runTest(timeout = 30.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val tempDir = Files.createTempDirectory("groschen-vm-cancel").toFile()
        try {
            val clock = ServerTimeClock({ 1_796_905_365_000L })
            val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
            val diagnostics = ResearchDiagnosticRecorder()
            val vault = EncryptedFileCredentialVault(Path(File(tempDir, "vault.bin").path), RawKeyAesGcmCipherProvider())
            vault.save(
                StoredVaultPayload(
                    localIdentityRecordId = "rec-1",
                    username = "u",
                    password = "p",
                    cdcUid = "cdc-vm",
                    sessionToken = "st",
                    sessionSecret = secret,
                )
            )
            lateinit var identity: IdentityLifecycleManager
            val cdc = SapCdcClient(
                { identity.effectiveInteropConfig() },
                clock,
                diagnostics,
                transport = { _, _, _ -> RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${jwt()}"}""") },
            )
            identity = IdentityLifecycleManager(vault, cfg, clock, cdc, null, { 1_796_905_365_000L })

            val requestInFlight = CompletableDeferred<Unit>()
            val http = AuthenticatedSparHttpClient(
                { identity.effectiveInteropConfig() },
                identity.tokenManager,
                clock,
                diagnostics,
                transport = { _, _, _, _ ->
                    requestInFlight.complete(Unit)
                    awaitCancellation()
                },
            )
            val service = SparPromotionsService(http, { identity.effectiveInteropConfig() }, clock)
            val ledger = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { 1_796_905_365_000L })
            val container = GroschenAppContainer(
                serverClock = clock,
                sparCodeGenerator = SparCodeGenerator(clock),
                diagnosticsRecorder = diagnostics,
                ledgerRepository = ledger,
                identityManager = identity,
                sparHttpClient = http,
                sparIdClient = SparIdServiceClient(http) { identity.effectiveInteropConfig() },
                promotionsService = service,
                promotionsRepository = PromotionIntelligenceRepository(Path(File(tempDir, "promos.json").path), service, clock),
                receiptSyncCoordinator = ReceiptSyncCoordinator(service, ledger, identity),
            )
            val vm = GroschenViewModel(container, ioDispatcher = dispatcher, autoResumeOnStart = false)
            val messages = mutableListOf<String>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.userMessages.collect { messages += it } }

            vm.refreshPromotions()
            requestInFlight.await()
            vm.viewModelScope.cancel() // the screen is gone
            advanceUntilIdle()

            assertThat(messages).isEmpty()
            assertThat(vm.opState.value.isRefreshingPromotions).isFalse()
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
