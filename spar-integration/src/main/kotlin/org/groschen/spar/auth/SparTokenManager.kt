package org.groschen.spar.auth

import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.Redactor

class TokenRefreshException(rawMessage: String, cause: Throwable? = null) :
    RuntimeException(Redactor.redactText(rawMessage), cause)

data class DecodedJwtClaims(
    val iss: String? = null,
    val iatEpochSec: Long? = null,
    val expEpochSec: Long? = null,
    val sub: String? = null,
    val uid: String? = null,
    val isVerified: Boolean? = null,
) {
    override fun toString(): String =
        "DecodedJwtClaims(iss=$iss, iat=$iatEpochSec, exp=$expEpochSec, isVerified=$isVerified, uid=${Redactor.REDACTED})"
}

data class ActiveTokenState(
    val rawJwt: String,
    val claims: DecodedJwtClaims,
    val acquiredAtEpochMs: Long,
    val refreshCount: Int,
) {
    override fun toString(): String =
        "ActiveTokenState(jwt=${Redactor.REDACTED}, exp=${claims.expEpochSec}, refreshCount=$refreshCount)"
}

/**
 * Dynamic 24h Bearer JWT lifecycle manager matching verified client behavior:
 * - Proactive refresh 300 seconds before `exp` against synced [ServerTimeClock].
 * - Reactive refresh on HTTP 401 (up to 3 retries).
 * - Automatic re-login of existing committed credentials on Gigya `404000` / `403005`.
 * - Never triggers background account creation.
 */
class SparTokenManager(
    private val cdcClient: SapCdcClient,
    private val serverClock: ServerTimeClock,
    private val sessionProvider: () -> CdcSession?,
    private val reauthenticateExistingCallback: (() -> CdcSession)? = null,
    private val refreshBufferSeconds: Long = DEFAULT_REFRESH_BUFFER_SECONDS,
    val max401Retries: Int = DEFAULT_MAX_401_RETRIES,
    private val jwtExpirationSeconds: Int = DEFAULT_JWT_EXPIRATION_SECONDS,
) {
    private val lock = Any()

    @Volatile
    var currentState: ActiveTokenState? = null
        private set

    fun isExpiredOrExpiring(): Boolean {
        val st = currentState ?: return true
        if (st.rawJwt.isBlank()) return true
        val expSec = st.claims.expEpochSec ?: return true
        val thresholdMs = (expSec - refreshBufferSeconds) * 1_000L
        return serverClock.nowEpochMillis() > thresholdMs
    }

    fun getValidToken(forceRefresh: Boolean = false): String = synchronized(lock) {
        val st = currentState
        if (!forceRefresh && st != null && !isExpiredOrExpiring()) {
            return st.rawJwt
        }
        refreshTokenLocked()
    }

    fun refreshToken(): String = synchronized(lock) {
        refreshTokenLocked()
    }

    fun handleUnauthorized401(retryAttempt: Int): String? = synchronized(lock) {
        if (retryAttempt >= max401Retries) return null
        refreshTokenLocked()
    }

    fun clear() = synchronized(lock) {
        currentState = null
    }

    fun redactedStatusSummary(): String {
        val st = currentState ?: return "JWT: none | skew=${serverClock.currentSkewMillis}ms"
        val nowSec = serverClock.nowEpochSeconds()
        val ttlSec = st.claims.expEpochSec?.minus(nowSec)
        return "JWT: active (ttl=${ttlSec ?: "?"}s, refreshes=${st.refreshCount}) | " +
            "skew=${serverClock.currentSkewMillis}ms (synced=${serverClock.isSyncedWithServer})"
    }

    private fun refreshTokenLocked(): String {
        var session = sessionProvider()
        if (session == null || !session.isValid) {
            val reauth = reauthenticateExistingCallback
                ?: throw TokenRefreshException("No active SAP CDC session and no stored credentials to re-authenticate.")
            session = try {
                reauth()
            } catch (exc: Exception) {
                throw TokenRefreshException("Re-authentication of stored identity failed: ${exc.message}", exc)
            }
        }

        val freshJwt = try {
            cdcClient.getJwt(session, expirationSeconds = jwtExpirationSeconds)
        } catch (invalid: CdcSessionInvalidException) {
            val reauth = reauthenticateExistingCallback
                ?: throw TokenRefreshException(
                    "SAP CDC session invalidated (errorCode=${invalid.errorCode}) and no stored credentials configured.",
                    invalid,
                )
            try {
                val renewedSession = reauth()
                cdcClient.getJwt(renewedSession, expirationSeconds = jwtExpirationSeconds)
            } catch (reExc: Exception) {
                throw TokenRefreshException("JWT refresh failed after re-login: ${reExc.message}", reExc)
            }
        } catch (cdcExc: CdcException) {
            throw TokenRefreshException("SAP CDC JWT acquisition failed: ${cdcExc.message}", cdcExc)
        }

        val claims = decodeJwtClaimsUnverified(freshJwt)
        val nextCount = (currentState?.refreshCount ?: 0) + 1
        currentState = ActiveTokenState(
            rawJwt = freshJwt,
            claims = claims,
            acquiredAtEpochMs = serverClock.nowEpochMillis(),
            refreshCount = nextCount,
        )
        return freshJwt
    }

    companion object {
        const val DEFAULT_REFRESH_BUFFER_SECONDS = 300L
        const val DEFAULT_MAX_401_RETRIES = 3
        const val DEFAULT_JWT_EXPIRATION_SECONDS = 86_400

        private val json = Json { ignoreUnknownKeys = true }

        fun decodeJwtClaimsUnverified(rawJwt: String): DecodedJwtClaims {
            if (rawJwt.isBlank()) throw TokenRefreshException("Cannot decode blank JWT.")
            val segments = rawJwt.split('.')
            if (segments.size < 2) {
                throw TokenRefreshException("Malformed JWT structure (expected header.payload.signature).")
            }
            val payloadSeg = segments[1]
            val padLen = (4 - (payloadSeg.length % 4)) % 4
            val padded = payloadSeg + "=".repeat(padLen)
            val obj = try {
                val decoded = Base64.getUrlDecoder().decode(padded).toString(StandardCharsets.UTF_8)
                json.parseToJsonElement(decoded).jsonObject
            } catch (exc: Exception) {
                throw TokenRefreshException("Failed to decode JWT payload claims.", exc)
            }
            return DecodedJwtClaims(
                iss = obj["iss"]?.jsonPrimitive?.contentOrNull,
                iatEpochSec = obj["iat"]?.jsonPrimitive?.longOrNull,
                expEpochSec = obj["exp"]?.jsonPrimitive?.longOrNull,
                sub = obj["sub"]?.jsonPrimitive?.contentOrNull,
                uid = obj["UID"]?.jsonPrimitive?.contentOrNull,
                isVerified = obj["isVerified"]?.jsonPrimitive?.booleanOrNull,
            )
        }
    }
}
