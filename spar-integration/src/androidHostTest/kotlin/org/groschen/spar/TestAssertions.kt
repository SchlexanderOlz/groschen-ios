package org.groschen.spar

/**
 * `assertThrows` for suspend calls: passes when [block] throws an instance of [T] (same rule as JUnit's
 * `Assert.assertThrows`, which checks `isInstance`), fails otherwise, and returns the exception.
 */
suspend inline fun <reified T : Throwable> assertThrowsSuspending(block: () -> Unit): T {
    try {
        block()
    } catch (thrown: Throwable) {
        if (T::class.java.isInstance(thrown)) return thrown as T
        throw AssertionError(
            "Unexpected exception type thrown, expected ${T::class.java.name} but was ${thrown.javaClass.name}",
            thrown,
        )
    }
    throw AssertionError("Expected ${T::class.java.name} to be thrown, but nothing was thrown")
}
