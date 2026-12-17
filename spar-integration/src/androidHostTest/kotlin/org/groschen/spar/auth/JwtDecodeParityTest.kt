package org.groschen.spar.auth

import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** `SparTokenManager.decodeJwtClaimsUnverified` against the JVM decoder it used to call. */
class JwtDecodeParityTest {

    private fun reference(rawJwt: String): String {
        return try {
            if (rawJwt.isBlank()) return "blank"
            val segments = rawJwt.split('.')
            if (segments.size < 2) return "structure"
            val payloadSeg = segments[1]
            val padLen = (4 - (payloadSeg.length % 4)) % 4
            val padded = payloadSeg + "=".repeat(padLen)
            val decoded = Base64.getUrlDecoder().decode(padded).toString(StandardCharsets.UTF_8)
            "decoded:" + decoded
        } catch (exc: Exception) {
            "payload"
        }
    }

    private fun actual(rawJwt: String): String = try {
        SparTokenManager.decodeJwtClaimsUnverified(rawJwt)
        "ok"
    } catch (exc: TokenRefreshException) {
        when {
            exc.message!!.startsWith("Cannot decode blank") -> "blank"
            exc.message!!.startsWith("Malformed JWT structure") -> "structure"
            else -> "payload"
        }
    }

    private fun b64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())

    @Test
    fun claimsAndFailuresAreTheSame() {
        val good = "h." + b64("""{"iss":"i","iat":1,"exp":2,"sub":"s","UID":"u","isVerified":true,"extra":[1]}""") + ".sig"
        val claims = SparTokenManager.decodeJwtClaimsUnverified(good)
        assertEquals(DecodedJwtClaims("i", 1, 2, "s", "u", true), claims)

        val random = Random(5)
        val payloads = listOf("""{}""", """{"exp":"x"}""", """{"exp":99999999999}""", """{"UID":"ä€"}""", "not json", "", "[]", """{"a":""") +
            List(200) { b64(String(CharArray(random.nextInt(0, 20)) { "{}\":,abcExp0123 ä".random(random) })) }
        val tokens = payloads.flatMap { payload ->
            listOf("h.$payload.s", "h.${b64(payload)}.s", "h.${b64(payload)}", "h.${b64(payload)}=.s", "h.${b64(payload).replace('-', '+')}.s")
        } + listOf("", "  ", "abc", "a.", "a..b", ".", "a.b.c")
        for (token in tokens) compare(token)
    }

    /** The reference only does the Base64 step; a decodable payload must then be a JSON object in both. */
    private fun compare(token: String) {
        val r = reference(token)
        if (r.startsWith("decoded:")) {
            val ok = runCatching { SparTokenManager.decodeJwtClaimsUnverified(token) }.isSuccess
            val jsonOk = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(r.removePrefix("decoded:")) as kotlinx.serialization.json.JsonObject }.isSuccess
            assertEquals(jsonOk, ok, "token $token")
        } else {
            assertEquals(r, actual(token), "token $token")
        }
    }
}
