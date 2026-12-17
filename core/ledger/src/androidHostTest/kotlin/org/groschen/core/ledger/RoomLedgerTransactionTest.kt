package org.groschen.core.ledger

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.groschen.core.ledger.db.GroschenLedgerDao
import org.groschen.core.ledger.db.GroschenLedgerDatabase
import org.groschen.core.ledger.db.SavingsLedgerEntryEntity
import org.groschen.core.model.AccountMode
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.SavingsLedgerEntry
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Delegates to the real DAO but throws on the n-th entry insert or on a receipt/identity wipe. */
private class FailingDao(
    private val real: GroschenLedgerDao,
    private val failOnEntryInsertNumber: Int = Int.MAX_VALUE,
    private val failOnDeleteReceipts: Boolean = false,
) : GroschenLedgerDao by real {
    private var entryInserts = 0

    override suspend fun insertEntryIgnoreDuplicateId(entity: SavingsLedgerEntryEntity): Long {
        entryInserts += 1
        if (entryInserts == failOnEntryInsertNumber) error("injected failure at entry insert $entryInserts")
        return real.insertEntryIgnoreDuplicateId(entity)
    }

    override suspend fun deleteAllReceipts() {
        if (failOnDeleteReceipts) error("injected failure while wiping receipts")
        real.deleteAllReceipts()
    }
}

private data class Snapshot(
    val entries: List<SavingsLedgerEntry>,
    val receipts: List<org.groschen.core.model.ArchivedReceiptRecord>,
    val identities: List<IdentityHistoryRecord>,
)

@RunWith(RobolectricTestRunner::class)
class RoomLedgerTransactionTest {

    private lateinit var db: GroschenLedgerDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, GroschenLedgerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun snapshot(store: LedgerPersistenceStore) =
        Snapshot(store.getAllEntries(), store.getAllReceipts(), store.getAllIdentityHistory())

    private fun identity(id: String, createdAt: Long) = IdentityHistoryRecord(
        localIdentityId = id,
        label = "Konto $id",
        accountMode = AccountMode.ANONYMOUS,
        cdcFingerprint = "ID-$id",
        auidFingerprint = null,
        createdAtEpochMs = createdAt,
        lastActiveAtEpochMs = createdAt,
        status = IdentityArchiveStatus.ACTIVE,
    )

