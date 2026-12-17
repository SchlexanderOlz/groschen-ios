@file:OptIn(ExperimentalObjCRefinement::class)

package org.groschen.app

import io.ktor.client.engine.HttpClientEngine
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.io.files.Path
import org.groschen.core.ledger.db.GroschenLedgerDatabase
import org.groschen.spar.notifications.ExpiryReminderScheduler
import org.groschen.spar.vault.VaultCipherProvider

/**
 * What differs between the platforms when the app container is built. Everything else in
 * [GroschenAppContainer.create] is the same on Android and iOS and exists once.
 *
 * Android: `AndroidPlatformServices` (Room on the system SQLite, `noBackupFilesDir`, Keystore, OkHttp).
 * iOS: `IosPlatformServices` (bundled SQLite and files in `Application Support/groschen`, Keychain, Darwin).
 */
@HiddenFromObjC
interface PlatformServices {
    /** Opens (or creates) the personal ledger. Called once. */
    fun openLedgerDatabase(): GroschenLedgerDatabase

    /** The encrypted credential vault. The file name is `StoredFileNames.VAULT` on both platforms. */
    val vaultFile: Path

    /** The promotions archive. The file name is `StoredFileNames.PROMOTIONS_ARCHIVE` on both platforms. */
    val promotionsArchiveFile: Path

    /** Encrypts the vault with a key that never leaves the platform's key store. */
    val vaultCipherProvider: VaultCipherProvider

    /**
     * A new HTTP engine. Called twice, once for the CDC transport and once for the SPAR transport, so the two keep
     * separate connection pools as they always did.
     */
    fun createHttpEngine(): HttpClientEngine

    /** Told about the promotions archive after every successful refresh and after it was cleared. */
    val expiryReminderScheduler: ExpiryReminderScheduler

    /** Context for blocking file and vault I/O. */
    val ioDispatcher: CoroutineDispatcher
}
