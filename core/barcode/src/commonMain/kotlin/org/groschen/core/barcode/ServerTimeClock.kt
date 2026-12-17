package org.groschen.core.barcode

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.abs
import kotlin.time.Clock

/**
 * Thread-safe SPAR server clock synchronizer matching verified HTTP `Date` header logic
 * (`lb6.smali` + `ServerTimeManager` `j68.java` with 5,000 ms deadband).
 *
 * Falls back cleanly to the local device clock when offline.
 */
@OptIn(ExperimentalAtomicApi::class)
class ServerTimeClock(
    private val localClockEpochMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val deadbandMillis: Long = DEFAULT_DEADBAND_MS,
) {
    private val skewMs = AtomicLong(0L)
    private val synced = AtomicBoolean(false)

    val currentSkewMillis: Long
        get() = skewMs.load()

    val isSyncedWithServer: Boolean
        get() = synced.load()

    fun nowEpochMillis(): Long = localClockEpochMs() + skewMs.load()

    fun nowEpochSeconds(): Long = nowEpochMillis() / 1_000L

    fun syncFromHttpDateHeader(dateHeader: String?) {
        val raw = dateHeader?.trim().orEmpty()
        if (raw.isEmpty()) return
        // Malformed Date headers are ignored without disrupting the existing clock state.
        val serverEpochMs = HttpDate.parseRfc1123OrNull(raw) ?: return
        val localMs = localClockEpochMs()
        val rawSkew = serverEpochMs - localMs
        val effectiveSkew = if (abs(rawSkew) <= deadbandMillis) 0L else rawSkew
        skewMs.store(effectiveSkew)
        synced.store(true)
    }

    fun resetSync() {
        skewMs.store(0L)
        synced.store(false)
    }

    companion object {
        const val DEFAULT_DEADBAND_MS = 5_000L
    }
}
