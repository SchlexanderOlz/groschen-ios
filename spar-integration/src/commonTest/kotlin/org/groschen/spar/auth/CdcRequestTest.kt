package org.groschen.spar.auth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.config.SparInteropConfig

/** What leaves the CDC client, on every platform. */
class CdcRequestTest {

    private class Capture(val url: String, val body: String, val headers: Map<String, String>)

    private suspend fun handshake(cfg: SparInteropConfig, allowHttp: Boolean = false): Capture {
        var captured: Capture? = null
        val client = SapCdcClient(
            configProvider = { cfg },
            serverClock = ServerTimeClock({ 1_750_000_123_456L }),
            transport = { url, body, headers ->
                captured = Capture(url, body, headers)
                RawHttpResponse(200, emptyMap(), """{"errorCode":0,"gcid":"g","ucid":"u"}""")
            },
            allowHttpSchemeForLocalTests = allowHttp,
        )
        client.handshakeGmid(force = true)
        return assertNotNull(captured)
    }

    @Test
    fun handshakeRequestShape() = runTest {
        val c = handshake(SparInteropConfig(cdcApiKey = " KEY_A "))
        assertEquals("https://socialize.eu2.gigya.com/socialize.getIDs", c.url)
        assertEquals(
            mapOf(
                "Accept" to "application/json",
                "Content-Type" to "application/x-www-form-urlencoded; charset=utf-8",
                "apikey" to "KEY_A",
                "User-Agent" to "Groschen/0.1 (Independent Companion)",
            ),
            c.headers,
        )
        val fields = c.body.split("&").map { it.substringBefore("=") to it.substringAfter("=") }
        assertEquals(listOf("apiKey", "format", "httpStatusCodes", "nonce", "sdk", "targetEnv"), fields.map { it.first })
        val map = fields.toMap()
        assertEquals("KEY_A", map["apiKey"])
        assertEquals("json", map["format"])
        assertEquals("false", map["httpStatusCodes"])
        assertEquals("Groschen_Independent_1.0", map["sdk"])
        assertEquals("mobile", map["targetEnv"])
        val nonce = map.getValue("nonce")
        assertTrue(nonce.startsWith("1750000123456_"), nonce)
        val random = nonce.substringAfter('_')
        assertTrue(random.isNotEmpty() && random.all { it in '0'..'9' } && random.toLong() < Int.MAX_VALUE, nonce)
    }

    @Test
    fun noncesDiffer() = runTest {
        val a = handshake(SparInteropConfig(cdcApiKey = "K")).body
        val b = handshake(SparInteropConfig(cdcApiKey = "K")).body
        assertTrue(a != b, "two nonces were equal: $a")
    }

    @Test
    fun onlyHttpsEndpointsAreAcceptedUnlessTestsAllowHttp() = runTest {
        assertFailsWith<CdcConfigurationException> { handshake(SparInteropConfig(cdcApiKey = "K", cdcApiDomain = "http://h.example")) }
        assertEquals("https://h.example/socialize.getIDs", handshake(SparInteropConfig(cdcApiKey = "K", cdcApiDomain = "https://h.example/")).url)
        assertEquals("http://h.example/socialize.getIDs", handshake(SparInteropConfig(cdcApiKey = "K", cdcApiDomain = "http://h.example"), allowHttp = true).url)
    }

    @Test
    fun querySortsByUtf16CodeUnit() {
        // U+1F6D2 is the surrogate pair D83D DED2, which sorts before U+FF5E although its code point is larger.
        val query = SapCdcClient.buildEncodedQuery(mapOf("\uFF5E" to "2", "\uD83D\uDED2" to "1", "b" to "3", "B" to "4"))
        assertEquals("B=4&b=3&\uD83D\uDED2=1&\uFF5E=2", query)
    }

    @Test
    fun unpairedSurrogatesEncodeAsQuestionMark() {
        assertEquals("%3F", SapCdcClient.gigyaUrlEncode("\uD800"))
        assertEquals("a%3Fb", SapCdcClient.gigyaUrlEncode("a\uDC00b"))
        assertEquals("%3F%3F", SapCdcClient.gigyaUrlEncode("\uDC00\uD800"))
        assertEquals("%F0%9F%9B%92", SapCdcClient.gigyaUrlEncode("\uD83D\uDED2"))
    }

    @Test
    fun signatureRejectsBadSecretsAndUrls() {
        val params = mapOf("a" to "1")
        val url = "https://accounts.eu2.gigya.com/accounts.getJWT"
        for (secret in listOf("", "   ", "not base64!", "QQ==QQ==", "Q", "====", "-_-_")) {
            assertFailsWith<IllegalArgumentException>("secret '$secret'") { SapCdcClient.computeOAuth1Signature(secret, "POST", url, params) }
        }
        for (bad in listOf("https://exa mple.com/", "https://evil.com\\@x.com/", "not a url", "https:///p", "mailto:a@b.c", "/relative")) {
            assertFailsWith<IllegalArgumentException>("url '$bad'") {
                SapCdcClient.computeOAuth1Signature("dGVzdA==", "POST", bad, params)
            }
        }
    }

    @Test
    fun signatureKeepsTheNonDefaultPort() {
        val withPort = SapCdcClient.computeOAuth1Signature("dGVzdA==", "POST", "https://h.example:8443/x", mapOf("a" to "1"))
        val without = SapCdcClient.computeOAuth1Signature("dGVzdA==", "POST", "https://h.example/x", mapOf("a" to "1"))
        val explicitDefault = SapCdcClient.computeOAuth1Signature("dGVzdA==", "POST", "https://h.example:443/x", mapOf("a" to "1"))
        assertTrue(withPort != without)
        assertEquals(without, explicitDefault)
    }
}
