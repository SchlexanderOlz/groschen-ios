package org.groschen.core.model

import kotlinx.serialization.Serializable

/**
 * Explicitly distinguishes authoritative server-confirmed benefit status from locally inferred
 * observations across API refreshes.
 */
@Serializable
enum class StatusAuthority {
    /** Confirmed directly by an authoritative SPAR backend response or receipt payload. */
    SERVER_CONFIRMED,

    /** Inferred locally by comparing successive API snapshots (e.g. item disappeared after validTo). */
    LOCALLY_INFERRED,
}

@Serializable
enum class BenefitCategory {
    JOKER,
    VOUCHER,
    RABATTMARKERL,
    MANUAL_OR_OTHER,
}

@Serializable
data class JokerBenefit(
    val id: String,
    val promotionType: String,
    val validFromIso: String,
    val validToIso: String,
    val isScratched: Boolean,
    val redeemed: Boolean,
    val redeemedDateIso: String? = null,
    val transferType: Int? = null,
    val imageUrl: String? = null,
    // Populated from live-verified GET users/{cdcId}/promotions/jokers/{jokerId}
    val detailTitle: String? = null,
    val detailDescription: String? = null,
    val conditionsText: String? = null,
    val validAtText: String? = null,
    val validAtTypes: List<String> = emptyList(),
    val statusAuthority: StatusAuthority = StatusAuthority.SERVER_CONFIRMED,
    val lifecycleNote: String? = null,
) {
    val isActiveUnredeemed: Boolean
        get() = !redeemed && transferType != 2
}

@Serializable
data class VoucherBenefit(
    val id: String,
    val title: String,
    val description: String = "",
    val priceText: String = "",
    val priceDescription: String = "",
    val validFromIso: String,
    val validToIso: String,
    val redeemableCount: Int? = null,
    val validAtTypes: List<String> = emptyList(),
    val validAtText: String? = null,
    val isScratched: Boolean = false,
    val isPreview: Boolean = false,
    val order: Int? = null,
    val promotionType: String = "voucher",
    val thumbnailUrl: String? = null,
    val detailImageUrl: String? = null,
    // Populated from live-verified GET users/{cdcId}/promotions/vouchers/{couponId}
    val conditionsText: String? = null,
    val statusAuthority: StatusAuthority = StatusAuthority.SERVER_CONFIRMED,
)

@Serializable
data class VoucherHintSettings(
    val hintBoxTitle: String? = null,
    val hintBoxText: String? = null,
    val teaserVerticalText: String? = null,
)

/**
 * Clearly separates an inactive Rabattmarkerl campaign (HTTP 404 "Artikel nicht gefunden." +
 * public/rabattmarkerl/info HTTP 204) from authentication or network errors.
 */
@Serializable
sealed interface RabattmarkerlState {
    @Serializable
    data class ActiveCampaign(
        val collectedAmount: Int,
        val collectFromIso: String,
        val collectToIso: String,
        val useFromIso: String,
        val useToIso: String,
        val digitalCollectingEnabled: Boolean,
        val observedAtEpochMs: Long,
    ) : RabattmarkerlState

    @Serializable
    data class NoActiveCampaign(
        val httpStatus: Int,
        val serverMessage: String?,
        val publicInfoReturned204: Boolean = true,
        val digitalCollectingPropertyEnabled: Boolean = false,
        val observedAtEpochMs: Long,
    ) : RabattmarkerlState

    @Serializable
    data class ApiOrNetworkError(
        val httpStatus: Int?,
        val redactedError: String,
        val observedAtEpochMs: Long,
    ) : RabattmarkerlState
}

@Serializable
data class CheckoutJokerProperties(
    val printBon: Boolean = true,
    val promoAutoRedemption: Boolean = true,
    val numberOfSelectedJokers: Int = 0,
    val digitalRabattmarkerl: Boolean = false,
)

@Serializable
enum class PromotionChangeKind {
    NEWLY_OBSERVED,
    REDEEMED_SERVER_CONFIRMED,
    EXPIRED_PAST_VALID_TO,
    DISAPPEARED_WITHOUT_REDEMPTION_EVIDENCE,
    VALIDITY_OR_TERMS_UPDATED,
    SCRATCH_STATE_CHANGED,
}

@Serializable
data class PromotionChangeEvent(
    val eventId: String,
    val category: BenefitCategory,
    val promotionId: String,
    val title: String,
    val changeKind: PromotionChangeKind,
    val authority: StatusAuthority,
    val summary: String,
    val observedAtEpochMs: Long,
    val identityFingerprint: String?,
)
