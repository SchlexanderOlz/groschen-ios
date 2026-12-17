package org.groschen.spar.promotions

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.CheckoutJokerProperties
import org.groschen.core.model.JokerBenefit
import org.groschen.core.model.RabattmarkerlState
import org.groschen.core.model.Redactor
import org.groschen.core.model.StatusAuthority
import org.groschen.core.model.VoucherBenefit
import org.groschen.core.model.VoucherHintSettings
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.util.runCatchingExceptCancellation

data class JokersFetchResult(
    val bannerImageUrl: String?,
    val jokers: List<JokerBenefit>,
    val hasPurchaseUnlockCampaign: Boolean,
    val hasRevenueUnlockCampaign: Boolean,
)

data class VouchersFetchResult(
    val vouchers: List<VoucherBenefit>,
    val hintSettings: VoucherHintSettings?,
)

data class FeatureFlagsSnapshot(
    val qrCodeCheckout: Boolean = false,
    val eanCodeScan: Boolean = false,
    val productWorldEnabled: Boolean = false,
    val shoppingListEnabled: Boolean = false,
    val preorderEnabled: Boolean = false,
    val giftJokersEnabled: Boolean = false,
    val designV2Enabled: Boolean = false,
)

data class RawReceiptResponseItem(
    val receiptReference: String?,
    val transactionIsoOrDate: String?,
    val storeLabel: String?,
    val grossTotalTextOrCents: Long?,
    val serverConfirmedSavingsCents: Long?,
    val redactedItemJson: String,
)

data class ReceiptsFetchResult(
    val httpStatus: Int?,
    val succeeded: Boolean,
    val items: List<RawReceiptResponseItem>,
    val errorSummary: String? = null,
)

/**
 * Live-verified SPAR Austria promotions, benefit details, Rabattmarkerl, checkout properties,
 * and read-only receipts client.
 */
