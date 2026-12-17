package org.groschen.core.ledger

import com.google.common.truth.Truth.assertThat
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
import org.junit.Assert.assertThrows
import org.junit.Test

class PersonalSavingsLedgerTest {

    @Test
    fun `integer-cent calculations, traceable corrections, reversals, and all analytics dimensions reconcile identically`() = runTest {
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
        assertThat(e2).isNotNull()

        // Idempotent duplicate server-confirmed insert must not double-count
        val duplicateServer = repo.recordServerConfirmedSavings(
            amountCents = 199L,
            transactionDateEpochMs = nowMs,
            benefitCategory = BenefitCategory.VOUCHER,
            sourceDescription = "SPAR Gutschein",
            deterministicEntryId = "server-voucher-1",
        )
        assertThat(duplicateServer).isNull()

        // Traceable correction on e1: 425 -> 350 cents (-75 delta), preserving original entry
        nowMs += 60_000L
        val corr = repo.recordTraceableCorrection(
            targetEntryId = e1.entryId,
            newEffectiveAmountCents = 350L,
            reasonNotes = "Kassenbon zeigte 3,50 EUR statt 4,25 EUR",
        )
        assertThat(corr.entryKind).isEqualTo(SavingsEntryKind.TRACEABLE_CORRECTION)
        assertThat(corr.amountCents).isEqualTo(-75L)
        assertThat(corr.correctsEntryId).isEqualTo(e1.entryId)

        // Add a third entry and then reverse it cleanly (preserving history)
        val e3 = repo.recordManualSavings(
            amountCents = 300L,
            transactionDateEpochMs = nowMs,
            benefitCategory = BenefitCategory.MANUAL_OR_OTHER,
            storeLabel = "SPAR Graz",
        )
        val reversal = repo.recordReversal(e3.entryId, "Artikel retourniert")
        assertThat(reversal.amountCents).isEqualTo(-300L)

        val entries = repo.entries.first()
        assertThat(entries).hasSize(5) // 3 base records + 2 traceable corrections, zero overwritten
        assertThat(LedgerAnalyticsEngine.effectiveAmountCentsForEntry(e1.entryId, entries)).isEqualTo(350L)
        assertThat(LedgerAnalyticsEngine.effectiveAmountCentsForEntry(e3.entryId, entries)).isEqualTo(0L)

        val summary = repo.snapshotSummary.first()
        val expectedLifetime = 350L + 199L // 549 cents
        assertThat(summary.lifetimeTotalCents).isEqualTo(expectedLifetime)
        assertThat(summary.activeEntriesCount).isEqualTo(3)
        assertThat(summary.correctionEntriesCount).isEqualTo(2)
        assertThat(summary.distinctTripsCount).isEqualTo(2)

        // Every rollup dimension must reconcile identically to lifetimeTotalCents
        assertThat(summary.monthlyStats.sumOf { it.totalSavingsCents }).isEqualTo(expectedLifetime)
        assertThat(summary.yearlyStats.sumOf { it.totalSavingsCents }).isEqualTo(expectedLifetime)
        assertThat(summary.categoryStats.sumOf { it.totalSavingsCents }).isEqualTo(expectedLifetime)
        assertThat(summary.promotionStats.sumOf { it.totalSavingsCents }).isEqualTo(expectedLifetime)
        assertThat(summary.sourceStats.sumOf { it.totalSavingsCents }).isEqualTo(expectedLifetime)
        assertThat(summary.recentTrips.sumOf { it.totalSavingsCents }).isEqualTo(expectedLifetime)

        // Verify per-promotion breakdown
        val jokerPromo = summary.promotionStats.first { it.promotionKey == "promo:joker-25" }
        assertThat(jokerPromo.totalSavingsCents).isEqualTo(350L)
        val voucherPromo = summary.promotionStats.first { it.promotionKey == "promo:voucher-coffee" }
        assertThat(voucherPromo.totalSavingsCents).isEqualTo(199L)

        // Verify per-source breakdown
        val serverStat = summary.sourceStats.first { it.verificationLevel == SavingsVerificationLevel.SERVER_CONFIRMED }
        val manualStat = summary.sourceStats.first { it.verificationLevel == SavingsVerificationLevel.MANUALLY_ENTERED }
        assertThat(serverStat.totalSavingsCents).isEqualTo(199L)
        assertThat(manualStat.totalSavingsCents).isEqualTo(350L)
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
        assertThat(summary.yearlyStats).hasSize(2)
        assertThat(summary.yearlyStats.first { it.year == 2027 }.totalSavingsCents).isEqualTo(250L)
        assertThat(summary.yearlyStats.first { it.year == 2026 }.totalSavingsCents).isEqualTo(150L)
        assertThat(summary.monthlyStats.first { it.year == 2027 && it.month == 1 }.totalSavingsCents).isEqualTo(250L)
        assertThat(summary.monthlyStats.first { it.year == 2026 && it.month == 12 }.totalSavingsCents).isEqualTo(150L)
    }

