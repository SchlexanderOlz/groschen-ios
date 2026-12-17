package org.groschen.core.ledger

import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.groschen.core.ledger.db.ArchivedReceiptEntity
import org.groschen.core.ledger.db.GroschenLedgerDao
import org.groschen.core.ledger.db.GroschenLedgerDatabase
import org.groschen.core.ledger.db.IdentityHistoryEntity
import org.groschen.core.ledger.db.SavingsLedgerEntryEntity
import org.groschen.core.model.ArchivedReceiptRecord
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.DuplicateDetectionStatus
import org.groschen.core.model.EuroAmount
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.LedgerBackupEnvelope
import org.groschen.core.model.LedgerBackupImportResult
import org.groschen.core.model.LedgerSnapshotSummary
import org.groschen.core.model.SavingsEntryKind
import org.groschen.core.model.SavingsLedgerEntry
import org.groschen.core.model.SavingsVerificationLevel

data class IncomingReceiptCandidate(
    val receiptReference: String?,
    val transactionDateEpochMs: Long?,
    val storeLabel: String?,
    val grossTotalCents: Long?,
    val serverConfirmedSavingsCents: Long?,
    val associatedIdentityId: String?,
    val associatedIdentityFingerprint: String?,
    val redactedPayloadJson: String,
)

data class ReceiptIngestionReport(
    val archivedUniqueCount: Int,
    val flaggedDuplicateCount: Int,
    val autoImportedSavingsCount: Int,
    val awaitingManualReviewCount: Int,
)

/**
 * Storage abstraction so [PersonalSavingsLedgerRepository] works seamlessly against both
 * Room SQLite ([RoomLedgerStore]) on Android and fast in-memory JVM stores during unit testing.
 */
interface LedgerPersistenceStore {
    fun observeEntries(): Flow<List<SavingsLedgerEntry>>
    suspend fun getAllEntries(): List<SavingsLedgerEntry>
    suspend fun insertEntryIgnoreDuplicateId(entry: SavingsLedgerEntry): Boolean

    fun observeReceipts(): Flow<List<ArchivedReceiptRecord>>
    suspend fun getAllReceipts(): List<ArchivedReceiptRecord>
    suspend fun upsertReceipt(record: ArchivedReceiptRecord)

    fun observeIdentityHistory(): Flow<List<IdentityHistoryRecord>>
    suspend fun getAllIdentityHistory(): List<IdentityHistoryRecord>
    suspend fun upsertIdentityHistory(record: IdentityHistoryRecord)
    suspend fun updateIdentityStatus(
        localIdentityId: String,
        status: IdentityArchiveStatus,
        lastActiveAtEpochMs: Long,
        endedAtEpochMs: Long?,
    )

    suspend fun <T> runInTransaction(block: suspend () -> T): T

    suspend fun wipeAllPersonalArchiveData()
}

class RoomLedgerStore(
    private val dao: GroschenLedgerDao,
    private val database: GroschenLedgerDatabase? = null,
) : LedgerPersistenceStore {
    constructor(database: GroschenLedgerDatabase) : this(database.ledgerDao(), database)

    override fun observeEntries(): Flow<List<SavingsLedgerEntry>> =
        dao.observeAllEntries().map { list -> list.map { it.toDomain() } }

    override suspend fun getAllEntries(): List<SavingsLedgerEntry> =
        dao.getAllEntries().map { it.toDomain() }

    override suspend fun insertEntryIgnoreDuplicateId(entry: SavingsLedgerEntry): Boolean =
        dao.insertEntryIgnoreDuplicateId(SavingsLedgerEntryEntity.fromDomain(entry)) != -1L

    override fun observeReceipts(): Flow<List<ArchivedReceiptRecord>> =
        dao.observeAllReceipts().map { list -> list.map { it.toDomain() } }

    override suspend fun getAllReceipts(): List<ArchivedReceiptRecord> =
        dao.getAllReceipts().map { it.toDomain() }

    override suspend fun upsertReceipt(record: ArchivedReceiptRecord) {
        dao.upsertReceipt(ArchivedReceiptEntity.fromDomain(record))
    }

    override fun observeIdentityHistory(): Flow<List<IdentityHistoryRecord>> =
        dao.observeIdentityHistory().map { list -> list.map { it.toDomain() } }

    override suspend fun getAllIdentityHistory(): List<IdentityHistoryRecord> =
        dao.getAllIdentityHistory().map { it.toDomain() }

    override suspend fun upsertIdentityHistory(record: IdentityHistoryRecord) {
        dao.upsertIdentityHistory(IdentityHistoryEntity.fromDomain(record))
    }

    override suspend fun updateIdentityStatus(
        localIdentityId: String,
        status: IdentityArchiveStatus,
        lastActiveAtEpochMs: Long,
        endedAtEpochMs: Long?,
    ) {
        dao.updateIdentityHistoryStatus(localIdentityId, status.name, lastActiveAtEpochMs, endedAtEpochMs)
    }

    override suspend fun <T> runInTransaction(block: suspend () -> T): T =
        if (database != null) {
            database.useWriterConnection { transactor -> transactor.immediateTransaction { block() } }
        } else {
            block()
        }

    override suspend fun wipeAllPersonalArchiveData() {
        runInTransaction {
            dao.deleteAllEntries()
            dao.deleteAllReceipts()
            dao.deleteAllIdentityHistory()
        }
    }
}

