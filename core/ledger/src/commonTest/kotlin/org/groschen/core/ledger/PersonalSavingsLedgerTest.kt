package org.groschen.core.ledger

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.groschen.core.model.AccountMode
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.DuplicateDetectionStatus
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.SavingsEntryKind
import org.groschen.core.model.SavingsVerificationLevel
import org.groschen.core.model.ViennaTime

class PersonalSavingsLedgerTest {

    @Test
    fun `integer-cent calculations and traceable corrections and reversals and all analytics dimensions reconcile identically`() = runTest {
        var nowMs = ViennaTime.parseIsoToInstantOrNull("2026-12-10T10:00:00Z")!!.toEpochMilliseconds()
        val repo = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { nowMs })

        val e1 = repo.recordManualSavings(
            amountCents = 425L,
            transactionDateEpochMs = nowMs,
            benefitCategory = BenefitCategory.JOKER,
            storeLabel = "EUROSPAR Wien 1070",
            associatedPromotionId = "joker-25",
            associatedPromotionTitle = "-25% SPAR-Joker",
            associatedIdentityId = "id-1",
            associatedIdentityFingerprint = "ID-AAAA1111",
        )
        val e2 = repo.recordServerConfirmedSavings(
            amountCents = 199L,
            transactionDateEpochMs = nowMs,
            benefitCategory = BenefitCategory.VOUCHER,
            sourceDescription = "SPAR Gutschein",
            storeLabel = "EUROSPAR Wien 1070",
            shoppingTripId = e1.shoppingTripId,
            associatedPromotionId = "voucher-coffee",
            associatedPromotionTitle = "Kaffee-Gutschein",
            associatedIdentityId = "id-1",
            associatedIdentityFingerprint = "ID-AAAA1111",
            deterministicEntryId = "server-voucher-1",
        )
        assertNotNull(e2)

        // Idempotent duplicate server-confirmed insert must not double-count
        val duplicateServer = repo.recordServerConfirmedSavings(
            amountCents = 199L,
            transactionDateEpochMs = nowMs,
            benefitCategory = BenefitCategory.VOUCHER,
            sourceDescription = "SPAR Gutschein",
            deterministicEntryId = "server-voucher-1",
        )
        assertNull(duplicateServer)

        // Traceable correction on e1: 425 -> 350 cents (-75 delta), preserving original entry
        nowMs += 60_000L
        val corr = repo.recordTraceableCorrection(
            targetEntryId = e1.entryId,
            newEffectiveAmountCents = 350L,
            reasonNotes = "Kassenbon zeigte 3,50 EUR statt 4,25 EUR",
        )
        assertEquals(SavingsEntryKind.TRACEABLE_CORRECTION, corr.entryKind)
        assertEquals(-75L, corr.amountCents)
        assertEquals(e1.entryId, corr.correctsEntryId)

        // Add a third entry and then reverse it cleanly (preserving history)
        val e3 = repo.recordManualSavings(
            amountCents = 300L,
            transactionDateEpochMs = nowMs,
            benefitCategory = BenefitCategory.MANUAL_OR_OTHER,
            storeLabel = "SPAR Graz",
        )
        val reversal = repo.recordReversal(e3.entryId, "Artikel retourniert")
        assertEquals(-300L, reversal.amountCents)

        val entries = repo.entries.first()
        assertEquals(5, entries.size) // 3 base records + 2 traceable corrections, zero overwritten
        assertEquals(350L, LedgerAnalyticsEngine.effectiveAmountCentsForEntry(e1.entryId, entries))
        assertEquals(0L, LedgerAnalyticsEngine.effectiveAmountCentsForEntry(e3.entryId, entries))

        val summary = repo.snapshotSummary.first()
        val expectedLifetime = 350L + 199L // 549 cents
        assertEquals(expectedLifetime, summary.lifetimeTotalCents)
        assertEquals(3, summary.activeEntriesCount)
        assertEquals(2, summary.correctionEntriesCount)
        assertEquals(2, summary.distinctTripsCount)

        // Every rollup dimension must reconcile identically to lifetimeTotalCents
        assertEquals(expectedLifetime, summary.monthlyStats.sumOf { it.totalSavingsCents })
        assertEquals(expectedLifetime, summary.yearlyStats.sumOf { it.totalSavingsCents })
        assertEquals(expectedLifetime, summary.categoryStats.sumOf { it.totalSavingsCents })
        assertEquals(expectedLifetime, summary.promotionStats.sumOf { it.totalSavingsCents })
        assertEquals(expectedLifetime, summary.sourceStats.sumOf { it.totalSavingsCents })
        assertEquals(expectedLifetime, summary.recentTrips.sumOf { it.totalSavingsCents })

        // Verify per-promotion breakdown
        val jokerPromo = summary.promotionStats.first { it.promotionKey == "promo:joker-25" }
        assertEquals(350L, jokerPromo.totalSavingsCents)
        val voucherPromo = summary.promotionStats.first { it.promotionKey == "promo:voucher-coffee" }
        assertEquals(199L, voucherPromo.totalSavingsCents)

