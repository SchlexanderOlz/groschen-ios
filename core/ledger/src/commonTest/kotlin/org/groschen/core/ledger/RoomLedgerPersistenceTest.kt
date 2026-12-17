package org.groschen.core.ledger

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.groschen.core.ledger.db.GroschenLedgerDatabase
import org.groschen.core.model.AccountMode
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.ViennaTime

@RunWith(LedgerTestRunner::class)
class RoomLedgerPersistenceTest {

    private lateinit var db: GroschenLedgerDatabase
    private lateinit var repo: PersonalSavingsLedgerRepository

    @BeforeTest
    fun setUp() {
        db = createInMemoryLedgerDatabase()
        repo = PersonalSavingsLedgerRepository(RoomLedgerStore(db))
    }

    @AfterTest
    fun tearDown() {
        db.close()
    }

    @Test
    fun `room ledger persists entries and receipts and identity history across identity resets`() = runTest {
        val t1 = ViennaTime.parseIsoToInstantOrNull("2026-12-08T09:00:00Z")!!.toEpochMilliseconds()
        val t2 = ViennaTime.parseIsoToInstantOrNull("2026-12-10T15:30:00Z")!!.toEpochMilliseconds()

        // Identity 1 active -> records savings + receipt
        repo.upsertIdentityHistory(
            IdentityHistoryRecord(
                localIdentityId = "id-old",
                label = "Altes Konto",
                accountMode = AccountMode.ANONYMOUS,
                cdcFingerprint = "ID-OLD11111",
                auidFingerprint = "ID-AUID1111",
                createdAtEpochMs = t1,
                lastActiveAtEpochMs = t1,
                status = IdentityArchiveStatus.ACTIVE,
            )
        )
        repo.recordManualSavings(
            amountCents = 650L,
            transactionDateEpochMs = t1,
            benefitCategory = BenefitCategory.JOKER,
            storeLabel = "SPAR Wien",
            associatedIdentityId = "id-old",
            associatedIdentityFingerprint = "ID-OLD11111",
        )
        repo.ingestReceipts(
            listOf(
                IncomingReceiptCandidate(
                    receiptReference = "BON-ROOM-1",
                    transactionDateEpochMs = t1,
                    storeLabel = "SPAR Wien",
                    grossTotalCents = 2800L,
                    serverConfirmedSavingsCents = 350L,
                    associatedIdentityId = "id-old",
                    associatedIdentityFingerprint = "ID-OLD11111",
                    redactedPayloadJson = """{"bonId":"BON-ROOM-1"}""",
                )
            )
        )

        // Simulate local identity reset & switch to Identity 2
        repo.updateIdentityStatus(
            localIdentityId = "id-old",
            status = IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET,
            lastActiveAtEpochMs = t2,
            endedAtEpochMs = t2,
        )
        repo.upsertIdentityHistory(
            IdentityHistoryRecord(
                localIdentityId = "id-new",
                label = "Neues Konto",
                accountMode = AccountMode.ANONYMOUS,
                cdcFingerprint = "ID-NEW22222",
                auidFingerprint = "ID-AUID2222",
                createdAtEpochMs = t2,
                lastActiveAtEpochMs = t2,
                status = IdentityArchiveStatus.ACTIVE,
            )
        )
        repo.recordManualSavings(
            amountCents = 220L,
            transactionDateEpochMs = t2,
            benefitCategory = BenefitCategory.VOUCHER,
            storeLabel = "EUROSPAR Graz",
            associatedIdentityId = "id-new",
            associatedIdentityFingerprint = "ID-NEW22222",
        )

        // Continuous lifetime total spans BOTH identities!
        val summary = repo.snapshotSummary.first()
        assertEquals(1220L, summary.lifetimeTotalCents)
        assertEquals(3, summary.activeEntriesCount)

        val enrichedHistory = repo.enrichedIdentityHistory.first()
        assertEquals(2, enrichedHistory.size)
        val oldHist = enrichedHistory.first { it.localIdentityId == "id-old" }
        assertEquals(IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET, oldHist.status)
        assertEquals(1000L, oldHist.associatedSavingsCents)
        assertEquals(1, oldHist.importedReceiptCount)

        val newHist = enrichedHistory.first { it.localIdentityId == "id-new" }
        assertEquals(IdentityArchiveStatus.ACTIVE, newHist.status)
        assertEquals(220L, newHist.associatedSavingsCents)

        // Transactional backup export + re-import into Room is idempotent
        val json = repo.exportBackupJson()
        val reimport = repo.importBackupJson(json)
        assertEquals(0, reimport.importedEntriesCount)
        assertEquals(3, reimport.skippedDuplicateEntriesCount)
        assertEquals(1220L, repo.snapshotSummary.first().lifetimeTotalCents)
    }
}
