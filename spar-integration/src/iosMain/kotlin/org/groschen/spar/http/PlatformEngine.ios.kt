package org.groschen.spar.http

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData

actual fun createSparHttpEngine(): HttpClientEngine = Darwin.create {
    configureSession {
        // No cookies, no URLCache, no credential storage: nothing is kept between calls, as with OkHttp.
        setHTTPCookieStorage(null)
        setHTTPShouldSetCookies(false)
        setURLCache(null)
        setURLCredentialStorage(null)
        setRequestCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
        setTimeoutIntervalForRequest(15.0)
        setTimeoutIntervalForResource(25.0)
    }
    configureRequest {
        // Cookies are already off for the session (no cookie storage); the request must not read a cache either.
        setCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
    }
}
