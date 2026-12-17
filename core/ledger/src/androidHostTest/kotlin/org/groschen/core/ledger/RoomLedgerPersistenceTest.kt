package org.groschen.core.ledger

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.groschen.core.ledger.db.GroschenLedgerDatabase
import org.groschen.core.model.AccountMode
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.ViennaTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomLedgerPersistenceTest {

    private lateinit var db: GroschenLedgerDatabase
    private lateinit var repo: PersonalSavingsLedgerRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, GroschenLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = PersonalSavingsLedgerRepository(RoomLedgerStore(db))
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `room ledger persists entries, receipts, and identity history across identity resets`() = runTest {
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
        assertThat(summary.lifetimeTotalCents).isEqualTo(1220L)
        assertThat(summary.activeEntriesCount).isEqualTo(3)

        val enrichedHistory = repo.enrichedIdentityHistory.first()
        assertThat(enrichedHistory).hasSize(2)
        val oldHist = enrichedHistory.first { it.localIdentityId == "id-old" }
        assertThat(oldHist.status).isEqualTo(IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET)
        assertThat(oldHist.associatedSavingsCents).isEqualTo(1000L)
        assertThat(oldHist.importedReceiptCount).isEqualTo(1)

        val newHist = enrichedHistory.first { it.localIdentityId == "id-new" }
        assertThat(newHist.status).isEqualTo(IdentityArchiveStatus.ACTIVE)
        assertThat(newHist.associatedSavingsCents).isEqualTo(220L)

        // Transactional backup export + re-import into Room is idempotent
        val json = repo.exportBackupJson()
        val reimport = repo.importBackupJson(json)
        assertThat(reimport.importedEntriesCount).isEqualTo(0)
        assertThat(reimport.skippedDuplicateEntriesCount).isEqualTo(3)
        assertThat(repo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(1220L)
    }
}
