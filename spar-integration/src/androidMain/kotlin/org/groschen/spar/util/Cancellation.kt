package org.groschen.spar.util

import kotlin.coroutines.cancellation.CancellationException

/**
 * Like [runCatching], but never swallows a [CancellationException]: cancelling a coroutine must end
 * the work, not turn into a fallback value or an error state.
 */
internal inline fun <T> runCatchingExceptCancellation(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (exc: CancellationException) {
        throw exc
    } catch (exc: Throwable) {
        Result.failure(exc)
    }
