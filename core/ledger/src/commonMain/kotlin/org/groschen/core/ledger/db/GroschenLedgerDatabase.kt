package org.groschen.core.ledger.db

import androidx.room.ConstructedBy
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import kotlinx.coroutines.flow.Flow
import org.groschen.core.model.AccountMode
import org.groschen.core.model.ArchivedReceiptRecord
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.DuplicateDetectionStatus
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.SavingsEntryKind
import org.groschen.core.model.SavingsLedgerEntry
import org.groschen.core.model.SavingsVerificationLevel

@Entity(
    tableName = "savings_ledger_entries",
    indices = [
        Index(value = ["associatedIdentityId"]),
        Index(value = ["receiptReference"]),
        Index(value = ["correctsEntryId"]),
        Index(value = ["transactionDateEpochMs"]),
    ],
)
data class SavingsLedgerEntryEntity(
    @PrimaryKey val entryId: String,
    val amountCents: Long,
    val currency: String,
    val transactionDateEpochMs: Long?,
    val recordedAtEpochMs: Long,
    val entryKind: String,
    val verificationLevel: String,
    val sourceDescription: String,
    val associatedIdentityId: String?,
    val associatedIdentityFingerprint: String?,
    val shoppingTripId: String?,
    val storeLabel: String?,
    val receiptReference: String?,
    val receiptContentFingerprint: String?,
    val benefitCategory: String,
    val associatedPromotionId: String?,
    val associatedPromotionTitle: String?,
    val correctsEntryId: String?,
    val notes: String,
) {
    fun toDomain(): SavingsLedgerEntry = SavingsLedgerEntry(
        entryId = entryId,
        amountCents = amountCents,
        currency = currency,
        transactionDateEpochMs = transactionDateEpochMs,
        recordedAtEpochMs = recordedAtEpochMs,
        entryKind = runCatching { SavingsEntryKind.valueOf(entryKind) }.getOrDefault(SavingsEntryKind.SAVINGS_RECORD),
        verificationLevel = runCatching { SavingsVerificationLevel.valueOf(verificationLevel) }
            .getOrDefault(SavingsVerificationLevel.MANUALLY_ENTERED),
        sourceDescription = sourceDescription,
        associatedIdentityId = associatedIdentityId,
        associatedIdentityFingerprint = associatedIdentityFingerprint,
        shoppingTripId = shoppingTripId,
        storeLabel = storeLabel,
        receiptReference = receiptReference,
        receiptContentFingerprint = receiptContentFingerprint,
        benefitCategory = runCatching { BenefitCategory.valueOf(benefitCategory) }
            .getOrDefault(BenefitCategory.MANUAL_OR_OTHER),
        associatedPromotionId = associatedPromotionId,
        associatedPromotionTitle = associatedPromotionTitle,
        correctsEntryId = correctsEntryId,
        notes = notes,
    )

    companion object {
        fun fromDomain(entry: SavingsLedgerEntry): SavingsLedgerEntryEntity = SavingsLedgerEntryEntity(
            entryId = entry.entryId,
            amountCents = entry.amountCents,
            currency = entry.currency,
            transactionDateEpochMs = entry.transactionDateEpochMs,
            recordedAtEpochMs = entry.recordedAtEpochMs,
            entryKind = entry.entryKind.name,
            verificationLevel = entry.verificationLevel.name,
            sourceDescription = entry.sourceDescription,
            associatedIdentityId = entry.associatedIdentityId,
            associatedIdentityFingerprint = entry.associatedIdentityFingerprint,
            shoppingTripId = entry.shoppingTripId,
            storeLabel = entry.storeLabel,
            receiptReference = entry.receiptReference,
            receiptContentFingerprint = entry.receiptContentFingerprint,
            benefitCategory = entry.benefitCategory.name,
            associatedPromotionId = entry.associatedPromotionId,
            associatedPromotionTitle = entry.associatedPromotionTitle,
            correctsEntryId = entry.correctsEntryId,
            notes = entry.notes,
        )
    }
}

