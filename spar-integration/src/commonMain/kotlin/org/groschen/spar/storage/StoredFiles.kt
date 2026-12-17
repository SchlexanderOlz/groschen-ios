package org.groschen.spar.storage

import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/** File names under the app's private storage directory. They are the same on Android since the first release. */
object StoredFileNames {
    const val VAULT = "groschen_identity_vault.bin"
    const val PROMOTIONS_ARCHIVE = "groschen_promotions_archive.json"
}

/**
 * Makes a stored file private to the app. Android: owner-only permissions (`0600`), only when [ownerOnly] is set.
 * iOS: owner-only permissions when [ownerOnly] is set, and always `NSFileProtectionComplete`.
 */
internal expect fun hardenStoredFile(path: Path, ownerOnly: Boolean)

/** Size of the file, or `null` when it does not exist. */
internal fun storedFileSizeOrNull(path: Path): Long? =
    if (SystemFileSystem.exists(path)) SystemFileSystem.metadataOrNull(path)?.size else null

internal fun readStoredFile(path: Path): ByteArray =
    SystemFileSystem.source(path).buffered().use { it.readByteArray() }

internal fun writeStoredFile(path: Path, bytes: ByteArray) {
    SystemFileSystem.sink(path).buffered().use { it.write(bytes) }
}

/**
 * Writes [bytes] to a temp file next to [target], then moves it over [target] atomically. When the move is
 * refused the bytes are written to [target] directly and the temp file is removed, as the Android code always did.
 */
internal fun writeStoredFileAtomically(target: Path, bytes: ByteArray, ownerOnly: Boolean) {
    val parent = target.parent
    if (parent != null && !SystemFileSystem.exists(parent)) {
        SystemFileSystem.createDirectories(parent, mustCreate = false)
    }
    val tmp = if (parent != null) Path(parent, "${target.name}.tmp") else Path("${target.name}.tmp")
    writeStoredFile(tmp, bytes)
    hardenStoredFile(tmp, ownerOnly)
    try {
        SystemFileSystem.atomicMove(tmp, target)
    } catch (_: Exception) {
        writeStoredFile(target, bytes)
        SystemFileSystem.delete(tmp, mustExist = false)
    }
    hardenStoredFile(target, ownerOnly)
}

internal fun deleteStoredFile(path: Path) {
    if (SystemFileSystem.exists(path)) SystemFileSystem.delete(path, mustExist = false)
}