    @Test
    fun `receipt ingestion deduplicates idempotently, flags close duplicates without discarding, and supports distinct confirmation`() = runTest {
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
        assertThat(report1.archivedUniqueCount).isEqualTo(1)
        assertThat(report1.autoImportedSavingsCount).isEqualTo(1)
        assertThat(report1.flaggedDuplicateCount).isEqualTo(0)

        // 2. Exact same server receipt re-fetched -> completely idempotent, zero new rows
        val reportReFetch = repo.ingestReceipts(listOf(firstBon))
        assertThat(reportReFetch.archivedUniqueCount).isEqualTo(0)
        assertThat(reportReFetch.autoImportedSavingsCount).isEqualTo(0)
        assertThat(repo.receipts.first()).hasSize(1)
        assertThat(repo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(410L)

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
        assertThat(distinctReport.archivedUniqueCount).isEqualTo(2)
        assertThat(distinctReport.flaggedDuplicateCount).isEqualTo(0)

        // 4. Very close identical purchase (within 90s) without ref -> flagged (NOT discarded, NOT double-counted)
        val closeSuspect = buyB.copy(
            transactionDateEpochMs = buyB.transactionDateEpochMs!! + 90_000L,
            redactedPayloadJson = """{"note":"suspect"}""",
        )
        val suspectReport = repo.ingestReceipts(listOf(closeSuspect))
        assertThat(suspectReport.flaggedDuplicateCount).isEqualTo(1)
        assertThat(suspectReport.autoImportedSavingsCount).isEqualTo(0)
        assertThat(repo.snapshotSummary.first().flaggedDuplicateReceiptsCount).isEqualTo(1)
        assertThat(repo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(410L + 100L + 100L)

        // User explicitly confirms it WAS a distinct purchase -> now imported to ledger
        val flagged = repo.receipts.first().first {
            it.duplicateStatus == DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE
        }
        val confirmedEntry = repo.confirmFlaggedReceiptAsDistinctPurchase(flagged.localReceiptId)
        assertThat(confirmedEntry).isNotNull()
        assertThat(repo.snapshotSummary.first().flaggedDuplicateReceiptsCount).isEqualTo(0)
        assertThat(repo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(410L + 100L + 100L + 100L)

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
        assertThat(noSavingsReport.awaitingManualReviewCount).isEqualTo(1)
        assertThat(noSavingsReport.autoImportedSavingsCount).isEqualTo(0)

        val archivedNoSavings = repo.receipts.first().first { it.receiptReference == "BON-2026-009" }
        assertThat(archivedNoSavings.importedToLedger).isFalse()
        repo.importSavingsFromArchivedReceipt(
            localReceiptId = archivedNoSavings.localReceiptId,
            confirmedSavingsCents = 280L,
            benefitCategory = BenefitCategory.JOKER,
            associatedPromotionTitle = "-25% Joker",
        )
        assertThat(repo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(990L)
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
        assertThat(exportedJson).contains("\"schemaVersion\": 1")

        // Restore into a fresh repository
        val restoredRepo = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { nowMs })
        val firstImport = restoredRepo.importBackupJson(exportedJson)
        assertThat(firstImport.importedEntriesCount).isEqualTo(2)
        assertThat(firstImport.skippedDuplicateEntriesCount).isEqualTo(0)
        assertThat(firstImport.importedReceiptsCount).isEqualTo(1)
        assertThat(firstImport.importedIdentitiesCount).isEqualTo(1)
        assertThat(restoredRepo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(700L)

        // Re-importing the exact same backup must skip all duplicates cleanly
        val secondImport = restoredRepo.importBackupJson(exportedJson)
        assertThat(secondImport.importedEntriesCount).isEqualTo(0)
        assertThat(secondImport.skippedDuplicateEntriesCount).isEqualTo(2)
        assertThat(secondImport.importedReceiptsCount).isEqualTo(0)
        assertThat(secondImport.skippedDuplicateReceiptsCount).isEqualTo(1)
        assertThat(secondImport.skippedExistingIdentitiesCount).isEqualTo(1)
        assertThat(restoredRepo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(700L)

        // Unsupported future schema version must be rejected cleanly without corrupting existing data
        val badSchemaJson = exportedJson.replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { restoredRepo.importBackupJson(badSchemaJson) }
        }
        assertThat(restoredRepo.snapshotSummary.first().lifetimeTotalCents).isEqualTo(700L)
    }
}
