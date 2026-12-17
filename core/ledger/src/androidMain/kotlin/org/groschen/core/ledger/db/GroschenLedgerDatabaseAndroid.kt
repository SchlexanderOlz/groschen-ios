package org.groschen.core.ledger.db

import android.content.Context
import androidx.room.Room

/**
 * Opens (or creates) the ledger at the app's default database path with the system SQLite,
 * exactly like the Android-only version before the multiplatform port.
 */
fun GroschenLedgerDatabase.Companion.buildPersistent(context: Context): GroschenLedgerDatabase =
    Room.databaseBuilder(
        context.applicationContext,
        GroschenLedgerDatabase::class.java,
        GroschenLedgerDatabase.DB_NAME,
    ).build()
