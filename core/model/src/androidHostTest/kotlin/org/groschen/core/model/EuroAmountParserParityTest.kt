package org.groschen.core.model

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The cent parser used to be `BigDecimal(text).setScale(2, HALF_UP)`. This test keeps that
 * implementation as the reference and compares the multiplatform parser against it on random input.
 * Differences by design: exponents ("1e3") and non-ASCII digits are rejected.
 */
class EuroAmountParserParityTest {

    private fun reference(input: String): Long? {
        val cleaned = input.trim()
            .removePrefix("€")
            .removeSuffix("€")
            .replace("EUR", "", ignoreCase = true)
            .replace("−", "-")
            .replace(" ", "")
            .trim()
        if (cleaned.isEmpty()) return null
        val normalized = when {
            cleaned.contains(',') && cleaned.contains('.') ->
                if (cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')) cleaned.replace(".", "").replace(',', '.')
                else cleaned.replace(",", "")
            cleaned.contains(',') -> cleaned.replace(',', '.')
            else -> cleaned
        }
        return try {
            BigDecimal(normalized).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()
        } catch (_: Exception) {
            null
        }
    }

    @Test
    fun matchesBigDecimalOnRandomInput() {
        val random = Random(20261217)
        val alphabet = "0123456789012345678901234567890123456789,,..+- €x"
        repeat(200_000) {
            val length = random.nextInt(1, 24)
            val input = String(CharArray(length) { alphabet[random.nextInt(alphabet.length)] })
            assertEquals(reference(input), EuroAmount.parseOrNull(input)?.cents, "input '$input'")
        }
    }

    @Test
    fun matchesBigDecimalAtTheLongBoundary() {
        val random = Random(42)
        repeat(50_000) {
            val base = if (random.nextBoolean()) Long.MAX_VALUE else Long.MIN_VALUE
            val cents = base - random.nextInt(-3, 4) * random.nextInt(0, 3)
            val sign = if (cents < 0) "-" else ""
            val digits = BigDecimal(cents).abs().movePointLeft(2).toPlainString()
            val extra = listOf("", "4", "5", "49", "50", "9").random(random)
            val input = sign + digits + (if (extra.isEmpty()) "" else if ('.' in digits) extra else ".00$extra")
            assertEquals(reference(input), EuroAmount.parseOrNull(input)?.cents, "input '$input'")
        }
    }
}
