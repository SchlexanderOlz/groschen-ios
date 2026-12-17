package org.groschen.spar.storage

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory

/** A fresh empty directory under the system temp directory, removed by [deleteRecursivelyQuietly]. */
@OptIn(ExperimentalUuidApi::class)
internal fun newTempDir(): Path {
    val dir = Path(SystemTemporaryDirectory, "groschen-test-${Uuid.random()}")
    SystemFileSystem.createDirectories(dir, mustCreate = true)
    return dir
}

internal fun deleteRecursivelyQuietly(dir: Path) {
    if (!SystemFileSystem.exists(dir)) return
    for (child in SystemFileSystem.list(dir)) {
        if (SystemFileSystem.metadataOrNull(child)?.isDirectory == true) deleteRecursivelyQuietly(child)
        else SystemFileSystem.delete(child, mustExist = false)
    }
    SystemFileSystem.delete(dir, mustExist = false)
}

internal inline fun withTempDir(block: (Path) -> Unit) {
    val dir = newTempDir()
    try {
        block(dir)
    } finally {
        deleteRecursivelyQuietly(dir)
    }
}
