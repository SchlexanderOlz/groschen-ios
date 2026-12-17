package org.groschen.spar.http

import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.config.SparInteropConfig

/**
 * The HTTPS and host-allowlist check of [AuthenticatedSparHttpClient] against what `java.net.URI` made of the same
 * URL. This is a security boundary: a URL that the check accepts must go to the allowed host and nowhere else.
 */
class UrlPolicyParityTest {

    private val allowed = SparInteropConfig.PRODUCTION_SPAR_HOST
    private val cfg = SparInteropConfig(cdcApiKey = "K")
    private val clock = ServerTimeClock({ 1_750_000_000_000L })

    private fun outcomeOfClient(baseUrl: String, relative: String = "x"): String {
        var sent: String? = null
        val cdc = SapCdcClient({ cfg }, clock, transport = { _, _, _ -> RawHttpResponse(200, emptyMap(), "{}") })
        val client = AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = SparTokenManager(cdc, clock, { CdcSession("u", "t", "s") }),
            serverClock = clock,
            transport = { _, url, _, _ -> sent = url; RawHttpResponse(200, emptyMap(), "{}") },
            allowedHosts = setOf(allowed),
        )
        return try {
            runBlocking { client.request("k", "GET", baseUrl, relative, authenticated = false) }
            "allowed ${sent!!}"
        } catch (e: SparPolicyException) {
            // keep the message: it names scheme or host
            "policy ${e.message}"
        } catch (e: IllegalArgumentException) {
            "illegal"
        }
    }

    /** What the check did before: `java.net.URI` plus the scheme and host rule. */
    private fun oracle(baseUrl: String, relative: String = "x"): String {
        val fullUrl = "${baseUrl.trimEnd('/')}/${relative.trimStart('/')}"
        val uri = try { URI.create(fullUrl) } catch (e: IllegalArgumentException) { return "illegal" }
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "https") return "policy Only HTTPS URLs are permitted (got scheme '$scheme')."
        val host = uri.host?.lowercase().orEmpty()
        if (host.isEmpty() || host != allowed) return "policy Host '$host' is not in allowedHosts=[$allowed]."
        return "allowed $fullUrl"
    }

    /** URLs where the new check is deliberately stricter than java.net.URI: URL -> what the new check does. */
    private val deliberatelyStricter: Map<String, String> = mapOf(
        // java.net.URI takes any int as port, the own parser nothing above 65535 (OkHttp and Ktor refuse it, too).
        "https://$allowed:99999/m" to "policy Host '' is not in allowedHosts=[$allowed].",
        // User info is refused: nothing in SPAR needs it, and it is the usual way to fool a host check.
        "https://evil.com@$allowed/m" to "policy URLs with user info are not permitted.",
        "https://user:pw@$allowed/m" to "policy URLs with user info are not permitted.",
    )

    private val urls = listOf(
        "https://$allowed/m/v9/",
        "HTTPS://${allowed.uppercase()}/m/",
        "Https://$allowed/m",
        "https://$allowed",
        "https://$allowed:443/m",
        "https://$allowed:8443/m",
        "https://$allowed:/m",
        "https://$allowed:99999/m",
        "https://$allowed:0/m",
        "https://$allowed:-1/m",
        "https://$allowed:80a/m",
        "http://$allowed/m",
        "ftp://$allowed/m",
        "//$allowed/m",
        "$allowed/m",
        "https:$allowed/m",
        "https:/$allowed/m",
        "https:///m",
        "https://",
        "https://:443/m",
        "https://evil.com/m",
        "https://allowed@evil.com/m",
        "https://$allowed@evil.com/m",
        "https://$allowed:pw@evil.com/m",
        "https://evil.com@$allowed/m",
        "https://user:pw@$allowed/m",
        "https://a@b@$allowed/m",
        "https://evil.com\\@$allowed/m",
        "https://$allowed\\.evil.com/m",
        "https://evil.com\\$allowed/m",
        "https://$allowed/\\m",
        "https://evil.com#@$allowed/m",
        "https://evil.com?@$allowed/m",
        "https://evil.com/@$allowed/m",
        "https://$allowed#@evil.com",
        "https://$allowed?x=@evil.com",
        "https://$allowed./m",
        "https://.$allowed/m",
        "https://${allowed}.evil.com/m",
        "https://evil.com.$allowed/m",
        "https://x$allowed/m",
        "https://api_scp.spar-ics.com/m",
        "https://api-scp.spar-ics.com%2eevil.com/m",
        "https://api-scp.spar-ics.co%6d/m",
        "https://%61pi-scp.spar-ics.com/m",
        "https://ａpi-scp.spar-ics.com/m",
        "https://api-scp.spar-ics.com\u0000/m",
        "https://$allowed /m",
        " https://$allowed/m",
        "https://$allowed/m ",
        "https://$allowed/m\n",
        "https://$allowed/a b",
        "https://$allowed/ä",
        "https://$allowed/%zz",
        "https://$allowed/%41",
        "https://$allowed/m?q=a b",
        "https://$allowed/m|x",
        "https://$allowed/m{x}",
        "https://$allowed/m^",
        "https://$allowed/m#frag",
        "https://[::1]/m",
        "https://[::1]:443/m",
        "https://[2001:db8::1]:8443/m",
        "https://[::ffff:1.2.3.4]/m",
        "https://[$allowed]/m",
        "https://[::1/m",
        "https://::1/m",
        "https://127.0.0.1/m",
        "https://127.1/m",
        "https://0x7f.0.0.1/m",
        "https://2130706433/m",
        "https://localhost/m",
        "https://-$allowed/m",
        "https://api-scp.spar-ics.com-/m",
        "https://api-scp.spar-ics.1/m",
        "https://a..b/m",
        "",
        "not a url",
        "mailto:a@b.c",
        "javascript:alert(1)",
        "https://$allowed/m/../../x",
        "https://$allowed//m",
    )

    @Test
    fun clientPolicyEqualsJavaNetUriExceptWhereDeliberatelyStricter() {
        val mismatches = mutableListOf<String>()
        for (url in urls) {
            val expected = deliberatelyStricter[url] ?: oracle(url)
            val actual = outcomeOfClient(url)
            if (expected != actual) mismatches += "'$url': expected [$expected] but was [$actual]"
        }
        assertEquals(emptyList<String>(), mismatches)
    }

    @Test
    fun relativePathCannotChangeTheHost() {
        for (rel in listOf("@evil.com/x", "//evil.com/x", "\\\\evil.com", "/@evil.com", "x@evil.com")) {
            assertEquals(oracle("https://$allowed", rel), outcomeOfClient("https://$allowed", rel), rel)
        }
    }
}
