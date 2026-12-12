package org.groschen.core.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Date and timezone handling anchored to Europe/Vienna (matching SPAR Austria store & promo rules).
 *
 * Explicitly handles both offset-bearing ISO-8601 UTC strings ("2026-12-12T22:59:59Z") and
 * offset-less ISO strings (interpreting them consistently in Europe/Vienna rather than arbitrary
 * device timezone, resolving quirk S6 from the SPAR client audit).
 */
object ViennaTime {
    val VIENNA_ZONE: ZoneId = ZoneId.of("Europe/Vienna")

    private val austrianDateTimeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.GERMAN)
    private val austrianDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMAN)

    fun parseIsoToInstantOrNull(isoString: String?): Instant? {
        val raw = isoString?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return try {
            Instant.parse(raw)
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(raw).toInstant()
            } catch (_: Exception) {
                try {
                    LocalDateTime.parse(raw).atZone(VIENNA_ZONE).toInstant()
                } catch (_: Exception) {
                    try {
                        LocalDate.parse(raw).atStartOfDay(VIENNA_ZONE).toInstant()
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        }
    }

    fun formatViennaDateTime(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).atZone(VIENNA_ZONE).format(austrianDateTimeFormatter)

    fun formatViennaDate(epochMillis: Long): String =
        Instant.ofEpochMilli(epochMillis).atZone(VIENNA_ZONE).format(austrianDateFormatter)

    fun toViennaYearMonth(epochMillis: Long): YearMonth {
        val zdt: ZonedDateTime = Instant.ofEpochMilli(epochMillis).atZone(VIENNA_ZONE)
        return YearMonth.from(zdt)
    }

    fun toViennaYear(epochMillis: Long): Int =
        Instant.ofEpochMilli(epochMillis).atZone(VIENNA_ZONE).year

    fun isExpiringWithinHours(validToIso: String?, nowEpochMillis: Long, hoursThreshold: Long = 36L): Boolean {
        val validToMs = parseIsoToInstantOrNull(validToIso)?.toEpochMilli() ?: return false
        val remainingMs = validToMs - nowEpochMillis
        return remainingMs in 1..(hoursThreshold * 3_600_000L)
    }

    fun isExpired(validToIso: String?, nowEpochMillis: Long): Boolean {
        val validToMs = parseIsoToInstantOrNull(validToIso)?.toEpochMilli() ?: return false
        return nowEpochMillis > validToMs
    }
}
