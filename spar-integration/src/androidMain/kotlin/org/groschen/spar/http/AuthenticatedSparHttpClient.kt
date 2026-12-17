package org.groschen.spar.http

import java.net.URI
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.DtoValidationReport
import org.groschen.core.model.Redactor
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.diagnostics.ResearchDiagnosticRecorder
import org.groschen.spar.util.runCatchingExceptCancellation

class SparPolicyException(rawMessage: String) : RuntimeException(Redactor.redactText(rawMessage))

data class SparApiResponse(
    val method: String,
    val url: String,
    val statusCode: Int?,
    val headers: Map<String, String>,
    val bodyText: String,
    val error: String? = null,
    val retryCount: Int = 0,
) {
    val isSuccess2xx: Boolean
        get() = error == null && statusCode != null && statusCode in 200..299

    val remainingRateLimitQuota: String?
        get() = headers.entries.firstOrNull { it.key.equals("x-remaining-requests", ignoreCase = true) }?.value

    override fun toString(): String =
        "SparApiResponse(method=$method, url=${Redactor.redactUrl(url)}, status=$statusCode, error=${error?.let { Redactor.redactText(it) }})"
}

fun interface SparHttpTransport {
    fun execute(method: String, url: String, headers: Map<String, String>, jsonBody: String?): RawHttpResponse
}

class OkHttpSparTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
        .build(),
) : SparHttpTransport {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    override fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        jsonBody: String?,
    ): RawHttpResponse {
        val upper = method.uppercase()
        val reqBody = when {
            jsonBody != null -> jsonBody.toRequestBody(jsonMediaType)
            upper == "POST" || upper == "PUT" -> "".toRequestBody(jsonMediaType)
            else -> null
        }
        val builder = Request.Builder().url(url).method(upper, reqBody)
        headers.forEach { (k, v) -> builder.header(k, v) }

        client.newCall(builder.build()).execute().use { resp ->
            val outHeaders = linkedMapOf<String, String>()
            for (i in 0 until resp.headers.size) {
                outHeaders[resp.headers.name(i)] = resp.headers.value(i)
            }
            return RawHttpResponse(resp.code, outHeaders, resp.body.string())
        }
    }
}

/**
 * Privacy-hardened HTTPS client for SPAR Austria backend services (`api-scp.spar-ics.com`).
 *
 * - Enforces HTTPS and host allowlist in production.
 * - Never sends `SP-Device-Id` (`ANDROID_ID`) or advertising/tracking headers.
 * - Sends `SP-App-Language`, `SP-Device-OS-Type: Android`, and `SP-App-Version: 27.0.0`
 *   (live-verified required by `Vary` on `/features`).
 * - Syncs [ServerTimeClock] from HTTP `Date` headers and performs reactive HTTP 401 refresh.
 */
