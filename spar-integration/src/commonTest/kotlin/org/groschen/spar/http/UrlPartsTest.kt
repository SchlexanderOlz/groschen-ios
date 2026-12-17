package org.groschen.spar.http

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * [UrlParts] against what `java.net.URI` made of the same URLs (recorded on a JVM, `scheme|userInfo|host|port|rawPath`,
 * scheme and host lower-cased, port -1 for none). `ILLEGAL` is an IllegalArgumentException from `URI.create`.
 *
 * Two deliberate differences: a port above 65535 gives no host here (java.net.URI accepts any int), and an IPv6
 * zone id (`[::1%25eth0]`) is refused. The allowlist check in `AuthenticatedSparHttpClient` additionally refuses
 * user info, which this parser only reports.
 */
class UrlPartsTest {

    private val recorded: List<Pair<String, String>> = listOf(
        "https://api-scp.spar-ics.com/m/v9/" to "https|null|api-scp.spar-ics.com|-1|/m/v9/",
        "HTTPS://API-SCP.SPAR-ICS.COM/m/" to "https|null|api-scp.spar-ics.com|-1|/m/",
        "Https://api-scp.spar-ics.com/m" to "https|null|api-scp.spar-ics.com|-1|/m",
        "https://api-scp.spar-ics.com" to "https|null|api-scp.spar-ics.com|-1|",
        "https://api-scp.spar-ics.com:443/m" to "https|null|api-scp.spar-ics.com|443|/m",
        "https://api-scp.spar-ics.com:8443/m" to "https|null|api-scp.spar-ics.com|8443|/m",
        "https://api-scp.spar-ics.com:/m" to "https|null|api-scp.spar-ics.com|-1|/m",
        "https://api-scp.spar-ics.com:99999/m" to "https|null|null|-1|/m",
        "https://api-scp.spar-ics.com:0/m" to "https|null|api-scp.spar-ics.com|0|/m",
        "https://api-scp.spar-ics.com:-1/m" to "https|null|null|-1|/m",
        "https://api-scp.spar-ics.com:80a/m" to "https|null|null|-1|/m",
        "http://api-scp.spar-ics.com/m" to "http|null|api-scp.spar-ics.com|-1|/m",
        "ftp://api-scp.spar-ics.com/m" to "ftp|null|api-scp.spar-ics.com|-1|/m",
        "//api-scp.spar-ics.com/m" to "null|null|api-scp.spar-ics.com|-1|/m",
        "api-scp.spar-ics.com/m" to "null|null|null|-1|api-scp.spar-ics.com/m",
        "https:api-scp.spar-ics.com/m" to "https|null|null|-1|null",
        "https:/api-scp.spar-ics.com/m" to "https|null|null|-1|/api-scp.spar-ics.com/m",
        "https:///m" to "https|null|null|-1|/m",
        "https://" to "ILLEGAL",
        "https://:443/m" to "https|null|null|-1|/m",
        "https://evil.com/m" to "https|null|evil.com|-1|/m",
        "https://allowed@evil.com/m" to "https|allowed|evil.com|-1|/m",
        "https://api-scp.spar-ics.com@evil.com/m" to "https|api-scp.spar-ics.com|evil.com|-1|/m",
        "https://api-scp.spar-ics.com:pw@evil.com/m" to "https|api-scp.spar-ics.com:pw|evil.com|-1|/m",
        "https://evil.com@api-scp.spar-ics.com/m" to "https|evil.com|api-scp.spar-ics.com|-1|/m",
        "https://user:pw@api-scp.spar-ics.com/m" to "https|user:pw|api-scp.spar-ics.com|-1|/m",
        "https://a@b@api-scp.spar-ics.com/m" to "https|null|null|-1|/m",
        "https://evil.com\\@api-scp.spar-ics.com/m" to "ILLEGAL",
        "https://api-scp.spar-ics.com\\.evil.com/m" to "ILLEGAL",
        "https://api-scp.spar-ics.com/\\m" to "ILLEGAL",
        "https://evil.com#@api-scp.spar-ics.com/m" to "https|null|evil.com|-1|",
        "https://evil.com?@api-scp.spar-ics.com/m" to "https|null|evil.com|-1|",
        "https://api-scp.spar-ics.com#@evil.com" to "https|null|api-scp.spar-ics.com|-1|",
        "https://api-scp.spar-ics.com?x=@evil.com" to "https|null|api-scp.spar-ics.com|-1|",
        "https://api-scp.spar-ics.com./m" to "https|null|api-scp.spar-ics.com.|-1|/m",
        "https://.api-scp.spar-ics.com/m" to "https|null|null|-1|/m",
        "https://api-scp.spar-ics.com.evil.com/m" to "https|null|api-scp.spar-ics.com.evil.com|-1|/m",
        "https://evil.com.api-scp.spar-ics.com/m" to "https|null|evil.com.api-scp.spar-ics.com|-1|/m",
        "https://api_scp.spar-ics.com/m" to "https|null|null|-1|/m",
        "https://api-scp.spar-ics.com%2eevil.com/m" to "https|null|null|-1|/m",
        "https://api-scp.spar-ics.co%6d/m" to "https|null|null|-1|/m",
        "https://%61pi-scp.spar-ics.com/m" to "https|null|null|-1|/m",
        "https://\uFF41pi-scp.spar-ics.com/m" to "https|null|null|-1|/m",
        "https://api-scp.spar-ics.com\u0001/m" to "ILLEGAL",
        "https://api-scp.spar-ics.com /m" to "ILLEGAL",
        " https://api-scp.spar-ics.com/m" to "ILLEGAL",
        "https://api-scp.spar-ics.com/m " to "ILLEGAL",
        "https://api-scp.spar-ics.com/a b" to "ILLEGAL",
        "https://api-scp.spar-ics.com/\u00E4" to "https|null|api-scp.spar-ics.com|-1|/\u00E4",
        "https://api-scp.spar-ics.com/%zz" to "ILLEGAL",
        "https://api-scp.spar-ics.com/%41" to "https|null|api-scp.spar-ics.com|-1|/%41",
        "https://api-scp.spar-ics.com/%4" to "ILLEGAL",
        "https://api-scp.spar-ics.com/m?q=a b" to "ILLEGAL",
        "https://api-scp.spar-ics.com/m|x" to "ILLEGAL",
        "https://api-scp.spar-ics.com/m{x}" to "ILLEGAL",
        "https://api-scp.spar-ics.com/m^" to "ILLEGAL",
        "https://api-scp.spar-ics.com/m#frag" to "https|null|api-scp.spar-ics.com|-1|/m",
        "https://api-scp.spar-ics.com/a[b]" to "ILLEGAL",
        "https://api-scp.spar-ics.com/m?a[]=1&b=%41#f[x]" to "https|null|api-scp.spar-ics.com|-1|/m",
        "https://[::1]/m" to "https|null|[::1]|-1|/m",
        "https://[::1]:443/m" to "https|null|[::1]|443|/m",
        "https://[2001:db8::1]:8443/m" to "https|null|[2001:db8::1]|8443|/m",
        "https://[::ffff:1.2.3.4]/m" to "https|null|[::ffff:1.2.3.4]|-1|/m",
        "https://[2001:DB8::A]/m" to "https|null|[2001:db8::a]|-1|/m",
        "https://[1:2:3:4:5:6:7:8]/m" to "https|null|[1:2:3:4:5:6:7:8]|-1|/m",
        "https://[1:2:3:4:5:6:7::]/m" to "https|null|[1:2:3:4:5:6:7::]|-1|/m",
        "https://[::]/m" to "https|null|[::]|-1|/m",
        "https://[1::2::3]/m" to "ILLEGAL",
        "https://[1:2:3]/m" to "ILLEGAL",
        "https://[12345::]/m" to "ILLEGAL",
        "https://[::1%25eth0]/m" to "ILLEGAL",
        "https://[::1]x/m" to "ILLEGAL",
        "https://[::1]:80a/m" to "ILLEGAL",
        "https://[::1/m" to "ILLEGAL",
        "https://[a]/m" to "ILLEGAL",
        "https://::1/m" to "https|null|null|-1|/m",
        "https://[:::1]/m" to "ILLEGAL",
        "https://127.0.0.1/m" to "https|null|127.0.0.1|-1|/m",
        "https://127.0.0.1:34567/m" to "https|null|127.0.0.1|34567|/m",
        "https://127.1/m" to "https|null|null|-1|/m",
        "https://0x7f.0.0.1/m" to "https|null|null|-1|/m",
        "https://2130706433/m" to "https|null|2130706433|-1|/m",
        "https://256.1.1.1/m" to "https|null|null|-1|/m",
        "https://1.2.3.4.5/m" to "https|null|null|-1|/m",
        "https://localhost/m" to "https|null|localhost|-1|/m",
        "https://a/m" to "https|null|a|-1|/m",
        "https://-a.com/m" to "https|null|null|-1|/m",
        "https://a-.com/m" to "https|null|null|-1|/m",
        "https://a--b.com/m" to "https|null|a--b.com|-1|/m",
        "https://1a.com/m" to "https|null|1a.com|-1|/m",
        "https://a.1/m" to "https|null|null|-1|/m",
        "https://a..b/m" to "https|null|null|-1|/m",
        "https://a.b./m" to "https|null|a.b.|-1|/m",
        "https://A.B.Com/m" to "https|null|a.b.com|-1|/m",
        "" to "null|null|null|-1|",
        "not a url" to "ILLEGAL",
        "mailto:a@b.c" to "mailto|null|null|-1|null",
        "mailto:a b" to "ILLEGAL",
        "javascript:alert(1)" to "javascript|null|null|-1|null",
        "a:b" to "a|null|null|-1|null",
        "1a:b" to "ILLEGAL",
        "a+b.c-d:e" to "a+b.c-d|null|null|-1|null",
        "a b:c" to "ILLEGAL",
        ":x" to "ILLEGAL",
        "https:" to "ILLEGAL",
        "https:x" to "https|null|null|-1|null",
        "https://a/m/../../x" to "https|null|a|-1|/m/../../x",
        "https://a//m" to "https|null|a|-1|//m",
        "/relative" to "null|null|null|-1|/relative",
        "?q" to "null|null|null|-1|",
        "#f" to "null|null|null|-1|",
        "https://a/m?" to "https|null|a|-1|/m",
        "https://a/m#" to "https|null|a|-1|/m",
        "https://a?#" to "https|null|a|-1|",
        "https://a#" to "https|null|a|-1|",
        "https://a@" to "https|null|null|-1|",
        "https://@a/" to "https||a|-1|/",
        "https://a:b:c/" to "https|null|null|-1|/",
        "https://:@a/" to "https|:|a|-1|/",
        "https://%/m" to "ILLEGAL",
        "https://a/%/m" to "ILLEGAL",
        "https://a/m%" to "ILLEGAL",
        "https://a/m%4" to "ILLEGAL",
        "https://a/\u007F" to "ILLEGAL",
        "https://a/\u0080" to "ILLEGAL",
        "https://a/\u00A0x" to "ILLEGAL",
        "https://a/\u2028" to "ILLEGAL",
        "https://a/\uD83D\uDED2" to "https|null|a|-1|/\uD83D\uDED2",
        "https://\u00E4.com/m" to "https|null|null|-1|/m",
        "https://a.com\u0301/m" to "https|null|null|-1|/m",
        "https://a.com:\u0661\u0662/m" to "https|null|null|-1|/m",
    )

