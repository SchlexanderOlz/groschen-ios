package org.groschen.core.model

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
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
        return copy(cents = Math.addExact(cents, other.cents))
    }

    operator fun minus(other: EuroAmount): EuroAmount {
        require(currency == other.currency) { "Cannot subtract ${other.currency} from $currency" }
        return copy(cents = Math.subtractExact(cents, other.cents))
    }

    /**
     * Formats in Austrian German financial convention (e.g. "€ 12,45" or "−€ 1,20").
     */
    fun formatAustrian(): String {
        val sign = if (cents < 0) "−" else ""
        val absCents = abs(cents)
        val whole = absCents / 100
        val frac = absCents % 100
        val groupedWhole = whole.toString()
            .reversed()
            .chunked(3)
            .joinToString(".")
            .reversed()
        val symbol = if (currency.equals("EUR", ignoreCase = true)) "€" else currency.uppercase()
        return "%s%s %s,%02d".format(sign, symbol, groupedWhole, frac)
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

            return try {
                val bd = BigDecimal(normalized).setScale(2, RoundingMode.HALF_UP)
                val exactCents = bd.movePointRight(2).longValueExact()
                EuroAmount(exactCents, currency.uppercase())
            } catch (_: Exception) {
                null
            }
        }
    }
}
