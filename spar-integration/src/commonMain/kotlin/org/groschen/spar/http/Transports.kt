package org.groschen.spar.http

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.headers
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.takeFrom
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.groschen.spar.auth.FormPostTransport
import org.groschen.spar.auth.RawHttpResponse

fun interface SparHttpTransport {
    suspend fun execute(method: String, url: String, headers: Map<String, String>, jsonBody: String?): RawHttpResponse
}

/** Connect 10 s, read and write 15 s, the whole call (redirects and body included) 25 s: what the OkHttp transports had. */
class SparHttpTimeouts(
    val connectMillis: Long = 10_000L,
    val socketMillis: Long = 15_000L,
    val callMillis: Long = 25_000L,
)

/** The call took longer than [SparHttpTimeouts.callMillis]. Not a [CancellationException]: it is a network error. */
class SparCallTimeoutException(message: String) : RuntimeException(message)

class SparTooManyRedirectsException(message: String) : RuntimeException(message)

private const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded; charset=utf-8"
private const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"
private const val MAX_FOLLOW_UPS = 20

/** Form POSTs to SAP CDC (Gigya). The engine decides the platform: OkHttp on Android, Darwin on iOS. */
class KtorFormPostTransport(
    engine: HttpClientEngine,
    timeouts: SparHttpTimeouts = SparHttpTimeouts(),
) : FormPostTransport, AutoCloseable {
    private val executor = KtorCallExecutor(engine, timeouts)

    override suspend fun executePost(url: String, formEncodedBody: String, headers: Map<String, String>): RawHttpResponse =
        executor.execute("POST", url, headers, formEncodedBody.encodeToByteArray(), FORM_CONTENT_TYPE)

    override fun close() = executor.close()
}

/** GET, DELETE and JSON requests to the SPAR backend. */
class KtorSparTransport(
    engine: HttpClientEngine,
    timeouts: SparHttpTimeouts = SparHttpTimeouts(),
) : SparHttpTransport, AutoCloseable {
    private val executor = KtorCallExecutor(engine, timeouts)

    override suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        jsonBody: String?,
    ): RawHttpResponse {
        val upper = method.uppercase()
        val body = when {
            jsonBody != null -> jsonBody.encodeToByteArray()
            upper == "POST" || upper == "PUT" -> ByteArray(0)
            else -> null
        }
        return executor.execute(upper, url, headers, body, JSON_CONTENT_TYPE)
    }

    override fun close() = executor.close()
}

/**
 * One request on a Ktor [HttpClient], with the behaviour the OkHttp transports had:
 *
 * - no cookies are stored or sent (no cookie plugin; the platform engines switch theirs off), no cache;
 * - redirects are followed here, by the rules of OkHttp 5 (see [followUp]): 20 at most, `Authorization` dropped when
 *   the host changes, 301/302/303 turn the request into a body-less GET, 307/308 repeat method and body;
 * - a response with any status is a response, never an exception;
 * - the body is read inside the call, so cancelling the coroutine also cancels a read in progress;
 * - the whole call, redirects included, ends after [SparHttpTimeouts.callMillis];
 * - response headers go into one map, the last value of a name wins;
 * - the body is decoded like `okhttp3.ResponseBody.string()` does (charset of the Content-Type, UTF-8 otherwise,
 *   a byte order mark wins).
 */
