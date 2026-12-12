package org.groschen.core.barcode

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Thread-safe SPAR server clock synchronizer matching verified HTTP `Date` header logic
 * (`lb6.smali` + `ServerTimeManager` `j68.java` with 5,000 ms deadband).
 *
 * Falls back cleanly to the local device clock when offline.
 */
class ServerTimeClock(
    private val localClockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val deadbandMillis: Long = DEFAULT_DEADBAND_MS,
) {
    private val skewMs = AtomicLong(0L)
    private val synced = AtomicBoolean(false)

    val currentSkewMillis: Long
        get() = skewMs.get()

    val isSyncedWithServer: Boolean
        get() = synced.get()

    fun nowEpochMillis(): Long = localClockEpochMs() + skewMs.get()

    fun nowEpochSeconds(): Long = nowEpochMillis() / 1_000L

    fun syncFromHttpDateHeader(dateHeader: String?) {
        val raw = dateHeader?.trim().orEmpty()
        if (raw.isEmpty()) return
        try {
            val serverInstant = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
            val localMs = localClockEpochMs()
            val rawSkew = serverInstant.toEpochMilli() - localMs
            val effectiveSkew = if (abs(rawSkew) <= deadbandMillis) 0L else rawSkew
            skewMs.set(effectiveSkew)
            synced.set(true)
        } catch (_: Exception) {
            // Ignore malformed Date headers without disrupting existing clock state
        }
    }

    fun resetSync() {
        skewMs.set(0L)
        synced.set(false)
    }

    companion object {
        const val DEFAULT_DEADBAND_MS = 5_000L
    }
}
