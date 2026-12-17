package org.groschen.spar

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** A counter that may be incremented from several threads (a stand-in for `java.util.concurrent.atomic.AtomicInteger`). */
class AtomicCounter {
    private val lock = SynchronizedObject()
    private var value = 0

    fun incrementAndGet(): Int = synchronized(lock) { ++value }

    fun get(): Int = synchronized(lock) { value }
}
