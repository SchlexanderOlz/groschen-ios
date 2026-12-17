package org.groschen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Literal outputs that must stay identical on every platform. Calculated independently of the app code. */
class GoldenModelValuesTest {

    @Test
    fun identityFingerprints() {
        assertEquals("ID-B2F53CA2", Redactor.nonReversibleIdentityFingerprint("cdc-user-42"))
        assertEquals("ID-D0A165FC", Redactor.nonReversibleIdentityFingerprint(" uid-1 "))
        assertEquals("ID-2350812A", Redactor.nonReversibleIdentityFingerprint("äöü"))
        assertEquals("ID-UNKNOWN", Redactor.nonReversibleIdentityFingerprint("  "))
    }

    @Test
    fun euroAmountParsing() {
        val valid = mapOf(
            "0" to 0L,
            "5" to 500L,
            "+5" to 500L,
            "12,4" to 1240L,
            "12,45" to 1245L,
            "12.45" to 1245L,
            "1.234,56" to 123456L,
            "1,234.56" to 123456L,
            "1.234.567,89" to 123456789L,
            "€ 12,45" to 1245L,
            "12,45 €" to 1245L,
            "12,45 eur" to 1245L,
            "−1,20" to -120L,
            "-0,50" to -50L,
            ",5" to 50L,
            "5," to 500L,
            "1,004" to 100L,
            "1,005" to 101L,
            "1,0049999" to 100L,
            "-1,005" to -101L,
            "0,994" to 99L,
            "0,995" to 100L,
            "92233720368547758,07" to Long.MAX_VALUE,
            "-92233720368547758,08" to Long.MIN_VALUE,
        )
        for ((input, cents) in valid) assertEquals(cents, EuroAmount.parseOrNull(input)?.cents, "input '$input'")
        for (input in listOf("", " ", "€", ",", "-", "abc", "1,2,3", "1 x", "--1", "92233720368547758,08", "1e3")) {
            assertNull(EuroAmount.parseOrNull(input), "input '$input'")
        }
    }

    @Test
    fun euroAmountFormatting() {
        val expected = mapOf(
            0L to "€ 0,00",
            5L to "€ 0,05",
            -5L to "−€ 0,05",
            99_999L to "€ 999,99",
            100_000L to "€ 1.000,00",
            -123_456_789L to "−€ 1.234.567,89",
        )
        for ((cents, text) in expected) assertEquals(text, EuroAmount(cents).formatAustrian())
        assertEquals("CHF 1,00", EuroAmount(100L, "chf").formatAustrian())
    }

    @Test
    fun viennaTimeParsing() {
        val expected = mapOf(
            "2026-12-06T23:00:00Z" to 1_796_598_000_000L,
            "2026-12-06T23:00Z" to 1_796_598_000_000L,
            "2026-12-07T00:00:00+01:00" to 1_796_598_000_000L,
            "2026-12-12T22:59:59.123Z" to 1_797_116_399_123L,
            "2026-12-10T14:30:00.500" to 1_796_909_400_500L,
            "2026-12-10T14:30" to 1_796_909_400_000L,
            "2026-07-01" to 1_782_856_800_000L,
            // 02:30 does not exist on the spring change (moves on to 03:30 CEST), and is ambiguous in autumn (first one, CEST).
            "2026-03-29T02:30:00" to 1_774_747_800_000L,
            "2026-10-25T02:30:00" to 1_792_888_200_000L,
        )
        for ((iso, epochMs) in expected) {
            assertEquals(epochMs, ViennaTime.parseIsoToInstantOrNull(iso)?.toEpochMilliseconds(), "input '$iso'")
        }
        for (iso in listOf(null, "", "morgen", "2026-13-01", "2026-02-30")) {
            assertNull(ViennaTime.parseIsoToInstantOrNull(iso), "input '$iso'")
        }
    }

    @Test
    fun viennaTimeFormatting() {
        assertEquals("07.12.2026 00:00", ViennaTime.formatViennaDateTime(1_796_598_000_000L))
        assertEquals("06.12.2026 23:59", ViennaTime.formatViennaDateTime(1_796_597_999_999L))
        assertEquals("01.07.2026", ViennaTime.formatViennaDate(1_782_856_800_000L))
        assertEquals("29.03.2026 03:30", ViennaTime.formatViennaDateTime(1_774_747_800_000L))
        assertEquals("01.01.1970 01:00", ViennaTime.formatViennaDateTime(0L))
        assertEquals(2027, ViennaTime.toViennaYear(1_798_758_000_000L))
        assertEquals(2026, ViennaTime.toViennaYear(1_798_757_999_999L))
    }
}
