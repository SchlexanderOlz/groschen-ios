package org.groschen.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class EuroAmountTest {

    @Test
    fun scientificNotationIsRejected() {
        for (input in listOf("1e3", "1E3", "1e+3", "1e-3", "12,5e1", "1.5E2", "e3", "1e")) {
            assertNull(EuroAmount.parseOrNull(input), "input '$input'")
        }
    }

    @Test
    fun decimalShapes() {
        val expected = mapOf(
            "5." to 500L,
            ".5" to 50L,
            "+.5" to 50L,
            "-.5" to -50L,
            "0.005" to 1L,
            "-0.005" to -1L,
            "0.004" to 0L,
            "-0.004" to 0L,
            "0,00" to 0L,
            "000012,30" to 1230L,
            "12,3456789012345678901234567890" to 1235L,
            "0.000000000000000000000000000001" to 0L,
            "€12,45" to 1245L,
            "12,45€" to 1245L,
            " 12 345,67 " to 1234567L,
            "5 EUR" to 500L,
        )
        for ((input, cents) in expected) assertEquals(cents, EuroAmount.parseOrNull(input)?.cents, "input '$input'")
        for (input in listOf("1.2.3", "1,2.3,4", "+-1", "-+1", "1-", "12,45x", "0x10", "NaN", "Infinity", "٣", "1_000")) {
            assertNull(EuroAmount.parseOrNull(input), "input '$input'")
        }
    }

    @Test
    fun currencyIsUppercased() {
        assertEquals("CHF", EuroAmount.parseOrNull("1,00", "chf")?.currency)
    }

    @Test
    fun additionAndSubtractionAreExact() {
        assertEquals(EuroAmount(350L), EuroAmount(100L) + EuroAmount(250L))
        assertEquals(EuroAmount(-150L), EuroAmount(100L) - EuroAmount(250L))
        assertEquals(EuroAmount(Long.MAX_VALUE), EuroAmount(Long.MAX_VALUE - 1) + EuroAmount(1L))
        assertEquals(EuroAmount(Long.MIN_VALUE), EuroAmount(Long.MIN_VALUE + 1) - EuroAmount(1L))
    }

    @Test
    fun overflowThrowsArithmeticException() {
        assertFailsWith<ArithmeticException> { EuroAmount(Long.MAX_VALUE) + EuroAmount(1L) }
        assertFailsWith<ArithmeticException> { EuroAmount(Long.MIN_VALUE) + EuroAmount(-1L) }
        assertFailsWith<ArithmeticException> { EuroAmount(Long.MIN_VALUE) - EuroAmount(1L) }
        assertFailsWith<ArithmeticException> { EuroAmount(Long.MAX_VALUE) - EuroAmount(-1L) }
        assertFailsWith<ArithmeticException> { EuroAmount(0L) - EuroAmount(Long.MIN_VALUE) }
    }

    @Test
    fun differentCurrenciesAreRejected() {
        assertFailsWith<IllegalArgumentException> { EuroAmount(1L) + EuroAmount(1L, "CHF") }
        assertFailsWith<IllegalArgumentException> { EuroAmount(1L) - EuroAmount(1L, "CHF") }
        assertFailsWith<IllegalArgumentException> { EuroAmount(1L, " ") }
    }

    @Test
    fun formattingExtremes() {
        assertEquals("€ 92.233.720.368.547.758,07", EuroAmount(Long.MAX_VALUE).formatAustrian())
        assertEquals("−€ 92.233.720.368.547.758,08", EuroAmount(Long.MIN_VALUE).formatAustrian())
        assertEquals("€ 1,00", EuroAmount(100L, "eur").formatAustrian())
        assertEquals("€ 10,05", EuroAmount(1005L).formatAustrian())
    }
}
