package org.groschen.app

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.io.files.Path
import org.groschen.app.ui.GroschenViewModel
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.barcode.SparCodeGenerator
import org.groschen.core.ledger.InMemoryLedgerStore
import org.groschen.core.ledger.PersonalSavingsLedgerRepository
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.diagnostics.ResearchDiagnosticRecorder
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.id.SparIdServiceClient
import org.groschen.spar.identity.IdentityLifecycleManager
import org.groschen.spar.promotions.PromotionIntelligenceRepository
import org.groschen.spar.promotions.SparPromotionsService
import org.groschen.spar.vault.CredentialVault
import org.groschen.spar.vault.StoredVaultPayload
import org.groschen.spar.vault.VaultUnavailableException
import org.junit.After
import org.junit.Test

/** When the stored credentials cannot be read (phone locked), settings actions say so instead of crashing the app. */
@OptIn(ExperimentalCoroutinesApi::class)
class GroschenViewModelLockedVaultTest {

    private object LockedVault : CredentialVault {
        private fun locked(): Nothing = throw VaultUnavailableException(IllegalStateException("status -25308"))
        override fun load(): StoredVaultPayload = locked()
        override fun save(payload: StoredVaultPayload) = locked()
        override fun wipeIdentityPreservingInteropSettings(): StoredVaultPayload = locked()
        override fun wipeAll() = locked()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun check(action: GroschenViewModel.() -> Unit) = runTest(timeout = 30.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val tempDir = Files.createTempDirectory("groschen-vm-locked").toFile()
        try {
            val clock = ServerTimeClock({ 1_796_905_365_000L })
            val cfg = SparInteropConfig()
            val cdc = SapCdcClient({ cfg }, clock, transport = { _, _, _ -> error("no request expected") })
            val identity = IdentityLifecycleManager(LockedVault, cfg, clock, cdc, null, { 1_796_905_365_000L })
            val http = AuthenticatedSparHttpClient({ cfg }, identity.tokenManager, clock, transport = { _, _, _, _ -> error("no request expected") })
            val service = SparPromotionsService(http, { cfg }, clock)
            val ledger = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { 1_796_905_365_000L })
            val container = GroschenAppContainer(
                serverClock = clock,
                sparCodeGenerator = SparCodeGenerator(clock),
                diagnosticsRecorder = ResearchDiagnosticRecorder(),
                ledgerRepository = ledger,
                identityManager = identity,
                sparHttpClient = http,
                sparIdClient = SparIdServiceClient(http) { cfg },
                promotionsService = service,
                promotionsRepository = PromotionIntelligenceRepository(Path(File(tempDir, "promos.json").path), service, clock),
                receiptSyncCoordinator = ReceiptSyncCoordinator(service, ledger, identity),
            )
            val vm = GroschenViewModel(container, ioDispatcher = dispatcher, autoResumeOnStart = false)
            val messages = mutableListOf<String>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.userMessages.collect { messages += it } }

            vm.action()
            advanceUntilIdle()

            assertThat(messages).hasSize(1)
            assertThat(messages.single()).contains("gerade nicht lesbar")
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `switching the SPAR connection reports the locked vault`() = check { setSparNetworkEnabled(false) }

    @Test
    fun `saving the keys reports the locked vault`() = check { updateInteropKeys("d", "a", "j", "k", "p") }

    @Test
    fun `discarding a staged onboarding reports the locked vault`() = check { discardStagedOnboarding() }
}