        // Verify per-source breakdown
        val serverStat = summary.sourceStats.first { it.verificationLevel == SavingsVerificationLevel.SERVER_CONFIRMED }
        val manualStat = summary.sourceStats.first { it.verificationLevel == SavingsVerificationLevel.MANUALLY_ENTERED }
        assertEquals(199L, serverStat.totalSavingsCents)
        assertEquals(350L, manualStat.totalSavingsCents)
    }

    @Test
    fun `monthly and yearly statistics use Europe-Vienna timezone boundaries accurately`() = runTest {
        val repo = PersonalSavingsLedgerRepository(InMemoryLedgerStore())

        // 2026-12-31T22:30:00Z is 2026-12-31 23:30 CET in Vienna (stays in Dec 2026)
        val decViennaMs = ViennaTime.parseIsoToInstantOrNull("2026-12-31T22:30:00Z")!!.toEpochMilliseconds()
        // 2026-12-31T23:30:00Z is 2027-01-01 00:30 CET in Vienna (rolls into Jan 2027!)
        val janViennaMs = ViennaTime.parseIsoToInstantOrNull("2026-12-31T23:30:00Z")!!.toEpochMilliseconds()

        repo.recordManualSavings(amountCents = 150L, transactionDateEpochMs = decViennaMs)
        repo.recordManualSavings(amountCents = 250L, transactionDateEpochMs = janViennaMs)

        val summary = repo.snapshotSummary.first()
        assertEquals(2, summary.yearlyStats.size)
        assertEquals(250L, summary.yearlyStats.first { it.year == 2027 }.totalSavingsCents)
        assertEquals(150L, summary.yearlyStats.first { it.year == 2026 }.totalSavingsCents)
        assertEquals(250L, summary.monthlyStats.first { it.year == 2027 && it.month == 1 }.totalSavingsCents)
        assertEquals(150L, summary.monthlyStats.first { it.year == 2026 && it.month == 12 }.totalSavingsCents)
    }

    @Test
    fun `receipt ingestion deduplicates idempotently and flags close duplicates without discarding and supports distinct confirmation`() = runTest {
        val t0 = ViennaTime.parseIsoToInstantOrNull("2026-12-10T14:00:00Z")!!.toEpochMilliseconds()
        val repo = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { t0 })

        // 1. Receipt with stable server reference + explicit savings
        val firstBon = IncomingReceiptCandidate(
            receiptReference = "BON-2026-001",
            transactionDateEpochMs = t0,
            storeLabel = "INTERSPAR Linz",
            grossTotalCents = 3490L,
            serverConfirmedSavingsCents = 410L,
            associatedIdentityId = "id-A",
            associatedIdentityFingerprint = "ID-1111AAAA",
            redactedPayloadJson = """{"bonId":"BON-2026-001"}""",
        )
        val report1 = repo.ingestReceipts(listOf(firstBon))
        assertEquals(1, report1.archivedUniqueCount)
        assertEquals(1, report1.autoImportedSavingsCount)
        assertEquals(0, report1.flaggedDuplicateCount)

        // 2. Exact same server receipt re-fetched -> completely idempotent, zero new rows
        val reportReFetch = repo.ingestReceipts(listOf(firstBon))
        assertEquals(0, reportReFetch.archivedUniqueCount)
        assertEquals(0, reportReFetch.autoImportedSavingsCount)
        assertEquals(1, repo.receipts.first().size)
        assertEquals(410L, repo.snapshotSummary.first().lifetimeTotalCents)

        // 3. Two distinct purchases on the same day with identical amount >2 min apart (no stable ref) -> BOTH unique!
        val buyA = IncomingReceiptCandidate(
            receiptReference = null,
            transactionDateEpochMs = t0 + 300_000L, // +5 min
            storeLabel = "SPAR Wien",
            grossTotalCents = 1000L,
            serverConfirmedSavingsCents = 100L,
            associatedIdentityId = "id-A",
            associatedIdentityFingerprint = "ID-1111AAAA",
            redactedPayloadJson = """{"note":"buyA"}""",
        )
        val buyB = buyA.copy(
            transactionDateEpochMs = t0 + 1_800_000L, // +30 min later, same store & total
            redactedPayloadJson = """{"note":"buyB"}""",
        )
        val distinctReport = repo.ingestReceipts(listOf(buyA, buyB))
        assertEquals(2, distinctReport.archivedUniqueCount)
        assertEquals(0, distinctReport.flaggedDuplicateCount)

        // 4. Very close identical purchase (within 90s) without ref -> flagged (NOT discarded, NOT double-counted)
        val closeSuspect = buyB.copy(
            transactionDateEpochMs = buyB.transactionDateEpochMs!! + 90_000L,
            redactedPayloadJson = """{"note":"suspect"}""",
        )
        val suspectReport = repo.ingestReceipts(listOf(closeSuspect))
        assertEquals(1, suspectReport.flaggedDuplicateCount)
        assertEquals(0, suspectReport.autoImportedSavingsCount)
        assertEquals(1, repo.snapshotSummary.first().flaggedDuplicateReceiptsCount)
        assertEquals(410L + 100L + 100L, repo.snapshotSummary.first().lifetimeTotalCents)

        // User explicitly confirms it WAS a distinct purchase -> now imported to ledger
        val flagged = repo.receipts.first().first {
            it.duplicateStatus == DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE
        }
        val confirmedEntry = repo.confirmFlaggedReceiptAsDistinctPurchase(flagged.localReceiptId)
        assertNotNull(confirmedEntry)
        assertEquals(0, repo.snapshotSummary.first().flaggedDuplicateReceiptsCount)
        assertEquals(410L + 100L + 100L + 100L, repo.snapshotSummary.first().lifetimeTotalCents)

        // 5. Receipt with NO server discount field -> archived awaiting review (zero invented savings), then manually imported
        val noSavingsBon = IncomingReceiptCandidate(
            receiptReference = "BON-2026-009",
            transactionDateEpochMs = t0 + 3_600_000L,
            storeLabel = "SPAR Salzburg",
            grossTotalCents = 2500L,
            serverConfirmedSavingsCents = null,
            associatedIdentityId = "id-A",
            associatedIdentityFingerprint = "ID-1111AAAA",
            redactedPayloadJson = """{"bonId":"BON-2026-009"}""",
        )
        val noSavingsReport = repo.ingestReceipts(listOf(noSavingsBon))
        assertEquals(1, noSavingsReport.awaitingManualReviewCount)
        assertEquals(0, noSavingsReport.autoImportedSavingsCount)

        val archivedNoSavings = repo.receipts.first().first { it.receiptReference == "BON-2026-009" }
        assertFalse(archivedNoSavings.importedToLedger)
        repo.importSavingsFromArchivedReceipt(
            localReceiptId = archivedNoSavings.localReceiptId,
            confirmedSavingsCents = 280L,
            benefitCategory = BenefitCategory.JOKER,
            associatedPromotionTitle = "-25% Joker",
        )
        assertEquals(990L, repo.snapshotSummary.first().lifetimeTotalCents)
    }

    @Test
    fun `versioned JSON backup export and atomic restore protect against duplicates and reject invalid schemas`() = runTest {
        val nowMs = ViennaTime.parseIsoToInstantOrNull("2026-12-10T12:00:00Z")!!.toEpochMilliseconds()
        val sourceRepo = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { nowMs })

        sourceRepo.upsertIdentityHistory(
            IdentityHistoryRecord(
                localIdentityId = "ident-1",
                label = "Erstes Konto",
                accountMode = AccountMode.ANONYMOUS,
                cdcFingerprint = "ID-CAFEBABE",
                auidFingerprint = "ID-12345678",
                createdAtEpochMs = nowMs - 86_400_000L,
                lastActiveAtEpochMs = nowMs,
                status = IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET,
            )
        )
        sourceRepo.recordManualSavings(
            amountCents = 555L,
            transactionDateEpochMs = nowMs,
            associatedIdentityId = "ident-1",
            associatedIdentityFingerprint = "ID-CAFEBABE",
        )
        sourceRepo.ingestReceipts(
            listOf(
                IncomingReceiptCandidate(
                    receiptReference = "BON-BK-1",
                    transactionDateEpochMs = nowMs,
                    storeLabel = "SPAR Wien",
                    grossTotalCents = 2000L,
                    serverConfirmedSavingsCents = 145L,
                    associatedIdentityId = "ident-1",
                    associatedIdentityFingerprint = "ID-CAFEBABE",
                    redactedPayloadJson = """{"bonId":"BON-BK-1"}""",
                )
            )
        )

        val exportedJson = sourceRepo.exportBackupJson()
        assertTrue(exportedJson.contains("\"schemaVersion\": 1"))

        // Restore into a fresh repository
        val restoredRepo = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { nowMs })
        val firstImport = restoredRepo.importBackupJson(exportedJson)
        assertEquals(2, firstImport.importedEntriesCount)
        assertEquals(0, firstImport.skippedDuplicateEntriesCount)
        assertEquals(1, firstImport.importedReceiptsCount)
        assertEquals(1, firstImport.importedIdentitiesCount)
        assertEquals(700L, restoredRepo.snapshotSummary.first().lifetimeTotalCents)

        // Re-importing the exact same backup must skip all duplicates cleanly
        val secondImport = restoredRepo.importBackupJson(exportedJson)
        assertEquals(0, secondImport.importedEntriesCount)
        assertEquals(2, secondImport.skippedDuplicateEntriesCount)
        assertEquals(0, secondImport.importedReceiptsCount)
        assertEquals(1, secondImport.skippedDuplicateReceiptsCount)
        assertEquals(1, secondImport.skippedExistingIdentitiesCount)
        assertEquals(700L, restoredRepo.snapshotSummary.first().lifetimeTotalCents)

        // Unsupported future schema version must be rejected cleanly without corrupting existing data
        val badSchemaJson = exportedJson.replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")
        assertFailsWith<IllegalArgumentException> { restoredRepo.importBackupJson(badSchemaJson) }
        assertEquals(700L, restoredRepo.snapshotSummary.first().lifetimeTotalCents)
    }
}
