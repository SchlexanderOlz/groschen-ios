package org.groschen.core.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.datetime.number

/**
 * ViennaTime used to run on java.time. This keeps the old implementation as a reference and compares
 * the kotlinx-datetime version against it on a hand-picked corpus and on generated input.
 */
class ViennaTimeParityTest {

    private val zone = ZoneId.of("Europe/Vienna")
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.GERMAN)
    private val dateFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMAN)

    private fun reference(isoString: String?): Long? {
        val raw = isoString?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return try {
            Instant.parse(raw).toEpochMilli()
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(raw).toInstant().toEpochMilli()
            } catch (_: Exception) {
                try {
                    LocalDateTime.parse(raw).atZone(zone).toInstant().toEpochMilli()
                } catch (_: Exception) {
                    try {
                        LocalDate.parse(raw).atStartOfDay(zone).toInstant().toEpochMilli()
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }
    }

    private val corpus = listOf(
        "2026-12-06T23:00:00Z", "2026-12-06T23:00Z", "2026-12-07T00:00:00+01:00", "2026-12-07T00:00+01:00",
        "2026-12-07T00:00:00-05:30", "2026-12-07T00:00:00+14:00", "2026-12-07T00:00:00+00:00",
        "2026-12-07T00:00:00+01:00:30", "2026-12-07T00:00:00+0100", "2026-12-07T00:00:00+01",
        "2026-12-12T22:59:59.123Z", "2026-12-12T22:59:59.123456789Z", "2026-12-12T22:59:59.1234567891Z",
        "2026-12-10T14:30:00.500", "2026-12-10T14:30:00.123456789", "2026-12-10T14:30",
        "2026-12-10T14:30:00", "2026-12-10T24:00:00", "2026-12-10T23:59:60",
        "2026-12-10T25:00:00", "2026-12-10T14:60:00", "2026-12-10T1:30:00", "2026-12-10T14:3",
        "2026-07-01", "2026-7-1", "2026-07-1", "20261210", "2026-W50-4", "2026-364", "+12026-01-01", "-0001-01-01",
        "0000-01-01", "9999-12-31", "2026-02-29", "2024-02-29", "2026-02-30", "2026-13-01", "2026-00-10",
        "2026-03-29T02:30:00", "2026-03-29T02:00:00", "2026-03-29T01:59:59.999", "2026-03-29T03:00:00",
        "2026-10-25T02:30:00", "2026-10-25T02:00:00", "2026-10-25T03:00:00", "2026-10-25T01:59:59",
        "2026-12-10T14:30:00z", "2026-12-10t14:30:00Z", "2026-12-10t14:30:00", "2026-12-10 14:30:00",
        "2026-12-10T14:30:00Z[Europe/Vienna]", "2026-12-10T14:30:00+01:00[Europe/Vienna]",
        "2026-12-10T14:30:00 Z", " 2026-12-10T14:30:00Z ", "\t2026-07-01\n", "2026-12-10T", "T14:30", "14:30",
        "morgen", "null", "0", "1796598000000", "2026-12-10T14:30:00ZZ", "2026-12-10T14:30:00+01:00Z",
    )

    @Test
    fun parsingMatchesJavaTimeOnTheCorpus() {
        val differences = corpus.filter { reference(it) != ViennaTime.parseIsoToInstantOrNull(it)?.toEpochMilliseconds() }
            .map { "'$it': java.time=${reference(it)} kotlinx=${ViennaTime.parseIsoToInstantOrNull(it)?.toEpochMilliseconds()}" }
        assertEquals(emptyList<String>(), differences)
    }

    /** java.time accepted these by accident; they are not valid ISO 8601 timestamps and are rejected now. */
    @Test
    fun knownDifferencesAreRejected() {
        for (input in listOf("2026-12-12T22:59:59.Z", "2026-12-31T23:59:60Z")) {
            assertNotNull(reference(input), "java.time accepted '$input'")
            assertNull(ViennaTime.parseIsoToInstantOrNull(input), "input '$input'")
        }
    }

    @Test
    fun parsingMatchesJavaTimeOnGeneratedInput() {
        val random = Random(1217)
        val differences = mutableListOf<String>()
        repeat(100_000) {
            val year = random.nextInt(1990, 2060)
            val month = random.nextInt(0, 14)
            val day = random.nextInt(0, 33)
            val date = "%04d-%02d-%02d".format(year, month, day)
            val time = when (random.nextInt(4)) {
                0 -> ""
                1 -> "T%02d:%02d".format(random.nextInt(0, 26), random.nextInt(0, 62))
                2 -> "T%02d:%02d:%02d".format(random.nextInt(0, 26), random.nextInt(0, 62), random.nextInt(0, 62))
                else -> "T%02d:%02d:%02d.%d".format(
                    random.nextInt(0, 26), random.nextInt(0, 62), random.nextInt(0, 62), random.nextInt(0, 1000),
                )
            }
            val suffix = if (time.isEmpty()) "" else listOf("", "Z", "+01:00", "+02:00", "-03:30", "+0100", "z").random(random)
            val input = date + time + suffix
            val old = reference(input)
            val new = ViennaTime.parseIsoToInstantOrNull(input)?.toEpochMilliseconds()
            if (old != new) differences += "'$input': java.time=$old kotlinx=$new"
        }
        assertEquals(emptyList<String>(), differences.take(20))
    }

    @Test
    fun formattingMatchesJavaTime() {
        val random = Random(99)
        val samples = List(100_000) { random.nextLong(-2_000_000_000_000L, 4_200_000_000_000L) } +
            listOf(0L, 1_774_747_800_000L, 1_792_888_200_000L, -1L, 1_774_742_399_999L, 1_774_746_000_000L)
        for (ms in samples) {
            val zdt = Instant.ofEpochMilli(ms).atZone(zone)
            assertEquals(zdt.format(dateTimeFormatter), ViennaTime.formatViennaDateTime(ms), "ms $ms")
            assertEquals(zdt.format(dateFormatter), ViennaTime.formatViennaDate(ms), "ms $ms")
            assertEquals(zdt.year, ViennaTime.toViennaYear(ms), "ms $ms")
            val ym = ViennaTime.toViennaYearMonth(ms)
            assertEquals(java.time.YearMonth.from(zdt).year, ym.year, "ms $ms")
            assertEquals(java.time.YearMonth.from(zdt).monthValue, ym.month.number, "ms $ms")
        }
    }

}
