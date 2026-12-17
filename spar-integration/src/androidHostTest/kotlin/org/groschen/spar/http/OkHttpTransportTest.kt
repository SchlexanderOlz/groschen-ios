package org.groschen.spar.http

import com.google.common.truth.Truth.assertWithMessage
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.groschen.spar.auth.FormPostTransport
import org.groschen.spar.auth.OkHttpFormPostTransport
import org.groschen.spar.auth.RawHttpResponse
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The OkHttp transports against a real loopback socket: they must not block the caller's thread and must
 * cancel the OkHttp call (closing the connection) when the coroutine is cancelled, whether the server is
 * silent, or stalls halfway through the response body.
 */
class OkHttpTransportTest {

    private lateinit var server: ServerSocket
    private val accepted = CountDownLatch(1)
    private val connectionClosed = CountDownLatch(1)
    private val connections = AtomicInteger()

    /** What the fake server does after it has read the request head. */
    @Volatile
    private var behaviour: (Socket) -> Unit = { }

    private val url get() = "http://127.0.0.1:${server.localPort}/accounts.getJWT"

    @Before
    fun setUp() {
        server = ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    return@thread
                }
                connections.incrementAndGet()
                thread(isDaemon = true) { serve(socket) }
            }
        }
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun serve(socket: Socket) {
        socket.use {
            val input = it.getInputStream()
            // Read until the end of the request head (and a small body, if any).
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val b = input.read()
                if (b < 0) return
                head.append(b.toChar())
            }
            accepted.countDown()
            behaviour(it)
            // Wait for the client to hang up (EOF or reset) and report it.
            try {
                while (input.read() >= 0) { /* drain */ }
            } catch (_: Exception) {
            }
            connectionClosed.countDown()
        }
    }

    private fun Socket.respond(raw: String) {
        getOutputStream().apply {
            write(raw.toByteArray(Charsets.ISO_8859_1))
            flush()
        }
    }

    private val formTransport: FormPostTransport = OkHttpFormPostTransport()
    private val sparTransport: SparHttpTransport = OkHttpSparTransport()

    private val transports: List<Pair<String, suspend () -> RawHttpResponse>>
        get() = listOf(
            "form" to { formTransport.executePost(url, "a=b", mapOf("Accept" to "application/json")) },
            "spar" to { sparTransport.execute("POST", url, mapOf("Accept" to "application/json"), """{"a":1}""") },
        )

    @Test
    fun `both transports return status, headers and body`() = runBlocking {
        behaviour = { it.respond("HTTP/1.1 201 Created\r\nX-Test: yes\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello") }
        for ((name, call) in transports) {
            val resp = call()
            assertWithMessage(name).that(resp.statusCode).isEqualTo(201)
            assertWithMessage(name).that(resp.headers["X-Test"]).isEqualTo("yes")
            assertWithMessage(name).that(resp.bodyText).isEqualTo("hello")
        }
    }

    private fun awaitCancelledAndClosed(name: String, awaitStarted: () -> Unit, call: suspend () -> RawHttpResponse) {
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            runBlocking {
                // One thread for everything: if the transport blocked it, the ticker below could not run.
                var ticks = 0
                val ticker = launch(dispatcher) { while (true) { delay(10); ticks++ } }
                val job: Job = launch(dispatcher) { call() }
                check(accepted.await(10, TimeUnit.SECONDS)) { "$name: server never saw the request" }
                awaitStarted()
                val ticksWhileWaiting = ticks
                delay(100)
                assertWithMessage("$name: caller thread stayed free").that(ticks).isGreaterThan(ticksWhileWaiting)

                job.cancel()
                job.join()
                assertWithMessage("$name: ends cancelled").that(job.isCancelled).isTrue()
                ticker.cancel()
            }
            assertWithMessage("$name: OkHttp call was cancelled").that(connectionClosed.await(5, TimeUnit.SECONDS)).isTrue()
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun `form transport does not block and cancels the call while the server stays silent`() {
        behaviour = { } // never answers
        awaitCancelledAndClosed("form", {}, transports[0].second)
    }

    @Test
    fun `spar transport does not block and cancels the call while the server stays silent`() {
        behaviour = { } // never answers
        awaitCancelledAndClosed("spar", {}, transports[1].second)
    }

    @Test
    fun `spar transport cancels the call while the response body is still being read`() {
        // Head says 1000 bytes, only 10 arrive, then the server stalls: the client is inside body.string().
        behaviour = {
            it.respond("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\n0123456789")
        }
        awaitCancelledAndClosed("spar-body", { Thread.sleep(300) }, transports[1].second)
    }
}
