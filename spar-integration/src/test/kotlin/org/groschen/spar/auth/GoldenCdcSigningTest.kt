package org.groschen.spar.auth

import kotlin.test.Test
import kotlin.test.assertEquals

/** Literal request-signing outputs that must stay identical on every platform. Calculated independently in Python. */
class GoldenCdcSigningTest {

    private val secret = "dW5pdC10ZXN0LWNkYy1zZXNzaW9uLXNlY3JldC0zMmI="
    private val url = "https://accounts.eu2.gigya.com/accounts.getJWT"

    @Test
    fun urlEncoding() {
        val expected = mapOf(
            "" to "",
            "-_.~" to "-_.~",
            "hello world~" to "hello%20world~",
            "a+b*c" to "a%2Bb%2Ac",
            "äöüß€" to "%C3%A4%C3%B6%C3%BC%C3%9F%E2%82%AC",
            "\uD83D\uDED2" to "%F0%9F%9B%92",
            "!'()/:?#[]@&=%" to "%21%27%28%29%2F%3A%3F%23%5B%5D%40%26%3D%25",
            "\n\t" to "%0A%09",
        )
        for ((raw, encoded) in expected) assertEquals(encoded, SapCdcClient.gigyaUrlEncode(raw), "input '$raw'")
    }

    @Test
    fun queryIsSortedByCodeUnit() {
        assertEquals("A=1&Z=2&a=x%20y&z=%C3%A4", SapCdcClient.buildEncodedQuery(mapOf("z" to "ä", "a" to "x y", "Z" to "2", "A" to "1")))
    }

    @Test
    fun oauth1Signatures() {
        assertEquals("V5zYT2qm3UErn4hbwG8ks1IU9Ts=", sign(mapOf("a" to "1", "b" to "hello world~")))
        assertEquals("ui_1lWPblEHOiALtmrFJKrHg4KI=", sign(mapOf("z" to "ä€", "A" to "\uD83D\uDED2", "a" to "x y")))
        assertEquals("Ezkcj6L60k2C-uVXjaGlOt_JnDk=", sign(jwtRequest))
    }

    @Test
    fun signatureNormalisesTheUrl() {
        val params = mapOf("a" to "1", "b" to "hello world~")
        val expected = "V5zYT2qm3UErn4hbwG8ks1IU9Ts="
        assertEquals(expected, sign(params, "HTTPS://Accounts.EU2.gigya.com/accounts.getJWT"))
        assertEquals(expected, sign(params, "https://accounts.eu2.gigya.com:443/accounts.getJWT"))
    }

    private fun sign(params: Map<String, String>, baseUrl: String = url) =
        SapCdcClient.computeOAuth1Signature(secret, "POST", baseUrl, params)

    private val jwtRequest = mapOf(
        "UID" to "uid-1",
        "lang" to "de",
        "expiration" to "86400",
        "fields" to "UID,isVerified",
        "sdk" to "Groschen_Independent_1.0",
        "targetEnv" to "mobile",
        "httpStatusCodes" to "false",
        "format" to "json",
        "apiKey" to "KEY_B_TEST",
        "nonce" to "1700000000000_42",
        "gmid" to "gm+id/=",
        "ucid" to "uc*id~",
        "oauth_token" to "tok-1",
        "timestamp" to "1700000000",
        "sig" to "must-be-ignored",
    )
}
