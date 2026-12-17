package org.groschen.spar.http

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.groschen.spar.auth.RawHttpResponse

/**
 * What the common transports hand to the engine, on every platform: method, URL, the complete header set (nothing
 * Ktor adds on its own: no Accept-Charset, no default User-Agent) and the body with its Content-Type.
 */
class KtorTransportMockTest {

    /** The engine runs on other threads, so the transport's timeout has to run on real time, not on the test's virtual time. */
    private fun realTime(block: suspend CoroutineScope.() -> Unit) = runTest { withContext(Dispatchers.Default) { block() } }

    private class Seen(val method: String, val url: String, val headers: Map<String, String>, val contentType: String?, val body: ByteArray?)

    private fun HttpRequestData.seen(): Seen {
        val content = body
        val bytes = when (content) {
            is OutgoingContent.ByteArrayContent -> content.bytes()
            is OutgoingContent.NoContent -> null
            else -> error("unexpected content $content")
        }
        // what the engine is given as headers; Content-Type comes with the body
        return Seen(
            method = method.value,
            url = url.toString(),
            headers = headers.entries().associate { (k, v) -> k to v.joinToString(",") },
            contentType = content.contentType?.toString(),
            body = bytes,
        )
    }

    private fun mock(handler: suspend MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData) = MockEngine(handler)

    private val ua = "Groschen/0.1 (Independent Companion)"
    private val sparHeaders = mapOf(
        "Accept" to "application/json", "User-Agent" to ua, "SP-App-Language" to "de",
        "SP-Device-OS-Type" to "Android", "SP-App-Version" to "27.0.0", "Authorization" to "Bearer t",
    )

    private suspend fun spar(method: String, headers: Map<String, String>, body: String?): Seen {
        val seen = mutableListOf<Seen>()
        val transport = KtorSparTransport(mock { request -> seen += request.seen(); respond("{}", HttpStatusCode.OK) })
        transport.execute(method, "https://api-scp.spar-ics.com/m/v9/x?q=1", headers, body)
        return seen.single()
    }

    @Test
    fun getSendsExactlyTheGivenHeadersAndNoBody() = realTime {
        val s = spar("GET", sparHeaders, null)
        assertEquals("GET", s.method)
        assertEquals("https://api-scp.spar-ics.com/m/v9/x?q=1", s.url)
        assertEquals(sparHeaders, s.headers)
        assertNull(s.body)
        assertNull(s.contentType)
    }

    @Test
    fun deleteWithoutBodyHasNoBody() = realTime {
        val s = spar("delete", sparHeaders, null)
        assertEquals("DELETE", s.method)
        assertEquals(sparHeaders, s.headers)
        assertNull(s.body)
    }

    @Test
    fun jsonPostSendsUtf8BytesWithTheOriginalContentType() = realTime {
        val s = spar("POST", sparHeaders + ("Content-Type" to "application/json; charset=utf-8"), """{"a":"ä"}""")
        assertEquals("POST", s.method)
        assertEquals(sparHeaders, s.headers)
        assertEquals("application/json; charset=utf-8", s.contentType)
        assertEquals("""{"a":"ä"}""".encodeToByteArray().toList(), s.body!!.toList())
    }

    @Test
    fun postAndPutWithoutBodyGetAnEmptyJsonBody() = realTime {
        for (method in listOf("POST", "PUT")) {
            val s = spar(method, sparHeaders, null)
            assertEquals(method, s.method)
            assertEquals(sparHeaders, s.headers)
            assertEquals("application/json; charset=utf-8", s.contentType)
            assertEquals(0, s.body!!.size)
        }
    }

    @Test
    fun formPostSendsTheEncodedBodyAndTheFormContentType() = realTime {
        val seen = mutableListOf<Seen>()
        val transport = KtorFormPostTransport(mock { request -> seen += request.seen(); respond("{}", HttpStatusCode.OK) })
        val headers = mapOf(
            "Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded; charset=utf-8",
            "apikey" to "K", "User-Agent" to ua,
        )
        transport.executePost("https://accounts.eu2.gigya.com/accounts.getJWT", "a=b&c=%C3%A4", headers)
        val s = seen.single()
        assertEquals("POST", s.method)
        assertEquals(headers - "Content-Type", s.headers)
        assertEquals("application/x-www-form-urlencoded; charset=utf-8", s.contentType)
        assertEquals("a=b&c=%C3%A4", s.body!!.decodeToString())
    }

    @Test
    fun anyStatusIsAResponseAndTheLastHeaderValueWins() = realTime {
        val transport = KtorSparTransport(mock {
            respond(
                "boom", HttpStatusCode.InternalServerError,
                headersOf(HttpHeaders.ContentType to listOf("text/plain; charset=ISO-8859-1"), "X-B" to listOf("1", "2"), "X-Remaining-Requests" to listOf("7")),
            )
        })
        val r = transport.execute("GET", "https://api-scp.spar-ics.com/x", sparHeaders, null)
        assertEquals(500, r.statusCode)
        assertEquals("boom", r.bodyText)
        assertEquals("2", r.headers["X-B"])
        assertEquals("2", r.headers["x-b"])
        assertEquals("7", r.headers["x-remaining-requests"])
    }

    // --- redirects, by the rules of OkHttp 5 ---

    private class Hop(val method: String, val path: String, val authorization: String?, val bodySize: Int?, val contentType: String?)

