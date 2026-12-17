package org.groschen.core.ledger

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.datetime.number
import org.groschen.core.model.ArchivedReceiptRecord
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.CategorySavingsStat
import org.groschen.core.model.DuplicateDetectionStatus
import org.groschen.core.model.EuroAmount
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.LedgerSnapshotSummary
import org.groschen.core.model.MonthlySavingsStat
import org.groschen.core.model.PromotionSavingsStat
import org.groschen.core.model.SavingsEntryKind
import org.groschen.core.model.SavingsLedgerEntry
import org.groschen.core.model.SavingsVerificationLevel
import org.groschen.core.model.SourceSavingsStat
import org.groschen.core.model.TripSavingsSummary
import org.groschen.core.model.ViennaTime
import org.groschen.core.model.YearlySavingsStat

/**
 * Pure-Kotlin analytics, duplicate receipt detector, and audit-chain calculator for the
 * Lifetime Savings Ledger.
 *
 * Lifetime total definition:
 * Every entry matching the requested currency (both [SavingsEntryKind.SAVINGS_RECORD] and
 * [SavingsEntryKind.TRACEABLE_CORRECTION] deltas) contributes its signed `amountCents` to the
 * lifetime total. Corrections inherit their target entry's effective transaction date, shopping
 * trip, promotion attribution, category, and original provenance level so that monthly, yearly,
 * per-trip, per-category, per-promotion, and per-source totals always reconcile identically to
 * [LedgerSnapshotSummary.lifetimeTotalCents].
 */
object LedgerAnalyticsEngine {

    /**
     * Computes deterministic content fingerprint for duplicate receipt detection without
     * exposing personal account tokens.
     */
    fun computeReceiptFingerprint(
        receiptReference: String?,
        transactionDateEpochMs: Long?,
        storeLabel: String?,
        grossTotalCents: Long?,
        extractedSavingsCents: Long?,
    ): String {
        val minuteBucket = transactionDateEpochMs?.div(60_000L) ?: -1L
        val canonical = listOf(
            receiptReference?.trim()?.lowercase().orEmpty(),
            minuteBucket.toString(),
            storeLabel?.trim()?.lowercase().orEmpty(),
            (grossTotalCents ?: -1L).toString(),
            (extractedSavingsCents ?: -1L).toString(),
        ).joinToString("|")
        val bytes = CryptographyProvider.Default.get(SHA256).hasher().hashBlocking(canonical.encodeToByteArray())
        return bytes.take(16).joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
    }

    /**
     * Evaluates whether a newly arriving receipt matches an already-archived receipt
     * (either by exact non-empty `receiptReference` or by content fingerprint / 2-minute window
     * with identical store, gross total, and savings).
     */
    fun findPotentialDuplicate(
        candidateRef: String?,
        candidateFingerprint: String,
        candidateDateEpochMs: Long?,
        candidateStore: String?,
        candidateGrossCents: Long?,
        candidateSavingsCents: Long?,
        existingReceipts: List<ArchivedReceiptRecord>,
    ): ArchivedReceiptRecord? {
        val cleanRef = candidateRef?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanRef != null) {
            existingReceipts.firstOrNull {
                it.receiptReference?.trim().equals(cleanRef, ignoreCase = true)
            }?.let { return it }
        }

        existingReceipts.firstOrNull { it.contentFingerprint == candidateFingerprint }?.let { return it }

