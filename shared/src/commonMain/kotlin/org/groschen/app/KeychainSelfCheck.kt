package org.groschen.app

import kotlin.random.Random

internal data class SelfCheckRead(val status: Int, val data: ByteArray?)

/** One Keychain item for the self-check, addressed by [KeychainSelfCheck.SERVICE]. Statuses are `OSStatus` values. */
internal interface SelfCheckKeychain {
    fun delete(): Int
    fun add(data: ByteArray): Int
    fun read(): SelfCheckRead
}

internal const val ERR_SEC_ITEM_NOT_FOUND = -25300

/**
 * Debug launches only: proves in the simulator run that the Keychain works with the app's entitlements. Writes one
 * entry under its own service name (never the vault's), reads it back, compares and deletes it. The result is one
 * line for the CI log.
 */
internal object KeychainSelfCheck {
    const val SERVICE = "org.groschen.keychain-selfcheck"
    const val ACCOUNT = "selfcheck"

    /** `FAILED` status when the bytes read back differ from the bytes written. */
    const val MISMATCH_STATUS = -1

    const val PREFIX = "GROSCHEN_KEYCHAIN_SELFCHECK"

    fun randomTestBytes(): ByteArray = Random.Default.nextBytes(32)

    fun run(keychain: SelfCheckKeychain, testBytes: ByteArray): String {
        keychain.delete() // a leftover of an earlier run; "not found" is the normal case
        var failure: Int? = null

        val added = keychain.add(testBytes)
        if (added != 0) {
            failure = added
        } else {
            val read = keychain.read()
            failure = when {
                read.status != 0 -> read.status
                read.data == null || !read.data.contentEquals(testBytes) -> MISMATCH_STATUS
                else -> null
            }
        }

        val deleted = keychain.delete() // cleans up also after a failure
        if (failure == null && deleted != 0) failure = deleted

        return if (failure == null) "$PREFIX OK" else "$PREFIX FAILED $failure"
    }
}
