package org.groschen.core.barcode

import kotlinx.datetime.LocalDate

/**
 * Strict parser for the RFC 1123 `Date` header ("Thu, 10 Dec 2026 12:22:45 GMT").
 *
 * Accepts what `java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME` accepted in practice: optional
 * weekday (which must match the date), a one- or two-digit day, English month and weekday names in any
 * case, optional seconds, and "GMT" or a numeric offset ("+01", "+0100", "+010000") as zone. Everything else
 * (impossible dates such as 31 Nov, 24:00, leap seconds, zone names like EST) is rejected.
 */
internal object HttpDate {
    private val weekdayNames = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    private val monthNames = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private const val MAX_OFFSET_SECONDS = 18 * 3600

    /** Epoch milliseconds of the header's instant, or null when it is not a well-formed RFC 1123 date. */
    fun parseRfc1123OrNull(text: String): Long? {
        val reader = Reader(text)

        var weekdayIndex = -1
        if (reader.peekIsLetter()) {
            weekdayIndex = weekdayNames.indexOf(reader.takeLetters(3)?.lowercase() ?: return null)
            if (weekdayIndex < 0 || !reader.take(',') || !reader.take(' ')) return null
        }

        val day = reader.takeDigits(1, 2) ?: return null
        if (!reader.take(' ')) return null
        val month = monthNames.indexOf(reader.takeLetters(3)?.lowercase() ?: return null) + 1
        if (month == 0 || !reader.take(' ')) return null
        val year = reader.takeDigits(4, 4) ?: return null
        if (!reader.take(' ')) return null

        val hour = reader.takeDigits(2, 2) ?: return null
        if (!reader.take(':')) return null
        val minute = reader.takeDigits(2, 2) ?: return null
        var second = 0
        if (reader.take(':')) second = reader.takeDigits(2, 2) ?: return null
        if (!reader.take(' ')) return null
        if (hour > 23 || minute > 59 || second > 59) return null

        val offsetSeconds = reader.takeZone() ?: return null
        if (!reader.atEnd()) return null

        val date = try {
            LocalDate(year, month, day)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (weekdayIndex >= 0 && date.dayOfWeek.ordinal != weekdayIndex) return null

        val epochSeconds = date.toEpochDays() * 86_400L + hour * 3_600L + minute * 60L + second - offsetSeconds
        return epochSeconds * 1_000L
    }

    private class Reader(private val text: String) {
        private var pos = 0

        fun atEnd(): Boolean = pos == text.length

        fun peekIsLetter(): Boolean = pos < text.length && text[pos].isAsciiLetter()

        fun take(expected: Char): Boolean {
            if (pos < text.length && text[pos] == expected) {
                pos++
                return true
            }
            return false
        }

        fun takeLetters(count: Int): String? {
            if (pos + count > text.length) return null
            val letters = text.substring(pos, pos + count)
            if (!letters.all { it.isAsciiLetter() }) return null
            // Longer words ("Thursday", "December") are not accepted.
            if (pos + count < text.length && text[pos + count].isAsciiLetter()) return null
            pos += count
            return letters
        }

        /** Between [min] and [max] ASCII digits, never followed by another digit. */
        fun takeDigits(min: Int, max: Int): Int? {
            var end = pos
            while (end < text.length && text[end] in '0'..'9') end++
            val length = end - pos
            if (length < min || length > max) return null
            val value = text.substring(pos, end).toInt()
            pos = end
            return value
        }

        /** "GMT" (any case), or a sign followed by HH, HHMM or HHMMSS. Returns the offset in seconds. */
        fun takeZone(): Int? {
            if (text.regionMatches(pos, "GMT", 0, 3, ignoreCase = true)) {
                pos += 3
                return 0
            }
            val sign = when {
                take('+') -> 1
                take('-') -> -1
                else -> return null
            }
            val digits = takeDigitString()
            if (digits.length != 2 && digits.length != 4 && digits.length != 6) return null
            val hours = digits.substring(0, 2).toInt()
            val minutes = if (digits.length >= 4) digits.substring(2, 4).toInt() else 0
            val seconds = if (digits.length == 6) digits.substring(4, 6).toInt() else 0
            if (minutes > 59 || seconds > 59) return null
            val total = hours * 3_600 + minutes * 60 + seconds
            if (total > MAX_OFFSET_SECONDS) return null
            return sign * total
        }

        private fun takeDigitString(): String {
            val start = pos
            while (pos < text.length && text[pos] in '0'..'9') pos++
            return text.substring(start, pos)
        }
    }

    private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'
}
