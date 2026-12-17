package org.groschen.core.barcode

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * ServerTimeClock used to parse the Date header with `DateTimeFormatter.RFC_1123_DATE_TIME`. That formatter
 * stays here as the reference; HttpDate must agree with it except for the documented, deliberate differences.
 */
class HttpDateParityTest {

    private fun reference(header: String): Long? = try {
        ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    } catch (_: Exception) {
        null
    }

    private val corpus = listOf(
        "Thu, 10 Dec 2026 12:22:45 GMT", "Thu, 1 Jan 2026 00:00:00 GMT", "1 Jan 2026 00:00:00 GMT",
        "Thu, 10 Dec 2026 12:22 GMT", "thu, 10 dec 2026 12:22:45 gmt", "THU, 10 DEC 2026 12:22:45 GMT",
        "Thu, 10 Dec 2026 13:22:45 +0100", "Thu, 10 Dec 2026 13:22:45 +01:00", "Thu, 10 Dec 2026 13:22:45 +01",
        "Thu, 10 Dec 2026 13:22:45 +1", "Thu, 10 Dec 2026 13:22:45 +010000", "Thu, 10 Dec 2026 13:22:45 +01:00:00",
        "Thu, 10 Dec 2026 06:52:45 -0530", "Thu, 10 Dec 2026 06:52:45 -05:30", "Thu, 10 Dec 2026 12:22:45 +1800",
        "Thu, 10 Dec 2026 12:22:45 +1801", "Thu, 10 Dec 2026 12:22:45 -1800", "Thu, 10 Dec 2026 12:22:45 +2500",
        "Thu, 10 Dec 2026 12:22:45 +0160", "Thu, 10 Dec 2026 12:22:45 0100", "Thu, 10 Dec 2026 12:22:45 Z",
        "Thu, 10 Dec 2026 12:22:45 UT", "Thu, 10 Dec 2026 12:22:45 UTC", "Thu, 10 Dec 2026 12:22:45 EST",
        "Thu, 10 Dec 2026 12:22:45 GMT+1", "Thu, 10 Dec 2026 12:22:45 GMT+0100", "Thu, 10 Dec 2026 12:22:45",
        "Thu, 10 Dec 2026 12:22:45 ", " Thu, 10 Dec 2026 12:22:45 GMT", "Thu, 10 Dec 2026 12:22:45 GMT ",
        "Fri, 10 Dec 2026 12:22:45 GMT", "Thu, 32 Dec 2026 12:22:45 GMT", "Thu, 0 Dec 2026 12:22:45 GMT",
        "Thu, 31 Nov 2026 12:22:45 GMT", "Mon, 31 Nov 2026 12:22:45 GMT", "Wed, 29 Feb 2026 12:22:45 GMT",
        "Tue, 29 Feb 2028 23:59:59 GMT", "Thu, 10 Foo 2026 12:22:45 GMT", "Thu, 10 December 2026 12:22:45 GMT",
        "Thursday, 10 Dec 2026 12:22:45 GMT", "Thu 10 Dec 2026 12:22:45 GMT", "Thu,10 Dec 2026 12:22:45 GMT",
        "Thu, 10  Dec 2026 12:22:45 GMT", "Thu, 10 Dec 26 12:22:45 GMT", "Thu, 10 Dec 202 12:22:45 GMT",
        "Thu, 10 Dec 02026 12:22:45 GMT", "Thu, 10 Dec +2026 12:22:45 GMT", "Thu, 010 Dec 2026 12:22:45 GMT",
        "Thu, 10 Dec 2026 24:00:00 GMT", "Thu, 10 Dec 2026 25:22:45 GMT", "Thu, 10 Dec 2026 12:60:45 GMT",
        "Thu, 10 Dec 2026 12:22:60 GMT", "Thu, 10 Dec 2026 12:2:45 GMT", "Thu, 10 Dec 2026 1:22:45 GMT",
        "Thu, 10 Dec 2026 12:22:45:10 GMT", "Thu, 10 Dec 2026 12:22:45 GMT trailing", "gestern", "",
        "Fri, 31 Dec 9999 23:59:59 GMT", "Thu, 1 Jan 0001 00:00:00 GMT", "Thu, 1 Jan 0000 00:00:00 GMT",
        "2026-12-10T12:22:45Z", "Thu, 10 Dec 2026 12:22:45 gMt", "Thu, 10 Dec 2026\t12:22:45 GMT",
    )