    private fun describe(url: String): String {
        val parts = UrlParts.parse(url)
        return listOf(parts.scheme, parts.userInfo, parts.host, parts.port ?: -1, parts.rawPath).joinToString("|")
    }

    @Test
    fun parsesLikeJavaNetUri() {
        val mismatches = recorded.mapNotNull { (url, expected) ->
            val actual = try { describe(url) } catch (_: IllegalArgumentException) { "ILLEGAL" }
            if (actual == expected) null else "'$url': expected [$expected] but was [$actual]"
        }
        assertEquals(emptyList<String>(), mismatches)
    }

    @Test
    fun theHostOfAnAllowedLookingUrlIsTheRealOne() {
        assertEquals("evil.com", UrlParts.parse("https://api-scp.spar-ics.com@evil.com/m").host)
        assertEquals("api-scp.spar-ics.com", UrlParts.parse("https://evil.com@api-scp.spar-ics.com/m").host)
        assertEquals("evil.com", UrlParts.parse("https://evil.com#@api-scp.spar-ics.com/m").host)
        assertEquals("evil.com", UrlParts.parse("https://evil.com?@api-scp.spar-ics.com/m").host)
        assertEquals("evil.com", UrlParts.parse("https://evil.com/@api-scp.spar-ics.com/m").host)
        assertEquals("api-scp.spar-ics.com.", UrlParts.parse("https://API-SCP.spar-ics.com./m").host)
        assertNull(UrlParts.parse("https://a@b@api-scp.spar-ics.com/m").host)
        assertFailsWith<IllegalArgumentException> { UrlParts.parse("https://evil.com\\@api-scp.spar-ics.com/m") }
    }
}
