package org.groschen.core.ledger

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import org.groschen.core.ledger.db.GroschenLedgerDatabase

actual fun createInMemoryLedgerDatabase(): GroschenLedgerDatabase =
    Room.inMemoryDatabaseBuilder<GroschenLedgerDatabase>()
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()

actual abstract class TestRunner

actual open class LedgerTestRunner : TestRunner()