@Entity(
    tableName = "archived_receipts",
    indices = [
        Index(value = ["receiptReference"]),
        Index(value = ["contentFingerprint"]),
        Index(value = ["associatedIdentityId"]),
    ],
)
data class ArchivedReceiptEntity(
    @PrimaryKey val localReceiptId: String,
    val receiptReference: String?,
    val contentFingerprint: String,
    val transactionDateEpochMs: Long?,
    val archivedAtEpochMs: Long,
    val storeLabel: String?,
    val grossTotalCents: Long?,
    val extractedSavingsCents: Long?,
    val currency: String,
    val associatedIdentityId: String?,
    val associatedIdentityFingerprint: String?,
    val duplicateStatus: String,
    val duplicateOfLocalReceiptId: String?,
    val importedToLedger: Boolean,
    val verificationLevel: String,
    val redactedPayloadJson: String,
) {
    fun toDomain(): ArchivedReceiptRecord = ArchivedReceiptRecord(
        localReceiptId = localReceiptId,
        receiptReference = receiptReference,
        contentFingerprint = contentFingerprint,
        transactionDateEpochMs = transactionDateEpochMs,
        archivedAtEpochMs = archivedAtEpochMs,
        storeLabel = storeLabel,
        grossTotalCents = grossTotalCents,
        extractedSavingsCents = extractedSavingsCents,
        currency = currency,
        associatedIdentityId = associatedIdentityId,
        associatedIdentityFingerprint = associatedIdentityFingerprint,
        duplicateStatus = runCatching { DuplicateDetectionStatus.valueOf(duplicateStatus) }
            .getOrDefault(DuplicateDetectionStatus.UNIQUE),
        duplicateOfLocalReceiptId = duplicateOfLocalReceiptId,
        importedToLedger = importedToLedger,
        verificationLevel = runCatching { SavingsVerificationLevel.valueOf(verificationLevel) }
            .getOrDefault(SavingsVerificationLevel.RECEIPT_DERIVED),
        redactedPayloadJson = redactedPayloadJson,
    )

    companion object {
        fun fromDomain(record: ArchivedReceiptRecord): ArchivedReceiptEntity = ArchivedReceiptEntity(
            localReceiptId = record.localReceiptId,
            receiptReference = record.receiptReference,
            contentFingerprint = record.contentFingerprint,
            transactionDateEpochMs = record.transactionDateEpochMs,
            archivedAtEpochMs = record.archivedAtEpochMs,
            storeLabel = record.storeLabel,
            grossTotalCents = record.grossTotalCents,
            extractedSavingsCents = record.extractedSavingsCents,
            currency = record.currency,
            associatedIdentityId = record.associatedIdentityId,
            associatedIdentityFingerprint = record.associatedIdentityFingerprint,
            duplicateStatus = record.duplicateStatus.name,
            duplicateOfLocalReceiptId = record.duplicateOfLocalReceiptId,
            importedToLedger = record.importedToLedger,
            verificationLevel = record.verificationLevel.name,
            redactedPayloadJson = record.redactedPayloadJson,
        )
    }
}

