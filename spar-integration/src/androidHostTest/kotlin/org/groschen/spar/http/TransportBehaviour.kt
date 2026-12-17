package org.groschen.spar.http

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import org.groschen.spar.auth.FormPostTransport
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.http.LoopbackServer.Companion.ok
import org.groschen.spar.http.LoopbackServer.Companion.write

/** The transports under test. One place to switch between implementations. */
object Transports {
    fun form(): FormPostTransport = KtorFormPostTransport(createSparHttpEngine())
    fun spar(): SparHttpTransport = KtorSparTransport(createSparHttpEngine())
}

private const val UA = "Groschen/0.1 (Independent Companion)"

val sparHeaders = mapOf(
    "Accept" to "application/json", "User-Agent" to UA, "SP-App-Language" to "de",
    "SP-Device-OS-Type" to "Android", "SP-App-Version" to "27.0.0", "Authorization" to "Bearer t",
)
val formHeaders = mapOf(
    "Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded; charset=utf-8",
    "apikey" to "K", "User-Agent" to UA,
)

fun gzip(text: String): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

/** Header names and values as the server read them, without the port that changes on every run. */
fun RecordedRequest.wire(): String =
    (listOf(requestLine) + headerLines.map { if (it.startsWith("Host:")) "Host: <host>" else it })
        .sorted().joinToString(" | ") + " || body=" + String(body, Charsets.UTF_8)