    private suspend fun redirectRun(method: String, status: Int, location: String, body: String?, host: String = "api-scp.spar-ics.com"): Pair<RawHttpResponse, List<Hop>> {
        val hops = mutableListOf<Hop>()
        val engine = mock { request ->
            val s = request.seen()
            hops += Hop(s.method, request.url.encodedPath + (request.url.host.takeIf { it != host }?.let { "@$it" } ?: ""), s.headers["Authorization"], s.body?.size, s.headers["Content-Type"] ?: s.contentType)
            if (hops.size == 1) respond("", HttpStatusCode.fromValue(status), headersOf(HttpHeaders.Location, location)) else respond("done", HttpStatusCode.OK)
        }
        val headers = if (body != null) sparHeaders + ("Content-Type" to "application/json; charset=utf-8") else sparHeaders
        return KtorSparTransport(engine).execute(method, "https://$host/start", headers, body) to hops
    }

    @Test
    fun redirectsFollowTheOkHttpRules() = realTime {
        for (status in listOf(300, 301, 302, 303)) {
            val (r, hops) = redirectRun("POST", status, "/target", """{"a":1}""")
            assertEquals("done", r.bodyText, "status $status")
            assertEquals(listOf("POST", "GET"), hops.map { it.method }, "status $status")
            assertEquals(listOf(7, null), hops.map { it.bodySize }, "status $status")
            assertNull(hops[1].contentType, "status $status")
            val (_, deleteHops) = redirectRun("DELETE", status, "/target", null)
            assertEquals(listOf("DELETE", "GET"), deleteHops.map { it.method }, "DELETE $status")
        }
        for (status in listOf(307, 308)) {
            val (_, hops) = redirectRun("POST", status, "/target", """{"a":1}""")
            assertEquals(listOf("POST", "POST"), hops.map { it.method })
            assertEquals(listOf(7, 7), hops.map { it.bodySize })
            val (_, deleteHops) = redirectRun("DELETE", status, "/target", null)
            assertEquals(listOf("DELETE", "DELETE"), deleteHops.map { it.method })
        }
        val (_, getHops) = redirectRun("GET", 302, "/target", null)
        assertEquals(listOf("GET", "GET"), getHops.map { it.method })
    }

    @Test
    fun authorizationIsDroppedWhenTheHostChanges() = realTime {
        val (_, same) = redirectRun("GET", 302, "https://api-scp.spar-ics.com/other", null)
        assertEquals(listOf("Bearer t", "Bearer t"), same.map { it.authorization })
        val (_, other) = redirectRun("GET", 302, "https://other.example/x", null)
        assertEquals(listOf("Bearer t", null), other.map { it.authorization })
        val (_, scheme) = redirectRun("GET", 302, "http://api-scp.spar-ics.com/x", null)
        assertEquals(listOf("Bearer t", null), scheme.map { it.authorization }) // port 443 -> 80 is another origin
    }

    @Test
    fun redirectWithoutLocationOrToAnotherSchemeIsTheResponse() = realTime {
        val (r1, hops1) = redirectRun("GET", 302, "ftp://x/y", null)
        assertEquals(302, r1.statusCode)
        assertEquals(1, hops1.size)
        val engine = mock { respond("", HttpStatusCode.Found) }
        val r2 = KtorSparTransport(engine).execute("GET", "https://api-scp.spar-ics.com/start", sparHeaders, null)
        assertEquals(302, r2.statusCode)
    }

    @Test
    fun redirectLoopEndsAfterTwentyFollowUps() = realTime {
        var requests = 0
        val engine = mock { requests++; respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/again")) }
        assertFailsWith<SparTooManyRedirectsException> { KtorSparTransport(engine).execute("GET", "https://api-scp.spar-ics.com/start", sparHeaders, null) }
        assertEquals(21, requests)
    }

    // --- cancellation and timeouts ---

    @Test
    fun cancellingTheCallerCancelsTheRequest() = realTime {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val engine = mock {
            started.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        val job = launch(Dispatchers.Default) { KtorSparTransport(engine).execute("GET", "https://api-scp.spar-ics.com/x", sparHeaders, null) }
        withContext(Dispatchers.Default) { started.await() }
        job.cancel()
        withContext(Dispatchers.Default) { cancelled.await() }
        job.join()
        assertTrue(job.isCancelled)
    }

    @Test
    fun theCallTimeoutIsANetworkErrorNotACancellation() = realTime {
        val engine = mock { awaitCancellation() }
        val transport = KtorSparTransport(engine, SparHttpTimeouts(callMillis = 150))
        val failure = withContext(Dispatchers.Default) {
            try { transport.execute("GET", "https://api-scp.spar-ics.com/x", sparHeaders, null); null } catch (e: Throwable) { e }
        }
        assertIs<SparCallTimeoutException>(failure)
    }

    @Test
    fun defaultTimeoutsAreTheOnesOfTheOkHttpTransports() {
        val t = SparHttpTimeouts()
        assertEquals(10_000L, t.connectMillis)
        assertEquals(15_000L, t.socketMillis)
        assertEquals(25_000L, t.callMillis)
    }

    @Test
    fun callerCancellationIsNotConvertedWhileATimeoutIsPending() = realTime {
        val started = CompletableDeferred<Unit>()
        val engine = mock { started.complete(Unit); awaitCancellation() }
        val deferred = async(Dispatchers.Default) { KtorSparTransport(engine).execute("GET", "https://api-scp.spar-ics.com/x", sparHeaders, null) }
        withContext(Dispatchers.Default) { started.await() }
        deferred.cancel()
        assertFailsWith<CancellationException> { deferred.await() }
    }

    @Test
    fun bodyBytesAreReadIntoTheResponse() = realTime {
        val engine = mock { respond(ByteReadChannel("ä€".encodeToByteArray()), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }
        val r = KtorSparTransport(engine).execute("GET", "https://api-scp.spar-ics.com/x", sparHeaders, null)
        assertEquals("ä€", r.bodyText)
    }
}
