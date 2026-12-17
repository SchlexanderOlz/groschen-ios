@file:OptIn(ExperimentalObjCRefinement::class)

package org.groschen.app

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.barcode.SparCodeGenerator
import org.groschen.core.ledger.IncomingReceiptCandidate
import org.groschen.core.ledger.PersonalSavingsLedgerRepository
import org.groschen.core.ledger.ReceiptIngestionReport
import org.groschen.core.ledger.RoomLedgerStore
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.ViennaTime
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.diagnostics.ResearchDiagnosticRecorder
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.http.KtorFormPostTransport
import org.groschen.spar.http.KtorSparTransport
import org.groschen.spar.id.SparIdServiceClient
import org.groschen.spar.identity.IdentityArchiveBridge
import org.groschen.spar.identity.IdentityLifecycleManager
import org.groschen.spar.promotions.PromotionIntelligenceRepository
import org.groschen.spar.promotions.ReceiptsFetchResult
import org.groschen.spar.promotions.SparPromotionsService
import org.groschen.spar.vault.CredentialVault
import org.groschen.spar.vault.EncryptedFileCredentialVault

@HiddenFromObjC
data class ReceiptSyncOutcome(
    val fetchResult: ReceiptsFetchResult,
    val ingestionReport: ReceiptIngestionReport,
)

/**
 * Coordinates the verified read-only `GET users/{cdcId}/receiptsanddeposits` endpoint with the
 * independent `:core:ledger` archive.
 *
 * Guarantees:
 * - Never deletes or clears local archived receipts when the server returns an empty array.
 * - Never invents savings amounts when server fields are absent.
 */
@HiddenFromObjC
class ReceiptSyncCoordinator(
    private val promotionsService: SparPromotionsService,
    private val ledgerRepository: PersonalSavingsLedgerRepository,
    private val identityManager: IdentityLifecycleManager,
) {
    suspend fun syncVerifiedReceiptsReadOnly(): ReceiptSyncOutcome {
        val cdcUid = identityManager.currentCdcUidOrNull()
            ?: throw IllegalStateException("Keine aktive SPAR-Sitzung für den Kassenbon-Abruf vorhanden.")
        val localId = identityManager.activeLocalIdentityIdOrNull()
        val fingerprint = identityManager.activeIdentityFingerprintOrNull()

        val fetchResult = promotionsService.fetchReceiptsReadOnly(cdcUid)
        if (!fetchResult.succeeded) {
            return ReceiptSyncOutcome(
                fetchResult = fetchResult,
                ingestionReport = ReceiptIngestionReport(0, 0, 0, 0),
            )
        }

        val candidates = fetchResult.items.map { item ->
            IncomingReceiptCandidate(
                receiptReference = item.receiptReference,
                transactionDateEpochMs = ViennaTime.parseIsoToInstantOrNull(item.transactionIsoOrDate)?.toEpochMilliseconds(),
                storeLabel = item.storeLabel,
                grossTotalCents = item.grossTotalTextOrCents,
                serverConfirmedSavingsCents = item.serverConfirmedSavingsCents,
                associatedIdentityId = localId,
                associatedIdentityFingerprint = fingerprint,
                redactedPayloadJson = item.redactedItemJson,
            )
        }
        val report = ledgerRepository.ingestReceipts(candidates)
        return ReceiptSyncOutcome(fetchResult = fetchResult, ingestionReport = report)
    }
}

/**
 * Application-scoped dependency container preserving strict isolation between the independent
 * personal Lifetime Savings Ledger (`:core:ledger`) and the modular SPAR integration (`:spar-integration`).
 */
