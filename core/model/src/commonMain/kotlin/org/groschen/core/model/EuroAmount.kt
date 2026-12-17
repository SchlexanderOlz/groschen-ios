package org.groschen.core.model

import kotlinx.serialization.Serializable

/**
 * Exact integer-cent monetary amount (defaults to EUR) to eliminate floating-point rounding drift
 * in the Lifetime Savings Ledger.
 */
@Serializable
data class EuroAmount(
    val cents: Long,
    val currency: String = DEFAULT_CURRENCY,
) {
    init {
        require(currency.isNotBlank()) { "Currency code must not be blank" }
    }

    operator fun plus(other: EuroAmount): EuroAmount {
        require(currency == other.currency) { "Cannot add $currency and ${other.currency}" }
        return copy(cents = addExact(cents, other.cents))
    }

    operator fun minus(other: EuroAmount): EuroAmount {
        require(currency == other.currency) { "Cannot subtract ${other.currency} from $currency" }
        return copy(cents = subtractExact(cents, other.cents))
    }

    /**
     * Formats in Austrian German financial convention (e.g. "€ 12,45" or "−€ 1,20").
     */
    fun formatAustrian(): String {
        val sign = if (cents < 0) "−" else ""
        // Split on the signed value so that Long.MIN_VALUE (which has no positive counterpart) works too.
        val whole = if (cents < 0) -(cents / 100) else cents / 100
        val frac = if (cents < 0) -(cents % 100) else cents % 100
        val groupedWhole = whole.toString()
            .reversed()
            .chunked(3)
            .joinToString(".")
            .reversed()
        val symbol = if (currency.equals("EUR", ignoreCase = true)) "€" else currency.uppercase()
        return "$sign$symbol $groupedWhole,${frac.toString().padStart(2, '0')}"
    }

    companion object {
        const val DEFAULT_CURRENCY = "EUR"
        val ZERO = EuroAmount(0L)

        /**
         * Parses Austrian ("12,45" or "1.234,56") or standard decimal ("12.45") euro strings
         * cleanly into exact integer cents. Returns null if invalid.
         */
        fun parseOrNull(input: String, currency: String = DEFAULT_CURRENCY): EuroAmount? {
            val cleaned = input.trim()
                .removePrefix("€")
                .removeSuffix("€")
                .replace("EUR", "", ignoreCase = true)
                .replace("−", "-")
                .replace(" ", "")
                .trim()
            if (cleaned.isEmpty()) return null

            val normalized = when {
                cleaned.contains(',') && cleaned.contains('.') -> {
                    // Austrian thousands dot + decimal comma: "1.234,56" -> "1234.56"
                    if (cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')) {
                        cleaned.replace(".", "").replace(',', '.')
                    } else {
                        cleaned.replace(",", "")
                    }
                }
                cleaned.contains(',') -> cleaned.replace(',', '.')
                else -> cleaned
            }

            val exactCents = parseCentsOrNull(normalized) ?: return null
            if (currency.isBlank()) return null
            return EuroAmount(exactCents, currency.uppercase())
        }

        /**
         * Parses an optionally signed plain decimal ("12", "+5.", ".5", "-1.005"; no exponent) into cents,
         * rounding half away from zero at the second decimal. Returns null for any other shape or when
         * the result does not fit into a Long.
         */
        private fun parseCentsOrNull(text: String): Long? {
            var i = 0
            var negative = false
            if (i < text.length && (text[i] == '+' || text[i] == '-')) {
                negative = text[i] == '-'
                i++
            }
            // Accumulated as a negative number: Long.MIN_VALUE has no positive counterpart.
            var acc = 0L
            var digits = 0
            while (i < text.length && text[i] in '0'..'9') {
                acc = appendDigit(acc, text[i] - '0') ?: return null
                digits++
                i++
            }
            var fractionDigits = 0
            var roundUp = false
            if (i < text.length && text[i] == '.') {
                i++
                while (i < text.length && text[i] in '0'..'9') {
                    val digit = text[i] - '0'
                    when (fractionDigits) {
                        0, 1 -> acc = appendDigit(acc, digit) ?: return null
                        2 -> roundUp = digit >= 5
                    }
                    fractionDigits++
                    digits++
                    i++
                }
            }
            if (i != text.length || digits == 0) return null
            for (missing in fractionDigits until 2) acc = appendDigit(acc, 0) ?: return null
            if (roundUp) {
                if (acc == Long.MIN_VALUE) return null
                acc -= 1
            }
            return when {
                negative -> acc
                acc == Long.MIN_VALUE -> null
                else -> -acc
            }
        }

        /** `acc * 10 - digit` on a non-positive accumulator, or null on overflow. */
        private fun appendDigit(acc: Long, digit: Int): Long? {
            if (acc < Long.MIN_VALUE / 10) return null
            val shifted = acc * 10
            if (shifted < Long.MIN_VALUE + digit) return null
            return shifted - digit
        }

        private fun addExact(a: Long, b: Long): Long {
            val result = a + b
            if (((a xor result) and (b xor result)) < 0) throw ArithmeticException("long overflow")
            return result
        }

        private fun subtractExact(a: Long, b: Long): Long {
            val result = a - b
            if (((a xor b) and (a xor result)) < 0) throw ArithmeticException("long overflow")
            return result
        }
    }
}
