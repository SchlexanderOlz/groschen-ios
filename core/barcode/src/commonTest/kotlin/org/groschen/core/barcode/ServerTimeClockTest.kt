package org.groschen.core.barcode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServerTimeClockTest {

    @Test
    fun withoutSyncTheLocalClockIsUsed() {
        val clock = ServerTimeClock({ 5_000_123L })
        assertFalse(clock.isSyncedWithServer)
        assertEquals(0L, clock.currentSkewMillis)
        assertEquals(5_000_123L, clock.nowEpochMillis())
        assertEquals(5_000L, clock.nowEpochSeconds())
    }

    @Test
    fun skewInsideTheDeadbandIsIgnored() {
        val localMs = 1_796_905_365_000L
        val clock = ServerTimeClock({ localMs })
        for (header in listOf(
            "Thu, 10 Dec 2026 12:22:50 GMT", // +5 s, exactly the deadband
            "Thu, 10 Dec 2026 12:22:40 GMT", // -5 s
            "Thu, 10 Dec 2026 12:22:45 GMT",
        )) {
            clock.syncFromHttpDateHeader(header)
            assertTrue(clock.isSyncedWithServer, header)
            assertEquals(0L, clock.currentSkewMillis, header)
        }
    }

    @Test
    fun skewOutsideTheDeadbandIsApplied() {
        val localMs = 1_796_905_365_000L
        val clock = ServerTimeClock({ localMs })
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:22:51 GMT")
        assertEquals(6_000L, clock.currentSkewMillis)
        assertEquals(localMs + 6_000L, clock.nowEpochMillis())
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:22:39 GMT")
        assertEquals(-6_000L, clock.currentSkewMillis)
    }

    @Test
    fun customDeadband() {
        val clock = ServerTimeClock({ 1_796_905_365_000L }, deadbandMillis = 0L)
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:22:46 GMT")
        assertEquals(1_000L, clock.currentSkewMillis)
    }

    @Test
    fun malformedHeadersLeaveTheStateUntouched() {
        val clock = ServerTimeClock({ 0L })
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:22:45 GMT")
        assertTrue(clock.isSyncedWithServer)
        for (malformed in listOf(null, "", "   ", "gestern", "Fri, 10 Dec 2026 12:22:45 GMT")) {
            clock.syncFromHttpDateHeader(malformed)
            assertEquals(1_796_905_365_000L, clock.currentSkewMillis, "input '$malformed'")
            assertTrue(clock.isSyncedWithServer, "input '$malformed'")
        }
    }

    @Test
    fun malformedHeaderDoesNotSyncAFreshClock() {
        val clock = ServerTimeClock({ 0L })
        clock.syncFromHttpDateHeader("gestern")
        assertFalse(clock.isSyncedWithServer)
        assertEquals(0L, clock.currentSkewMillis)
    }

    @Test
    fun headerWithSurroundingWhitespaceIsAccepted() {
        val clock = ServerTimeClock({ 0L })
        clock.syncFromHttpDateHeader("  Thu, 10 Dec 2026 12:22:45 GMT \n")
        assertEquals(1_796_905_365_000L, clock.currentSkewMillis)
    }

    @Test
    fun resetSyncForgetsTheSkew() {
        val clock = ServerTimeClock({ 0L })
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:22:45 GMT")
        clock.resetSync()
        assertFalse(clock.isSyncedWithServer)
        assertEquals(0L, clock.currentSkewMillis)
        assertEquals(0L, clock.nowEpochMillis())
    }

    @Test
    fun defaultClockFollowsTheSystemClock() {
        val before = kotlin.time.Clock.System.now().toEpochMilliseconds()
        val now = ServerTimeClock().nowEpochMillis()
        val after = kotlin.time.Clock.System.now().toEpochMilliseconds()
        assertTrue(now in before..after, "now=$now before=$before after=$after")
    }
}
