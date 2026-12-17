package org.groschen.core.ledger

import kotlin.reflect.KClass
import org.groschen.core.ledger.db.GroschenLedgerDatabase

/** A fresh, empty, in-memory ledger database for one test. */
expect fun createInMemoryLedgerDatabase(): GroschenLedgerDatabase

// Lets common tests ask for a JUnit runner on Android (Robolectric) and nothing on iOS.
expect abstract class TestRunner

@OptIn(ExperimentalMultiplatform::class)
@OptionalExpectation
expect annotation class RunWith(val value: KClass<out TestRunner>)

expect open class LedgerTestRunner : TestRunner
