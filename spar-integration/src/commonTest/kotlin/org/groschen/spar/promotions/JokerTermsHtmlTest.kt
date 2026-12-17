package org.groschen.spar.promotions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.http.AuthenticatedSparHttpClient

/** The plain-text conversion of the Joker terms (regular expressions): same output on the JVM and on iOS. */
class JokerTermsHtmlTest {

    private val cfg = SparInteropConfig(cdcApiKey = "K")
    private val clock = ServerTimeClock({ 1_750_000_000_000L })

    private fun service(status: Int, body: String): SparPromotionsService {
        val cdc = SapCdcClient({ cfg }, clock, transport = { _, _, _ -> RawHttpResponse(200, emptyMap(), "{}") })
        val http = AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = SparTokenManager(cdc, clock, { CdcSession("u", "t", "s") }),
            serverClock = clock,
            transport = { _, _, _, _ -> RawHttpResponse(status, emptyMap(), body) },
        )
        return SparPromotionsService(http, { cfg }, clock)
    }

    private fun jsonWith(html: String) = """{"terms":${kotlinx.serialization.json.JsonPrimitive(html)}}"""

    @Test
    fun convertsParagraphsBreaksAndEntities() = runTest {
        val html = "<html><head><title>x</title><STYLE>p{color:red}</STYLE></head><body>" +
            "<p>Erster &amp; <b>wichtiger</b>&nbsp;Absatz.</p>\n\n\n\n<p>Zweiter<br>Absatz<BR/>drei<br  />vier</p>   <p>  eingerückt  </p>" +
            "<!-- c --></body></html>"
        val text = service(200, jsonWith(html)).fetchOfficialJokerTermsPlainText()
        // recorded from the JVM before the code moved to common
        assertEquals("Erster & wichtiger Absatz.\n\nZweiter\nAbsatz\ndrei\nvier\n\neingerückt", text)
    }

    @Test
    fun missingOrBrokenTermsGiveNull() = runTest {
        assertNull(service(500, jsonWith("<p>x</p>")).fetchOfficialJokerTermsPlainText())
        assertNull(service(200, "").fetchOfficialJokerTermsPlainText())
        assertNull(service(200, "not json").fetchOfficialJokerTermsPlainText())
        assertNull(service(200, """{"other":1}""").fetchOfficialJokerTermsPlainText())
    }
}
