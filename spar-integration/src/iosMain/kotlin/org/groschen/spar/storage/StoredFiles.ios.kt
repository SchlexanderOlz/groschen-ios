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

internal actual fun hardenStoredFile(path: Path, ownerOnly: Boolean) {
    val attributes = buildMap<Any?, Any?> {
        put(NSFileProtectionKey, NSFileProtectionComplete)
        if (ownerOnly) put(NSFilePosixPermissions, NSNumber(long = OWNER_ONLY_MODE))
    }
    memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        NSFileManager.defaultManager.setAttributes(attributes, ofItemAtPath = path.toString(), error = error.ptr)
    }
}