@Entity(tableName = "identity_history")
data class IdentityHistoryEntity(
    @PrimaryKey val localIdentityId: String,
    val label: String,
    val accountMode: String,
    val cdcFingerprint: String,
    val auidFingerprint: String?,
    val createdAtEpochMs: Long,
    val lastActiveAtEpochMs: Long,
    val endedAtEpochMs: Long?,
    val status: String,
) {
    fun toDomain(importedReceiptCount: Int = 0, associatedSavingsCents: Long = 0L): IdentityHistoryRecord =
        IdentityHistoryRecord(
            localIdentityId = localIdentityId,
            label = label,
            accountMode = runCatching { AccountMode.valueOf(accountMode) }.getOrDefault(AccountMode.ANONYMOUS),
            cdcFingerprint = cdcFingerprint,
            auidFingerprint = auidFingerprint,
            createdAtEpochMs = createdAtEpochMs,
            lastActiveAtEpochMs = lastActiveAtEpochMs,
            endedAtEpochMs = endedAtEpochMs,
            status = runCatching { IdentityArchiveStatus.valueOf(status) }
                .getOrDefault(IdentityArchiveStatus.ACTIVE),
            importedReceiptCount = importedReceiptCount,
            associatedSavingsCents = associatedSavingsCents,
        )

    companion object {
        fun fromDomain(record: IdentityHistoryRecord): IdentityHistoryEntity = IdentityHistoryEntity(
            localIdentityId = record.localIdentityId,
            label = record.label,
            accountMode = record.accountMode.name,
            cdcFingerprint = record.cdcFingerprint,
            auidFingerprint = record.auidFingerprint,
            createdAtEpochMs = record.createdAtEpochMs,
            lastActiveAtEpochMs = record.lastActiveAtEpochMs,
            endedAtEpochMs = record.endedAtEpochMs,
            status = record.status.name,
        )
    }
}

@Dao
interface GroschenLedgerDao {
    @Query("SELECT * FROM savings_ledger_entries ORDER BY COALESCE(transactionDateEpochMs, recordedAtEpochMs) DESC, recordedAtEpochMs DESC")
    fun observeAllEntries(): Flow<List<SavingsLedgerEntryEntity>>

    @Query("SELECT * FROM savings_ledger_entries ORDER BY COALESCE(transactionDateEpochMs, recordedAtEpochMs) DESC, recordedAtEpochMs DESC")
    suspend fun getAllEntries(): List<SavingsLedgerEntryEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntryIgnoreDuplicateId(entity: SavingsLedgerEntryEntity): Long

    @Query("SELECT * FROM archived_receipts ORDER BY COALESCE(transactionDateEpochMs, archivedAtEpochMs) DESC")
    fun observeAllReceipts(): Flow<List<ArchivedReceiptEntity>>

    @Query("SELECT * FROM archived_receipts ORDER BY COALESCE(transactionDateEpochMs, archivedAtEpochMs) DESC")
    suspend fun getAllReceipts(): List<ArchivedReceiptEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReceipt(entity: ArchivedReceiptEntity)

    @Query("SELECT * FROM identity_history ORDER BY createdAtEpochMs DESC")
    fun observeIdentityHistory(): Flow<List<IdentityHistoryEntity>>

    @Query("SELECT * FROM identity_history ORDER BY createdAtEpochMs DESC")
    suspend fun getAllIdentityHistory(): List<IdentityHistoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertIdentityHistory(entity: IdentityHistoryEntity)

    @Query("UPDATE identity_history SET status = :status, lastActiveAtEpochMs = :lastActiveMs, endedAtEpochMs = :endedAtMs WHERE localIdentityId = :id")
    suspend fun updateIdentityHistoryStatus(id: String, status: String, lastActiveMs: Long, endedAtMs: Long?)

    @Query("DELETE FROM savings_ledger_entries")
    suspend fun deleteAllEntries()

    @Query("DELETE FROM archived_receipts")
    suspend fun deleteAllReceipts()

    @Query("DELETE FROM identity_history")
    suspend fun deleteAllIdentityHistory()
}

@Database(
    entities = [
        SavingsLedgerEntryEntity::class,
        ArchivedReceiptEntity::class,
        IdentityHistoryEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
@ConstructedBy(GroschenLedgerDatabaseConstructor::class)
abstract class GroschenLedgerDatabase : RoomDatabase() {
    abstract fun ledgerDao(): GroschenLedgerDao

    companion object {
        /** File name of the database on Android; must never change, existing installs rely on it. */
        const val DB_NAME = "groschen_personal_ledger.db"
    }
}

// The Room compiler generates the `actual` objects for every target.
@Suppress("KotlinNoActualForExpect")
expect object GroschenLedgerDatabaseConstructor : RoomDatabaseConstructor<GroschenLedgerDatabase> {
    override fun initialize(): GroschenLedgerDatabase
}
