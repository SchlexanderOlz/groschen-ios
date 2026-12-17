package org.groschen.app

import android.content.Context
import io.ktor.client.engine.HttpClientEngine
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.io.files.Path
import org.groschen.core.ledger.db.GroschenLedgerDatabase
import org.groschen.core.ledger.db.buildPersistent
import org.groschen.spar.http.createSparHttpEngine
import org.groschen.spar.notifications.AndroidExpiryReminderScheduler
import org.groschen.spar.notifications.ExpiryReminderScheduler
import org.groschen.spar.storage.StoredFileNames
import org.groschen.spar.vault.AndroidKeyStoreAesGcmCipherProvider
import org.groschen.spar.vault.VaultCipherProvider

/** The Android side of [PlatformServices]: the same files in the same directories as before the port. */
class AndroidPlatformServices(context: Context) : PlatformServices {
    private val appContext: Context = context.applicationContext

    override fun openLedgerDatabase(): GroschenLedgerDatabase = GroschenLedgerDatabase.buildPersistent(appContext)

    override val vaultFile: Path = Path(File(appContext.noBackupFilesDir, StoredFileNames.VAULT).path)

    override val promotionsArchiveFile: Path =
        Path(File(appContext.noBackupFilesDir, StoredFileNames.PROMOTIONS_ARCHIVE).path)

    override val vaultCipherProvider: VaultCipherProvider = AndroidKeyStoreAesGcmCipherProvider()

    override fun createHttpEngine(): HttpClientEngine = createSparHttpEngine()

    override val expiryReminderScheduler: ExpiryReminderScheduler = AndroidExpiryReminderScheduler

    override val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
}

/** The Android entry point, unchanged for the application class. */
fun GroschenAppContainer.Companion.createProduction(
    context: Context,
    sparIntegrationDefaultEnabled: Boolean,
): GroschenAppContainer = create(AndroidPlatformServices(context), sparIntegrationDefaultEnabled)
