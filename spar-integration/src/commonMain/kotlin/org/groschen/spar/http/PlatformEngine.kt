package org.groschen.spar.http

import io.ktor.client.engine.HttpClientEngine

/**
 * The engine for the SPAR and CDC transports: OkHttp on Android, Darwin (`NSURLSession`) on iOS, both without cookies
 * and without a cache, and without their own redirect handling (the transport follows redirects itself).
 */
expect fun createSparHttpEngine(): HttpClientEngine
