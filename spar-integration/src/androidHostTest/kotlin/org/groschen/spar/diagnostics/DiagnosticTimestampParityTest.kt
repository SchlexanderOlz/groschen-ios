package org.groschen.spar.diagnostics

import java.time.Instant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class DiagnosticTimestampParityTest {
    @Test
    fun timestampEqualsJavaTimeInstantToString() {
        val random = Random(7)
        val values = listOf(0L, 1L, -1L, 999L, 1_000L, 86_399_999L) +
            List(2000) { random.nextLong(-62_135_596_800_000L, 253_402_300_799_999L) } +
            List(500) { random.nextLong(0, 4_000_000_000_000L) / 1000 * 1000 }
        for (ms in values) {
            val recorder = ResearchDiagnosticRecorder(clockEpochMs = { ms })
            val actual = recorder.recordApiCall("k", "GET", "https://h.example/x", 200, 1, null, null, null, "none").timestampIsoUtc
            assertEquals(Instant.ofEpochMilli(ms).toString(), actual, "ms=$ms")
        }
    }
}
