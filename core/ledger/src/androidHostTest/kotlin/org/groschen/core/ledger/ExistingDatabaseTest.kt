package org.groschen.core.ledger

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.groschen.core.ledger.db.GroschenLedgerDatabase
import org.groschen.core.ledger.db.buildPersistent
import org.groschen.core.model.IdentityArchiveStatus
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** `ledger-v1.db` was written by the Android app before the multiplatform port (commit 406b217). */
@RunWith(RobolectricTestRunner::class)
class ExistingDatabaseTest {

    @Test
    fun databaseFromBeforeThePortOpensWithAllRows() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val target = context.getDatabasePath(GroschenLedgerDatabase.DB_NAME)
        target.parentFile!!.mkdirs()
        javaClass.getResourceAsStream("/ledger-v1.db")!!.use { source -> target.outputStream().use { source.copyTo(it) } }

        val db = GroschenLedgerDatabase.buildPersistent(context)
        try {
            val repo = PersonalSavingsLedgerRepository(RoomLedgerStore(db))
            val summary = repo.snapshotSummary.first()
            assertEquals(1_220L, summary.lifetimeTotalCents)
            assertEquals(3, summary.activeEntriesCount)
            assertEquals("BON-ROOM-1", repo.receipts.first().single().receiptReference)
            assertEquals(
                mapOf("id-old" to IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET, "id-new" to IdentityArchiveStatus.ACTIVE),
                repo.enrichedIdentityHistory.first().associate { it.localIdentityId to it.status },
            )
        } finally {
            db.close()
        }
    }
}
