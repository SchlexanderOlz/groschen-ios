package org.groschen.core.ledger

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.groschen.core.ledger.db.GroschenLedgerDatabase
import org.robolectric.RobolectricTestRunner

actual fun createInMemoryLedgerDatabase(): GroschenLedgerDatabase =
    Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext<Context>(),
        GroschenLedgerDatabase::class.java,
    ).allowMainThreadQueries().build()

actual typealias TestRunner = org.junit.runner.Runner

actual typealias RunWith = org.junit.runner.RunWith

actual typealias LedgerTestRunner = RobolectricTestRunner
