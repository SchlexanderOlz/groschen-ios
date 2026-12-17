package org.groschen.spar.http

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** One request exactly as the server read it: request line, header lines in order, body bytes. */
class RecordedRequest(val requestLine: String, val headerLines: List<String>, val body: ByteArray) {
    fun header(name: String): String? =
        headerLines.firstOrNull { it.substringBefore(':').equals(name, ignoreCase = true) }?.substringAfter(':')?.trim()

    override fun toString(): String = (listOf(requestLine) + headerLines).joinToString("\n") + "\n\n" + String(body, Charsets.ISO_8859_1)
}

/**
 * Loopback HTTP/1.1 server on a raw socket, no library involved: records the request bytes and answers with
 * whatever [respond] writes. Only ever bound to 127.0.0.1.
 */
class LoopbackServer(private val respond: (index: Int, request: RecordedRequest, socket: Socket) -> Unit) : AutoCloseable {
    private val server = ServerSocket(0, 20, InetAddress.getLoopbackAddress())
    val requests = CopyOnWriteArrayList<RecordedRequest>()
    val port: Int get() = server.localPort
    fun url(path: String) = "http://127.0.0.1:$port$path"

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: Exception) { return@thread }
                thread(isDaemon = true) { serve(socket) }
            }
        }
    }

    private fun serve(socket: Socket) {
        socket.use { s ->
            val input = s.getInputStream()
            while (true) {
                val request = readRequest(input) ?: return
                val index = requests.size
                requests += request
                try { respond(index, request, s) } catch (_: Exception) { return }
            }
        }
    }

    private fun readRequest(input: InputStream): RecordedRequest? {
        val head = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            val bytes = head.toByteArray()
            if (bytes.size >= 4 && bytes[bytes.size - 4] == '\r'.code.toByte() && bytes[bytes.size - 3] == '\n'.code.toByte() &&
                bytes[bytes.size - 2] == '\r'.code.toByte() && bytes[bytes.size - 1] == '\n'.code.toByte()
            ) break
        }
        val lines = String(head.toByteArray(), Charsets.ISO_8859_1).trimEnd().split("\r\n")
        val headerLines = lines.drop(1)
        val length = headerLines.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()?.toInt() ?: 0
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) break
            read += n
        }
        return RecordedRequest(lines[0], headerLines, body)
    }

    override fun close() = server.close()

    companion object {
        fun Socket.write(raw: ByteArray) = getOutputStream().apply { write(raw); flush() }
        fun Socket.write(raw: String) = write(raw.toByteArray(Charsets.ISO_8859_1))
        fun Socket.ok(body: String = "", extraHeaders: String = "") =
            write("HTTP/1.1 200 OK\r\n${extraHeaders}Content-Length: ${body.toByteArray().size}\r\n\r\n$body")
    }
}