class SparPromotionsService(
    private val httpClient: AuthenticatedSparHttpClient,
    private val configProvider: () -> SparInteropConfig,
    private val serverClock: ServerTimeClock,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchFeatureFlags(cdcUid: String): FeatureFlagsSnapshot {
        val cfg = configProvider()
        val resp = httpClient.request(
            endpointKey = "user_features",
            method = "GET",
            baseUrl = cfg.appBaseUrl,
            relativePath = "users/$cdcUid/features",
            dtoValidator = SparDtoValidators::validateFeatureFlags,
        )
        if (!resp.isSuccess2xx) return FeatureFlagsSnapshot()
        val obj = runCatching { json.parseToJsonElement(resp.bodyText).jsonObject }.getOrNull()
            ?: return FeatureFlagsSnapshot()
        return FeatureFlagsSnapshot(
            qrCodeCheckout = obj["qrCode"]?.jsonPrimitive?.booleanOrNull ?: false,
            eanCodeScan = obj["eanCodeScan"]?.jsonPrimitive?.booleanOrNull ?: false,
            productWorldEnabled = obj["productWorldEnabled"]?.jsonPrimitive?.booleanOrNull ?: false,
            shoppingListEnabled = obj["shoppingListEnabled"]?.jsonPrimitive?.booleanOrNull ?: false,
            preorderEnabled = obj["preorderEnabled"]?.jsonPrimitive?.booleanOrNull ?: false,
            giftJokersEnabled = obj["giftJokersEnabled"]?.jsonPrimitive?.booleanOrNull ?: false,
            designV2Enabled = obj["designV2Enabled"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }

    suspend fun fetchJokersOverview(cdcUid: String): JokersFetchResult {
        val cfg = configProvider()
        val resp = httpClient.request(
            endpointKey = "user_jokers",
            method = "GET",
            baseUrl = cfg.appBaseUrl,
            relativePath = "users/$cdcUid/jokers",
            dtoValidator = SparDtoValidators::validateJokersOverview,
        )
        if (!resp.isSuccess2xx) {
            throw IllegalStateException(
                "Joker retrieval failed (HTTP ${resp.statusCode}): ${Redactor.redactText(resp.error ?: "unknown")}"
            )
        }
        val obj = json.parseToJsonElement(resp.bodyText).jsonObject
        val topImage = obj["image"]?.jsonPrimitive?.contentOrNull
        val items = (obj["jokers"] as? JsonArray)?.mapNotNull { el ->
            val j = el as? JsonObject ?: return@mapNotNull null
            val id = j["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val validFrom = j["validFrom"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val validTo = j["validTo"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val promoType = j["promotionType"]?.jsonPrimitive?.contentOrNull ?: "joker"
            JokerBenefit(
                id = id,
                promotionType = promoType,
                validFromIso = validFrom,
                validToIso = validTo,
                isScratched = j["isScratched"]?.jsonPrimitive?.booleanOrNull ?: false,
                redeemed = j["redeemed"]?.jsonPrimitive?.booleanOrNull ?: false,
                redeemedDateIso = j["redeemedDate"]?.jsonPrimitive?.contentOrNull,
                transferType = j["transferType"]?.jsonPrimitive?.intOrNull,
                imageUrl = j["image"]?.jsonPrimitive?.contentOrNull ?: topImage,
                statusAuthority = StatusAuthority.SERVER_CONFIRMED,
            )
        }.orEmpty()

        return JokersFetchResult(
            bannerImageUrl = topImage,
            jokers = items,
            hasPurchaseUnlockCampaign = obj["purchase"] != null && obj["purchase"] !is kotlinx.serialization.json.JsonNull,
            hasRevenueUnlockCampaign = obj["revenue"] != null && obj["revenue"] !is kotlinx.serialization.json.JsonNull,
        )
    }

    /**
     * Live-verified `GET users/{cdcId}/promotions/jokers/{jokerId}` (`JokerDetailsResponse`).
     * Merges server-provided `title`, `conditionsText`, `validAt`, and `validAtType` into [existing].
     */
    suspend fun fetchJokerDetail(cdcUid: String, existing: JokerBenefit): JokerBenefit {
        val cfg = configProvider()
        val resp = httpClient.request(
            endpointKey = "joker_detail",
            method = "GET",
            baseUrl = cfg.appBaseUrl,
            relativePath = "users/$cdcUid/promotions/jokers/${existing.id}",
            dtoValidator = SparDtoValidators::validateJokerDetail,
        )
        if (!resp.isSuccess2xx) {
            throw IllegalStateException("Joker detail lookup failed (HTTP ${resp.statusCode}).")
        }
        val obj = json.parseToJsonElement(resp.bodyText).jsonObject
        val validAtTypes = (obj["validAtType"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            .orEmpty()
        return existing.copy(
            detailTitle = obj["title"]?.jsonPrimitive?.contentOrNull ?: existing.detailTitle,
            detailDescription = obj["description"]?.jsonPrimitive?.contentOrNull ?: existing.detailDescription,
            conditionsText = obj["conditionsText"]?.jsonPrimitive?.contentOrNull ?: existing.conditionsText,
            validAtText = obj["validAt"]?.jsonPrimitive?.contentOrNull ?: existing.validAtText,
            validAtTypes = validAtTypes.ifEmpty { existing.validAtTypes },
            imageUrl = obj["image"]?.jsonPrimitive?.contentOrNull ?: existing.imageUrl,
            statusAuthority = StatusAuthority.SERVER_CONFIRMED,
        )
    }

    suspend fun fetchVouchersOverview(cdcUid: String): VouchersFetchResult {
        val cfg = configProvider()
        val resp = httpClient.request(
            endpointKey = "user_coupons",
            method = "GET",
            baseUrl = cfg.appBaseUrl,
            relativePath = "users/$cdcUid/promotions/vouchers",
            dtoValidator = SparDtoValidators::validateCouponsOverview,
        )
        if (!resp.isSuccess2xx) {
            throw IllegalStateException(
                "Voucher retrieval failed (HTTP ${resp.statusCode}): ${Redactor.redactText(resp.error ?: "unknown")}"
            )
        }
        val obj = json.parseToJsonElement(resp.bodyText).jsonObject
        val items = (obj["items"] as? JsonArray)?.mapNotNull { el ->
            val v = el as? JsonObject ?: return@mapNotNull null
            val id = v["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val validFrom = v["validFrom"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val validTo = v["validTo"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val validTypes = (v["validAtType"] as? JsonArray)
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty()
            VoucherBenefit(
                id = id,
                title = v["title"]?.jsonPrimitive?.contentOrNull ?: "Gutschein #$id",
                description = v["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                priceText = v["priceText"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                validFromIso = validFrom,
                validToIso = validTo,
                redeemableCount = v["redeemable"]?.jsonPrimitive?.intOrNull,
                validAtTypes = validTypes,
                isScratched = v["isScratched"]?.jsonPrimitive?.booleanOrNull ?: false,
                isPreview = v["preview"]?.jsonPrimitive?.booleanOrNull ?: false,
                order = v["order"]?.jsonPrimitive?.intOrNull,
                promotionType = v["promotionType"]?.jsonPrimitive?.contentOrNull ?: "voucher",
                thumbnailUrl = v["thumbnail"]?.jsonPrimitive?.contentOrNull,
                statusAuthority = StatusAuthority.SERVER_CONFIRMED,
            )
        }.orEmpty()

        val settingsObj = obj["voucherSettings"] as? JsonObject
        val settings = settingsObj?.let {
            VoucherHintSettings(
                hintBoxTitle = it["hintBoxTitle"]?.jsonPrimitive?.contentOrNull,
                hintBoxText = it["hintBoxText"]?.jsonPrimitive?.contentOrNull,
                teaserVerticalText = it["teaserVerticalText"]?.jsonPrimitive?.contentOrNull,
            )
        }

        return VouchersFetchResult(vouchers = items, hintSettings = settings)
    }

    /**
     * Live-verified `GET users/{cdcId}/promotions/vouchers/{couponId}` (`CouponDetailsResponse`).
     * Retrieves server-authoritative `conditionsText`, `priceDescription`, `validAt`, and high-res `image`.
     */
    suspend fun fetchVoucherDetail(cdcUid: String, existing: VoucherBenefit): VoucherBenefit {
        val cfg = configProvider()
        val resp = httpClient.request(
            endpointKey = "voucher_detail",
            method = "GET",
            baseUrl = cfg.appBaseUrl,
            relativePath = "users/$cdcUid/promotions/vouchers/${existing.id}",
            dtoValidator = SparDtoValidators::validateCouponDetail,
        )
        if (!resp.isSuccess2xx) {
            throw IllegalStateException("Voucher detail lookup failed (HTTP ${resp.statusCode}).")
        }
        val obj = json.parseToJsonElement(resp.bodyText).jsonObject
        val validTypes = (obj["validAtType"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            .orEmpty()
        return existing.copy(
            title = obj["title"]?.jsonPrimitive?.contentOrNull ?: existing.title,
            description = obj["description"]?.jsonPrimitive?.contentOrNull ?: existing.description,
            priceText = obj["priceText"]?.jsonPrimitive?.contentOrNull ?: existing.priceText,
            priceDescription = obj["priceDescription"]?.jsonPrimitive?.contentOrNull ?: existing.priceDescription,
            validAtText = obj["validAt"]?.jsonPrimitive?.contentOrNull ?: existing.validAtText,
            validAtTypes = validTypes.ifEmpty { existing.validAtTypes },
            redeemableCount = obj["redeemable"]?.jsonPrimitive?.intOrNull ?: existing.redeemableCount,
            conditionsText = obj["conditionsText"]?.jsonPrimitive?.contentOrNull ?: existing.conditionsText,
            detailImageUrl = obj["image"]?.jsonPrimitive?.contentOrNull ?: existing.detailImageUrl,
            statusAuthority = StatusAuthority.SERVER_CONFIRMED,
        )
    }

    /**
     * Queries Rabattmarkerl campaign details and clearly separates "no active campaign"
     * (HTTP 404 "Artikel nicht gefunden." + `public/rabattmarkerl/info` HTTP 204) from actual API errors.
     */
    suspend fun fetchRabattmarkerlStatus(
        cdcUid: String,
        digitalCollectingPropertyEnabled: Boolean = false,
    ): RabattmarkerlState {
        val cfg = configProvider()
        val nowMs = serverClock.nowEpochMillis()
        val resp = httpClient.request(
            endpointKey = "user_rabattmarkerl",
            method = "GET",
            baseUrl = cfg.appBaseUrl,
            relativePath = "users/$cdcUid/rabattmarkerl/details",
            dtoValidator = SparDtoValidators::validateDiscountResponse,
        )

        if (resp.isSuccess2xx && resp.statusCode != 204 && resp.bodyText.isNotBlank()) {
            val obj = runCatching { json.parseToJsonElement(resp.bodyText).jsonObject }.getOrNull()
            if (obj != null) {
                return RabattmarkerlState.ActiveCampaign(
                    collectedAmount = obj["amount"]?.jsonPrimitive?.intOrNull ?: 0,
                    collectFromIso = obj["collectFrom"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    collectToIso = obj["collectTo"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    useFromIso = obj["useFrom"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    useToIso = obj["useTo"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    digitalCollectingEnabled = digitalCollectingPropertyEnabled,
                    observedAtEpochMs = nowMs,
                )
            }
        }

        if (resp.statusCode == 404 || resp.statusCode == 204) {
            val errObj = runCatching { json.parseToJsonElement(resp.bodyText).jsonObject }.getOrNull()
            val firstErrText = (errObj?.get("errors") as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull }

            // Cross-check unauthenticated public/rabattmarkerl/info (204 = confirmed no active campaign)
            val publicInfoResp = runCatchingExceptCancellation {
                httpClient.request(
                    endpointKey = "public_rabattmarkerl_info",
                    method = "GET",
                    baseUrl = cfg.appBaseUrl,
                    relativePath = "public/rabattmarkerl/info?scheme=light",
                    authenticated = false,
                )
            }.getOrNull()

            return RabattmarkerlState.NoActiveCampaign(
                httpStatus = resp.statusCode ?: 404,
                serverMessage = firstErrText ?: "Derzeit läuft keine aktive Rabattmarkerl-Sammelaktion.",
                publicInfoReturned204 = publicInfoResp?.statusCode == 204 || resp.statusCode == 204,
                digitalCollectingPropertyEnabled = digitalCollectingPropertyEnabled,
                observedAtEpochMs = nowMs,
            )
        }

        return RabattmarkerlState.ApiOrNetworkError(
            httpStatus = resp.statusCode,
            redactedError = Redactor.redactText(resp.error ?: "Unbekannter API-Fehler"),
            observedAtEpochMs = nowMs,
        )
    }

    suspend fun fetchCheckoutProperties(cdcUid: String): CheckoutJokerProperties {
        val cfg = configProvider()
        val resp = httpClient.request(
            endpointKey = "user_properties",
            method = "GET",
            baseUrl = cfg.propertiesBaseUrl,
            relativePath = "users/$cdcUid/properties",
            dtoValidator = SparDtoValidators::validatePropertyService,
        )
        if (!resp.isSuccess2xx) {
            throw IllegalStateException("Property Service GET failed (HTTP ${resp.statusCode}).")
        }
        return parseProperties(resp.bodyText)
    }

    /**
     * Updates checkout Joker auto-redemption or manual 0..4 Joker count on Property Service
     * (`POST properties/v3/spar-app-at/v1/users/{cdcId}/properties`, matching `x34.java` & `j84.java`).
     */
    suspend fun updateCheckoutJokerSelection(
        cdcUid: String,
        promoAutoRedemption: Boolean,
        numberOfSelectedJokers: Int,
    ): CheckoutJokerProperties {
        require(numberOfSelectedJokers in 0..4) { "Selected Joker count must be between 0 and 4." }
        val cfg = configProvider()
        val effectiveCount = if (promoAutoRedemption) 0 else numberOfSelectedJokers
        val payload = buildJsonObject {
            put("promoAutoRedemption", promoAutoRedemption)
            put("numberOfSelectedJokers", effectiveCount)
        }.toString()

        val resp = httpClient.request(
            endpointKey = "update_user_properties",
            method = "POST",
            baseUrl = cfg.propertiesBaseUrl,
            relativePath = "users/$cdcUid/properties",
            jsonBody = payload,
            dtoValidator = SparDtoValidators::validatePropertyService,
        )
        if (!resp.isSuccess2xx) {
            throw IllegalStateException("Property Service update failed (HTTP ${resp.statusCode}).")
        }
        return if (resp.bodyText.isNotBlank()) {
            runCatching { parseProperties(resp.bodyText) }.getOrDefault(
                CheckoutJokerProperties(
                    promoAutoRedemption = promoAutoRedemption,
                    numberOfSelectedJokers = effectiveCount,
                )
            )
        } else {
            CheckoutJokerProperties(
                promoAutoRedemption = promoAutoRedemption,
                numberOfSelectedJokers = effectiveCount,
            )
        }
    }

    /**
     * Fetches official read-only CMS Joker terms (`GET public/joker/terms/0?scheme=light`)
     * and converts simple HTML paragraphs into clean readable plain text without inventing rules.
     */
    suspend fun fetchOfficialJokerTermsPlainText(): String? {
        val cfg = configProvider()
        val resp = httpClient.request(
            endpointKey = "public_joker_terms",
            method = "GET",
            baseUrl = cfg.appBaseUrl,
            relativePath = "public/joker/terms/0?scheme=light",
            authenticated = false,
        )
        if (!resp.isSuccess2xx || resp.bodyText.isBlank()) return null
        val html = runCatching {
            json.parseToJsonElement(resp.bodyText).jsonObject["terms"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: return null

        return html
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<head[\\s\\S]*?</head>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n\n")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .lines()
            .joinToString("\n") { it.trim() }
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    /**
     * Live-verified read-only `GET users/{cdcId}/receiptsanddeposits` (`{"receipt": [], "banners": ...}`).
     *
     * Never invents savings values: `serverConfirmedSavingsCents` is populated ONLY when an
     * explicit unambiguous integer/decimal discount total field is present on the server item.
     */
    suspend fun fetchReceiptsReadOnly(cdcUid: String): ReceiptsFetchResult {
        val cfg = configProvider()
        val resp = httpClient.request(
            endpointKey = "user_receipts_get",
            method = "GET",
            baseUrl = cfg.appBaseUrl,
            relativePath = "users/$cdcUid/receiptsanddeposits",
            dtoValidator = SparDtoValidators::validateReceiptsAndDeposits,
        )
        if (!resp.isSuccess2xx) {
            return ReceiptsFetchResult(
                httpStatus = resp.statusCode,
                succeeded = false,
                items = emptyList(),
                errorSummary = Redactor.redactText(resp.error ?: "HTTP ${resp.statusCode}"),
            )
        }

        val root = runCatching { json.parseToJsonElement(resp.bodyText).jsonObject }.getOrNull()
            ?: return ReceiptsFetchResult(resp.statusCode, false, emptyList(), "Malformed JSON response")

        val receiptArr = root["receipt"] as? JsonArray ?: JsonArray(emptyList())
        val parsedItems = receiptArr.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val ref = listOf("bonId", "id", "receiptId", "receiptNumber")
                .firstNotNullOfOrNull { k -> obj[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } }
            val dateStr = listOf("date", "timestamp", "purchaseDate", "createdAt", "transactionDate")
                .firstNotNullOfOrNull { k -> obj[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } }
            val storeStr = listOf("shopName", "storeName", "marketName", "location")
                .firstNotNullOfOrNull { k -> obj[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } }

            val grossCents = extractExplicitEuroFieldToCents(obj, listOf("totalAmount", "total", "grossAmount", "sum"))
            val explicitSavingsCents = extractExplicitEuroFieldToCents(
                obj,
                listOf("totalSavings", "savedAmount", "totalDiscount", "discountSum"),
            )

            RawReceiptResponseItem(
                receiptReference = ref,
                transactionIsoOrDate = dateStr,
                storeLabel = storeStr,
                grossTotalTextOrCents = grossCents,
                serverConfirmedSavingsCents = explicitSavingsCents,
                redactedItemJson = Redactor.redactJsonElement(obj).toString(),
            )
        }

        return ReceiptsFetchResult(
            httpStatus = resp.statusCode,
            succeeded = true,
            items = parsedItems,
        )
    }

    private fun extractExplicitEuroFieldToCents(obj: JsonObject, keys: List<String>): Long? {
        for (k in keys) {
            val prim = obj[k] as? kotlinx.serialization.json.JsonPrimitive ?: continue
            val raw = prim.contentOrNull ?: continue
            val parsed = org.groschen.core.model.EuroAmount.parseOrNull(raw)
            if (parsed != null) return parsed.cents
        }
        return null
    }

    private fun parseProperties(rawJson: String): CheckoutJokerProperties {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        return CheckoutJokerProperties(
            printBon = obj["printBon"]?.jsonPrimitive?.booleanOrNull ?: true,
            promoAutoRedemption = obj["promoAutoRedemption"]?.jsonPrimitive?.booleanOrNull ?: true,
            numberOfSelectedJokers = (obj["numberOfSelectedJokers"]?.jsonPrimitive?.intOrNull ?: 0).coerceIn(0, 4),
            digitalRabattmarkerl = obj["digitalRabattmarkerl"]?.jsonPrimitive?.booleanOrNull ?: false,
        )
    }
}