@HiddenFromObjC
open class GroschenAppContainer(
    val serverClock: ServerTimeClock,
    val sparCodeGenerator: SparCodeGenerator,
    val diagnosticsRecorder: ResearchDiagnosticRecorder,
    val ledgerRepository: PersonalSavingsLedgerRepository,
    val identityManager: IdentityLifecycleManager,
    val sparHttpClient: AuthenticatedSparHttpClient,
    val sparIdClient: SparIdServiceClient,
    val promotionsService: SparPromotionsService,
    val promotionsRepository: PromotionIntelligenceRepository,
    val receiptSyncCoordinator: ReceiptSyncCoordinator,
) {
    companion object {
        /**
         * The wiring that is the same on both platforms. [platform] hands in what differs. Android calls this through
         * `createProduction(context, sparIntegrationDefaultEnabled)`.
         */
        fun create(
            platform: PlatformServices,
            sparIntegrationDefaultEnabled: Boolean,
        ): GroschenAppContainer {
            val ledgerDb = platform.openLedgerDatabase()
            val ledgerRepo = PersonalSavingsLedgerRepository(RoomLedgerStore(ledgerDb))

            val serverClock = ServerTimeClock()
            val sparCodeGenerator = SparCodeGenerator(serverClock)
            val diagnostics = ResearchDiagnosticRecorder()

            val vault: CredentialVault = EncryptedFileCredentialVault(
                vaultFile = platform.vaultFile,
                cipherProvider = platform.vaultCipherProvider,
            )
            val baseDefaults = SparInteropConfig.fromLocalBuildDefaults(
                sparNetworkEnabled = sparIntegrationDefaultEnabled,
            )

            val archiveBridge = object : IdentityArchiveBridge {
                override suspend fun upsertIdentityHistory(record: IdentityHistoryRecord) {
                    ledgerRepo.upsertIdentityHistory(record)
                }

                override suspend fun updateIdentityStatus(
                    localIdentityId: String,
                    status: IdentityArchiveStatus,
                    lastActiveAtEpochMs: Long,
                    endedAtEpochMs: Long?,
                ) {
                    ledgerRepo.updateIdentityStatus(
                        localIdentityId = localIdentityId,
                        status = status,
                        lastActiveAtEpochMs = lastActiveAtEpochMs,
                        endedAtEpochMs = endedAtEpochMs,
                    )
                }
            }

            lateinit var identityManagerRef: IdentityLifecycleManager
            val cdcClient = SapCdcClient(
                configProvider = { identityManagerRef.effectiveInteropConfig() },
                serverClock = serverClock,
                diagnostics = diagnostics,
                transport = KtorFormPostTransport(platform.createHttpEngine()),
            )
            identityManagerRef = IdentityLifecycleManager(
                vault = vault,
                baseInteropDefaults = baseDefaults,
                serverClock = serverClock,
                cdcClient = cdcClient,
                archiveBridge = archiveBridge,
                ioContext = platform.ioDispatcher,
            )

            val sparHttp = AuthenticatedSparHttpClient(
                configProvider = { identityManagerRef.effectiveInteropConfig() },
                tokenManager = identityManagerRef.tokenManager,
                serverClock = serverClock,
                diagnostics = diagnostics,
                transport = KtorSparTransport(platform.createHttpEngine()),
                minIntervalMillis = 350L,
            )
            val sparIdClient = SparIdServiceClient(
                httpClient = sparHttp,
                configProvider = { identityManagerRef.effectiveInteropConfig() },
            )
            val promotionsService = SparPromotionsService(
                httpClient = sparHttp,
                configProvider = { identityManagerRef.effectiveInteropConfig() },
                serverClock = serverClock,
            )
            val promotionsRepo = PromotionIntelligenceRepository(
                storageFile = platform.promotionsArchiveFile,
                promotionsService = promotionsService,
                serverClock = serverClock,
                ioContext = platform.ioDispatcher,
                reminderScheduler = platform.expiryReminderScheduler,
            )
            val receiptCoordinator = ReceiptSyncCoordinator(
                promotionsService = promotionsService,
                ledgerRepository = ledgerRepo,
                identityManager = identityManagerRef,
            )

            return GroschenAppContainer(
                serverClock = serverClock,
                sparCodeGenerator = sparCodeGenerator,
                diagnosticsRecorder = diagnostics,
                ledgerRepository = ledgerRepo,
                identityManager = identityManagerRef,
                sparHttpClient = sparHttp,
                sparIdClient = sparIdClient,
                promotionsService = promotionsService,
                promotionsRepository = promotionsRepo,
                receiptSyncCoordinator = receiptCoordinator,
            )
        }
    }
}