    /** Accepted by java.time only because its resolver is lenient; HttpDate deliberately rejects them. */
    private val deliberatelyRejected = setOf(
        "Thu, 31 Nov 2026 12:22:45 GMT", // clamped to 30 Nov by the SMART resolver
        "Mon, 31 Nov 2026 12:22:45 GMT",
        "Wed, 29 Feb 2026 12:22:45 GMT",
        "Thu, 10 Dec 2026 24:00:00 GMT", // end of day
        "Thu, 10 Dec 26 12:22:45 GMT", // java.time reads a lenient two-digit year as year 26
        "Thu, 10 Dec 02026 12:22:45 GMT",
        "Thu, 010 Dec 2026 12:22:45 GMT",
        "Thu, 10 Dec 2026 12:2:45 GMT",
        "Thu, 10 Dec 2026 1:22:45 GMT",
    )

    @Test
    fun matchesJavaTimeOnTheCorpus() {
        val differences = corpus.filter { it !in deliberatelyRejected }
            .filter { reference(it) != HttpDate.parseRfc1123OrNull(it) }
            .map { "'$it': java.time=${reference(it)} HttpDate=${HttpDate.parseRfc1123OrNull(it)}" }
        assertEquals(emptyList<String>(), differences)
    }

    @Test
    fun deliberateDifferences() {
        for (header in deliberatelyRejected) {
            assertNull(HttpDate.parseRfc1123OrNull(header), "input '$header'")
        }
        // At least some of them really were accepted by java.time, otherwise the list is stale.
        assertNotNull(deliberatelyRejected.firstNotNullOfOrNull { reference(it) })
    }

    @Test
    fun matchesJavaTimeOnGeneratedHeaders() {
        val random = Random(1210)
        val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun", "mon", "SUN", "Xyz", "")
        val months = listOf("Jan", "feb", "MAR", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec", "Foo")
        val zones = listOf("GMT", "gmt", "+0000", "+0100", "-0530", "+01:00", "+0530", "-1800", "Z", "EST", "")
        val differences = mutableListOf<String>()
        repeat(100_000) {
            val dow = days.random(random)
            val prefix = if (dow.isEmpty()) "" else "$dow, "
            val year = random.nextInt(1995, 2060)
            val header = "$prefix${random.nextInt(0, 33)} ${months.random(random)} $year " +
                "%02d:%02d".format(random.nextInt(0, 25), random.nextInt(0, 61)) +
                (if (random.nextBoolean()) ":%02d".format(random.nextInt(0, 61)) else "") +
                " " + zones.random(random)
            if (header in deliberatelyRejected) return@repeat
            val expected = reference(header)
            val actual = HttpDate.parseRfc1123OrNull(header)
            if (expected != actual) differences += "'$header': java.time=$expected HttpDate=$actual"
        }
        // java.time clamps days 29..31 to the month length and accepts 24:00; HttpDate rejects those.
        // The generator only emits two-digit hours, minutes and seconds, and four-digit years.
        val unexplained = differences.filterNot { line ->
            val header = line.substringAfter('\'').substringBefore("': ")
            line.endsWith("HttpDate=null") && (isImpossibleDay(header) || header.contains(" 24:00"))
        }
        assertEquals(emptyList<String>(), unexplained.take(20))
    }

    private fun isImpossibleDay(header: String): Boolean {
        val parts = header.substringAfter(", ", header).split(' ')
        val day = parts[0].toIntOrNull() ?: return false
        val month = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
            .indexOf(parts[1].lowercase()) + 1
        val year = parts[2].toIntOrNull() ?: return false
        val length = when (month) {
            2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
        return day > length
    }
}