    /** A backup with 2 identities, 3 receipts and 5 entries, produced by a separate in-memory ledger. */
    private suspend fun backupJson(tag: String): String {
        val source = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { 1_800_000_000_000L })
        source.upsertIdentityHistory(identity("$tag-i1", 1_000L))
        source.upsertIdentityHistory(identity("$tag-i2", 2_000L))
        repeat(3) { n ->
            source.archiveManualReceipt(
                receiptReference = "$tag-BON-$n",
                transactionDateEpochMs = 1_800_000_000_000L + n * 600_000L,
                storeLabel = "SPAR $tag",
                grossTotalCents = 1_000L + n,
                savingsCents = null,
                associatedIdentityId = "$tag-i1",
                associatedIdentityFingerprint = "ID-$tag-i1",
            )
        }
        repeat(5) { n ->
            source.recordManualSavings(
                amountCents = 100L + n,
                transactionDateEpochMs = 1_800_000_000_000L + n,
                associatedIdentityId = "$tag-i1",
            )
        }
        return source.exportBackupJson()
    }

    private suspend fun seedExisting(repo: PersonalSavingsLedgerRepository) {
        repo.upsertIdentityHistory(identity("old", 500L))
        repo.recordManualSavings(amountCents = 777L, transactionDateEpochMs = 1_700_000_000_000L, associatedIdentityId = "old")
        repo.archiveManualReceipt(
            receiptReference = "OLD-BON",
            transactionDateEpochMs = 1_700_000_000_000L,
            storeLabel = "SPAR Alt",
            grossTotalCents = 500L,
            savingsCents = null,
            associatedIdentityId = "old",
            associatedIdentityFingerprint = "ID-old",
        )
    }

    @Test
    fun failedBackupImportLeavesEntriesReceiptsAndIdentityHistoryUntouched() = runTest {
        val json = backupJson("fail")
        val store = RoomLedgerStore(FailingDao(db.ledgerDao(), failOnEntryInsertNumber = 3), db)
        val repo = PersonalSavingsLedgerRepository(store, clockEpochMs = { 1_800_000_000_000L })
        seedExisting(repo)
        val before = snapshot(store)

        assertFailsWith<IllegalStateException> { repo.importBackupJson(json) }

        assertEquals(before, snapshot(store))
        // The same data imports completely once the failure is gone.
        val healthy = PersonalSavingsLedgerRepository(RoomLedgerStore(db), clockEpochMs = { 1_800_000_000_000L })
        val result = healthy.importBackupJson(json)
        assertEquals(5, result.importedEntriesCount)
        assertEquals(3, result.importedReceiptsCount)
        assertEquals(2, result.importedIdentitiesCount)
    }

    @Test
    fun failedBackupImportNeverShowsPartialDataToObservingFlows() = runTest {
        val json = backupJson("flow")
        val store = RoomLedgerStore(FailingDao(db.ledgerDao(), failOnEntryInsertNumber = 4), db)
        val repo = PersonalSavingsLedgerRepository(store, clockEpochMs = { 1_800_000_000_000L })
        seedExisting(repo)

        withContext(Dispatchers.Default) {
            val entrySizes = mutableListOf<Int>()
            val receiptSizes = mutableListOf<Int>()
            val identitySizes = mutableListOf<Int>()
            val jobs = listOf(
                launch { store.observeEntries().collect { synchronized(entrySizes) { entrySizes += it.size } } },
                launch { store.observeReceipts().collect { synchronized(receiptSizes) { receiptSizes += it.size } } },
                launch { store.observeIdentityHistory().collect { synchronized(identitySizes) { identitySizes += it.size } } },
            )
            withTimeout(10_000) {
                while (synchronized(entrySizes) { entrySizes.isEmpty() } ||
                    synchronized(receiptSizes) { receiptSizes.isEmpty() } ||
                    synchronized(identitySizes) { identitySizes.isEmpty() }
                ) kotlinx.coroutines.yield()
            }
            assertFailsWith<IllegalStateException> { repo.importBackupJson(json) }
            // Give the invalidation tracker a chance to re-emit if anything had been committed.
            kotlinx.coroutines.delay(500)
            jobs.forEach { it.cancel() }
            assertEquals(setOf(1), synchronized(entrySizes) { entrySizes.toSet() })
            assertEquals(setOf(1), synchronized(receiptSizes) { receiptSizes.toSet() })
            assertEquals(setOf(1), synchronized(identitySizes) { identitySizes.toSet() })
        }
    }

    @Test
    fun successfulImportBecomesVisibleToObservingFlows() = runTest {
        val json = backupJson("ok")
        val store = RoomLedgerStore(db)
        val repo = PersonalSavingsLedgerRepository(store, clockEpochMs = { 1_800_000_000_000L })
        seedExisting(repo)

        withContext(Dispatchers.Default) {
            val observed = async { repo.entries.first { it.size == 6 } }
            val summary = async { repo.snapshotSummary.first { it.lifetimeTotalCents == 777L + 510L && it.activeEntriesCount == 6 } }
            val identities = async { repo.enrichedIdentityHistory.first { it.size == 3 } }
            val result = repo.importBackupJson(json)
            assertEquals(5, result.importedEntriesCount)
            withTimeout(10_000) {
                assertEquals(6, observed.await().size)
                assertEquals(6, summary.await().activeEntriesCount)
                assertEquals(3, identities.await().size)
            }
        }
    }

    @Test
    fun nestedRunInTransactionJoinsTheOuterTransaction() = runTest {
        val store = RoomLedgerStore(db)
        val repo = PersonalSavingsLedgerRepository(store, clockEpochMs = { 1_800_000_000_000L })
        val a = repo.recordManualSavings(amountCents = 1L, transactionDateEpochMs = 1L)

        val result = store.runInTransaction {
            store.runInTransaction {
                repo.recordManualSavings(amountCents = 2L, transactionDateEpochMs = 2L)
            }.also { repo.recordManualSavings(amountCents = 3L, transactionDateEpochMs = 3L) }
        }
        assertEquals(2L, result.amountCents)
        assertEquals(3, store.getAllEntries().size)
        assertTrue(store.getAllEntries().any { it.entryId == a.entryId })
    }

    @Test
    fun failureInsideNestedTransactionRollsBackTheWholeOuterTransaction() = runTest {
        val store = RoomLedgerStore(db)
        val repo = PersonalSavingsLedgerRepository(store, clockEpochMs = { 1_800_000_000_000L })
        repo.recordManualSavings(amountCents = 1L, transactionDateEpochMs = 1L)
        val before = snapshot(store)

        assertFailsWith<IllegalStateException> {
            store.runInTransaction {
                repo.recordManualSavings(amountCents = 2L, transactionDateEpochMs = 2L)
                store.runInTransaction {
                    repo.recordManualSavings(amountCents = 3L, transactionDateEpochMs = 3L)
                    error("inner failure")
                }
            }
        }
        assertEquals(before, snapshot(store))
    }

    @Test
    fun failedWipeKeepsEverything() = runTest {
        val store = RoomLedgerStore(FailingDao(db.ledgerDao(), failOnDeleteReceipts = true), db)
        val repo = PersonalSavingsLedgerRepository(store, clockEpochMs = { 1_800_000_000_000L })
        seedExisting(repo)
        val before = snapshot(store)

        assertFailsWith<IllegalStateException> {
            repo.deleteAllPersonalArchiveDataExplicitly(PersonalSavingsLedgerRepository.ARCHIVE_WIPE_CONFIRMATION_PHRASE)
        }
        assertEquals(before, snapshot(store))
    }

    @Test
    fun parallelImportsOfTheSameBackupNeitherLoseNorDuplicateRows() = runTest {
        val json = backupJson("par")
        val store = RoomLedgerStore(db)
        val repo = PersonalSavingsLedgerRepository(store, clockEpochMs = { 1_800_000_000_000L })
        seedExisting(repo)

        val results = withContext(Dispatchers.Default) {
            (1..4).map { async { repo.importBackupJson(json) } }.awaitAll()
        }

        assertEquals(5, results.sumOf { it.importedEntriesCount })
        assertEquals(3, results.sumOf { it.importedReceiptsCount })
        assertEquals(2, results.sumOf { it.importedIdentitiesCount })
        assertEquals(6, store.getAllEntries().size)
        assertEquals(4, store.getAllReceipts().size)
        assertEquals(3, store.getAllIdentityHistory().size)
        assertEquals(6, store.getAllEntries().map { it.entryId }.toSet().size)
    }

    @Test
    fun parallelImportsOfDifferentBackupsKeepAllRows() = runTest {
        val jsonA = backupJson("pa")
        val jsonB = backupJson("pb")
        val store = RoomLedgerStore(db)
        val repo = PersonalSavingsLedgerRepository(store, clockEpochMs = { 1_800_000_000_000L })

        withContext(Dispatchers.Default) {
            listOf(async { repo.importBackupJson(jsonA) }, async { repo.importBackupJson(jsonB) }).awaitAll()
        }

        assertEquals(10, store.getAllEntries().size)
        assertEquals(6, store.getAllReceipts().size)
        assertEquals(4, store.getAllIdentityHistory().size)
    }
}
