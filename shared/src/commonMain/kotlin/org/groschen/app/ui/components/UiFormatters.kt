package org.groschen.app.ui.components

import kotlin.math.abs
import org.groschen.core.model.AccountMode
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.DuplicateDetectionStatus
import org.groschen.core.model.EuroAmount
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.PromotionChangeKind
import org.groschen.core.model.SavingsVerificationLevel
import org.groschen.core.model.ViennaTime

internal fun AuthLifecycleState.toDisplayLabel(): String = when (this) {
    AuthLifecycleState.UNCONNECTED_GUEST -> "Nicht verbunden"
    AuthLifecycleState.ONBOARDING_RECOVERY_PENDING -> "Einrichtung unvollständig"
    AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED -> "Abgemeldet"
    AuthLifecycleState.AUTHENTICATED_NO_SPAR_ID -> "Angemeldet (ohne SPAR-ID)"
    AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED -> "Verbunden"
    AuthLifecycleState.SESSION_EXPIRED_OR_INVALID -> "Sitzung abgelaufen"
}

internal fun AccountMode.toDisplayLabel(): String = when (this) {
    AccountMode.GUEST -> "Gast (nur lokal)"
    AccountMode.ANONYMOUS -> "Anonymes Konto"
    AccountMode.SIGNED_IN -> "Angemeldetes Konto"
    AccountMode.NOT_VERIFIED -> "Nicht bestätigt"
}

internal fun IdentityArchiveStatus.toDisplayLabel(): String = when (this) {
    IdentityArchiveStatus.ACTIVE -> "Aktiv"
    IdentityArchiveStatus.LOGGED_OUT -> "Abgemeldet"
    IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET -> "Lokal zurückgesetzt"
    IdentityArchiveStatus.REMOTE_DELETED_BY_USER -> "Gelöscht"
}

internal fun BenefitCategory.toDisplayLabel(): String = when (this) {
    BenefitCategory.JOKER -> "Joker"
    BenefitCategory.VOUCHER -> "Gutschein"
    BenefitCategory.RABATTMARKERL -> "Rabattmarkerl"
    BenefitCategory.MANUAL_OR_OTHER -> "Sonstiges"
}

internal fun SavingsVerificationLevel.toDisplayLabel(): String = when (this) {
    SavingsVerificationLevel.SERVER_CONFIRMED -> "SPAR-App"
    SavingsVerificationLevel.RECEIPT_DERIVED -> "Kassenbon"
    SavingsVerificationLevel.MANUALLY_ENTERED -> "Manuell"
}

internal fun DuplicateDetectionStatus.toDisplayLabel(): String = when (this) {
    DuplicateDetectionStatus.UNIQUE -> "Eindeutig"
    DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE -> "Mögliches Duplikat"
    DuplicateDetectionStatus.USER_CONFIRMED_DISTINCT_PURCHASE -> "Bestätigter Einzelkauf"
}

internal fun PromotionChangeKind.toDisplayLabel(): String = when (this) {
    PromotionChangeKind.NEWLY_OBSERVED -> "Neu"
    PromotionChangeKind.REDEEMED_SERVER_CONFIRMED -> "Eingelöst"
    PromotionChangeKind.EXPIRED_PAST_VALID_TO -> "Abgelaufen"
    PromotionChangeKind.DISAPPEARED_WITHOUT_REDEMPTION_EVIDENCE -> "Entfernt"
    PromotionChangeKind.VALIDITY_OR_TERMS_UPDATED -> "Aktualisiert"
    PromotionChangeKind.SCRATCH_STATE_CHANGED -> "Freigerubbelt"
}

internal fun formatEuroCents(cents: Long, currency: String = EuroAmount.DEFAULT_CURRENCY): String =
    EuroAmount(cents, currency).formatAustrian()

/**
 * An amount for a text field: euros, a comma, two digits of cents (`123456` becomes `1234,56`, `-5` becomes `-0,05`).
 * Integer arithmetic only, so the result does not depend on the platform's number formatting or on floating point.
 */
internal fun formatCentsForInput(cents: Long): String {
    val euros = abs(cents / 100L)
    val restCents = abs(cents % 100L)
    val sign = if (cents < 0L) "-" else ""
    return "$sign$euros,${restCents.toString().padStart(2, '0')}"
}

internal fun formatIsoDateTime(iso: String): String =
    ViennaTime.parseIsoToInstantOrNull(iso)
        ?.let { ViennaTime.formatViennaDateTime(it.toEpochMilliseconds()) }
        ?: iso

internal fun formatIsoDateRange(fromIso: String, toIso: String): String {
    val from = ViennaTime.parseIsoToInstantOrNull(fromIso)?.let { ViennaTime.formatViennaDate(it.toEpochMilliseconds()) } ?: fromIso
    val to = ViennaTime.parseIsoToInstantOrNull(toIso)?.let { ViennaTime.formatViennaDate(it.toEpochMilliseconds()) } ?: toIso
    return "$from – $to"
}

private val GERMAN_MONTH_NAMES = listOf(
    "Januar", "Februar", "März", "April", "Mai", "Juni",
    "Juli", "August", "September", "Oktober", "November", "Dezember",
)

/**
 * The full German name of [month] (1 = Januar). A fixed list, the same on every platform; on Android the old code
 * asked `java.time` for it, and a test compares the two. A number outside 1..12 is shown as the number.
 */
internal fun germanMonthName(month: Int): String = GERMAN_MONTH_NAMES.getOrNull(month - 1) ?: month.toString()
