package org.groschen.spar.auth

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.TreeMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.config.SparInteropConfig

/**
 * The CDC signing code against the JVM classes it replaced (`URLEncoder`, `TreeMap`, `Mac`, `Base64`,
 * `java.net.URI`). The reference functions below are the code as it was before the move to common code.
 */
class CdcJvmParityTest {

    /**
     * An unpaired surrogate is '?' on the JVM. JDK 25's `URLEncoder` silently drops a trailing one in some inputs
     * ("*%+€'~\n\uD83D" loses it, JDK 17 and Android's libcore keep it as %3F), so the reference makes the '?' explicit.
     */
    private fun withLoneSurrogatesAsQuestionMarks(value: String): String = buildString {
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c.isHighSurrogate() && i + 1 < value.length && value[i + 1].isLowSurrogate()) {
                append(c).append(value[i + 1]); i += 2; continue
            }
            append(if (c.isSurrogate()) '?' else c)
            i++
        }
    }

    private fun referenceEncode(value: String): String =
        URLEncoder.encode(withLoneSurrogatesAsQuestionMarks(value), StandardCharsets.UTF_8.name())
            .replace("+", "%20")
            .replace("*", "%2A")
            .replace("%7E", "~")

    private fun referenceQuery(params: Map<String, String>): String =
        TreeMap(params).entries.joinToString("&") { (k, v) -> "$k=${referenceEncode(v)}" }

    private fun referenceSignature(secretB64: String, method: String, baseUrl: String, params: Map<String, String>): String {
        val uri = URI.create(baseUrl)
        val scheme = uri.scheme.lowercase()
        val host = uri.host.lowercase()
        val portPart = if (uri.port != -1 &&
            !((scheme == "http" && uri.port == 80) || (scheme == "https" && uri.port == 443))
        ) ":${uri.port}" else ""
        val normalizedUrl = "$scheme://$host$portPart${uri.rawPath}"
        val encodedQuery = referenceQuery(params.filterKeys { it != "sig" })
        val baseString = "${method.uppercase()}&${referenceEncode(normalizedUrl)}&${referenceEncode(encodedQuery)}"
        val keyBytes = Base64.getDecoder().decode(secretB64.trim())
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA1"))
        return Base64.getUrlEncoder().encodeToString(mac.doFinal(baseString.toByteArray(StandardCharsets.UTF_8)))
    }

    private val pool = listOf(
        "a", "Z", "0", " ", "+", "*", "~", "-", "_", ".", "%", "&", "=", "/", "?", "#", "ä", "ß", "€", "\u0000", "\u007F",
        "\u0080", "\u07FF", "\u0800", "\uFFFF", "\uD83D\uDED2", "\uD83D", "\uDED2", "\uD800", "\uDFFF", "\n", "\t", "'", "!",
    )

    private fun randomString(random: Random): String =
        (0 until random.nextInt(0, 12)).joinToString("") { pool[random.nextInt(pool.size)] }

    @Test
    fun urlEncodingEqualsUrlEncoderChainIncludingLoneSurrogates() {
        val random = Random(1)
        repeat(3000) {
            val s = randomString(random)
            assertEquals(referenceEncode(s), SapCdcClient.gigyaUrlEncode(s), "input ${s.map { c -> c.code.toString(16) }}")
        }
        for (c in 0..0xFFFF) {
            val s = c.toChar().toString()
            assertEquals(referenceEncode(s), SapCdcClient.gigyaUrlEncode(s), "char $c")
        }
        assertEquals("%3F", SapCdcClient.gigyaUrlEncode("\uD800"))
    }

    @Test
    fun querySortingEqualsTreeMap() {
        val random = Random(2)
        repeat(500) {
            val params = (0 until random.nextInt(0, 8)).associate { randomString(random).replace("=", "") to randomString(random) }
            assertEquals(referenceQuery(params), SapCdcClient.buildEncodedQuery(params))
        }
        // code unit order, not code point order: U+FF5E sorts before the surrogate pair of U+1F6D2
        val p = mapOf("\uD83D\uDED2" to "1", "\uFF5E" to "2", "B" to "3", "a" to "4")
        assertEquals(referenceQuery(p), SapCdcClient.buildEncodedQuery(p))
    }

    private val secrets = listOf(
        "dW5pdC10ZXN0LWNkYy1zZXNzaW9uLXNlY3JldC0zMmI=", "AAAA", "QQ==", "QQ", "QUI=", "QUI", "  dGVzdA==  ", "+/+/", "dGVzdA",
        "AB", // spare bits set: java ignores them
    )
    private val urls = listOf(
        "https://accounts.eu2.gigya.com/accounts.getJWT",
        "HTTPS://Accounts.EU2.gigya.com/accounts.getJWT",
        "https://accounts.eu2.gigya.com:443/accounts.getJWT",
        "http://accounts.eu2.gigya.com:80/a",
        "http://accounts.eu2.gigya.com:443/a",
        "https://accounts.eu2.gigya.com:8443/a%20b/c",
        "http://127.0.0.1:34567/accounts.getJWT",
        "https://accounts.eu2.gigya.com",
        "https://accounts.eu2.gigya.com/p/ä",
        "https://accounts.eu2.gigya.com/p?x=1#f",
        "https://u:p@accounts.eu2.gigya.com/p",
        "https://accounts.eu2.gigya.com:/p",
        "https://accounts.eu2.gigya.com./p",
    )

    @Test
    fun signatureEqualsReferenceForSecretsUrlsAndParams() {
        val random = Random(3)
        for (secret in secrets) for (url in urls) {
            val params = (0 until 5).associate { "k${random.nextInt(9)}${randomString(random)}" to randomString(random) } + ("sig" to "x")
            assertEquals(
                referenceSignature(secret, "post", url, params),
                SapCdcClient.computeOAuth1Signature(secret, "post", url, params),
                "secret '$secret' url $url",
            )
        }
    }

    @Test
    fun signatureFailsLikeTheReferenceForBadSecretsAndUrls() {
        val params = mapOf("a" to "1")
        for (secret in listOf("", "   ", "not base64!", "QQ==QQ==", "Q", "A", "====", "-_-_", "QU\nI=")) {
            val ref = runCatching { referenceSignature(secret, "POST", urls[0], params) }.exceptionOrNull()
            val actual = runCatching { SapCdcClient.computeOAuth1Signature(secret, "POST", urls[0], params) }.exceptionOrNull()
            assertTrue(ref is IllegalArgumentException, "reference for '$secret': $ref")
            assertTrue(actual is IllegalArgumentException, "actual for '$secret': $actual")
        }
        for (url in listOf("https://exa mple.com/", "https://evil.com\\@x.com/", "not a url", "https:///p", "mailto:a@b.c", "/relative", "https://[::1]x/")) {
            val ref = runCatching { referenceSignature(secrets[0], "POST", url, params) }.exceptionOrNull()
            val actual = runCatching { SapCdcClient.computeOAuth1Signature(secrets[0], "POST", url, params) }.exceptionOrNull()
            assertTrue(ref is IllegalArgumentException || ref is NullPointerException, "reference for '$url': $ref")
            assertTrue(actual is IllegalArgumentException || actual is NullPointerException, "actual for '$url': $actual")
        }
    }

    @Test
    fun signatureWithIpv6HostKeepsTheBrackets() {
        val url = "http://[::1]:8080/accounts.getJWT"
        assertEquals(
            referenceSignature(secrets[0], "POST", url, mapOf("a" to "1")),
            SapCdcClient.computeOAuth1Signature(secrets[0], "POST", url, mapOf("a" to "1")),
        )
    }

    // --- what goes over the transport ---------------------------------------------------------------------

    private class Capture(val url: String, val body: String, val headers: Map<String, String>)

    private fun runRequest(cfg: SparInteropConfig, allowHttp: Boolean = false, now: Long = 1_750_000_123_456L): Result<Capture> {
        var captured: Capture? = null
        val client = SapCdcClient(
            configProvider = { cfg },
            serverClock = ServerTimeClock({ now }),
            transport = { url, body, headers ->
                captured = Capture(url, body, headers)
                RawHttpResponse(200, emptyMap(), """{"errorCode":0,"gcid":"g","ucid":"u"}""")
            },
            allowHttpSchemeForLocalTests = allowHttp,
        )
        return runCatching { runBlocking { client.handshakeGmid(force = true) }; captured!! }
    }

    @Test
    fun handshakeRequestShapeIsPinned() {
        val c = runRequest(SparInteropConfig(cdcApiKey = " KEY_A ")).getOrThrow()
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
        val parts = c.body.split("&").map { it.substringBefore("=") to it.substringAfter("=") }
        assertEquals(listOf("apiKey", "format", "httpStatusCodes", "nonce", "sdk", "targetEnv"), parts.map { it.first })
        val map = parts.toMap()
        assertEquals("KEY_A", map["apiKey"])
        assertEquals("json", map["format"])
        assertEquals("false", map["httpStatusCodes"])
        assertEquals("Groschen_Independent_1.0", map["sdk"])
        assertEquals("mobile", map["targetEnv"])
        val nonce = map.getValue("nonce")
        val match = Regex("""1750000123456_(\d+)""").matchEntire(nonce)
        assertTrue(match != null, "nonce $nonce")
        assertTrue(match.groupValues[1].toLong() in 0 until Int.MAX_VALUE.toLong())
    }

    private fun domainOutcome(domain: String): String {
        val r = runRequest(SparInteropConfig(cdcApiKey = "K", cdcApiDomain = domain))
        val e = r.exceptionOrNull()
        return when {
            e == null -> "sent ${r.getOrThrow().url}"
            e is CdcConfigurationException -> "config"
            else -> "other"
        }
    }

    @Test
    fun cdcEndpointSchemeCheck() {
        assertEquals("sent https://socialize.eu2.gigya.com/socialize.getIDs", domainOutcome("eu2.gigya.com"))
        assertEquals("sent https://socialize.eu2.gigya.com/socialize.getIDs", domainOutcome(" eu2.gigya.com "))
        assertEquals("sent https://h.example/socialize.getIDs", domainOutcome("https://h.example/"))
        assertEquals("config", domainOutcome("http://h.example"))
    }
}
