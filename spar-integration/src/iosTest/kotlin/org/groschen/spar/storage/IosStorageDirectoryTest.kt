@file:OptIn(ExperimentalForeignApi::class)

package org.groschen.spar.storage

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import platform.Foundation.NSFileManager
import platform.Foundation.NSFilePosixPermissions
import platform.Foundation.NSFileProtectionComplete
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey

/** Runs on the simulator only. The Keychain itself is not tested here: a bare test binary has no entitlement. */
class IosStorageDirectoryTest {

    @Test
    fun `the storage directory is Application Support slash groschen and exists`() {
        val dir = iosStorageDirectory()
        assertTrue(dir.toString().endsWith("/Library/Application Support/groschen"), dir.toString())
        assertTrue(SystemFileSystem.exists(dir))
        assertEquals(true, SystemFileSystem.metadataOrNull(dir)?.isDirectory)
        // second call finds it again
        assertEquals(dir.toString(), iosStorageDirectory().toString())
    }

    @Test
    fun `the storage directory is excluded from backup`() {
        val url = NSURL.fileURLWithPath(iosStorageDirectory().toString(), isDirectory = true)
        val value = url.resourceValuesForKeys(listOf(NSURLIsExcludedFromBackupKey), null)?.get(NSURLIsExcludedFromBackupKey)
        assertEquals(true, (value as? NSNumber)?.boolValue)
    }

    @Test
    fun `a stored vault file is owner only`() {
        val dir = iosStorageDirectory()
        val file = Path(dir, "vault-test.bin")
        try {
            writeStoredFileAtomically(file, ByteArray(8) { it.toByte() }, ownerOnly = true)
            val attributes = NSFileManager.defaultManager.attributesOfItemAtPath(file.toString(), null)
            assertEquals(384L, (attributes?.get(NSFilePosixPermissions) as? NSNumber)?.longValue)
        } finally {
            SystemFileSystem.delete(file, mustExist = false)
        }
    }

    /** The simulator has no data protection and never reports the attribute, so this checks what is asked for. */
    @Test
    fun `every stored file asks to be unreadable while the phone is locked`() {
        assertEquals<Any?>(NSFileProtectionComplete, storedFileAttributes(ownerOnly = true)[NSFileProtectionKey])
        assertEquals<Any?>(NSFileProtectionComplete, storedFileAttributes(ownerOnly = false)[NSFileProtectionKey])
    }
}