class AuthenticatedSparHttpClient(
    private val configProvider: () -> SparInteropConfig,
    private val tokenManager: SparTokenManager,
    private val serverClock: ServerTimeClock,
    private val diagnostics: ResearchDiagnosticRecorder? = null,
    private val transport: SparHttpTransport = OkHttpSparTransport(),
    private val allowedHosts: Set<String> = setOf(SparInteropConfig.PRODUCTION_SPAR_HOST),
    private val allowHttpSchemeForLocalTests: Boolean = false,
    private val minIntervalMillis: Long = 0L,
    /** Wall clock for the rate limit; injectable so tests can run it on virtual time. */
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) {
    private val rateLimitLock = Mutex()
    private var lastRequestEpochMs: Long? = null // guarded by rateLimitLock

    suspend fun request(
        endpointKey: String,
        method: String,
        baseUrl: String,
        relativePath: String,
        authenticated: Boolean = true,
        jsonBody: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        dtoValidator: ((String) -> DtoValidationReport)? = null,
    ): SparApiResponse {
        val cfg = configProvider()
        if (!cfg.sparNetworkEnabled) {
            throw SparPolicyException("SPAR network integration is disabled (Ledger-Only Mode active).")
        }

        val fullUrl = "${baseUrl.trimEnd('/')}/${relativePath.trimStart('/')}"
        validateUrlPolicy(fullUrl)

        val upperMethod = method.trim().uppercase()
        var attempt = 0
        var lastStatus: Int? = null
        var lastHeaders: Map<String, String> = emptyMap()
        var lastBody = ""
        var lastError: String? = null
        val startNs = System.nanoTime()

        while (true) {
            val headers = linkedMapOf(
                "Accept" to "application/json",
                "User-Agent" to "Groschen/0.1 (Independent Companion)",
                "SP-App-Language" to cfg.appLanguage,
                "SP-Device-OS-Type" to "Android",
                "SP-App-Version" to "27.0.0",
            )
            if (authenticated) {
                val jwt = tokenManager.getValidToken()
                headers["Authorization"] = "Bearer $jwt"
            }
            if (jsonBody != null) {
                headers["Content-Type"] = "application/json; charset=utf-8"
            }
            // Enforce privacy rule: strip SP-Device-Id even if mistakenly supplied in extraHeaders
            extraHeaders.forEach { (k, v) ->
                if (!k.equals("SP-Device-Id", ignoreCase = true)) {
                    headers[k] = v
                }
            }

            applyModestRateLimit()

            try {
                val raw = transport.execute(upperMethod, fullUrl, headers, jsonBody)
                lastStatus = raw.statusCode
                lastHeaders = raw.headers
                lastBody = raw.bodyText
                lastError = if (raw.statusCode in 200..299) null else "HTTP ${raw.statusCode}"
            } catch (exc: Exception) {
                // Cancelling the caller must end the request, not be reported as a network error.
                if (exc is CancellationException) throw exc
                lastStatus = null
                lastHeaders = emptyMap()
                lastBody = ""
                lastError = "NetworkError: ${exc.message ?: exc.javaClass.simpleName}"
                break
            }

            lastHeaders.entries.firstOrNull { it.key.equals("Date", ignoreCase = true) }?.value?.let {
                serverClock.syncFromHttpDateHeader(it)
            }

            if (authenticated && lastStatus == 401 && attempt < tokenManager.max401Retries) {
                val refreshed = runCatchingExceptCancellation { tokenManager.handleUnauthorized401(attempt) }.getOrNull()
                if (refreshed != null) {
                    attempt += 1
                    continue
                }
            }
            break
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        val response = SparApiResponse(
            method = upperMethod,
            url = fullUrl,
            statusCode = lastStatus,
            headers = lastHeaders,
            bodyText = lastBody,
            error = lastError,
            retryCount = attempt,
        )

        val validation = if (response.isSuccess2xx && lastBody.isNotBlank() && dtoValidator != null) {
            runCatching { dtoValidator(lastBody) }.getOrNull()
        } else {
            null
        }

        diagnostics?.recordApiCall(
            endpointKey = endpointKey,
            httpMethod = upperMethod,
            rawUrl = fullUrl,
            statusCode = lastStatus,
            durationMs = elapsedMs,
            remainingQuota = response.remainingRateLimitQuota,
            rawResponseJson = lastBody,
            dtoValidation = validation,
            authStatusSummary = if (authenticated) tokenManager.redactedStatusSummary() else "Public unauthenticated",
            rawErrorDetail = lastError,
            retryCount = attempt,
        )

        return response
    }

    private fun validateUrlPolicy(fullUrl: String) {
        val uri = URI.create(fullUrl)
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (!allowHttpSchemeForLocalTests && scheme != "https") {
            throw SparPolicyException("Only HTTPS URLs are permitted (got scheme '$scheme').")
        }
        val host = uri.host?.lowercase().orEmpty()
        val normalizedAllowlist = allowedHosts.map { it.lowercase() }.toSet()
        if (host.isEmpty() || host !in normalizedAllowlist) {
            throw SparPolicyException("Host '$host' is not in allowedHosts=$normalizedAllowlist.")
        }
    }

    /**
     * Spaces requests by at least [minIntervalMillis]. Waiters queue on the [Mutex] and the one holding it
     * sleeps with [delay]; a cancelled waiter releases the lock, so the next request is never stuck behind it.
     */
    private suspend fun applyModestRateLimit() {
        if (minIntervalMillis <= 0L) return
        rateLimitLock.withLock {
            val last = lastRequestEpochMs
            if (last != null) {
                val elapsed = nowMillis() - last
                if (elapsed < minIntervalMillis) {
                    delay(minIntervalMillis - elapsed)
                }
            }
            lastRequestEpochMs = nowMillis()
        }
    }
}
