package org.groschen.spar.http

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.groschen.spar.http.LoopbackServer.Companion.write

/** The timeouts of the Ktor transports on the OkHttp engine, against a loopback socket that stalls. */
class KtorTimeoutTest {

    private fun transport(timeouts: SparHttpTimeouts) = KtorSparTransport(createSparHttpEngine(), timeouts)

    @Test
    fun aSilentServerEndsWithTheSocketTimeoutNotWithTheCallTimeout() {
        LoopbackServer { _, _, _ -> Thread.sleep(5_000) }.use { server ->
            val started = System.nanoTime()
            val failure = assertFailsWith<Exception> {
                runBlocking { transport(SparHttpTimeouts(socketMillis = 300, callMillis = 4_000)).execute("GET", server.url("/x"), emptyMap(), null) }
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertFalse(failure is CancellationException, "$failure")
            assertFalse(failure is SparCallTimeoutException, "$failure")
            assertTrue(elapsedMs < 3_000, "took $elapsedMs ms: $failure")
        }
    }

    @Test
    fun aServerThatKeepsTrickling_endsWithTheCallTimeout() {
        LoopbackServer { _, _, s ->
            s.write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n")
            repeat(50) { s.write("x"); Thread.sleep(100) }
        }.use { server ->
            val started = System.nanoTime()
            val failure = assertFailsWith<Exception> {
                runBlocking { transport(SparHttpTimeouts(socketMillis = 2_000, callMillis = 700)).execute("GET", server.url("/x"), emptyMap(), null) }
            }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            assertTrue(failure is SparCallTimeoutException, "$failure")
            assertFalse(failure is CancellationException)
            assertTrue(elapsedMs in 600..3_000, "took $elapsedMs ms")
        }
    }

    @Test
    fun connectionRefusedIsAnIoErrorNotACancellation() {
        val port = LoopbackServer { _, _, _ -> }.let { s -> val p = s.port; s.close(); p }
        val failure = assertFailsWith<Exception> {
            runBlocking { transport(SparHttpTimeouts()).execute("GET", "http://127.0.0.1:$port/x", emptyMap(), null) }
        }
        assertFalse(failure is CancellationException, "$failure")
        assertEquals(false, failure.message.isNullOrBlank(), "message of $failure")
    }
}
