package org.groschen.spar.promotions

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.io.encoding.Base64
import org.groschen.spar.storage.deleteRecursivelyQuietly
import org.groschen.spar.storage.newTempDir
import kotlinx.io.files.Path
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.seconds
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.http.SparHttpTransport
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Traps of making [PromotionIntelligenceRepository] suspend: the merge-and-persist blocks need mutual
 * exclusion against each other, and nothing may be merged from a read taken before a network call.
 */
class PromotionRepositoryConcurrencyTest {

    private val secret = Base64.encode("unit-test-cdc-session-secret-32b".encodeToByteArray())
    private val clock = ServerTimeClock({ 1_796_905_365_000L })
    private val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
    private lateinit var dir: Path

    @BeforeTest
    fun setUp() {
        dir = newTempDir()
    }

    @AfterTest
    fun tearDown() {
        deleteRecursivelyQuietly(dir)
    }

    private fun jwt(): String {
        val enc = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val header = enc.encode("""{"alg":"RS256"}""".encodeToByteArray())
        val payload = enc.encode(
            buildJsonObject {
                put("UID", "cdc-1")
                put("exp", 1_900_000_000L)
            }.toString().encodeToByteArray()
        )
        return "$header.$payload.SIG"
    }

    private fun repository(
        transport: SparHttpTransport,
        ioDispatcher: CoroutineDispatcher,
    ): PromotionIntelligenceRepository {
        val cdc = SapCdcClient(
            configProvider = { cfg },
            serverClock = clock,
            transport = { _, _, _ -> RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${jwt()}"}""") },
        )
        val tokens = SparTokenManager(cdc, clock, { CdcSession("cdc-1", "tok", secret) })
        val http = AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = tokens,
            serverClock = clock,
            transport = transport,
        )
        val service = SparPromotionsService(http, { cfg }, clock)
        return PromotionIntelligenceRepository(Path(dir, "promos.json"), service, clock, ioContext = ioDispatcher)
    }

    private val jokersJson = """
        {"jokers":[{"id":"j1","validTo":"2026-12-12T22:59:59Z","validFrom":"2026-12-06T23:00:00Z",
        "promotionType":"joker4","isScratched":false,"redeemed":false}]}
    """.trimIndent()

    private fun happyResponse(method: String, url: String, body: String?): RawHttpResponse = when {
        url.endsWith("/features") -> RawHttpResponse(200, emptyMap(), "{}")
        url.endsWith("/properties") && method == "POST" -> RawHttpResponse(200, emptyMap(), body ?: "{}")
        url.endsWith("/properties") -> RawHttpResponse(
            200,
            emptyMap(),
            """{"printBon":true,"promoAutoRedemption":true,"numberOfSelectedJokers":0,"digitalRabattmarkerl":false}""",
        )
        url.endsWith("/jokers") -> RawHttpResponse(200, emptyMap(), jokersJson)
        url.endsWith("/promotions/vouchers") -> RawHttpResponse(200, emptyMap(), """{"items":[]}""")
        url.endsWith("/rabattmarkerl/details") -> RawHttpResponse(404, emptyMap(), "{}")
        url.contains("public/rabattmarkerl/info") -> RawHttpResponse(204, emptyMap(), "")
        url.contains("public/joker/terms/0") -> RawHttpResponse(200, emptyMap(), """{"terms":"<p>T</p>"}""")
        else -> RawHttpResponse(404, emptyMap(), "{}")
    }

    @Test
    fun `concurrent refresh and checkout update lose neither result`() = runTest {
        // The persist block suspends (file I/O on the I/O dispatcher), so without mutual exclusion the second
        // merge reads the state from before the first one finished and overwrites it.
        val io = StandardTestDispatcher(testScheduler)
        val repo = repository({ method, url, _, body -> happyResponse(method, url, body) }, io)

        launch { repo.refreshAllForIdentity("cdc-1", "FP-1") }
        launch { repo.updateCheckoutJokerSelection("cdc-1", autoRedemption = false, selectedJokersCount = 3) }
        advanceUntilIdle()

        val state = repo.state.value
        assertEquals(listOf("j1"), state.activeJokers.map { it.id }.toList())
        assertEquals(3, state.checkoutProperties.numberOfSelectedJokers)
        assertFalse(state.checkoutProperties.promoAutoRedemption)
    }

    @Test
    fun `detail load during a refresh does not lose the refreshed state or the detail`() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        var jokers = jokersJson
        val repo = repository(
            { method, url, _, body ->
                when {
                    url.endsWith("/jokers") -> RawHttpResponse(200, emptyMap(), jokers)
                    url.contains("/promotions/jokers/j1") ->
                        RawHttpResponse(200, emptyMap(), """{"title":"Detail-Titel","conditionsText":"Bedingungen"}""")
                    else -> happyResponse(method, url, body)
                }
            },
            io,
        )
        launch { repo.refreshAllForIdentity("cdc-1", "FP-1") }
        advanceUntilIdle()
        assertEquals(listOf("j1"), repo.state.value.activeJokers.map { it.id }.toList())

        jokers = """
            {"jokers":[
              {"id":"j1","validTo":"2026-12-12T22:59:59Z","validFrom":"2026-12-06T23:00:00Z","promotionType":"joker4"},
              {"id":"j2","validTo":"2026-12-12T22:59:59Z","validFrom":"2026-12-06T23:00:00Z","promotionType":"joker4"}
            ]}
        """.trimIndent()
        launch { repo.refreshAllForIdentity("cdc-1", "FP-1") }
        launch { repo.loadJokerDetail("cdc-1", "j1") }
        advanceUntilIdle()

        val state = repo.state.value
        assertEquals(listOf("j1", "j2"), state.activeJokers.map { it.id }.toList())
        assertEquals("Detail-Titel", state.activeJokers.first { it.id == "j1" }.detailTitle)
    }

    @Test
    fun `fallback checkout properties come from the state at merge time and not from before the network calls`() = runTest(
        timeout = 30.seconds,
    ) {
        val jokersRequested = CompletableDeferred<Unit>()
        val releaseJokers = CompletableDeferred<Unit>()
        val repo = repository(
            { method, url, _, body ->
                if (url.endsWith("/jokers")) {
                    jokersRequested.complete(Unit)
                    withTimeout(20.seconds) { releaseJokers.await() } // the gate must be released by the test
                }
                // Property GET fails -> refresh falls back to the properties it already has.
                if (url.endsWith("/properties") && method == "GET") {
                    RawHttpResponse(500, emptyMap(), "{}")
                } else {
                    happyResponse(method, url, body)
                }
            },
            Dispatchers.Default,
        )

        withContext(Dispatchers.Default) {
            val refresh = async { repo.refreshAllForIdentity("cdc-1", "FP-1") }
            withTimeout(20.seconds) { jokersRequested.await() } // the refresh must reach the jokers request
            // While the refresh waits for the server, the user changes the checkout properties.
            repo.updateCheckoutJokerSelection("cdc-1", autoRedemption = false, selectedJokersCount = 3)
            releaseJokers.complete(Unit)
            refresh.await()
        }

        val props = repo.state.value.checkoutProperties
        assertEquals(3, props.numberOfSelectedJokers)
        assertFalse(props.promoAutoRedemption)
    }
}