        if (candidateDateEpochMs != null && (candidateGrossCents != null || candidateSavingsCents != null)) {
            return existingReceipts.firstOrNull { existing ->
                val exDate = existing.transactionDateEpochMs ?: return@firstOrNull false
                val withinTwoMinutes = kotlin.math.abs(exDate - candidateDateEpochMs) <= 120_000L
                val sameStore = existing.storeLabel?.trim()?.lowercase() == candidateStore?.trim()?.lowercase()
                val sameGross = existing.grossTotalCents == candidateGrossCents
                val sameSavings = existing.extractedSavingsCents == candidateSavingsCents
                withinTwoMinutes && sameStore && sameGross && sameSavings
            }
        }
        return null
    }

    /**
     * Computes effective amount (in cents) of a base ledger entry including all traceable
     * corrections targeting [entryId].
     */
    fun effectiveAmountCentsForEntry(
        entryId: String,
        allEntries: List<SavingsLedgerEntry>,
    ): Long {
        val base = allEntries.firstOrNull { it.entryId == entryId }?.amountCents ?: 0L
        val adjustments = allEntries
            .filter { it.entryKind == SavingsEntryKind.TRACEABLE_CORRECTION && it.correctsEntryId == entryId }
            .sumOf { it.amountCents }
        return base + adjustments
    }

    fun summarize(
        entries: List<SavingsLedgerEntry>,
        receipts: List<ArchivedReceiptRecord>,
        currency: String = EuroAmount.DEFAULT_CURRENCY,
    ): LedgerSnapshotSummary {
        val matchingEntries = entries.filter { it.currency.equals(currency, ignoreCase = true) }
        val lifetimeTotal = matchingEntries.sumOf { it.amountCents }
        val activeCount = matchingEntries.count { it.entryKind == SavingsEntryKind.SAVINGS_RECORD }
        val correctionCount = matchingEntries.count { it.entryKind == SavingsEntryKind.TRACEABLE_CORRECTION }

        // Map each correction to its target entry's effective metadata so all rollups reconcile
        val baseById = matchingEntries.associateBy { it.entryId }

        fun targetOf(e: SavingsLedgerEntry): SavingsLedgerEntry? =
            e.correctsEntryId?.let { baseById[it] }

        fun effectiveDateMs(e: SavingsLedgerEntry): Long {
            val target = targetOf(e)
            return e.transactionDateEpochMs
                ?: target?.transactionDateEpochMs
                ?: e.recordedAtEpochMs
        }

        fun effectiveTripKey(e: SavingsLedgerEntry): String {
            val target = targetOf(e)
            return e.shoppingTripId?.takeIf { it.isNotBlank() }
                ?: target?.shoppingTripId?.takeIf { it.isNotBlank() }
                ?: e.receiptReference?.takeIf { it.isNotBlank() }?.let { "bon:$it" }
                ?: target?.receiptReference?.takeIf { it.isNotBlank() }?.let { "bon:$it" }
                ?: "entry:${target?.entryId ?: e.entryId}"
        }

        fun effectiveCategory(e: SavingsLedgerEntry): BenefitCategory =
            targetOf(e)?.benefitCategory ?: e.benefitCategory

        fun effectiveSourceLevel(e: SavingsLedgerEntry): SavingsVerificationLevel =
            targetOf(e)?.verificationLevel ?: e.verificationLevel

        fun effectivePromotionKeyAndTitle(e: SavingsLedgerEntry): Triple<String, String, BenefitCategory> {
            val target = targetOf(e)
            val cat = effectiveCategory(e)
            val promoId = e.associatedPromotionId?.takeIf { it.isNotBlank() }
                ?: target?.associatedPromotionId?.takeIf { it.isNotBlank() }
            val promoTitle = e.associatedPromotionTitle?.takeIf { it.isNotBlank() }
                ?: target?.associatedPromotionTitle?.takeIf { it.isNotBlank() }
            return when {
                promoId != null -> Triple("promo:$promoId", promoTitle ?: promoId, cat)
                promoTitle != null -> Triple("title:${promoTitle.lowercase()}", promoTitle, cat)
                else -> Triple("category:${cat.name}", defaultCategoryLabel(cat), cat)
            }
        }

        val monthlyStats = matchingEntries
            .groupBy { ViennaTime.toViennaYearMonth(effectiveDateMs(it)) }
            .entries
            .sortedByDescending { it.key }
            .map { (ym, list) ->
                MonthlySavingsStat(
                    year = ym.year,
                    month = ym.month.number,
                    totalSavingsCents = list.sumOf { it.amountCents },
                    tripCount = list.map { effectiveTripKey(it) }.distinct().size,
                    entryCount = list.count { it.entryKind == SavingsEntryKind.SAVINGS_RECORD },
                )
            }

        val yearlyStats = matchingEntries
            .groupBy { ViennaTime.toViennaYear(effectiveDateMs(it)) }
            .entries
            .sortedByDescending { it.key }
            .map { (yr, list) ->
                YearlySavingsStat(
                    year = yr,
                    totalSavingsCents = list.sumOf { it.amountCents },
                    tripCount = list.map { effectiveTripKey(it) }.distinct().size,
                    entryCount = list.count { it.entryKind == SavingsEntryKind.SAVINGS_RECORD },
                )
            }

        val categoryStats = BenefitCategory.entries.map { cat ->
            val catEntries = matchingEntries.filter { effectiveCategory(it) == cat }
            CategorySavingsStat(
                category = cat,
                totalSavingsCents = catEntries.sumOf { it.amountCents },
                entryCount = catEntries.count { it.entryKind == SavingsEntryKind.SAVINGS_RECORD },
            )
        }

        val promotionStats = matchingEntries
            .groupBy { effectivePromotionKeyAndTitle(it) }
            .map { (keyTriple, list) ->
                PromotionSavingsStat(
                    promotionKey = keyTriple.first,
                    promotionTitle = keyTriple.second,
                    category = keyTriple.third,
                    totalSavingsCents = list.sumOf { it.amountCents },
                    entryCount = list.count { it.entryKind == SavingsEntryKind.SAVINGS_RECORD },
                )
            }
            .sortedByDescending { it.totalSavingsCents }

        val sourceStats = SavingsVerificationLevel.entries.map { level ->
            val srcEntries = matchingEntries.filter { effectiveSourceLevel(it) == level }
            SourceSavingsStat(
                verificationLevel = level,
                totalSavingsCents = srcEntries.sumOf { it.amountCents },
                entryCount = srcEntries.count { it.entryKind == SavingsEntryKind.SAVINGS_RECORD },
            )
        }

        val trips = matchingEntries
            .groupBy { effectiveTripKey(it) }
            .map { (tripKey, list) ->
                val primary = list.firstOrNull { it.entryKind == SavingsEntryKind.SAVINGS_RECORD } ?: list.first()
                TripSavingsSummary(
                    tripKey = tripKey,
                    transactionDateEpochMs = list.maxOfOrNull { effectiveDateMs(it) },
                    storeLabel = list.firstNotNullOfOrNull { it.storeLabel?.takeIf { s -> s.isNotBlank() } },
                    receiptReference = list.firstNotNullOfOrNull { it.receiptReference?.takeIf { r -> r.isNotBlank() } },
                    totalSavingsCents = list.sumOf { it.amountCents },
                    itemCount = list.count { it.entryKind == SavingsEntryKind.SAVINGS_RECORD },
                    identityFingerprint = primary.associatedIdentityFingerprint,
                )
            }
            .sortedByDescending { it.transactionDateEpochMs ?: 0L }

        val flaggedDupes = receipts.count {
            it.duplicateStatus == DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE
        }

        return LedgerSnapshotSummary(
            lifetimeTotalCents = lifetimeTotal,
            currency = currency,
            activeEntriesCount = activeCount,
            correctionEntriesCount = correctionCount,
            distinctTripsCount = trips.size,
            flaggedDuplicateReceiptsCount = flaggedDupes,
            monthlyStats = monthlyStats,
            yearlyStats = yearlyStats,
            categoryStats = categoryStats,
            recentTrips = trips.take(30),
            promotionStats = promotionStats,
            sourceStats = sourceStats,
        )
    }

    private fun defaultCategoryLabel(cat: BenefitCategory): String = when (cat) {
        BenefitCategory.JOKER -> "SPAR-Joker (allgemein)"
        BenefitCategory.VOUCHER -> "Gutscheine & Coupons (allgemein)"
        BenefitCategory.RABATTMARKERL -> "Rabattmarkerl"
        BenefitCategory.MANUAL_OR_OTHER -> "Sonstige / Manuelle Ersparnis"
    }

    /**
     * Enriches non-secret [IdentityHistoryRecord] entries with live counts of associated receipts
     * and savings stored in the personal ledger.
     */
    fun enrichIdentityHistory(
        rawHistory: List<IdentityHistoryRecord>,
        entries: List<SavingsLedgerEntry>,
        receipts: List<ArchivedReceiptRecord>,
    ): List<IdentityHistoryRecord> = rawHistory.map { rec ->
        val receiptCount = receipts.count { it.associatedIdentityId == rec.localIdentityId }
        val savingsCents = entries
            .filter { it.associatedIdentityId == rec.localIdentityId }
            .sumOf { it.amountCents }
        rec.copy(
            importedReceiptCount = receiptCount,
            associatedSavingsCents = savingsCents,
        )
    }
}
