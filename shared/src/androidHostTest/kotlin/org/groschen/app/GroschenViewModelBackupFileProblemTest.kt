package org.groschen.app

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.io.files.Path
import org.groschen.app.ui.GroschenViewModel
import org.groschen.app.ui.screens.BackupFileMessages
import org.groschen.app.ui.screens.writeBackupFile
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
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import org.junit.After
import org.junit.Test

/** A backup file that could not be written or read reaches the user as a message, in German. */
@OptIn(ExperimentalCoroutinesApi::class)
class GroschenViewModelBackupFileProblemTest {

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun containerIn(tempDir: File): GroschenAppContainer {
        val clock = ServerTimeClock({ 1_796_905_365_000L })
        val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
        val vault = EncryptedFileCredentialVault(Path(File(tempDir, "vault.bin").path), RawKeyAesGcmCipherProvider())
        val cdc = SapCdcClient({ cfg }, clock, transport = { _, _, _ -> error("no request expected") })
        val identity = IdentityLifecycleManager(vault, cfg, clock, cdc, null, { 1_796_905_365_000L })
        val http = AuthenticatedSparHttpClient({ cfg }, identity.tokenManager, clock, transport = { _, _, _, _ -> error("no request expected") })
        val service = SparPromotionsService(http, { cfg }, clock)
        val ledger = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { 1_796_905_365_000L })
        return GroschenAppContainer(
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
    }

    @Test
    fun `a failed backup write ends as a German snackbar message`() = runTest(timeout = 30.seconds) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val tempDir = Files.createTempDirectory("groschen-vm-backup-problem").toFile()
        try {
            val vm = GroschenViewModel(containerIn(tempDir), ioDispatcher = StandardTestDispatcher(testScheduler), autoResumeOnStart = false)
            vm.userMessages.test {
                val problem = writeBackupFile("{}") { throw java.io.IOException("read-only file system") }
                vm.reportBackupFileProblem(problem!!)
                assertThat(awaitItem()).isEqualTo(BackupFileMessages.EXPORT_WRITE_FAILED)
                assertThat(BackupFileMessages.EXPORT_WRITE_FAILED).contains("Es wurde kein Backup gespeichert")
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
