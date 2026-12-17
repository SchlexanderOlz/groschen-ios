package org.groschen.app.ui.components

import org.groschen.core.model.AccountMode
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.BenefitCategory
import org.groschen.core.model.DuplicateDetectionStatus
import org.groschen.core.model.EuroAmount
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.PromotionChangeKind
import org.groschen.core.model.SavingsVerificationLevel
import org.groschen.core.model.ViennaTime

fun AuthLifecycleState.toDisplayLabel(): String = when (this) {
    AuthLifecycleState.UNCONNECTED_GUEST -> "Nicht verbunden"
    AuthLifecycleState.ONBOARDING_RECOVERY_PENDING -> "Einrichtung unvollständig"
    AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED -> "Abgemeldet"
    AuthLifecycleState.AUTHENTICATED_NO_SPAR_ID -> "Angemeldet (ohne SPAR-ID)"
    AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED -> "Verbunden"
    AuthLifecycleState.SESSION_EXPIRED_OR_INVALID -> "Sitzung abgelaufen"
}

fun AccountMode.toDisplayLabel(): String = when (this) {
    AccountMode.GUEST -> "Gast (nur lokal)"
    AccountMode.ANONYMOUS -> "Anonymes Konto"
    AccountMode.SIGNED_IN -> "Angemeldetes Konto"
    AccountMode.NOT_VERIFIED -> "Nicht bestätigt"
}

fun IdentityArchiveStatus.toDisplayLabel(): String = when (this) {
    IdentityArchiveStatus.ACTIVE -> "Aktiv"
    IdentityArchiveStatus.LOGGED_OUT -> "Abgemeldet"
    IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET -> "Lokal zurückgesetzt"
    IdentityArchiveStatus.REMOTE_DELETED_BY_USER -> "Gelöscht"
}

fun BenefitCategory.toDisplayLabel(): String = when (this) {
    BenefitCategory.JOKER -> "Joker"
    BenefitCategory.VOUCHER -> "Gutschein"
    BenefitCategory.RABATTMARKERL -> "Rabattmarkerl"
    BenefitCategory.MANUAL_OR_OTHER -> "Sonstiges"
}

fun SavingsVerificationLevel.toDisplayLabel(): String = when (this) {
    SavingsVerificationLevel.SERVER_CONFIRMED -> "SPAR-App"
    SavingsVerificationLevel.RECEIPT_DERIVED -> "Kassenbon"
    SavingsVerificationLevel.MANUALLY_ENTERED -> "Manuell"
}

fun DuplicateDetectionStatus.toDisplayLabel(): String = when (this) {
    DuplicateDetectionStatus.UNIQUE -> "Eindeutig"
    DuplicateDetectionStatus.FLAGGED_POTENTIAL_DUPLICATE -> "Mögliches Duplikat"
    DuplicateDetectionStatus.USER_CONFIRMED_DISTINCT_PURCHASE -> "Bestätigter Einzelkauf"
}

fun PromotionChangeKind.toDisplayLabel(): String = when (this) {
    PromotionChangeKind.NEWLY_OBSERVED -> "Neu"
    PromotionChangeKind.REDEEMED_SERVER_CONFIRMED -> "Eingelöst"
    PromotionChangeKind.EXPIRED_PAST_VALID_TO -> "Abgelaufen"
    PromotionChangeKind.DISAPPEARED_WITHOUT_REDEMPTION_EVIDENCE -> "Entfernt"
    PromotionChangeKind.VALIDITY_OR_TERMS_UPDATED -> "Aktualisiert"
    PromotionChangeKind.SCRATCH_STATE_CHANGED -> "Freigerubbelt"
}

fun formatEuroCents(cents: Long, currency: String = EuroAmount.DEFAULT_CURRENCY): String =
    EuroAmount(cents, currency).formatAustrian()

fun formatCentsForInput(cents: Long): String =
    "%.2f".format(cents / 100.0).replace('.', ',')

fun formatIsoDateTime(iso: String): String =
    ViennaTime.parseIsoToInstantOrNull(iso)
        ?.let { ViennaTime.formatViennaDateTime(it.toEpochMilliseconds()) }
        ?: iso

fun formatIsoDateRange(fromIso: String, toIso: String): String {
    val from = ViennaTime.parseIsoToInstantOrNull(fromIso)?.let { ViennaTime.formatViennaDate(it.toEpochMilliseconds()) } ?: fromIso
    val to = ViennaTime.parseIsoToInstantOrNull(toIso)?.let { ViennaTime.formatViennaDate(it.toEpochMilliseconds()) } ?: toIso
    return "$from – $to"
}
