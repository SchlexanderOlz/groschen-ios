package org.groschen.core.model

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Privacy-first diagnostic redaction utility.
 *
 * Scrubs passwords, session secrets, JWTs, OAuth signatures, user secrets, CDC UIDs, AUIDs,
 * cookies, and device identifiers from logs, URLs, HTTP headers, and JSON payloads.
 */
object Redactor {
    const val REDACTED = "[REDACTED]"
    const val REDACTED_CDC_ID = "[REDACTED_CDC_ID]"

    private val sensitiveHeaderNames = setOf(
        "authorization",
        "cookie",
        "set-cookie",
        "sp-device-id",
        "x-api-key",
        "apikey",
        "x-auth-token",
        "proxy-authorization",
    )

    private val sensitiveFieldSubstrings = listOf(
        "secret",
        "password",
        "token",
        "jwt",
        "cookie",
        "authorization",
        "auid",
        "cdcid",
        "cdc_uid",
        "androidid",
        "deviceid",
        "hardwareid",
        "email",
        "phone",
        "signature",
    )

    private val sensitiveExactFields = setOf(
        "uid",
        "id_token",
        "access_token",
        "refresh_token",
        "regtoken",
        "gmid",
        "ucid",
        "gcid",
        "sig",
        "oauth_token",
        "sessiontoken",
        "session_token",
        "sessionsecret",
        "session_secret",
        "apikey",
        "api_key",
        "username",
        "loginid",
        "login_id",
        "temp_username",
        "temp_password",
    )

    private val bearerRegex = Regex(
        """(Bearer\s+)([A-Za-z0-9\-_=]+\.[A-Za-z0-9\-_=]+\.[A-Za-z0-9\-_=]+|[A-Za-z0-9\-_.~+/]+=*)""",
        RegexOption.IGNORE_CASE,
    )
    private val jwtRegex = Regex("""\beyJ[A-Za-z0-9\-_=]+\.[A-Za-z0-9\-_=]+\.[A-Za-z0-9\-_=]+\b""")
    private val secretKvRegex = Regex(
        """((?:password|secret|token|apikey|api_key|sig|oauth_token|sessionSecret|sessionToken|userSecret|auid|loginID|username)\s*[=:]\s*)([^\s&,"'}\]]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val userPathRegex = Regex("""(/users/)([^/?#\s]+)""", RegexOption.IGNORE_CASE)

    fun isSensitiveKey(key: String): Boolean {
        val normalized = key.trim().lowercase()
        if (normalized in sensitiveExactFields) return true
        return sensitiveFieldSubstrings.any { normalized.contains(it) }
    }

    fun redactHeaders(headers: Map<String, String>): Map<String, String> =
        headers.mapValues { (k, v) ->
            if (k.trim().lowercase() in sensitiveHeaderNames) REDACTED else redactText(v)
        }

    fun redactUrl(url: String): String {
        val qIndex = url.indexOf('?')
        val basePart = if (qIndex >= 0) url.substring(0, qIndex) else url
        val queryPart = if (qIndex >= 0) url.substring(qIndex + 1) else null

        val cleanBase = userPathRegex.replace(basePart) { match ->
            "${match.groupValues[1]}$REDACTED_CDC_ID"
        }
        if (queryPart.isNullOrEmpty()) return cleanBase

        val cleanQuery = queryPart.split('&').joinToString("&") { pair ->
            val eqIdx = pair.indexOf('=')
            if (eqIdx < 0) {
                pair
            } else {
                val k = pair.substring(0, eqIdx)
                if (isSensitiveKey(k)) "$k=$REDACTED" else pair
            }
        }
        return "$cleanBase?$cleanQuery"
    }

    fun redactText(text: String): String {
        if (text.isEmpty()) return text
        var cleaned = bearerRegex.replace(text) { "${it.groupValues[1]}$REDACTED" }
        cleaned = jwtRegex.replace(cleaned, REDACTED)
        cleaned = secretKvRegex.replace(cleaned) { "${it.groupValues[1]}$REDACTED" }
        cleaned = userPathRegex.replace(cleaned) { "${it.groupValues[1]}$REDACTED_CDC_ID" }
        return cleaned
    }

    fun redactJsonElement(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.mapValues { (k, v) ->
                if (isSensitiveKey(k)) {
                    JsonPrimitive(REDACTED)
                } else if (k.equals("url", ignoreCase = true) && v is JsonPrimitive && v.isString) {
                    JsonPrimitive(redactUrl(v.content))
                } else {
                    redactJsonElement(v)
                }
            }
        )
        is JsonArray -> JsonArray(element.map { redactJsonElement(it) })
        is JsonPrimitive -> if (element.isString) JsonPrimitive(redactText(element.content)) else element
    }

    /**
     * Generates a non-reversible, non-secret audit fingerprint (e.g. "ID-9A4F1C2E") so that
     * historical identity records and associated ledger entries remain distinguishable after
     * local credentials are reset without retaining raw CDC UIDs or AUIDs.
     */
    fun nonReversibleIdentityFingerprint(rawIdentifier: String): String {
        val trimmed = rawIdentifier.trim()
        if (trimmed.isEmpty()) return "ID-UNKNOWN"
        val digest = CryptographyProvider.Default.get(SHA256).hasher()
            .hashBlocking(("groschen-identity-v1:$trimmed").encodeToByteArray())
        val hex = digest.take(4).joinToString("") { it.toUByte().toString(16).uppercase().padStart(2, '0') }
        return "ID-$hex"
    }
}
