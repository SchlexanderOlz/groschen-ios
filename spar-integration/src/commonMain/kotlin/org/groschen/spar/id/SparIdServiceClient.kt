package org.groschen.spar.id

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.groschen.core.model.DtoValidationReport
import org.groschen.core.model.Redactor
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.http.AuthenticatedSparHttpClient

class SparIdServiceException(
    rawMessage: String,
    val httpStatus: Int? = null,
) : RuntimeException(Redactor.redactText(rawMessage))

data class SparIdRecord(
    val auid: String,
    val userSecret: String,
    val appId: String = DEFAULT_APP_ID,
    val sourceMethod: String = "GET",
) {
    override fun toString(): String =
        "SparIdRecord(auid=${Redactor.REDACTED}, userSecret=${Redactor.REDACTED}, appId=$appId, source=$sourceMethod)"

    companion object {
        const val DEFAULT_APP_ID = "at.spar.mapp"
    }
}

/**
 * Adapter for SPAR ID Service v3/v2 (`/mobile/b2c/ids/v3/spar-app-at/v2/users/{cdcId}`).
 *
 * Performs `GET` first and falls back to `POST {"appid":"at.spar.mapp"}` on HTTP 404 when
 * [allowCreatePost] is true.
 */
class SparIdServiceClient(
    private val httpClient: AuthenticatedSparHttpClient,
    private val configProvider: () -> SparInteropConfig,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun getExistingIdentity(cdcUid: String): SparIdRecord? {
        require(cdcUid.isNotBlank()) { "cdcUid is required for SPAR ID Service lookup." }
        val cfg = configProvider()
        val resp = httpClient.request(
            endpointKey = "spar_id_get",
            method = "GET",
            baseUrl = cfg.idsBaseUrl,
            relativePath = "users/$cdcUid",
            authenticated = true,
            dtoValidator = ::validateIdResponseDto,
        )
        if (resp.statusCode == 404) return null
        if (!resp.isSuccess2xx) {
            throw SparIdServiceException(
                "SPAR ID Service GET failed (HTTP ${resp.statusCode}): ${resp.error ?: "unknown"}",
                httpStatus = resp.statusCode,
            )
        }
        return parseRecord(resp.bodyText, sourceMethod = "GET")
    }

    suspend fun initializeIdentity(
        cdcUid: String,
        appId: String = SparIdRecord.DEFAULT_APP_ID,
        allowCreatePost: Boolean = true,
    ): SparIdRecord {
        val existing = getExistingIdentity(cdcUid)
        if (existing != null) return existing

        if (!allowCreatePost) {
            throw SparIdServiceException(
                "SPAR ID Service returned 404 (not provisioned) and POST creation is disabled.",
                httpStatus = 404,
            )
        }

        val cfg = configProvider()
        val postBody = buildJsonObject { put("appid", appId) }.toString()
        val resp = httpClient.request(
            endpointKey = "spar_id_post",
            method = "POST",
            baseUrl = cfg.idsBaseUrl,
            relativePath = "users/$cdcUid",
            authenticated = true,
            jsonBody = postBody,
            dtoValidator = ::validateIdResponseDto,
        )
        if (!resp.isSuccess2xx) {
            throw SparIdServiceException(
                "SPAR ID Service POST provisioning failed (HTTP ${resp.statusCode}): ${resp.error ?: "unknown"}",
                httpStatus = resp.statusCode,
            )
        }
        return parseRecord(resp.bodyText, appId = appId, sourceMethod = "POST")
    }

    private fun parseRecord(
        rawJson: String,
        appId: String = SparIdRecord.DEFAULT_APP_ID,
        sourceMethod: String,
    ): SparIdRecord {
        val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrElse {
            throw SparIdServiceException("SPAR ID Service returned malformed JSON.")
        }
        val auid = obj["auid"]?.jsonPrimitive?.contentOrNull
        val secret = obj["userSecret"]?.jsonPrimitive?.contentOrNull
        if (auid.isNullOrBlank() || secret.isNullOrBlank()) {
            throw SparIdServiceException("SPAR ID Service response lacked required auid or userSecret.")
        }
        return SparIdRecord(
            auid = auid,
            userSecret = secret,
            appId = appId,
            sourceMethod = sourceMethod,
        )
    }

    private fun validateIdResponseDto(rawJson: String): DtoValidationReport {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        val expected = setOf("auid", "userSecret")
        val actual = obj.keys
        val errors = mutableListOf<String>()
        if (obj["auid"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) errors += "Missing non-empty auid"
        if (obj["userSecret"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) errors += "Missing non-empty userSecret"
        return DtoValidationReport(
            dtoName = "IdServicePostUserResponse",
            isValid = errors.isEmpty(),
            schemaErrors = errors,
            presentExpectedFields = (actual intersect expected).sorted(),
            missingExpectedFields = (expected - actual).sorted(),
            extraUnmodeledFields = (actual - expected).sorted(),
        )
    }
}
