package org.groschen.spar.identity

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.storage.deleteRecursivelyQuietly
import org.groschen.spar.storage.newTempDir
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider

/**
 * The settings screen reads the interop config as state. [IdentityLifecycleManager.status] only knows whether keys are
 * configured, so a save that keeps them configured must still change [IdentityLifecycleManager.interopConfig].
 */
class InteropConfigStateTest {
    private val clock = ServerTimeClock({ 1_750_000_000_000L })
    private val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
    private val cipher = RawKeyAesGcmCipherProvider()
    private lateinit var dir: Path

    @BeforeTest
    fun setUp() {
        dir = newTempDir()
    }

    @AfterTest
    fun tearDown() {
        deleteRecursivelyQuietly(dir)
    }

    private fun manager(): IdentityLifecycleManager {
        val cdc = SapCdcClient({ cfg }, clock, transport = { _, _, _ -> RawHttpResponse(500, emptyMap(), "{}") })
        val vault = EncryptedFileCredentialVault(Path(dir, "vault.enc"), cipher)
        return IdentityLifecycleManager(vault, cfg, clock, cdc, null, { 1_750_000_000_000L })
    }

    @Test
    fun `the interop config state changes with a save that leaves the status snapshot equal`() = runTest {
        val manager = manager()
        assertEquals(SparInteropConfig.DEFAULT_CDC_DOMAIN, manager.interopConfig.value.cdcApiDomain)
        val statusBefore = manager.status.value

        manager.updateInteropSettings(cdcDomain = "eu1.gigya.com")
        assertEquals("eu1.gigya.com", manager.interopConfig.value.cdcApiDomain)
        assertEquals(statusBefore, manager.status.value)

        manager.updateInteropSettings(cdcApiKey = "own-key-a", cdcJwtApiKey = "own-key-b")
        assertEquals("own-key-a", manager.interopConfig.value.cdcApiKey)
        assertEquals("own-key-b", manager.interopConfig.value.cdcJwtApiKey)
        assertEquals(manager.effectiveInteropConfig(), manager.interopConfig.value)
    }

    @Test
    fun `the interop config state starts with the stored overrides`() = runTest {
        manager().updateInteropSettings(cdcDomain = "eu1.gigya.com")
        assertEquals("eu1.gigya.com", manager().interopConfig.value.cdcApiDomain)
    }
}
