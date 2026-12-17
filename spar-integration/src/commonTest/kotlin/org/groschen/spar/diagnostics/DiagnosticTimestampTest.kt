package org.groschen.spar.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The timestamp text is what `java.time.Instant.toString()` printed before: no zero fraction, 3, 6 or 9 digits. */
class DiagnosticTimestampTest {

    private fun isoFor(ms: Long): String {
        val recorder = ResearchDiagnosticRecorder(clockEpochMs = { ms })
        return recorder.recordApiCall(
            endpointKey = "k", httpMethod = "get", rawUrl = "https://h.example/x", statusCode = 200, durationMs = 1,
            remainingQuota = null, rawResponseJson = null, dtoValidation = null, authStatusSummary = "none",
        ).timestampIsoUtc
    }

    @Test
    fun matchesInstantToString() {
        assertEquals("1970-01-01T00:00:00Z", isoFor(0))
        assertEquals("1970-01-01T00:00:00.001Z", isoFor(1))
        assertEquals("1970-01-01T00:00:00.010Z", isoFor(10))
        assertEquals("1970-01-01T00:00:00.100Z", isoFor(100))
        assertEquals("2025-06-15T15:06:40Z", isoFor(1_750_000_000_000L))
        assertEquals("2025-06-15T15:06:40.120Z", isoFor(1_750_000_000_120L))
        assertEquals("2025-06-15T15:06:40.123Z", isoFor(1_750_000_000_123L))
        assertEquals("1969-12-31T23:59:59.999Z", isoFor(-1))
        assertEquals("1969-12-31T23:59:59Z", isoFor(-1000))
        assertEquals("2000-02-29T23:59:59.500Z", isoFor(951_868_799_500L))
        assertEquals("9999-12-31T23:59:59.999Z", isoFor(253_402_300_799_999L))
    }

    @Test
    fun logIdIsAUuid() {
        val recorder = ResearchDiagnosticRecorder(clockEpochMs = { 0 })
        val entry = recorder.recordApiCall("k", "GET", "https://h.example/x", 200, 1, null, null, null, "none")
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(entry.logId), entry.logId)
    }
}
