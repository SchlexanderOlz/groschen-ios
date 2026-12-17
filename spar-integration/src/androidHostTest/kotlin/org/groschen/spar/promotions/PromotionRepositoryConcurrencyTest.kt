package org.groschen.spar.promotions

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.io.files.Path
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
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
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Traps of making [PromotionIntelligenceRepository] suspend: the merge-and-persist blocks need mutual
 * exclusion against each other, and nothing may be merged from a read taken before a network call.
 */
class PromotionRepositoryConcurrencyTest {

    private val secret = Base64.getEncoder()
        .encodeToString("unit-test-cdc-session-secret-32b".toByteArray(StandardCharsets.UTF_8))
    private val clock = ServerTimeClock({ 1_796_905_365_000L })
    private val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("groschen-repo-concurrency").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun jwt(): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val header = enc.encodeToString("""{"alg":"RS256"}""".toByteArray())
        val payload = enc.encodeToString(
            buildJsonObject {
                put("UID", "cdc-1")
                put("exp", 1_900_000_000L)
            }.toString().toByteArray()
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
        return PromotionIntelligenceRepository(Path(File(dir, "promos.json").path), service, clock, ioContext = ioDispatcher)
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
        assertThat(state.activeJokers.map { it.id }).containsExactly("j1")
        assertThat(state.checkoutProperties.numberOfSelectedJokers).isEqualTo(3)
        assertThat(state.checkoutProperties.promoAutoRedemption).isFalse()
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
        assertThat(repo.state.value.activeJokers.map { it.id }).containsExactly("j1")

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
        assertThat(state.activeJokers.map { it.id }).containsExactly("j1", "j2")
        assertThat(state.activeJokers.first { it.id == "j1" }.detailTitle).isEqualTo("Detail-Titel")
    }

    @Test
    fun `fallback checkout properties come from the state at merge time, not from before the network calls`() = runTest(
        timeout = kotlin.time.Duration.parse("30s"),
    ) {
        val jokersRequested = CountDownLatch(1)
        val releaseJokers = CountDownLatch(1)
        val repo = repository(
            { method, url, _, body ->
                if (url.endsWith("/jokers")) {
                    jokersRequested.countDown()
                    check(releaseJokers.await(20, TimeUnit.SECONDS)) { "test gate was never released" }
                }
                // Property GET fails -> refresh falls back to the properties it already has.
                if (url.endsWith("/properties") && method == "GET") {
                    RawHttpResponse(500, emptyMap(), "{}")
                } else {
                    happyResponse(method, url, body)
                }
            },
            Dispatchers.IO,
        )

        withContext(Dispatchers.Default) {
            val refresh = async { repo.refreshAllForIdentity("cdc-1", "FP-1") }
            check(jokersRequested.await(20, TimeUnit.SECONDS)) { "refresh never reached the jokers request" }
            // While the refresh waits for the server, the user changes the checkout properties.
            repo.updateCheckoutJokerSelection("cdc-1", autoRedemption = false, selectedJokersCount = 3)
            releaseJokers.countDown()
            refresh.await()
        }

        val props = repo.state.value.checkoutProperties
        assertThat(props.numberOfSelectedJokers).isEqualTo(3)
        assertThat(props.promoAutoRedemption).isFalse()
    }
}
