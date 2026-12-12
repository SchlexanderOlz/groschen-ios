package org.groschen.spar.auth

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import java.util.TreeMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.Redactor
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.diagnostics.ResearchDiagnosticRecorder

open class CdcException(
    rawMessage: String,
    val errorCode: Int? = null,
    val callId: String? = null,
    cause: Throwable? = null,
) : RuntimeException(Redactor.redactText(rawMessage), cause)

class CdcConfigurationException(rawMessage: String) : CdcException(rawMessage)
class CdcAuthException(rawMessage: String, errorCode: Int? = null, callId: String? = null) :
    CdcException(rawMessage, errorCode, callId)

class CdcSessionInvalidException(rawMessage: String, errorCode: Int? = null, callId: String? = null) :
    CdcException(rawMessage, errorCode, callId)

class CdcChallengeRequiredException(rawMessage: String, errorCode: Int? = null, callId: String? = null) :
    CdcException(rawMessage, errorCode, callId)

data class CdcSession(
    val cdcUid: String,
    val sessionToken: String,
    val sessionSecret: String,
    val gmid: String? = null,
    val ucid: String? = null,
    val gmidRefreshTimeMs: Long = 0L,
    val isAnonymous: Boolean = true,
    val isVerified: Boolean? = false,
) {
    val isValid: Boolean
        get() = cdcUid.isNotBlank() && sessionToken.isNotBlank() && sessionSecret.isNotBlank()

    override fun toString(): String =
        "CdcSession(uid=${Redactor.REDACTED}, token=${Redactor.REDACTED}, " +
            "secret=${Redactor.REDACTED}, isAnonymous=$isAnonymous, isVerified=$isVerified)"
}

data class RawHttpResponse(
    val statusCode: Int,
    val headers: Map<String, String>,
    val bodyText: String,
)

fun interface FormPostTransport {
    fun executePost(url: String, formEncodedBody: String, headers: Map<String, String>): RawHttpResponse
}

/**
 * SAP Customer Data Cloud (Gigya) client implementing the verified SPAR Austria mobile auth protocol.
 *
 * Privacy & policy guarantees:
 * - Never embeds extracted API keys in source code.
 * - Never sends `androidId` or device hardware identifiers.
 * - Never attempts to bypass CAPTCHA / SAPtcha / anti-bot challenges.
 * - Never triggers background account creation automatically.
 */