class InMemoryLedgerStore : LedgerPersistenceStore {
    private val entriesFlow = MutableStateFlow<List<SavingsLedgerEntry>>(emptyList())
    private val receiptsFlow = MutableStateFlow<List<ArchivedReceiptRecord>>(emptyList())
    private val historyFlow = MutableStateFlow<List<IdentityHistoryRecord>>(emptyList())

    override fun observeEntries(): Flow<List<SavingsLedgerEntry>> = entriesFlow
    override suspend fun getAllEntries(): List<SavingsLedgerEntry> = entriesFlow.value

    override suspend fun insertEntryIgnoreDuplicateId(entry: SavingsLedgerEntry): Boolean {
        if (entriesFlow.value.any { it.entryId == entry.entryId }) return false
        entriesFlow.value = (listOf(entry) + entriesFlow.value)
        return true
    }

    override fun observeReceipts(): Flow<List<ArchivedReceiptRecord>> = receiptsFlow
    override suspend fun getAllReceipts(): List<ArchivedReceiptRecord> = receiptsFlow.value

    override suspend fun upsertReceipt(record: ArchivedReceiptRecord) {
        val filtered = receiptsFlow.value.filterNot { it.localReceiptId == record.localReceiptId }
        receiptsFlow.value = listOf(record) + filtered
    }

    override fun observeIdentityHistory(): Flow<List<IdentityHistoryRecord>> = historyFlow
    override suspend fun getAllIdentityHistory(): List<IdentityHistoryRecord> = historyFlow.value

    override suspend fun upsertIdentityHistory(record: IdentityHistoryRecord) {
        val filtered = historyFlow.value.filterNot { it.localIdentityId == record.localIdentityId }
        historyFlow.value = (listOf(record) + filtered).sortedByDescending { it.createdAtEpochMs }
    }

    override suspend fun updateIdentityStatus(
        localIdentityId: String,
        status: IdentityArchiveStatus,
        lastActiveAtEpochMs: Long,
        endedAtEpochMs: Long?,
    ) {
        historyFlow.value = historyFlow.value.map {
            if (it.localIdentityId == localIdentityId) {
                it.copy(status = status, lastActiveAtEpochMs = lastActiveAtEpochMs, endedAtEpochMs = endedAtEpochMs)
            } else {
                it
            }
        }
    }

    override suspend fun <T> runInTransaction(block: suspend () -> T): T {
        val entriesSnap = entriesFlow.value
        val receiptsSnap = receiptsFlow.value
        val historySnap = historyFlow.value
        return try {
            block()
        } catch (t: Throwable) {
            entriesFlow.value = entriesSnap
            receiptsFlow.value = receiptsSnap
            historyFlow.value = historySnap
            throw t
        }
    }

    override suspend fun wipeAllPersonalArchiveData() {
        entriesFlow.value = emptyList()
        receiptsFlow.value = emptyList()
        historyFlow.value = emptyList()
    }
}

