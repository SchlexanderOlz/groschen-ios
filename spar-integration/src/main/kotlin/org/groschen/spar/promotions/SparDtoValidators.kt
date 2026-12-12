package org.groschen.spar.promotions

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.groschen.core.model.DtoValidationReport
import org.groschen.core.model.ViennaTime

/**
 * DTO schema validators matching verified `at.spar.app` v27.0.0 models and live production responses
 * (including live-verified `JokerDetailsResponse`, `CouponDetailsResponse`, and `ReceiptsAndDepositsResponse`).
 */
object SparDtoValidators {
    private val json = Json { ignoreUnknownKeys = true }

    private val featureFlagExpected = setOf(
        "productWorldEnabled",
        "qrCode",
        "preferredUser",
        "eanCodeScan",
        "shoppingListEnabled",
        "pwSmartSearch",
        "preorderEnabled",
        "consentCenterEnabled",
        "giftJokersEnabled",
        "autofill",
        "designV2Enabled",
    )

    private val propertyServiceExpected = setOf(
        "printBon",
        "promoAutoRedemption",
        "numberOfSelectedJokers",
        "digitalRabattmarkerl",
    )

    private val jokersOverviewExpected = setOf("image", "jokers", "revenue", "purchase")

    private val jokerDetailExpected = setOf(
        "id",
        "title",
        "description",
        "image",
        "validFrom",
        "validTo",
        "validAt",
        "validAtType",
        "redeemable",
        "conditionsText",
        "promotionType",
        "transferType",
        "isScratched",
    )

    private val couponsResponseExpected = setOf("items", "voucherSettings")

    private val couponDetailExpected = setOf(
        "id",
        "screenTitle",
        "title",
        "description",
        "thumbnail",
        "image",
        "priceText",
        "priceDescription",
        "preview",
        "validFrom",
        "validTo",
        "validAt",
        "validAtType",
        "redeemable",
        "conditionsText",
        "promotionType",
        "isScratched",
    )

    private val discountResponseExpected = setOf(
        "amount",
        "collectFrom",
        "collectTo",
        "useFrom",
        "useTo",
        "backgroundImage",
        "iconImage",
        "detailIcon",
        "bookletImage",
        "progressBar",
        "previewType",
        "members",
        "transactions",
    )

    private val receiptsAndDepositsExpected = setOf("receipt", "banners")

    fun validateFeatureFlags(rawJson: String): DtoValidationReport =
        validateObject(rawJson, "FeatureFlagsDto", featureFlagExpected) { obj, errors ->
            for (k in featureFlagExpected) {
                val el = obj[k] ?: continue
                if (el is JsonPrimitive && el.contentOrNull != null && el.booleanOrNull == null) {
                    errors += "FeatureFlagsDto.$k must be boolean"
                }
            }
        }

    fun validatePropertyService(rawJson: String): DtoValidationReport =
        validateObject(rawJson, "PropertyServiceResponse", propertyServiceExpected) { obj, errors ->
            for (k in listOf("printBon", "promoAutoRedemption", "digitalRabattmarkerl")) {
                val el = obj[k] ?: continue
                if (el is JsonPrimitive && el.contentOrNull != null && el.booleanOrNull == null) {
                    errors += "PropertyServiceResponse.$k must be boolean"
                }
            }
            val n = (obj["numberOfSelectedJokers"] as? JsonPrimitive)?.intOrNull
            if (obj["numberOfSelectedJokers"] != null && (n == null || n !in 0..4)) {
                errors += "PropertyServiceResponse.numberOfSelectedJokers must be integer in 0..4"
            }
        }

