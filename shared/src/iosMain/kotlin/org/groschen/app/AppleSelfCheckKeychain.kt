@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package org.groschen.app

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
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
import platform.Security.SecItemDelete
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

/** The real Keychain for [KeychainSelfCheck]: one generic password under the self-check's own service name. */
internal class AppleSelfCheckKeychain(
    private val service: String = KeychainSelfCheck.SERVICE,
    private val account: String = KeychainSelfCheck.ACCOUNT,
) : SelfCheckKeychain {

    override fun delete(): Int {
        val query = newQuery()
        try {
            return SecItemDelete(query)
        } finally {
            CFRelease(query)
        }
    }

    override fun add(data: ByteArray): Int {
        val query = newQuery()
        val value = data.usePinned { pinned ->
            CFDataCreate(kCFAllocatorDefault, pinned.addressOf(0).reinterpret<UByteVar>(), data.size.toLong())
        }
        try {
            CFDictionaryAddValue(query, kSecValueData, value)
            CFDictionaryAddValue(query, kSecAttrAccessible, kSecAttrAccessibleWhenUnlockedThisDeviceOnly)
            return SecItemAdd(query, null)
        } finally {
            CFRelease(value)
            CFRelease(query)
        }
    }

    override fun read(): SelfCheckRead = memScoped {
        val query = newQuery()
        try {
            CFDictionaryAddValue(query, kSecReturnData, kCFBooleanTrue)
            CFDictionaryAddValue(query, kSecMatchLimit, kSecMatchLimitOne)
            val result = alloc<CFTypeRefVar>()
            val status = SecItemCopyMatching(query, result.ptr)
            val data = if (status == 0) (CFBridgingRelease(result.value) as? NSData)?.toByteArray() else null
            SelfCheckRead(status, data)
        } finally {
            CFRelease(query)
        }
    }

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
