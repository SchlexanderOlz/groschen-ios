package org.groschen.core.model

import kotlinx.serialization.Serializable

/**
 * Evidence level for a savings record in the Lifetime Savings Ledger.
 */
@Serializable
enum class SavingsVerificationLevel {
    /** Confirmed directly by SPAR backend promotion/redemption state. */
    SERVER_CONFIRMED,

    /** Extracted from an imported digital or scanned receipt. */
    RECEIPT_DERIVED,

    /** Entered or adjusted manually by the user. */
    MANUALLY_ENTERED,
}

@Serializable
enum class SavingsEntryKind {
    SAVINGS_RECORD,
    TRACEABLE_CORRECTION,
}

/**
 * Immutable historical savings record in Groschen's personal Lifetime Savings Ledger.
 *
 * Completely independent of the currently connected SPAR identity. Never silently overwritten:
 * edits append a [SavingsEntryKind.TRACEABLE_CORRECTION] referencing [correctsEntryId].
 */
@Serializable
data class SavingsLedgerEntry(
    val entryId: String,
    val amountCents: Long,
    val currency: String = EuroAmount.DEFAULT_CURRENCY,
    val transactionDateEpochMs: Long?,
    val recordedAtEpochMs: Long,
    val entryKind: SavingsEntryKind = SavingsEntryKind.SAVINGS_RECORD,
    val verificationLevel: SavingsVerificationLevel,
    val sourceDescription: String,
    val associatedIdentityId: String? = null,
    val associatedIdentityFingerprint: String? = null,
    val shoppingTripId: String? = null,
    val storeLabel: String? = null,
    val receiptReference: String? = null,
    val receiptContentFingerprint: String? = null,
    val benefitCategory: BenefitCategory = BenefitCategory.MANUAL_OR_OTHER,
    val associatedPromotionId: String? = null,
    val associatedPromotionTitle: String? = null,
    val correctsEntryId: String? = null,
    val notes: String = "",
) {
    val amount: EuroAmount
        get() = EuroAmount(amountCents, currency)
}

@Serializable
enum class DuplicateDetectionStatus {
    UNIQUE,
    FLAGGED_POTENTIAL_DUPLICATE,
    USER_CONFIRMED_DISTINCT_PURCHASE,
}

@Serializable
data class ArchivedReceiptRecord(
    val localReceiptId: String,
    val receiptReference: String?,
    val contentFingerprint: String,
    val transactionDateEpochMs: Long?,
    val archivedAtEpochMs: Long,
    val storeLabel: String?,
    val grossTotalCents: Long?,
    val extractedSavingsCents: Long?,
    val currency: String = EuroAmount.DEFAULT_CURRENCY,
    val associatedIdentityId: String?,
    val associatedIdentityFingerprint: String?,
    val duplicateStatus: DuplicateDetectionStatus = DuplicateDetectionStatus.UNIQUE,
    val duplicateOfLocalReceiptId: String? = null,
    val importedToLedger: Boolean = false,
    val verificationLevel: SavingsVerificationLevel,
    val redactedPayloadJson: String,
)

@Serializable
data class MonthlySavingsStat(
    val year: Int,
    val month: Int,
    val totalSavingsCents: Long,
    val tripCount: Int,
    val entryCount: Int,
)

@Serializable
data class YearlySavingsStat(
    val year: Int,
    val totalSavingsCents: Long,
    val tripCount: Int,
    val entryCount: Int,
)

@Serializable
data class TripSavingsSummary(
    val tripKey: String,
    val transactionDateEpochMs: Long?,
    val storeLabel: String?,
    val receiptReference: String?,
    val totalSavingsCents: Long,
    val itemCount: Int,
    val identityFingerprint: String?,
)

@Serializable
data class CategorySavingsStat(
    val category: BenefitCategory,
    val totalSavingsCents: Long,
    val entryCount: Int,
)

@Serializable
data class PromotionSavingsStat(
    val promotionKey: String,
    val promotionTitle: String,
    val category: BenefitCategory,
    val totalSavingsCents: Long,
    val entryCount: Int,
)

@Serializable
data class SourceSavingsStat(
    val verificationLevel: SavingsVerificationLevel,
    val totalSavingsCents: Long,
    val entryCount: Int,
)

@Serializable
data class LedgerSnapshotSummary(
    val lifetimeTotalCents: Long,
    val currency: String = EuroAmount.DEFAULT_CURRENCY,
    val activeEntriesCount: Int,
    val correctionEntriesCount: Int,
    val distinctTripsCount: Int,
    val flaggedDuplicateReceiptsCount: Int,
    val monthlyStats: List<MonthlySavingsStat>,
    val yearlyStats: List<YearlySavingsStat>,
    val categoryStats: List<CategorySavingsStat>,
    val recentTrips: List<TripSavingsSummary>,
    val promotionStats: List<PromotionSavingsStat> = emptyList(),
    val sourceStats: List<SourceSavingsStat> = emptyList(),
)

@Serializable
data class LedgerBackupImportResult(
    val schemaVersion: Int,
    val importedEntriesCount: Int,
    val skippedDuplicateEntriesCount: Int,
    val importedReceiptsCount: Int,
    val skippedDuplicateReceiptsCount: Int,
    val importedIdentitiesCount: Int,
    val skippedExistingIdentitiesCount: Int,
    val warnings: List<String> = emptyList(),
)

/**
 * Versioned portable JSON backup envelope for the user's personal Lifetime Savings Ledger.
 */
@Serializable
data class LedgerBackupEnvelope(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtEpochMs: Long,
    val applicationName: String = "Groschen",
    val entries: List<SavingsLedgerEntry>,
    val receipts: List<ArchivedReceiptRecord>,
    val identityHistory: List<IdentityHistoryRecord>,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}
