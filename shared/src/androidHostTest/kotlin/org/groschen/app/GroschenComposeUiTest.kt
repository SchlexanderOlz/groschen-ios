package org.groschen.app

import kotlinx.io.files.Path
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowInsets
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.nio.file.Files
import org.groschen.app.ui.GroschenApp
import org.groschen.app.ui.GroschenViewModel
import org.groschen.app.ui.theme.GroschenTheme
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.barcode.SparCodeGenerator
import org.groschen.core.ledger.InMemoryLedgerStore
import org.groschen.core.ledger.PersonalSavingsLedgerRepository
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.diagnostics.ResearchDiagnosticRecorder
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.id.SparIdServiceClient
import org.groschen.spar.identity.IdentityLifecycleManager
import org.groschen.spar.promotions.PromotionIntelligenceRepository
import org.groschen.spar.promotions.SparPromotionsService
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import org.groschen.spar.vault.StoredVaultPayload
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GroschenComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun buildTestViewModel(preSeededReadySparCode: Boolean = false): GroschenViewModel {
        val tempDir = Files.createTempDirectory("groschen-ui-test").toFile()
        val nowMs = 1_796_905_365_000L
        val clock = ServerTimeClock({ nowMs })
        val codeGen = SparCodeGenerator(clock)
        val diagnostics = ResearchDiagnosticRecorder(clockEpochMs = { nowMs })
        val ledgerRepo = PersonalSavingsLedgerRepository(InMemoryLedgerStore(), clockEpochMs = { nowMs })

        val aesKey = "0123456789ABCDEF0123456789ABCDEF"
        val pepper = "PEPPER_16_CHARS!"
        val vault = EncryptedFileCredentialVault(Path(File(tempDir, "vault.bin").path), RawKeyAesGcmCipherProvider())
        if (preSeededReadySparCode) {
            val encSecret = SparCodeGenerator.encryptUserSecretForTesting(
                plaintextSecret = "UI_TEST_SPAR_SECRET_123",
                aesKeyUtf8 = aesKey,
                ivBytes = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12),
            )
            vault.save(
                StoredVaultPayload(
                    localIdentityRecordId = "ui-id-1",
                    identityLabel = "UI Test Konto",
                    username = "u",
                    password = "p",
                    cdcUid = "cdc-ui-1",
                    sessionToken = "tok",
                    sessionSecret = "c2VjcmV0",
                    auid = "9A8b7C",
                    userSecret = encSecret,
                )
            )
        }

        val cfg = SparInteropConfig(
            cdcApiKey = "K_A",
            cdcJwtApiKey = "K_B",
            totpAesKeyUtf8 = aesKey,
            totpPepperUtf8 = pepper,
            sparNetworkEnabled = true,
        )
        val cdc = SapCdcClient({ cfg }, clock, diagnostics, transport = { _, _, _ -> RawHttpResponse(200, emptyMap(), "{}") })
        val idMgr = IdentityLifecycleManager(vault, cfg, clock, cdc, null, { nowMs })
        val http = AuthenticatedSparHttpClient({ cfg }, idMgr.tokenManager, clock, diagnostics, transport = { _, _, _, _ ->
            RawHttpResponse(200, emptyMap(), "{}")
        })
        val sparId = SparIdServiceClient(http) { cfg }
        val promoSvc = SparPromotionsService(http, { cfg }, clock)
        val promoRepo = PromotionIntelligenceRepository(Path(File(tempDir, "promos.json").path), promoSvc, clock)
        val container = GroschenAppContainer(
            serverClock = clock,
            sparCodeGenerator = codeGen,
            diagnosticsRecorder = diagnostics,
            ledgerRepository = ledgerRepo,
            identityManager = idMgr,
            sparHttpClient = http,
            sparIdClient = sparId,
            promotionsService = promoSvc,
            promotionsRepository = promoRepo,
            receiptSyncCoordinator = ReceiptSyncCoordinator(promoSvc, ledgerRepo, idMgr),
        )
        return GroschenViewModel(container, autoResumeOnStart = false)
    }

    @Test
    fun `settings leave room for the status bar only once`() = assertTopBarRightBelowStatusBar("identity_settings", "Einstellungen")

    @Test
    fun `diagnostics leave room for the status bar only once`() = assertTopBarRightBelowStatusBar("dev_mode", "Entwicklermodus")

    private fun assertTopBarRightBelowStatusBar(route: String, title: String) {
        val vm = buildTestViewModel()
        val statusBarPx = 60
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBarPx, 0, 0))
            .build()
        composeRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowInsets(insets)) {
                GroschenTheme {
                    GroschenApp(viewModel = vm, startRoute = route)
                }
            }
        }

        val statusBar = with(composeRule.density) { statusBarPx.toDp() }
        val bounds = composeRule.onNodeWithText(title).getUnclippedBoundsInRoot()
        assertTrue("$title at ${bounds.top} lies under the status bar ($statusBar)", bounds.top >= statusBar)
        assertTrue("$title ends at ${bounds.bottom}, below a 64 dp top bar", bounds.bottom <= statusBar + 64.dp)
    }

    @Test
    fun `bottom navigation traverses all main screens and settings cleanly`() {
        val vm = buildTestViewModel(preSeededReadySparCode = false)
        composeRule.setContent {
            GroschenTheme {
                GroschenApp(viewModel = vm)
            }
        }

        // Dashboard renders
        composeRule.onNodeWithText("Groschen").assertIsDisplayed()
        composeRule.onNodeWithText("Gesamt erspart").assertIsDisplayed()

        // Navigate to SPAR-Code -> unauthenticated refuses to render barcode
        composeRule.onNodeWithText("Code").performClick()
        composeRule.onNodeWithText("Kein SPAR-Konto verbunden").assertIsDisplayed()

        // Navigate to Benefits
        composeRule.onNodeWithText("Vorteile").performClick()
        composeRule.onNodeWithText("Keine aktiven Joker").assertIsDisplayed()

        // Navigate to Savings Ledger
        composeRule.onNodeWithText("Sparbuch").performClick()
        composeRule.onNodeWithText("Einträge").assertIsDisplayed()

        // Navigate to Receipts
        composeRule.onNodeWithText("Bons").performClick()
        composeRule.onNodeWithText("Kassenbons").assertIsDisplayed()

        // Back to Dashboard -> open Settings -> open Developer Mode
        composeRule.onNodeWithText("Start").performClick()
        composeRule.onNodeWithContentDescription("Einstellungen").performClick()
        composeRule.onNodeWithText("Einstellungen").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Entwicklermodus").performClick()
        composeRule.onNodeWithText("Entwicklermodus").assertIsDisplayed()
    }

    @Test
    fun `spar code checkout screen displays familiar card, alphanumeric AUID, barcode, and joker toggle when ready`() {
        val vm = buildTestViewModel(preSeededReadySparCode = true)
        composeRule.setContent {
            GroschenTheme {
                GroschenApp(viewModel = vm)
            }
        }

        composeRule.onNodeWithText("Code").performClick()
        composeRule.onNodeWithText("Mein SPAR-Code").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("SPAR-Code Barcode").assertIsDisplayed()
        composeRule.onNodeWithText("9A8b7C").assertIsDisplayed()
        composeRule.onNodeWithText("Joker automatisch einlösen").assertIsDisplayed()
    }

    @Test
    fun `saved interop keys show on the open settings screen without leaving it`() {
        val vm = buildTestViewModel(preSeededReadySparCode = false)
        composeRule.setContent {
            GroschenTheme {
                GroschenApp(viewModel = vm)
            }
        }
        composeRule.onNodeWithContentDescription("Einstellungen").performClick()
        composeRule.onNodeWithText("Einstellungen").assertIsDisplayed()

        // Both keys stay valid and only the domain changes, so the identity snapshot (which only knows
        // "configured or not") stays equal and does not recompose the screen by itself.
        composeRule.onNodeWithText("API- & Code-Schlüssel", substring = true).performClick()
        composeRule.onNodeWithText("CDC Domain").performTextReplacement("eu1.gigya.com")
        composeRule.onNodeWithText("Speichern").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { vm.currentInteropConfig().cdcApiDomain == "eu1.gigya.com" }
        composeRule.waitForIdle()

        // Same screen, dialog opened again: it must start from the saved domain.
        composeRule.onNodeWithText("API- & Code-Schlüssel", substring = true).performClick()
        composeRule.onNodeWithText("eu1.gigya.com").assertExists()
    }
}