    fun validateJokersOverview(rawJson: String): DtoValidationReport =
        validateObject(rawJson, "JokersOverviewResponse", jokersOverviewExpected) { obj, errors ->
            val arr = obj["jokers"] as? JsonArray
            if (arr == null) {
                errors += "JokersOverviewResponse.jokers must be an array"
                return@validateObject
            }
            arr.forEachIndexed { idx, el ->
                val item = el as? JsonObject
                if (item == null) {
                    errors += "jokers[$idx] must be an object"
                    return@forEachIndexed
                }
                for (req in listOf("id", "validFrom", "validTo", "promotionType")) {
                    if ((item[req] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()) {
                        errors += "jokers[$idx].$req missing"
                    }
                }
                for (dt in listOf("validFrom", "validTo")) {
                    val v = (item[dt] as? JsonPrimitive)?.contentOrNull
                    if (!v.isNullOrBlank() && ViennaTime.parseIsoToInstantOrNull(v) == null) {
                        errors += "jokers[$idx].$dt is not valid ISO-8601"
                    }
                }
            }
        }

    fun validateJokerDetail(rawJson: String): DtoValidationReport =
        validateObject(rawJson, "JokerDetailsResponse", jokerDetailExpected) { obj, errors ->
            for (req in listOf("id", "title", "validFrom", "validTo")) {
                if ((obj[req] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()) {
                    errors += "JokerDetailsResponse.$req missing"
                }
            }
        }

    fun validateCouponsOverview(rawJson: String): DtoValidationReport =
        validateObject(rawJson, "CouponsResponse", couponsResponseExpected) { obj, errors ->
            val items = obj["items"]
            if (items != null && items !is JsonArray) {
                errors += "CouponsResponse.items must be array or null"
                return@validateObject
            }
            (items as? JsonArray)?.forEachIndexed { idx, el ->
                val item = el as? JsonObject
                if (item == null) {
                    errors += "items[$idx] must be an object"
                    return@forEachIndexed
                }
                for (req in listOf("id", "validFrom", "validTo")) {
                    if ((item[req] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()) {
                        errors += "items[$idx].$req missing"
                    }
                }
                if (item["validAtType"] !is JsonArray) {
                    errors += "items[$idx].validAtType missing or not array"
                }
            }
        }

    fun validateCouponDetail(rawJson: String): DtoValidationReport =
        validateObject(rawJson, "CouponDetailsResponse", couponDetailExpected) { obj, errors ->
            for (req in listOf("id", "title", "validFrom", "validTo")) {
                if ((obj[req] as? JsonPrimitive)?.contentOrNull.isNullOrBlank()) {
                    errors += "CouponDetailsResponse.$req missing"
                }
            }
        }

    fun validateDiscountResponse(rawJson: String): DtoValidationReport =
        validateObject(rawJson, "DiscountResponse", discountResponseExpected) { obj, errors ->
            if ((obj["amount"] as? JsonPrimitive)?.intOrNull == null) {
                errors += "DiscountResponse.amount must be integer"
            }
            for (dt in listOf("collectFrom", "collectTo", "useFrom", "useTo")) {
                val v = (obj[dt] as? JsonPrimitive)?.contentOrNull
                if (ViennaTime.parseIsoToInstantOrNull(v) == null) {
                    errors += "DiscountResponse.$dt must be valid ISO-8601"
                }
            }
        }

    fun validateReceiptsAndDeposits(rawJson: String): DtoValidationReport =
        validateObject(rawJson, "ReceiptsAndDepositsResponse", receiptsAndDepositsExpected) { obj, errors ->
            if (obj["receipt"] !is JsonArray) {
                errors += "ReceiptsAndDepositsResponse.receipt must be an array"
            }
        }

    private fun validateObject(
        rawJson: String,
        dtoName: String,
        expectedFields: Set<String>,
        block: (JsonObject, MutableList<String>) -> Unit,
    ): DtoValidationReport {
        val parsed = runCatching { json.parseToJsonElement(rawJson) }.getOrNull()
        if (parsed !is JsonObject) {
            return DtoValidationReport(
                dtoName = dtoName,
                isValid = false,
                schemaErrors = listOf("$dtoName payload is not a JSON object"),
                missingExpectedFields = expectedFields.sorted(),
            )
        }
        val errors = mutableListOf<String>()
        block(parsed, errors)
        val actual = parsed.keys
        return DtoValidationReport(
            dtoName = dtoName,
            isValid = errors.isEmpty(),
            schemaErrors = errors,
            presentExpectedFields = (actual intersect expectedFields).sorted(),
            missingExpectedFields = (expectedFields - actual).sorted(),
            extraUnmodeledFields = (actual - expectedFields).sorted(),
        )
    }
}
