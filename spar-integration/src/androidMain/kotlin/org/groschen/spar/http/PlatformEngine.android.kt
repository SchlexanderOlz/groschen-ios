package org.groschen.spar.http

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.TimeUnit
import okhttp3.CookieJar

actual fun createSparHttpEngine(): HttpClientEngine = OkHttp.create {
    // Ktor gives every method that may carry a body an empty one, so a DELETE would go out with `Content-Length: 0`.
    // The OkHttp transport sent it without a body and without that header; keep the bytes on the wire the same.
    addInterceptor { chain ->
        val request = chain.request()
        val body = request.body
        if (request.method == "DELETE" && (body == null || body.contentLength() == 0L)) {
            chain.proceed(request.newBuilder().method("DELETE", null).removeHeader("Content-Length").build())
        } else {
            chain.proceed(request)
        }
    }
    config {
        followRedirects(false)
        followSslRedirects(false)
        cookieJar(CookieJar.NO_COOKIES)
        connectTimeout(10, TimeUnit.SECONDS)
        readTimeout(15, TimeUnit.SECONDS)
        writeTimeout(15, TimeUnit.SECONDS)
        callTimeout(25, TimeUnit.SECONDS)
    }
}