/** What every scenario of the behaviour matrix did, as text, so the same scenarios run against any transport. */
fun runBehaviourMatrix(): Map<String, String> = runBlocking {
    val result = linkedMapOf<String, String>()

    fun RawHttpResponse.show() = "status=$statusCode headers=${headers.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value}" }} body='$bodyText'"

    // --- redirects ---
    for (method in listOf("GET", "POST", "DELETE")) for (status in listOf(300, 301, 302, 303, 307, 308)) {
        LoopbackServer { i, _, s ->
            if (i == 0) s.write("HTTP/1.1 $status Redirect\r\nLocation: /target\r\nContent-Length: 0\r\n\r\n") else s.ok("done")
        }.use { server ->
            val body = if (method == "POST") """{"a":1}""" else null
            val r = Transports.spar().execute(method, server.url("/start"), sparHeaders + (if (body != null) mapOf("Content-Type" to "application/json; charset=utf-8") else emptyMap()), body)
            result["redirect $method $status"] = "${r.statusCode} '${r.bodyText}' requests=${server.requests.map { it.requestLine.substringBefore(" HTTP") + " body=" + it.body.size + " ct=" + it.header("Content-Type") }}"
        }
    }
    // form POST through a redirect
    LoopbackServer { i, _, s -> if (i == 0) s.write("HTTP/1.1 302 Found\r\nLocation: /target\r\nContent-Length: 0\r\n\r\n") else s.ok("done") }.use { server ->
        val r = Transports.form().executePost(server.url("/start"), "a=b", formHeaders)
        result["redirect form 302"] = "${r.statusCode} '${r.bodyText}' requests=${server.requests.map { it.requestLine.substringBefore(" HTTP") + " body=" + it.body.size }}"
    }
    // Authorization across hosts, absolute and relative Location, no Location, loop
    LoopbackServer { i, req, s ->
        if (i == 0) s.write("HTTP/1.1 302 Found\r\nLocation: http://localhost:${req.header("Host")!!.substringAfter(':')}/other\r\nContent-Length: 0\r\n\r\n") else s.ok("x")
    }.use { server ->
        Transports.spar().execute("GET", server.url("/start"), sparHeaders, null)
        result["redirect to other host keeps"] = server.requests.map { it.requestLine.substringBefore(" HTTP") + " auth=" + it.header("Authorization") }.toString()
    }
    LoopbackServer { _, _, s -> s.write("HTTP/1.1 302 Found\r\nContent-Length: 0\r\n\r\n") }.use { server ->
        val r = Transports.spar().execute("GET", server.url("/start"), sparHeaders, null)
        result["redirect without Location"] = "${r.statusCode} requests=${server.requests.size}"
    }
    LoopbackServer { _, _, s -> s.write("HTTP/1.1 302 Found\r\nLocation: /again\r\nContent-Length: 0\r\n\r\n") }.use { server ->
        val r = runCatching { Transports.spar().execute("GET", server.url("/start"), sparHeaders, null) }
        result["redirect loop"] = "${r.exceptionOrNull()?.let { "threw" } ?: "returned"} requests=${server.requests.size}"
    }
    LoopbackServer { i, _, s -> if (i == 0) s.write("HTTP/1.1 302 Found\r\nLocation: ftp://x/y\r\nContent-Length: 0\r\n\r\n") else s.ok("x") }.use { server ->
        val r = Transports.spar().execute("GET", server.url("/start"), sparHeaders, null)
        result["redirect to ftp"] = "${r.statusCode} requests=${server.requests.size}"
    }

    // --- cookies ---
    LoopbackServer { i, _, s -> s.ok("c$i", "Set-Cookie: sid=abc; Path=/\r\n") }.use { server ->
        Transports.spar().execute("GET", server.url("/a"), sparHeaders, null)
        Transports.spar().execute("GET", server.url("/b"), sparHeaders, null)
        val t = Transports.spar()
        t.execute("GET", server.url("/c"), sparHeaders, null)
        t.execute("GET", server.url("/d"), sparHeaders, null)
        val ft = Transports.form()
        ft.executePost(server.url("/e"), "a=b", formHeaders)
        ft.executePost(server.url("/f"), "a=b", formHeaders)
        result["cookies sent"] = server.requests.map { it.header("Cookie") }.toString()
    }

    // --- gzip, charset, headers, status ---
    LoopbackServer { _, _, s ->
        val g = gzip("""{"ü":"€"}""")
        s.write("HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Type: application/json\r\nContent-Length: ${g.size}\r\n\r\n".toByteArray() + g)
    }.use { server ->
        val r = Transports.spar().execute("GET", server.url("/g"), sparHeaders, null)
        result["gzip"] = r.show() + " acceptEncoding=" + server.requests[0].header("Accept-Encoding")
    }
    suspend fun bodyCase(name: String, contentType: String?, bytes: ByteArray) {
        LoopbackServer { _, _, s ->
            s.write("HTTP/1.1 200 OK\r\n${if (contentType != null) "Content-Type: $contentType\r\n" else ""}Content-Length: ${bytes.size}\r\n\r\n".toByteArray() + bytes)
        }.use { server ->
            val r = Transports.spar().execute("GET", server.url("/b"), sparHeaders, null)
            result["body $name"] = r.bodyText.map { it.code.toString(16) }.joinToString(" ")
        }
    }
    val euro = "€äü".toByteArray()
    bodyCase("utf8 no charset", "application/json", euro)
    bodyCase("utf8 no content type", null, euro)
    bodyCase("utf8 declared", "application/json; charset=utf-8", euro)
    bodyCase("latin1 declared", "text/plain; charset=ISO-8859-1", byteArrayOf(0xE4.toByte(), 0xFC.toByte(), 0x41))
    bodyCase("latin1 declared quoted upper", "text/plain; charset=\"ISO-8859-1\"", byteArrayOf(0xE4.toByte(), 0x41))
    bodyCase("utf16 declared", "text/plain; charset=utf-16", "a€".toByteArray(Charsets.UTF_16LE))
    bodyCase("unknown charset", "text/plain; charset=nonsense", euro)
    bodyCase("utf8 bom", "application/json", byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte(), 0x41))
    bodyCase("utf16le bom no charset", "application/json", byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x41, 0x00))
    bodyCase("utf16be bom latin1 declared", "text/plain; charset=iso-8859-1", byteArrayOf(0xFE.toByte(), 0xFF.toByte(), 0x00, 0x41))
    bodyCase("invalid utf8", "application/json", byteArrayOf(0x41, 0xC3.toByte(), 0x41, 0xFF.toByte(), 0x42))
    bodyCase("truncated utf8", "application/json", byteArrayOf(0x41, 0xE2.toByte(), 0x82.toByte()))
    bodyCase("empty", "application/json", ByteArray(0))

    LoopbackServer { _, _, s ->
        s.write("HTTP/1.1 500 Internal Server Error\r\nX-A: 1\r\nx-a: 2\r\nX-B: 1\r\nX-B: 2\r\nDate: Wed, 21 Oct 2015 07:28:00 GMT\r\nX-Empty:\r\nX-Remaining-Requests: 7\r\nContent-Length: 4\r\n\r\nboom")
    }.use { server ->
        val r = Transports.spar().execute("GET", server.url("/h"), sparHeaders, null)
        result["status and headers"] = r.show()
    }
    LoopbackServer { _, _, s -> s.write("HTTP/1.1 204 No Content\r\n\r\n") }.use { server ->
        val r = Transports.spar().execute("DELETE", server.url("/h"), sparHeaders, null)
        result["204"] = r.show()
    }
    LoopbackServer { _, _, s -> s.write("HTTP/1.1 401 Unauthorized\r\nWWW-Authenticate: Basic realm=\"x\"\r\nContent-Length: 0\r\n\r\n") }.use { server ->
        val r = Transports.spar().execute("GET", server.url("/h"), sparHeaders, null)
        result["401"] = r.show() + " requests=${server.requests.size}"
    }
    // Connection refused
    val refused = LoopbackServer { _, _, _ -> }.let { s -> val p = s.port; s.close(); p }
    result["refused"] = runCatching { Transports.spar().execute("GET", "http://127.0.0.1:$refused/x", sparHeaders, null) }
        .exceptionOrNull()?.let { "threw" } ?: "returned"

    // --- request wire format ---
    LoopbackServer { _, _, s -> s.ok("{}") }.use { server ->
        Transports.form().executePost(server.url("/accounts.getJWT"), "a=b&c=%C3%A4", formHeaders)
        Transports.spar().execute("GET", server.url("/m/v9/x?q=1"), sparHeaders, null)
        Transports.spar().execute("DELETE", server.url("/m/v9/x"), sparHeaders, null)
        val json = sparHeaders + ("Content-Type" to "application/json; charset=utf-8")
        Transports.spar().execute("POST", server.url("/m/v9/x"), json, """{"a":"ä"}""")
        Transports.spar().execute("POST", server.url("/m/v9/x"), sparHeaders, null)
        Transports.spar().execute("PUT", server.url("/m/v9/x"), sparHeaders, null)
        Transports.spar().execute("post", server.url("/m/v9/x"), sparHeaders, "")
        Transports.spar().execute("PATCH", server.url("/m/v9/x"), json, """{"b":2}""")
        Transports.spar().execute("GET", server.url("/m/v9/a%20b/ä?x=a%20b&y=ä"), sparHeaders, null)
        server.requests.forEachIndexed { i, r -> result["wire $i"] = r.wire() }
    }
    result
}
