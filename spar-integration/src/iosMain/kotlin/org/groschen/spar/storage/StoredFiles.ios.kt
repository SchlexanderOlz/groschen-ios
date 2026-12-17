@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package org.groschen.spar.storage

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.io.files.Path
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFilePosixPermissions
import platform.Foundation.NSFileProtectionComplete
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSNumber

private const val OWNER_ONLY_MODE = 384L // 0600

/** What every stored file gets: unreadable while the phone is locked, and 0600 for [ownerOnly] files. */
internal fun storedFileAttributes(ownerOnly: Boolean): Map<Any?, Any?> = buildMap {
    put(NSFileProtectionKey, NSFileProtectionComplete)
    if (ownerOnly) put(NSFilePosixPermissions, NSNumber(long = OWNER_ONLY_MODE))
}

internal actual fun hardenStoredFile(path: Path, ownerOnly: Boolean) {
    val attributes = storedFileAttributes(ownerOnly)
    memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        NSFileManager.defaultManager.setAttributes(attributes, ofItemAtPath = path.toString(), error = error.ptr)
    }
}
