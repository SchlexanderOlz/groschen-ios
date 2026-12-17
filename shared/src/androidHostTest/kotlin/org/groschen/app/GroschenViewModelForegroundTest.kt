package org.groschen.app

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.io.files.Path
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import org.groschen.app.ui.GroschenViewModel
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.barcode.SparCodeGenerator
import org.groschen.core.ledger.InMemoryLedgerStore
import org.groschen.core.ledger.PersonalSavingsLedgerRepository
import org.groschen.core.model.AuthLifecycleState
import org.groschen.spar.auth.RawHttpResponse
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

/**
 * When the vault could not be read at start (phone locked), the app reads it again once it is in the foreground.
 * When everything is fine, coming to the foreground does nothing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GroschenViewModelForegroundTest {

    /** Locked until [locked] is set to false, then it holds one stored identity with credentials but no session. */
    private class LockableVault : CredentialVault {
        var locked = true
        var loads = 0
        private val stored = StoredVaultPayload(
            localIdentityRecordId = "rec-1",
            username = "user-1",
            password = "pass-1",
            cdcUid = "cdc-1",
        )

        override fun load(): StoredVaultPayload {
            loads++
            if (locked) throw VaultUnavailableException(IllegalStateException("status -25308"))
            return stored
        }

        override fun save(payload: StoredVaultPayload) = Unit
        override fun wipeIdentityPreservingInteropSettings(): StoredVaultPayload = stored
        override fun wipeAll() = Unit
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun containerFor(vault: CredentialVault, tempDir: File, cdcCalls: MutableList<String> = mutableListOf()): GroschenAppContainer {
        val clock = ServerTimeClock({ 1_796_905_365_000L })
        val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
        val cdc = SapCdcClient({ cfg }, clock, transport = { url, _, _ ->
            cdcCalls += url
            RawHttpResponse(500, emptyMap(), "{}")
        })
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
    fun `coming to the foreground reads a vault that was locked at start and the status follows`() = runTest(timeout = 30.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val tempDir = Files.createTempDirectory("groschen-vm-foreground").toFile()
        try {
            val vault = LockableVault()
            val vm = GroschenViewModel(containerFor(vault, tempDir), ioDispatcher = dispatcher, autoResumeOnStart = false)
            assertThat(vm.identityStatus.value.lifecycleState).isEqualTo(AuthLifecycleState.UNCONNECTED_GUEST)

            // Still locked: the resume runs, the vault stays unread, the app does not crash.
            vm.onAppForeground()
            advanceUntilIdle()
            assertThat(vm.identityStatus.value.lifecycleState).isEqualTo(AuthLifecycleState.UNCONNECTED_GUEST)
            assertThat(vm.identityStatus.value.lastErrorRedacted).isNotNull()

            vault.locked = false
            vm.onAppForeground()
            advanceUntilIdle()
            assertThat(vm.identityStatus.value.lifecycleState).isEqualTo(AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED)
            assertThat(vm.identityStatus.value.lastErrorRedacted).isNull()

            // Read now: more foregrounds read nothing again.
            val loadsAfterRecovery = vault.loads
            vm.onAppForeground()
            advanceUntilIdle()
            assertThat(vault.loads).isEqualTo(loadsAfterRecovery)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `coming to the foreground does nothing when the vault was readable`() = runTest(timeout = 30.seconds) {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val tempDir = Files.createTempDirectory("groschen-vm-foreground-ok").toFile()
        try {
            val vault = LockableVault().also { it.locked = false }
            val cdcCalls = mutableListOf<String>()
            val container = containerFor(vault, tempDir, cdcCalls)
            val vm = GroschenViewModel(container, ioDispatcher = dispatcher, autoResumeOnStart = false)
            val statusBefore = vm.identityStatus.value
            val loadsBefore = vault.loads

            repeat(3) { vm.onAppForeground() }
            advanceUntilIdle()

            assertThat(vault.loads).isEqualTo(loadsBefore)
            assertThat(cdcCalls).isEmpty()
            assertThat(vm.identityStatus.value).isEqualTo(statusBefore)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `the view model factory creates the view model through the lifecycle provider`() = runTest(timeout = 30.seconds) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val tempDir = Files.createTempDirectory("groschen-vm-factory").toFile()
        val store = ViewModelStore()
        try {
            val container = containerFor(LockableVault().also { it.locked = false }, tempDir)
            val provider = ViewModelProvider.create(store, GroschenViewModel.Factory(container))
            val first = provider.get(GroschenViewModel::class)
            assertThat(provider.get(GroschenViewModel::class)).isSameInstanceAs(first)
        } finally {
            store.clear()
            tempDir.deleteRecursively()
        }
    }
}
