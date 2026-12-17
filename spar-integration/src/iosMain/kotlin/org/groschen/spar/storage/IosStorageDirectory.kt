@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package org.groschen.spar.storage

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.io.files.Path
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionComplete
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask

/**
 * The directory the vault and the promotions archive live in on iOS: `Application Support/groschen`.
 * Created on demand with `NSFileProtectionComplete`, excluded from backups.
 */
fun iosStorageDirectory(): Path {
    val manager = NSFileManager.defaultManager
    val base = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        manager.URLForDirectory(NSApplicationSupportDirectory, NSUserDomainMask, null, true, error.ptr)
    } ?: error("Application Support directory is not available")
    val dir = base.URLByAppendingPathComponent("groschen", isDirectory = true)
        ?: error("Storage directory URL could not be built")
    val path = dir.path ?: error("Storage directory has no path")
    memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val created = manager.createDirectoryAtPath(
            path,
            withIntermediateDirectories = true,
            attributes = mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionComplete),
            error = error.ptr,
        )
        check(created) { "Storage directory could not be created: ${error.value?.localizedDescription}" }
    }
    // Also for a directory that existed before (an older build, or created without protection).
    memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        manager.setAttributes(mapOf<Any?, Any?>(NSFileProtectionKey to NSFileProtectionComplete), path, error.ptr)
    }
    excludeFromBackup(dir)
    return Path(path)
}

private fun excludeFromBackup(url: NSURL) {
    memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val done = url.setResourceValue(true, NSURLIsExcludedFromBackupKey, error.ptr)
        check(done) { "Storage directory could not be excluded from backup: ${error.value?.localizedDescription}" }
    }
}
