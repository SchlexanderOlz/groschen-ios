package org.groschen.spar.http

import com.google.common.truth.Truth.assertThat
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.config.SparInteropConfig
import org.junit.Test

class AuthenticatedSparHttpClientTest {

    private val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
    private val clock = ServerTimeClock({ 1_750_000_000_000L })

    private fun TestScope.client(
        minIntervalMillis: Long,
        transport: SparHttpTransport,
    ): AuthenticatedSparHttpClient {
        val cdc = SapCdcClient({ cfg }, clock, transport = { _, _, _ -> RawHttpResponse(200, emptyMap(), "{}") })
        val tokens = SparTokenManager(cdc, clock, { CdcSession("u", "t", "s") })
        return AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = tokens,
            serverClock = clock,
            transport = transport,
            minIntervalMillis = minIntervalMillis,
            nowMillis = { testScheduler.currentTime },
        )
    }

    private suspend fun AuthenticatedSparHttpClient.publicGet(path: String) =
        request("public_test", "GET", cfg.appBaseUrl, path, authenticated = false)

    @Test
    fun `rate limit spaces concurrent requests by the minimum interval on virtual time`() = runTest(timeout = 20.seconds) {
        val starts = mutableListOf<Long>()
        val http = client(350L) { _, _, _, _ ->
            starts += testScheduler.currentTime
            RawHttpResponse(200, emptyMap(), "{}")
        }

        val results = (1..3).map { i -> async { http.publicGet("p$i") } }.awaitAll()

        assertThat(results.map { it.statusCode }).containsExactly(200, 200, 200)
        assertThat(starts).containsExactly(0L, 350L, 700L).inOrder()
    }

    @Test
    fun `a request cancelled while waiting for the rate limit releases it for the next request`() = runTest(timeout = 20.seconds) {
        val seen = mutableListOf<String>()
        val http = client(1_000L) { _, url, _, _ ->
            seen += url.substringAfterLast('/')
            RawHttpResponse(200, emptyMap(), "{}")
        }

        http.publicGet("first")
        val waiting = launch { http.publicGet("cancelled") }
        runCurrent() // `cancelled` now sleeps inside the rate-limit lock
        waiting.cancel()
        val third = async { http.publicGet("third") }
        advanceTimeBy(1_001L)
        runCurrent()

        assertThat(third.await().statusCode).isEqualTo(200)
        assertThat(seen).containsExactly("first", "third").inOrder()
    }
}
