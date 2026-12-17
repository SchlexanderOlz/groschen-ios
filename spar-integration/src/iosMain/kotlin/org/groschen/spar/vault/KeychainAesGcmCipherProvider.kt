@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package org.groschen.spar.vault

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDataCreate
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanFalse
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.NSData
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleWhenUnlockedThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecAttrSynchronizable
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.posix.memcpy

/**
 * iOS vault cipher: AES-256-GCM with a random key kept in the Keychain as a generic password
 * (`kSecAttrAccessibleWhenUnlockedThisDeviceOnly`, not synchronisable). The key is created once, the first time
 * it is needed. Any Keychain status other than success or not found is an error: [VaultKeyStoreException] with
 * the status code, never a new key (a new key would make the stored credentials unreadable).
 *
 * The envelope is the common one ([RawKeyAesGcmCipherProvider]).
 */
class KeychainAesGcmCipherProvider(
    service: String = DEFAULT_SERVICE,
    account: String = DEFAULT_ACCOUNT,
) : VaultCipherProvider {
    private val delegate = StoredKeyAesGcmCipherProvider(KeychainVaultKeyStore(service, account))

    override fun encrypt(plaintext: ByteArray): ByteArray = delegate.encrypt(plaintext)
    override fun decrypt(envelope: ByteArray): ByteArray = delegate.decrypt(envelope)

    companion object {
        const val DEFAULT_SERVICE = "org.groschen.identity-vault"
        const val DEFAULT_ACCOUNT = "groschen_identity_vault_aes256_v1"
    }
}

/** The real Keychain. Needs the app's Keychain entitlement: a bare test binary gets `errSecMissingEntitlement`. */
internal class KeychainVaultKeyStore(
    private val service: String,
    private val account: String,
) : VaultKeyStore {

    override fun read(): KeyReadResult = memScoped {
        val query = newQuery()
        try {
            CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
            val result = alloc<CFTypeRefVar>()
            val status = SecItemCopyMatching(query, result.ptr)
            val data = if (status == KeychainStatus.SUCCESS) (CFBridgingRelease(result.value) as? NSData)?.toByteArray() else null
            KeychainStatus.readResult(status, data)
        } finally {
            CFRelease(query)
        }
    }

    override fun add(key: ByteArray): KeyAddResult {
        val query = newQuery()
        val value = key.usePinned { pinned ->
            CFDataCreate(kCFAllocatorDefault, pinned.addressOf(0).reinterpret<UByteVar>(), key.size.toLong())
        }
        try {
            CFDictionaryAddValue(query, kSecValueData, value)
            CFDictionaryAddValue(query, kSecAttrAccessible, kSecAttrAccessibleWhenUnlockedThisDeviceOnly)
            return KeychainStatus.addResult(SecItemAdd(query, null))
        } finally {
            CFRelease(value)
            CFRelease(query)
        }
    }

    /** Class, service, account and "not synchronisable": what identifies the item. The caller releases it. */
    private fun newQuery() = CFDictionaryCreateMutable(
        kCFAllocatorDefault,
        0,
        kCFTypeDictionaryKeyCallBacks.ptr,
        kCFTypeDictionaryValueCallBacks.ptr,
    ).also { query ->
        CFDictionaryAddValue(query, kSecClass, kSecClassGenericPassword)
        val serviceRef = CFStringCreateWithCString(kCFAllocatorDefault, service, kCFStringEncodingUTF8)
        val accountRef = CFStringCreateWithCString(kCFAllocatorDefault, account, kCFStringEncodingUTF8)
        CFDictionaryAddValue(query, kSecAttrService, serviceRef)
        CFDictionaryAddValue(query, kSecAttrAccount, accountRef)
        CFDictionaryAddValue(query, kSecAttrSynchronizable, kCFBooleanFalse)
        // The dictionary retains its values (kCFTypeDictionaryValueCallBacks).
        CFRelease(serviceRef)
        CFRelease(accountRef)
    }

    private fun NSData.toByteArray(): ByteArray {
        val size = length.toInt()
        val out = ByteArray(size)
        if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
        return out
    }
}
