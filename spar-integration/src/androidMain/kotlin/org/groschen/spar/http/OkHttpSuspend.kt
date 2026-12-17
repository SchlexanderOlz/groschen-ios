package org.groschen.spar.http

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import org.groschen.spar.auth.RawHttpResponse

/**
 * Runs the call on OkHttp's own dispatcher and suspends instead of blocking the caller's thread.
 *
 * Cancelling the coroutine cancels the OkHttp [Call] (connect, request write and response read alike).
 * The response is read completely inside the callback, on OkHttp's thread, so cancelling while the body is
 * still being read also aborts that read.
 *
 * Own bridge instead of `okhttp-coroutines`' `executeAsync`: that one hands back the unread [Response], so
 * the caller would have to read the body with blocking I/O on a thread of its own, and cancellation would no
 * longer reach it. The bridge itself is the same `suspendCancellableCoroutine` + `enqueue` + `cancel()`.
 */
internal suspend fun Call.awaitRawResponse(): RawHttpResponse =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val raw = try {
                        response.use { resp ->
                            val headers = linkedMapOf<String, String>()
                            for (i in 0 until resp.headers.size) {
                                headers[resp.headers.name(i)] = resp.headers.value(i)
                            }
                            RawHttpResponse(resp.code, headers, resp.body.string())
                        }
                    } catch (exc: IOException) {
                        continuation.resumeWithException(exc)
                        return
                    }
                    continuation.resume(raw)
                }
            },
        )
    }
