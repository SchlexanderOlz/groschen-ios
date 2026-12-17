package org.groschen.app

/**
 * Creates one value (on iOS: the app container) the first time protected data is available, and never again.
 *
 * iOS encrypts the app's files with the device lock. Before the first unlock after a restart the promotions archive
 * cannot be read, and an unreadable archive counts as empty and would be overwritten by the next refresh. So the
 * container is not built before [isProtectedDataAvailable] says yes. Use from the main thread only.
 */
internal class ProtectedDataGate<T : Any>(
    private val isProtectedDataAvailable: () -> Boolean,
    private val create: () -> T,
) {
    /** The value once it was created, otherwise `null`. */
    var created: T? = null
        private set

    /** The value; created now when it does not exist yet and protected data is available, otherwise `null`. */
    fun createIfAvailable(): T? {
        created?.let { return it }
        if (!isProtectedDataAvailable()) return null
        return create().also { created = it }
    }
}