class SapCdcClient(
    private val configProvider: () -> SparInteropConfig,
    private val serverClock: ServerTimeClock,
    private val diagnostics: ResearchDiagnosticRecorder? = null,
    private val transport: FormPostTransport = OkHttpFormPostTransport(),
    private val allowHttpSchemeForLocalTests: Boolean = false,
) {
    private val secureRandom = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    var gmid: String? = null
        private set

    @Volatile
    var ucid: String? = null
        private set

    @Volatile
    var gmidRefreshTimeMs: Long = 0L
        private set

    fun seedDeviceTokens(gmid: String?, ucid: String?, refreshTimeMs: Long = 0L) {
        this.gmid = gmid?.takeIf { it.isNotBlank() }
        this.ucid = ucid?.takeIf { it.isNotBlank() }
        this.gmidRefreshTimeMs = refreshTimeMs
    }

    fun handshakeGmid(force: Boolean = false): Pair<String, String> {
        val nowMs = serverClock.nowEpochMillis()
        val curGmid = gmid
        val curUcid = ucid
        if (!force && !curGmid.isNullOrBlank() && !curUcid.isNullOrBlank() && gmidRefreshTimeMs > nowMs) {
            return curGmid to curUcid
        }
        val payload = sendCdcRequest("socialize.getIDs", emptyMap(), anonymous = true)
        val gcid = payload["gcid"]?.jsonPrimitive?.contentOrNull
        val newUcid = payload["ucid"]?.jsonPrimitive?.contentOrNull
        if (gcid.isNullOrBlank() || newUcid.isNullOrBlank()) {
            throw CdcAuthException("socialize.getIDs response lacked required gcid/ucid tokens.")
        }
        val refreshTime = payload["refreshTime"]?.jsonPrimitive?.longOrNull ?: (nowMs + 3_600_000L)
        this.gmid = gcid
        this.ucid = newUcid
        this.gmidRefreshTimeMs = refreshTime
        return gcid to newUcid
    }

    fun registerAnonymousOnboarding(
        username: String,
        password: String,
        termsAccepted: Boolean,
    ): CdcSession {
        val cfg = requireNetworkAndKey()
        if (!termsAccepted) {
            throw CdcConfigurationException("App terms must be explicitly accepted before onboarding.")
        }
        if (username.isBlank() || password.isBlank()) {
            throw CdcAuthException("Onboarding requires non-empty username and password.")
        }
        if (gmid.isNullOrBlank() || ucid.isNullOrBlank()) {
            handshakeGmid()
        }

        val initPayload = sendCdcRequest(
            "accounts.initRegistration",
            mapOf("lang" to cfg.appLanguage),
            anonymous = true,
        )
        val regToken = initPayload["regToken"]?.jsonPrimitive?.contentOrNull
        if (regToken.isNullOrBlank()) {
            throw CdcAuthException("accounts.initRegistration did not return a regToken.")
        }

        val prefsJson = buildJsonObject {
            putJsonObject("terms") {
                putJsonObject("app") {
                    put("isConsentGranted", true)
                }
            }
        }.toString()

        // Zero androidId, zero marketing/advertising consent
        val dataJson = buildJsonObject {
            putJsonObject("consents") {
                put("advertising", false)
            }
        }.toString()

        val regPayload = sendCdcRequest(
            "accounts.register",
            mapOf(
                "regToken" to regToken,
                "email" to "",
                "username" to username,
                "password" to password,
                "finalizeRegistration" to "true",
                "lang" to cfg.appLanguage,
                "preferences" to prefsJson,
                "data" to dataJson,
            ),
            anonymous = true,
        )
        return parseSessionFromAccountResponse(regPayload, isAnonymous = true)
    }

    fun loginExistingAnonymous(username: String, password: String): CdcSession {
        val cfg = requireNetworkAndKey()
        if (username.isBlank() || password.isBlank()) {
            throw CdcAuthException("Stored username and password are required for login.")
        }
        if (gmid.isNullOrBlank() || ucid.isNullOrBlank()) {
            handshakeGmid()
        }

        val prefsJson = buildJsonObject {
            putJsonObject("terms") {
                putJsonObject("app") {
                    put("isConsentGranted", true)
                }
            }
        }.toString()

        val dataJson = buildJsonObject {
            putJsonObject("consents") {
                put("advertising", false)
            }
        }.toString()

        val payload = sendCdcRequest(
            "accounts.login",
            mapOf(
                "loginID" to username,
                "password" to password,
                "lang" to cfg.appLanguage,
                "preferences" to prefsJson,
                "data" to dataJson,
            ),
            anonymous = true,
        )
        return parseSessionFromAccountResponse(payload, isAnonymous = true)
    }

    fun getJwt(
        session: CdcSession,
        expirationSeconds: Int = 86_400,
        fields: String = "UID,isVerified",
    ): String {
        val cfg = requireNetworkAndKey()
        if (!session.isValid) {
            throw CdcSessionInvalidException("Valid SAP CDC session is required to request a JWT.")
        }
        val payload = sendCdcRequest(
            apiName = "accounts.getJWT",
            params = mapOf(
                "UID" to session.cdcUid,
                "lang" to cfg.appLanguage,
                "expiration" to expirationSeconds.toString(),
                "fields" to fields,
            ),
            session = session,
            anonymous = false,
            apiKeyOverride = cfg.effectiveJwtApiKey,
        )
        val idToken = payload["id_token"]?.jsonPrimitive?.contentOrNull
        if (idToken.isNullOrBlank()) {
            throw CdcAuthException("accounts.getJWT response did not contain a valid id_token.")
        }
        return idToken
    }

    fun fetchCustomConsents(session: CdcSession): Map<String, Boolean> {
        val cfg = requireNetworkAndKey()
        if (!session.isValid) {
            throw CdcSessionInvalidException("Valid SAP CDC session is required to query consents.")
        }
        val payload = sendCdcRequest(
            apiName = "accounts.getAccountInfo",
            params = mapOf(
                "UID" to session.cdcUid,
                "lang" to cfg.appLanguage,
                "include" to "preferences",
            ),
            session = session,
            anonymous = false,
            apiKeyOverride = cfg.effectiveJwtApiKey,
        )
        val prefs = payload["preferences"] as? JsonObject ?: return emptyMap()
        val result = linkedMapOf<String, Boolean>()
        for ((k, v) in prefs) {
            val obj = v as? JsonObject ?: continue
            val direct = obj["isConsentGranted"]?.jsonPrimitive?.booleanOrNull
            if (direct != null) {
                result[k] = direct
            } else {
                for ((subK, subV) in obj) {
                    val subObj = subV as? JsonObject ?: continue
                    val subGranted = subObj["isConsentGranted"]?.jsonPrimitive?.booleanOrNull
                    if (subGranted != null) {
                        result["$k.$subK"] = subGranted
                    }
                }
            }
        }
        return result
    }

    fun logout(session: CdcSession): Int {
        val cfg = requireNetworkAndKey()
        if (!session.isValid) return 0
        val payload = sendCdcRequest(
            apiName = "accounts.logout",
            params = emptyMap(),
            session = session,
            anonymous = false,
            apiKeyOverride = cfg.effectiveJwtApiKey,
        )
        return payload["errorCode"]?.jsonPrimitive?.intOrNull ?: 0
    }

    private fun requireNetworkAndKey(): SparInteropConfig {
        val cfg = configProvider()
        if (!cfg.sparNetworkEnabled) {
            throw CdcConfigurationException(
                "SPAR network integration is disabled in Privacy settings (Ledger-Only Mode active)."
            )
        }
        if (cfg.cdcApiKey.isBlank()) {
            throw CdcConfigurationException(
                "SAP CDC API key is not configured. Configure interoperability keys in Identity settings."
            )
        }
        return cfg
    }

    private fun buildEndpointUrl(cfg: SparInteropConfig, apiName: String): String {
        val domain = cfg.cdcApiDomain.trim()
        if (domain.startsWith("http://") || domain.startsWith("https://")) {
            return "${domain.trimEnd('/')}/$apiName"
        }
        val namespace = apiName.substringBefore('.')
        return "https://$namespace.$domain/$apiName"
    }

    private fun sendCdcRequest(
        apiName: String,
        params: Map<String, String>,
        session: CdcSession? = null,
        anonymous: Boolean = false,
        apiKeyOverride: String? = null,
        retryDepth: Int = 0,
    ): JsonObject {
        val cfg = requireNetworkAndKey()
        val effectiveApiKey = (apiKeyOverride?.takeIf { it.isNotBlank() } ?: cfg.cdcApiKey).trim()
        val endpointUrl = buildEndpointUrl(cfg, apiName)
        val uri = URI.create(endpointUrl)
        if (!allowHttpSchemeForLocalTests && !uri.scheme.equals("https", ignoreCase = true)) {
            throw CdcConfigurationException("Only HTTPS endpoints are permitted for SAP CDC.")
        }

        val reqParams = linkedMapOf<String, String>()
        reqParams.putAll(params)
        reqParams["sdk"] = "Groschen_Independent_1.0"
        reqParams["targetEnv"] = "mobile"
        reqParams["httpStatusCodes"] = "false"
        reqParams["format"] = "json"
        reqParams["apiKey"] = effectiveApiKey
        reqParams["nonce"] = "${serverClock.nowEpochMillis()}_${secureRandom.nextInt(Int.MAX_VALUE)}"
        gmid?.takeIf { it.isNotBlank() }?.let { reqParams["gmid"] = it }
        ucid?.takeIf { it.isNotBlank() }?.let { reqParams["ucid"] = it }

        val shouldSign = session != null && session.isValid && !anonymous && !reqParams.containsKey("regToken")
        if (shouldSign && session != null) {
            reqParams["oauth_token"] = session.sessionToken
            reqParams["timestamp"] = serverClock.nowEpochSeconds().toString()
            reqParams["sig"] = computeOAuth1Signature(
                sessionSecretBase64 = session.sessionSecret,
                httpMethod = "POST",
                baseUrl = endpointUrl,
                params = reqParams,
            )
        }

        val encodedBody = buildEncodedQuery(reqParams)
        val headers = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/x-www-form-urlencoded; charset=utf-8",
            "apikey" to effectiveApiKey,
            "User-Agent" to "Groschen/0.1 (Independent Companion)",
        )

        val startNs = System.nanoTime()
        val response = try {
            transport.executePost(endpointUrl, encodedBody, headers)
        } catch (exc: Exception) {
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            diagnostics?.recordApiCall(
                endpointKey = "cdc:$apiName",
                httpMethod = "POST",
                rawUrl = endpointUrl,
                statusCode = null,
                durationMs = elapsedMs,
                remainingQuota = null,
                rawResponseJson = null,
                dtoValidation = null,
                authStatusSummary = if (shouldSign) "OAuth1 signed CDC call" else "Anonymous CDC call",
                rawErrorDetail = exc.message ?: exc.javaClass.simpleName,
                retryCount = retryDepth,
            )
            throw CdcException("Network error contacting SAP CDC ($apiName): ${exc.message}", cause = exc)
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        response.headers.entries.firstOrNull { it.key.equals("Date", ignoreCase = true) }?.value?.let {
            serverClock.syncFromHttpDateHeader(it)
        }

        val payload = runCatching { json.parseToJsonElement(response.bodyText).jsonObject }
            .getOrElse {
                throw CdcException("Non-JSON response from SAP CDC ($apiName, HTTP ${response.statusCode})")
            }

        val errorCode = payload["errorCode"]?.jsonPrimitive?.intOrNull ?: 0

        // Clock skew retry (Gigya 403002) up to 2 times
        if (errorCode == GIGYA_REQUEST_EXPIRED_CODE && retryDepth < 2) {
            return sendCdcRequest(apiName, params, session, anonymous, apiKeyOverride, retryDepth + 1)
        }

        // Invalid GMID recovery once
        if (errorCode in GIGYA_INVALID_GMID_CODES && apiName != "socialize.getIDs" && retryDepth == 0) {
            handshakeGmid(force = true)
            return sendCdcRequest(apiName, params, session, anonymous, apiKeyOverride, retryDepth = 1)
        }

        diagnostics?.recordApiCall(
            endpointKey = "cdc:$apiName",
            httpMethod = "POST",
            rawUrl = endpointUrl,
            statusCode = response.statusCode,
            durationMs = elapsedMs,
            remainingQuota = null,
            rawResponseJson = response.bodyText,
            dtoValidation = null,
            authStatusSummary = if (shouldSign) "OAuth1 signed (KEY_B)" else "Unsigned bootstrap/auth (KEY_A)",
            rawErrorDetail = if (errorCode != 0) "CDC errorCode=$errorCode" else null,
            retryCount = retryDepth,
        )

        checkErrorResponse(payload, apiName)
        return payload
    }

    private fun checkErrorResponse(payload: JsonObject, apiName: String) {
        val errorCode = payload["errorCode"]?.jsonPrimitive?.intOrNull ?: 0
        if (errorCode == 0) return
        val callId = payload["callId"]?.jsonPrimitive?.contentOrNull
        val detail = payload["errorDetails"]?.jsonPrimitive?.contentOrNull
            ?: payload["errorMessage"]?.jsonPrimitive?.contentOrNull
            ?: "CDC error $errorCode"

        if (errorCode in GIGYA_FATAL_SESSION_CODES) {
            throw CdcSessionInvalidException(
                "SAP CDC session invalidated during $apiName (errorCode=$errorCode): $detail",
                errorCode = errorCode,
                callId = callId,
            )
        }
        val lower = detail.lowercase()
        if (errorCode in GIGYA_CHALLENGE_CODES || "captcha" in lower || "saptcha" in lower) {
            throw CdcChallengeRequiredException(
                "SAP CDC demanded interactive challenge verification during $apiName (errorCode=$errorCode). " +
                    "Groschen never attempts to bypass anti-bot or CAPTCHA gates.",
                errorCode = errorCode,
                callId = callId,
            )
        }
        throw CdcAuthException(
            "SAP CDC rejected $apiName (errorCode=$errorCode): $detail",
            errorCode = errorCode,
            callId = callId,
        )
    }

    private fun parseSessionFromAccountResponse(payload: JsonObject, isAnonymous: Boolean): CdcSession {
        val uid = payload["UID"]?.jsonPrimitive?.contentOrNull
        val sessionInfo = payload["sessionInfo"] as? JsonObject
        val sessToken = sessionInfo?.get("sessionToken")?.jsonPrimitive?.contentOrNull
        val sessSecret = sessionInfo?.get("sessionSecret")?.jsonPrimitive?.contentOrNull
        if (uid.isNullOrBlank() || sessToken.isNullOrBlank() || sessSecret.isNullOrBlank()) {
            throw CdcAuthException("SAP CDC account response lacked UID or sessionInfo credentials.")
        }
        val isVerified = payload["isVerified"]?.jsonPrimitive?.booleanOrNull
        return CdcSession(
            cdcUid = uid,
            sessionToken = sessToken,
            sessionSecret = sessSecret,
            gmid = gmid,
            ucid = ucid,
            gmidRefreshTimeMs = gmidRefreshTimeMs,
            isAnonymous = isAnonymous,
            isVerified = isVerified,
        )
    }

    companion object {
        val GIGYA_FATAL_SESSION_CODES = setOf(404000, 403005)
        const val GIGYA_REQUEST_EXPIRED_CODE = 403002
        val GIGYA_INVALID_GMID_CODES = setOf(400006, 400093, 403007)
        val GIGYA_CHALLENGE_CODES = setOf(401020, 401030, 403110, 403120, 403200)

        /**
         * Exact RFC-3986 encoding matching Gigya `UrlUtils.urlEncode` (`-`, `_`, `.`, `~` unescaped,
         * space encoded as `%20`, `+` as `%2B`, `*` as `%2A`).
         */
        fun gigyaUrlEncode(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8.name())
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~")

        /**
         * Lexicographically sorted query string matching Gigya `TreeMap` + `UrlUtils.buildEncodedQuery`.
         */
        fun buildEncodedQuery(params: Map<String, String>): String {
            val sorted = TreeMap(params)
            return sorted.entries.joinToString("&") { (k, v) ->
                "$k=${gigyaUrlEncode(v)}"
            }
        }

        /**
         * SAP CDC mobile OAuth1 HMAC-SHA1 signature matching `SigUtils.getSignature`
         * (Android Base64 flags `URL_SAFE | NO_WRAP` = URL-safe alphabet retaining `=` padding).
         */
        fun computeOAuth1Signature(
            sessionSecretBase64: String,
            httpMethod: String,
            baseUrl: String,
            params: Map<String, String>,
        ): String {
            val uri = URI.create(baseUrl)
            val scheme = uri.scheme.lowercase()
            val host = uri.host.lowercase()
            val portPart = if (uri.port != -1 &&
                !((scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443))
            ) {
                ":${uri.port}"
            } else {
                ""
            }
            val normalizedUrl = "$scheme://$host$portPart${uri.rawPath}"
            val encodedQuery = buildEncodedQuery(params.filterKeys { it != "sig" })
            val baseString = "${httpMethod.uppercase()}&${gigyaUrlEncode(normalizedUrl)}&${gigyaUrlEncode(encodedQuery)}"

            val keyBytes = Base64.getDecoder().decode(sessionSecretBase64.trim())
            val mac = Mac.getInstance("HmacSHA1")
            mac.init(SecretKeySpec(keyBytes, "HmacSHA1"))
            val digest = mac.doFinal(baseString.toByteArray(StandardCharsets.UTF_8))
            return Base64.getUrlEncoder().encodeToString(digest)
        }
    }
}

class OkHttpFormPostTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
        .build(),
) : FormPostTransport {
    private val formMediaType = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()

    override fun executePost(url: String, formEncodedBody: String, headers: Map<String, String>): RawHttpResponse {
        val builder = Request.Builder()
            .url(url)
            .post(formEncodedBody.toRequestBody(formMediaType))
        headers.forEach { (k, v) -> builder.header(k, v) }

        client.newCall(builder.build()).execute().use { resp ->
            val respHeaders = linkedMapOf<String, String>()
            for (i in 0 until resp.headers.size) {
                respHeaders[resp.headers.name(i)] = resp.headers.value(i)
            }
            val bodyStr = resp.body.string()
            return RawHttpResponse(resp.code, respHeaders, bodyStr)
        }
    }
}
