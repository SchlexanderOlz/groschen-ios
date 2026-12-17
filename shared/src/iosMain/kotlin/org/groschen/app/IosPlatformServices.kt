package org.groschen.app

import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.io.files.Path
import org.groschen.core.ledger.db.GroschenLedgerDatabase
import org.groschen.core.ledger.db.buildPersistent
import org.groschen.spar.http.createSparHttpEngine
import org.groschen.spar.notifications.ExpiryReminderScheduler
import org.groschen.spar.notifications.IosExpiryReminderScheduler
import org.groschen.spar.storage.StoredFileNames
import org.groschen.spar.storage.iosStorageDirectory
import org.groschen.spar.vault.KeychainAesGcmCipherProvider
import org.groschen.spar.vault.VaultCipherProvider

/**
 * The iOS side of [PlatformServices]: everything in `Application Support/groschen` (protected, excluded from
 * backups), SQLite bundled with the app, the vault key in the Keychain, Darwin for the network, local
 * notifications for the expiry reminders.
 */
internal class IosPlatformServices(
    private val storageDirectory: Path = iosStorageDirectory(),
) : PlatformServices {
    override fun openLedgerDatabase(): GroschenLedgerDatabase =
        GroschenLedgerDatabase.buildPersistent(Path(storageDirectory, GroschenLedgerDatabase.DB_NAME).toString())

    override val vaultFile: Path = Path(storageDirectory, StoredFileNames.VAULT)

    override val promotionsArchiveFile: Path = Path(storageDirectory, StoredFileNames.PROMOTIONS_ARCHIVE)

    override val vaultCipherProvider: VaultCipherProvider = KeychainAesGcmCipherProvider()

    override fun createHttpEngine(): HttpClientEngine = createSparHttpEngine()

    /**
     * The scheduler of phase 6, with the permission request in front: it asks once, after the first refresh that
     * brought something to remind of, and never at launch.
     */
    override val expiryReminderScheduler: ExpiryReminderScheduler = PermissionRequestingReminderScheduler(
        delegate = IosExpiryReminderScheduler(),
        permission = UserNotificationPermission(),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    override val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
}