/**
 * Highest-priority independent component of Groschen: the user's continuous Lifetime Savings Ledger.
 *
 * Completely independent of `:spar-integration` and survives logouts, credential resets,
 * account switches, and offline operation.
 */
@OptIn(ExperimentalUuidApi::class)
class PersonalSavingsLedgerRepository(
    private val store: LedgerPersistenceStore,
    private val clockEpochMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val backupJson = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val entries: Flow<List<SavingsLedgerEntry>> = store.observeEntries()
    val receipts: Flow<List<ArchivedReceiptRecord>> = store.observeReceipts()

    val snapshotSummary: Flow<LedgerSnapshotSummary> =
        combine(store.observeEntries(), store.observeReceipts()) { allEntries, allReceipts ->
            LedgerAnalyticsEngine.summarize(allEntries, allReceipts)
        }

    val enrichedIdentityHistory: Flow<List<IdentityHistoryRecord>> =
        combine(
            store.observeIdentityHistory(),
            store.observeEntries(),
            store.observeReceipts(),
        ) { history, allEntries, allReceipts ->
            LedgerAnalyticsEngine.enrichIdentityHistory(history, allEntries, allReceipts)
        }

    suspend fun recordManualSavings(
        amountCents: Long,
        currency: String = EuroAmount.DEFAULT_CURRENCY,
        transactionDateEpochMs: Long? = clockEpochMs(),
        benefitCategory: BenefitCategory = BenefitCategory.MANUAL_OR_OTHER,
        storeLabel: String? = null,
        shoppingTripId: String? = null,
        receiptReference: String? = null,
        associatedPromotionId: String? = null,
        associatedPromotionTitle: String? = null,
        associatedIdentityId: String? = null,
        associatedIdentityFingerprint: String? = null,
        notes: String = "",
    ): SavingsLedgerEntry {
        require(amountCents > 0L) { "Savings amount must be greater than zero cents (use corrections for adjustments)." }
        val nowMs = clockEpochMs()
        val entry = SavingsLedgerEntry(
            entryId = Uuid.random().toString(),
            amountCents = amountCents,
            currency = currency,
            transactionDateEpochMs = transactionDateEpochMs,
            recordedAtEpochMs = nowMs,
            entryKind = SavingsEntryKind.SAVINGS_RECORD,
            verificationLevel = SavingsVerificationLevel.MANUALLY_ENTERED,
            sourceDescription = "Manueller Eintrag",
            associatedIdentityId = associatedIdentityId,
            associatedIdentityFingerprint = associatedIdentityFingerprint,
            shoppingTripId = shoppingTripId?.takeIf { it.isNotBlank() }
                ?: receiptReference?.takeIf { it.isNotBlank() }?.let { "bon:$it" }
                ?: "trip:${Uuid.random()}",
            storeLabel = storeLabel?.trim()?.takeIf { it.isNotEmpty() },
            receiptReference = receiptReference?.trim()?.takeIf { it.isNotEmpty() },
            benefitCategory = benefitCategory,
            associatedPromotionId = associatedPromotionId?.trim()?.takeIf { it.isNotEmpty() },
            associatedPromotionTitle = associatedPromotionTitle?.trim()?.takeIf { it.isNotEmpty() },
            notes = notes.trim(),
        )
        store.insertEntryIgnoreDuplicateId(entry)
        return entry
    }

    /**
     * Appends an immutable [SavingsEntryKind.TRACEABLE_CORRECTION] delta referencing [targetEntryId]
     * so historical records are never silently overwritten while totals update accurately.
     */
    suspend fun recordTraceableCorrection(
        targetEntryId: String,
        newEffectiveAmountCents: Long,
        reasonNotes: String,
    ): SavingsLedgerEntry {
        require(newEffectiveAmountCents >= 0L) { "Corrected effective savings amount cannot be negative." }
        require(reasonNotes.isNotBlank()) { "Please provide a brief reason so the correction remains traceable." }

        val allEntries = store.getAllEntries()
        val baseEntry = allEntries.firstOrNull {
            it.entryId == targetEntryId && it.entryKind == SavingsEntryKind.SAVINGS_RECORD
        } ?: throw IllegalArgumentException("Ziel-Eintrag '$targetEntryId' nicht gefunden.")

        val currentEffective = LedgerAnalyticsEngine.effectiveAmountCentsForEntry(targetEntryId, allEntries)
        val deltaCents = newEffectiveAmountCents - currentEffective
        require(deltaCents != 0L) { "Neuer Betrag entspricht bereits dem aktuellen effektiven Wert." }

        val correction = SavingsLedgerEntry(
            entryId = Uuid.random().toString(),
            amountCents = deltaCents,
            currency = baseEntry.currency,
            transactionDateEpochMs = baseEntry.transactionDateEpochMs,
            recordedAtEpochMs = clockEpochMs(),
            entryKind = SavingsEntryKind.TRACEABLE_CORRECTION,
            verificationLevel = SavingsVerificationLevel.MANUALLY_ENTERED,
            sourceDescription = "Nachvollziehbare Korrektur zu ${baseEntry.entryId.take(8)}",
            associatedIdentityId = baseEntry.associatedIdentityId,
            associatedIdentityFingerprint = baseEntry.associatedIdentityFingerprint,
            shoppingTripId = baseEntry.shoppingTripId,
            storeLabel = baseEntry.storeLabel,
            receiptReference = baseEntry.receiptReference,
            receiptContentFingerprint = baseEntry.receiptContentFingerprint,
            benefitCategory = baseEntry.benefitCategory,
            associatedPromotionId = baseEntry.associatedPromotionId,
            associatedPromotionTitle = baseEntry.associatedPromotionTitle,
            correctsEntryId = baseEntry.entryId,
            notes = reasonNotes.trim(),
        )
        store.insertEntryIgnoreDuplicateId(correction)
        return correction
    }

    /**
     * Records an API-confirmed savings entry with explicit [SavingsVerificationLevel.SERVER_CONFIRMED]
     * provenance. Optional [deterministicEntryId] enables idempotent ingestion without double-counting.
     */
    suspend fun recordServerConfirmedSavings(
        amountCents: Long,
        currency: String = EuroAmount.DEFAULT_CURRENCY,
        transactionDateEpochMs: Long? = clockEpochMs(),
        benefitCategory: BenefitCategory,
        sourceDescription: String,
        storeLabel: String? = null,
        shoppingTripId: String? = null,
        receiptReference: String? = null,
        associatedPromotionId: String? = null,
        associatedPromotionTitle: String? = null,
        associatedIdentityId: String? = null,
        associatedIdentityFingerprint: String? = null,
        notes: String = "",
        deterministicEntryId: String? = null,
    ): SavingsLedgerEntry? {
        require(amountCents > 0L) { "Server-confirmed savings amount must be greater than zero cents." }
        val entry = SavingsLedgerEntry(
            entryId = deterministicEntryId?.takeIf { it.isNotBlank() } ?: Uuid.random().toString(),
            amountCents = amountCents,
            currency = currency.uppercase(),
            transactionDateEpochMs = transactionDateEpochMs,
            recordedAtEpochMs = clockEpochMs(),
            entryKind = SavingsEntryKind.SAVINGS_RECORD,
            verificationLevel = SavingsVerificationLevel.SERVER_CONFIRMED,
            sourceDescription = sourceDescription.trim().ifEmpty { "API-bestätigte Ersparnis" },
            associatedIdentityId = associatedIdentityId,
            associatedIdentityFingerprint = associatedIdentityFingerprint,
            shoppingTripId = shoppingTripId?.takeIf { it.isNotBlank() }
                ?: receiptReference?.takeIf { it.isNotBlank() }?.let { "bon:$it" }
                ?: "trip:${Uuid.random()}",
            storeLabel = storeLabel?.trim()?.takeIf { it.isNotEmpty() },
            receiptReference = receiptReference?.trim()?.takeIf { it.isNotEmpty() },
            benefitCategory = benefitCategory,
            associatedPromotionId = associatedPromotionId?.trim()?.takeIf { it.isNotEmpty() },
            associatedPromotionTitle = associatedPromotionTitle?.trim()?.takeIf { it.isNotEmpty() },
            notes = notes.trim(),
        )
        val inserted = store.insertEntryIgnoreDuplicateId(entry)
        return if (inserted) entry else null
    }

    /**
     * Records a full traceable reversal bringing the effective savings of [targetEntryId] to 0 cents
     * while preserving the original entry in the historical audit trail.
     */
    suspend fun recordReversal(
        targetEntryId: String,
        reasonNotes: String,
    ): SavingsLedgerEntry = recordTraceableCorrection(
        targetEntryId = targetEntryId,
        newEffectiveAmountCents = 0L,
        reasonNotes = "Storno: ${reasonNotes.trim()}",
    )

    /**
     * Records savings manually verified by the user for an already-archived receipt whose server
     * payload did not expose an explicit savings amount. Idempotently prevents double-importing.
     */
    suspend fun importSavingsFromArchivedReceipt(
        localReceiptId: String,
        confirmedSavingsCents: Long,
        benefitCategory: BenefitCategory = BenefitCategory.MANUAL_OR_OTHER,
        associatedPromotionTitle: String? = null,
        notes: String = "",
    ): SavingsLedgerEntry {
        require(confirmedSavingsCents > 0L) { "Ersparnisbetrag muss größer als 0 Cent sein." }
        return store.runInTransaction {
            val receipt = store.getAllReceipts().firstOrNull { it.localReceiptId == localReceiptId }
                ?: throw IllegalArgumentException("Kassenbon '$localReceiptId' nicht gefunden.")
            require(!receipt.importedToLedger) {
                "Für diesen Kassenbon wurde bereits ein Ersparniseintrag importiert (nutzen Sie Korrekturen für Änderungen)."
            }
            val updated = receipt.copy(
                extractedSavingsCents = confirmedSavingsCents,
                importedToLedger = true,
            )
            store.upsertReceipt(updated)
            val entry = SavingsLedgerEntry(
                entryId = Uuid.random().toString(),
                amountCents = confirmedSavingsCents,
                currency = receipt.currency,
                transactionDateEpochMs = receipt.transactionDateEpochMs,
                recordedAtEpochMs = clockEpochMs(),
                entryKind = SavingsEntryKind.SAVINGS_RECORD,
                verificationLevel = SavingsVerificationLevel.RECEIPT_DERIVED,
                sourceDescription = "Kassenbon-Import${receipt.receiptReference?.let { " #$it" }.orEmpty()}",
                associatedIdentityId = receipt.associatedIdentityId,
                associatedIdentityFingerprint = receipt.associatedIdentityFingerprint,
                shoppingTripId = receipt.receiptReference?.let { "bon:$it" } ?: "receipt:${receipt.localReceiptId}",
                storeLabel = receipt.storeLabel,
                receiptReference = receipt.receiptReference,
                receiptContentFingerprint = receipt.contentFingerprint,
                benefitCategory = benefitCategory,
                associatedPromotionTitle = associatedPromotionTitle?.trim()?.takeIf { it.isNotEmpty() },
                notes = notes.trim(),
            )
            store.insertEntryIgnoreDuplicateId(entry)
            entry
        }
    }

    /**
     * Ingests receipts from the verified read-only `GET users/{cdcId}/receiptsanddeposits` endpoint
     * (or manual receipt archive).
     *
     * Rules:
     * 1. Potential duplicates are archived with [DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE]
     *    (never auto-deleted, never double-counted in the ledger).
     * 2. Unique receipts are auto-imported into the savings ledger ONLY when
     *    [IncomingReceiptCandidate.serverConfirmedSavingsCents] is explicitly present and > 0.
     *    Never invents savings amounts when discount fields are absent or ambiguous.
     */
    suspend fun ingestReceipts(candidates: List<IncomingReceiptCandidate>): ReceiptIngestionReport {
        if (candidates.isEmpty()) {
            return ReceiptIngestionReport(0, 0, 0, 0)
        }
        val existingReceipts = store.getAllReceipts().toMutableList()
        var uniqueCount = 0
        var duplicateCount = 0
        var autoImportedCount = 0
        var awaitingReviewCount = 0
        val nowMs = clockEpochMs()

        for (c in candidates) {
            val fingerprint = LedgerAnalyticsEngine.computeReceiptFingerprint(
                receiptReference = c.receiptReference,
                transactionDateEpochMs = c.transactionDateEpochMs,
                storeLabel = c.storeLabel,
                grossTotalCents = c.grossTotalCents,
                extractedSavingsCents = c.serverConfirmedSavingsCents,
            )

            val matchedDuplicate = LedgerAnalyticsEngine.findPotentialDuplicate(
                candidateRef = c.receiptReference,
                candidateFingerprint = fingerprint,
                candidateDateEpochMs = c.transactionDateEpochMs,
                candidateStore = c.storeLabel,
                candidateGrossCents = c.grossTotalCents,
                candidateSavingsCents = c.serverConfirmedSavingsCents,
                existingReceipts = existingReceipts,
            )

            // Skip exact idempotent re-fetch of the exact same receiptReference + fingerprint already archived
            if (matchedDuplicate != null &&
                !c.receiptReference.isNullOrBlank() &&
                matchedDuplicate.receiptReference == c.receiptReference &&
                matchedDuplicate.contentFingerprint == fingerprint
            ) {
                continue
            }

            val isDuplicate = matchedDuplicate != null
            val shouldAutoImport = !isDuplicate &&
                c.serverConfirmedSavingsCents != null &&
                c.serverConfirmedSavingsCents > 0L

            val localId = Uuid.random().toString()
            val archived = ArchivedReceiptRecord(
                localReceiptId = localId,
                receiptReference = c.receiptReference,
                contentFingerprint = fingerprint,
                transactionDateEpochMs = c.transactionDateEpochMs,
                archivedAtEpochMs = nowMs,
                storeLabel = c.storeLabel,
                grossTotalCents = c.grossTotalCents,
                extractedSavingsCents = c.serverConfirmedSavingsCents,
                associatedIdentityId = c.associatedIdentityId,
                associatedIdentityFingerprint = c.associatedIdentityFingerprint,
                duplicateStatus = if (isDuplicate) {
                    DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE
                } else {
                    DuplicateDetectionStatus.UNIQUE
                },
                duplicateOfLocalReceiptId = matchedDuplicate?.localReceiptId,
                importedToLedger = shouldAutoImport,
                verificationLevel = SavingsVerificationLevel.RECEIPT_DERIVED,
                redactedPayloadJson = c.redactedPayloadJson,
            )
            store.upsertReceipt(archived)
            existingReceipts += archived

            if (isDuplicate) {
                duplicateCount += 1
            } else {
                uniqueCount += 1
                if (shouldAutoImport) {
                    val ledgerEntry = SavingsLedgerEntry(
                        entryId = Uuid.random().toString(),
                        amountCents = c.serverConfirmedSavingsCents!!,
                        transactionDateEpochMs = c.transactionDateEpochMs,
                        recordedAtEpochMs = nowMs,
                        entryKind = SavingsEntryKind.SAVINGS_RECORD,
                        verificationLevel = SavingsVerificationLevel.RECEIPT_DERIVED,
                        sourceDescription = "Digitaler Kassenbon${c.receiptReference?.let { " #$it" }.orEmpty()}",
                        associatedIdentityId = c.associatedIdentityId,
                        associatedIdentityFingerprint = c.associatedIdentityFingerprint,
                        shoppingTripId = c.receiptReference?.let { "bon:$it" } ?: "receipt:$localId",
                        storeLabel = c.storeLabel,
                        receiptReference = c.receiptReference,
                        receiptContentFingerprint = fingerprint,
                        benefitCategory = BenefitCategory.MANUAL_OR_OTHER,
                    )
                    store.insertEntryIgnoreDuplicateId(ledgerEntry)
                    autoImportedCount += 1
                } else {
                    awaitingReviewCount += 1
                }
            }
        }

        return ReceiptIngestionReport(
            archivedUniqueCount = uniqueCount,
            flaggedDuplicateCount = duplicateCount,
            autoImportedSavingsCount = autoImportedCount,
            awaitingManualReviewCount = awaitingReviewCount,
        )
    }

    /**
     * Allows the user to explicitly confirm that a receipt flagged as a potential duplicate
     * was genuinely a separate purchase, importing its savings without deleting anything.
     */
    suspend fun confirmFlaggedReceiptAsDistinctPurchase(
        localReceiptId: String,
        confirmedSavingsCentsOverride: Long? = null,
    ): SavingsLedgerEntry? {
        val receipt = store.getAllReceipts().firstOrNull { it.localReceiptId == localReceiptId }
            ?: throw IllegalArgumentException("Kassenbon '$localReceiptId' nicht gefunden.")

        val savingsCents = confirmedSavingsCentsOverride ?: receipt.extractedSavingsCents
        val updatedReceipt = receipt.copy(
            duplicateStatus = DuplicateDetectionStatus.USER_CONFIRMED_DISTINCT_PURCHASE,
            extractedSavingsCents = savingsCents,
            importedToLedger = receipt.importedToLedger || (savingsCents != null && savingsCents > 0L),
        )
        store.upsertReceipt(updatedReceipt)

        if (!receipt.importedToLedger && savingsCents != null && savingsCents > 0L) {
            val entry = SavingsLedgerEntry(
                entryId = Uuid.random().toString(),
                amountCents = savingsCents,
                currency = receipt.currency,
                transactionDateEpochMs = receipt.transactionDateEpochMs,
                recordedAtEpochMs = clockEpochMs(),
                entryKind = SavingsEntryKind.SAVINGS_RECORD,
                verificationLevel = if (confirmedSavingsCentsOverride != null) {
                    SavingsVerificationLevel.MANUALLY_ENTERED
                } else {
                    SavingsVerificationLevel.RECEIPT_DERIVED
                },
                sourceDescription = "Bestätigter Einzelkauf (Kassenbon)",
                associatedIdentityId = receipt.associatedIdentityId,
                associatedIdentityFingerprint = receipt.associatedIdentityFingerprint,
                shoppingTripId = "receipt:${receipt.localReceiptId}",
                storeLabel = receipt.storeLabel,
                receiptReference = receipt.receiptReference,
                receiptContentFingerprint = receipt.contentFingerprint,
            )
            store.insertEntryIgnoreDuplicateId(entry)
            return entry
        }
        return null
    }

    /**
     * Archives a user-entered paper or digital receipt locally (using the exact same duplicate
     * detection pipeline as API-fetched receipts).
     */
    suspend fun archiveManualReceipt(
        receiptReference: String?,
        transactionDateEpochMs: Long?,
        storeLabel: String?,
        grossTotalCents: Long?,
        savingsCents: Long?,
        associatedIdentityId: String?,
        associatedIdentityFingerprint: String?,
        notes: String = "",
    ): ReceiptIngestionReport {
        val escapedNotes = notes.replace("\\", "\\\\").replace("\"", "\\\"")
        val candidate = IncomingReceiptCandidate(
            receiptReference = receiptReference?.trim()?.takeIf { it.isNotEmpty() },
            transactionDateEpochMs = transactionDateEpochMs ?: clockEpochMs(),
            storeLabel = storeLabel?.trim()?.takeIf { it.isNotEmpty() },
            grossTotalCents = grossTotalCents,
            serverConfirmedSavingsCents = savingsCents?.takeIf { it > 0L },
            associatedIdentityId = associatedIdentityId,
            associatedIdentityFingerprint = associatedIdentityFingerprint,
            redactedPayloadJson = """{"source":"manual_receipt","notes":"$escapedNotes"}""",
        )
        return ingestReceipts(listOf(candidate))
    }

    suspend fun upsertIdentityHistory(record: IdentityHistoryRecord) {
        store.upsertIdentityHistory(record)
    }

    suspend fun updateIdentityStatus(
        localIdentityId: String,
        status: IdentityArchiveStatus,
        lastActiveAtEpochMs: Long,
        endedAtEpochMs: Long?,
    ) {
        store.updateIdentityStatus(localIdentityId, status, lastActiveAtEpochMs, endedAtEpochMs)
    }

    suspend fun exportBackupJson(): String {
        val entries = store.getAllEntries()
        val receipts = store.getAllReceipts()
        val history = LedgerAnalyticsEngine.enrichIdentityHistory(
            store.getAllIdentityHistory(),
            entries,
            receipts,
        )
        val envelope = LedgerBackupEnvelope(
            exportedAtEpochMs = clockEpochMs(),
            entries = entries,
            receipts = receipts,
            identityHistory = history,
        )
        return backupJson.encodeToString(envelope)
    }

    /**
     * Atomically validates and merges a [LedgerBackupEnvelope] JSON backup without duplicating
     * existing entries, overwriting historical records, or partially applying corrupt backups.
     */
    suspend fun importBackupJson(rawJson: String): LedgerBackupImportResult {
        require(rawJson.isNotBlank()) { "Backup-JSON darf nicht leer sein." }
        val envelope = try {
            backupJson.decodeFromString<LedgerBackupEnvelope>(rawJson)
        } catch (exc: Exception) {
            throw IllegalArgumentException("Ungültiges Groschen-Backup-Format: ${exc.message}", exc)
        }
        require(envelope.schemaVersion in 1..LedgerBackupEnvelope.CURRENT_SCHEMA_VERSION) {
            "Nicht unterstützte Backup-Schema-Version ${envelope.schemaVersion} (erwartet 1..${LedgerBackupEnvelope.CURRENT_SCHEMA_VERSION})."
        }
        val warnings = mutableListOf<String>()
        for (entry in envelope.entries) {
            require(entry.entryId.isNotBlank()) { "Backup enthält einen Eintrag ohne entryId." }
            require(entry.currency.isNotBlank()) { "Backup enthält einen Eintrag ohne Währung (${entry.entryId})." }
        }
        for (rec in envelope.receipts) {
            require(rec.localReceiptId.isNotBlank()) { "Backup enthält einen Kassenbon ohne localReceiptId." }
            require(rec.contentFingerprint.isNotBlank()) { "Backup enthält einen Kassenbon ohne Fingerabdruck (${rec.localReceiptId})." }
        }

        return store.runInTransaction {
            val existingHistById = store.getAllIdentityHistory().associateBy { it.localIdentityId }
            var importedIdentities = 0
            var skippedIdentities = 0
            for (hist in envelope.identityHistory) {
                if (hist.localIdentityId.isBlank()) {
                    warnings += "Identitätseintrag ohne ID übersprungen."
                    continue
                }
                if (hist.localIdentityId in existingHistById) {
                    skippedIdentities += 1
                } else {
                    store.upsertIdentityHistory(hist)
                    importedIdentities += 1
                }
            }

            val existingReceipts = store.getAllReceipts()
            val existingReceiptsById = existingReceipts.associateBy { it.localReceiptId }
            val existingReceiptsByRef = existingReceipts
                .mapNotNull { rec -> rec.receiptReference?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()?.let { it to rec } }
                .toMap()
            var importedReceipts = 0
            var skippedReceipts = 0
            for (rec in envelope.receipts) {
                val refKey = rec.receiptReference?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
                val duplicateById = rec.localReceiptId in existingReceiptsById
                val duplicateByRef = refKey != null && refKey in existingReceiptsByRef
                if (duplicateById || duplicateByRef) {
                    skippedReceipts += 1
                    if (!duplicateById && duplicateByRef) {
                        warnings += "Kassenbon #${rec.receiptReference} bereits im Archiv vorhanden (übersprungen)."
                    }
                } else {
                    store.upsertReceipt(rec)
                    importedReceipts += 1
                }
            }

            var importedEntries = 0
            var skippedEntries = 0
            for (entry in envelope.entries) {
                if (store.insertEntryIgnoreDuplicateId(entry)) {
                    importedEntries += 1
                } else {
                    skippedEntries += 1
                }
            }

            LedgerBackupImportResult(
                schemaVersion = envelope.schemaVersion,
                importedEntriesCount = importedEntries,
                skippedDuplicateEntriesCount = skippedEntries,
                importedReceiptsCount = importedReceipts,
                skippedDuplicateReceiptsCount = skippedReceipts,
                importedIdentitiesCount = importedIdentities,
                skippedExistingIdentitiesCount = skippedIdentities,
                warnings = warnings,
            )
        }
    }

    suspend fun deleteAllPersonalArchiveDataExplicitly(confirmationPhrase: String) {
        require(confirmationPhrase == ARCHIVE_WIPE_CONFIRMATION_PHRASE) {
            "Personal archive deletion requires exact confirmation phrase '$ARCHIVE_WIPE_CONFIRMATION_PHRASE'."
        }
        store.wipeAllPersonalArchiveData()
    }

    companion object {
        const val ARCHIVE_WIPE_CONFIRMATION_PHRASE = "ARCHIV-LOESCHEN"
    }
}