internal class KtorCallExecutor(engine: HttpClientEngine, private val timeouts: SparHttpTimeouts) {
    private val client = HttpClient(engine) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = timeouts.connectMillis
            socketTimeoutMillis = timeouts.socketMillis
        }
    }

    fun close() = client.close()

    suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        bodyContentType: String,
    ): RawHttpResponse =
        withTimeoutOrNull(timeouts.callMillis) { executeFollowingRedirects(method, url, headers, body, bodyContentType) }
            ?: throw SparCallTimeoutException("Call timed out after ${timeouts.callMillis} ms")

    private suspend fun executeFollowingRedirects(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        bodyContentType: String,
    ): RawHttpResponse {
        var currentMethod = method
        var currentUrl = url
        var currentHeaders = headers
        var currentBody = body
        var followUps = 0
        while (true) {
            val response = send(currentMethod, currentUrl, currentHeaders, currentBody, bodyContentType)
            val next = followUp(response, currentMethod, currentUrl, currentHeaders, currentBody)
                ?: return toRaw(response)
            if (++followUps > MAX_FOLLOW_UPS) throw SparTooManyRedirectsException("Too many follow-up requests: $followUps")
            currentMethod = next.method
            currentUrl = next.url
            currentHeaders = next.headers
            currentBody = next.body
        }
    }

    private suspend fun send(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
        bodyContentType: String,
    ): HttpResponse = client.request(url) {
        this.method = HttpMethod.parse(method)
        headers {
            for ((name, value) in headers) {
                // Ktor sets Content-Type from the body; as with OkHttp the body's type wins over a header of the same name.
                if (body != null && name.equals("Content-Type", ignoreCase = true)) continue
                append(name, value)
            }
        }
        if (body != null) setBody(ByteArrayContent(body, ContentType.parse(bodyContentType)))
    }

    private class FollowUp(val method: String, val url: String, val headers: Map<String, String>, val body: ByteArray?)

    private fun followUp(
        response: HttpResponse,
        method: String,
        url: String,
        headers: Map<String, String>,
        body: ByteArray?,
    ): FollowUp? {
        val status = response.status.value
        if (status != 300 && status != 301 && status != 302 && status != 303 && status != 307 && status != 308) return null
        val location = response.headers["Location"] ?: return null
        val target = try {
            URLBuilder(url).takeFrom(location).build()
        } catch (_: Exception) {
            return null
        }
        val scheme = target.protocol.name
        if (scheme != "http" && scheme != "https") return null

        var nextMethod = method
        var nextBody = body
        var nextHeaders = headers
        if (method != "GET" && method != "HEAD") {
            val keepMethod = status == 307 || status == 308
            if (!keepMethod) {
                nextMethod = "GET"
                nextBody = null
                nextHeaders = nextHeaders.filterKeys {
                    !it.equals("Content-Type", ignoreCase = true) && !it.equals("Content-Length", ignoreCase = true) &&
                        !it.equals("Transfer-Encoding", ignoreCase = true)
                }
            }
        }
        val origin = URLBuilder(url).build()
        if (origin.protocol != target.protocol || origin.host != target.host || origin.port != target.port) {
            nextHeaders = nextHeaders.filterKeys { !it.equals("Authorization", ignoreCase = true) }
        }
        return FollowUp(nextMethod, target.toString(), nextHeaders, nextBody)
    }

    private suspend fun toRaw(response: HttpResponse): RawHttpResponse {
        val bytes = response.readRawBytes()
        val headers = linkedMapOf<String, String>()
        response.headers.forEach { name, values -> headers[name] = values.last() }
        return RawHttpResponse(response.status.value, CaseInsensitiveHeaders(headers), decodeBody(bytes, response.headers["Content-Type"]))
    }
}

/**
 * Response headers by name, the last value of a name wins. The engines hand over names in lower case (OkHttp's
 * `Headers.names()` did keep the case of the wire, Ktor does not), so lookups ignore the case, as HTTP does.
 */
internal class CaseInsensitiveHeaders(private val map: Map<String, String>) : Map<String, String> by map {
    private val lowerCased: Map<String, String> = map.entries.associate { it.key.lowercase() to it.value }
    override fun get(key: String): String? = lowerCased[key.lowercase()]
    override fun containsKey(key: String): Boolean = lowerCased.containsKey(key.lowercase())
    override fun equals(other: Any?): Boolean = map == other
    override fun hashCode(): Int = map.hashCode()
    override fun toString(): String = map.toString()
}
