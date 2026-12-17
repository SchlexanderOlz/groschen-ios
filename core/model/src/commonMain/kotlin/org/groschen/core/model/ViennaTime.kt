package org.groschen.core.model

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.YearMonth
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.format.DateTimeComponents
import kotlinx.datetime.format.alternativeParsing
import kotlinx.datetime.format.char
import kotlinx.datetime.format.optional
import kotlinx.datetime.number
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.yearMonth

/**
 * Date and timezone handling anchored to Europe/Vienna (matching SPAR Austria store & promo rules).
 *
 * Explicitly handles both offset-bearing ISO-8601 UTC strings ("2026-12-12T22:59:59Z") and
 * offset-less ISO strings (interpreting them consistently in Europe/Vienna rather than arbitrary
 * device timezone, resolving quirk S6 from the SPAR client audit).
 */
object ViennaTime {
    val VIENNA_ZONE: TimeZone = TimeZone.of("Europe/Vienna")

    /** Like ISO_DATE_TIME_OFFSET, but "2026-12-06T23:00Z" (no seconds) is accepted too, as java.time did. */
    private val isoDateTimeOffsetOptionalSeconds = DateTimeComponents.Format {
        date(LocalDate.Formats.ISO)
        alternativeParsing({ char('t') }) { char('T') }
        hour()
        char(':')
        minute()
        optional {
            char(':')
            second()
            optional {
                char('.')
                secondFraction(1, 9)
            }
        }
        offset(UtcOffset.Formats.ISO)
    }

    fun parseIsoToInstantOrNull(isoString: String?): Instant? {
        val raw = isoString?.trim().orEmpty()
        if (raw.isEmpty()) return null
        // A local date-time inside the spring gap moves forward by the gap, one inside the autumn
        // overlap takes the earlier (summer time) offset; the golden tests pin both cases.
        return attempt { Instant.parse(raw) }
            ?: attempt { isoDateTimeOffsetOptionalSeconds.parse(raw).toInstantUsingOffset() }
            ?: attempt { LocalDateTime.parse(raw).toInstant(VIENNA_ZONE) }
            ?: attempt { LocalDate.parse(raw).atStartOfDayIn(VIENNA_ZONE) }
    }

    fun formatViennaDateTime(epochMillis: Long): String {
        val local = toViennaLocal(epochMillis)
        return "${formatDate(local)} ${pad2(local.hour)}:${pad2(local.minute)}"
    }

    fun formatViennaDate(epochMillis: Long): String = formatDate(toViennaLocal(epochMillis))

    fun toViennaYearMonth(epochMillis: Long): YearMonth = toViennaLocal(epochMillis).date.yearMonth

    fun toViennaYear(epochMillis: Long): Int = toViennaLocal(epochMillis).year

    fun isExpiringWithinHours(validToIso: String?, nowEpochMillis: Long, hoursThreshold: Long = 36L): Boolean {
        val validToMs = parseIsoToInstantOrNull(validToIso)?.toEpochMilliseconds() ?: return false
        val remainingMs = validToMs - nowEpochMillis
        return remainingMs in 1..(hoursThreshold * 3_600_000L)
    }

    fun isExpired(validToIso: String?, nowEpochMillis: Long): Boolean {
        val validToMs = parseIsoToInstantOrNull(validToIso)?.toEpochMilliseconds() ?: return false
        return nowEpochMillis > validToMs
    }

    private fun toViennaLocal(epochMillis: Long): LocalDateTime =
        Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(VIENNA_ZONE)

    private fun formatDate(local: LocalDateTime): String =
        "${pad2(local.day)}.${pad2(local.month.number)}.${local.year.toString().padStart(4, '0')}"

    private fun pad2(value: Int): String = value.toString().padStart(2, '0')

    private inline fun attempt(block: () -> Instant): Instant? =
        try {
            block()
        } catch (_: Exception) {
            null
        }
}
