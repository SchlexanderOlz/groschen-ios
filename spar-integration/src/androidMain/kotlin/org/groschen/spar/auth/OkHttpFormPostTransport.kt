package org.groschen.spar.auth

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.groschen.spar.http.awaitRawResponse

class OkHttpFormPostTransport(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
        .build(),
) : FormPostTransport {
    private val formMediaType = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()

    override suspend fun executePost(url: String, formEncodedBody: String, headers: Map<String, String>): RawHttpResponse {
        val builder = Request.Builder()
            .url(url)
            .post(formEncodedBody.toRequestBody(formMediaType))
        headers.forEach { (k, v) -> builder.header(k, v) }

        return client.newCall(builder.build()).awaitRawResponse()
    }
}
