package org.groschen.core.ledger.db

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/**
 * Opens (or creates) the ledger at [absolutePath] with the bundled SQLite driver.
 * The caller decides the directory.
 */
fun GroschenLedgerDatabase.Companion.buildPersistent(absolutePath: String): GroschenLedgerDatabase =
    Room.databaseBuilder<GroschenLedgerDatabase>(name = absolutePath)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
