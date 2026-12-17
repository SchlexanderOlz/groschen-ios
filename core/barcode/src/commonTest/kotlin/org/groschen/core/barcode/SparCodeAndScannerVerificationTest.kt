package org.groschen.core.barcode

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.SparCodeReadiness

class SparCodeAndScannerVerificationTest {

    private val testAesKey32 = "0123456789ABCDEF0123456789ABCDEF"
    private val testPepper16 = "PEPPER_16_CHARS!"
    private val testIv12 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)

    @Test
    fun `serverTimeClock enforces 5000ms deadband and applies larger HTTP Date skew`() {
        val localMs = 1_796_905_365_000L // Thu, 10 Dec 2026 12:22:45 GMT
        val clock = ServerTimeClock({ localMs })

        // +3 seconds is within 5000ms deadband -> 0ms skew
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:22:48 GMT")
        assertTrue(clock.isSyncedWithServer)
        assertEquals(0L, clock.currentSkewMillis)

        // +20 seconds exceeds 5000ms deadband -> +20_000ms skew applied
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:23:05 GMT")
        assertEquals(20_000L, clock.currentSkewMillis)
        assertEquals(localMs + 20_000L, clock.nowEpochMillis())
    }

    @Test
    fun `sparCodeGenerator strictly gates invalid states and rotates 15-second TOTP accurately`() {
        var nowMs = 1_750_000_002_000L
        val clock = ServerTimeClock({ nowMs })
        val generator = SparCodeGenerator(clock)
        val encryptedSecret = SparCodeGenerator.encryptUserSecretForTesting(
            plaintextSecret = "ABCD_USER_SECRET_XYZ",
            aesKeyUtf8 = testAesKey32,
            ivBytes = testIv12,
        )

        // 1. Unauthenticated Guest -> never emits a barcode
        assertIs<SparCodeReadiness.NotAuthenticated>(
            generator.evaluateReadiness(
                sparIntegrationEnabled = true,
                lifecycleState = AuthLifecycleState.UNCONNECTED_GUEST,
                auid = "9A8B7C",
                encryptedUserSecret = encryptedSecret,
                aesKeyUtf8 = testAesKey32,
                pepperUtf8 = testPepper16,
            )
        )

        // 2. Expired/invalid session -> never emits a stale barcode
        assertIs<SparCodeReadiness.SessionInvalid>(
            generator.evaluateReadiness(
                sparIntegrationEnabled = true,
                lifecycleState = AuthLifecycleState.SESSION_EXPIRED_OR_INVALID,
                auid = "9A8B7C",
                encryptedUserSecret = encryptedSecret,
                aesKeyUtf8 = testAesKey32,
                pepperUtf8 = testPepper16,
            )
        )

        // 3. Authenticated with SPAR ID, but TOTP AES key/pepper unset -> MissingTotpInteropConfig (no fake barcode!)
        val missingKeyState = generator.evaluateReadiness(
            sparIntegrationEnabled = true,
            lifecycleState = AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED,
            auid = "9A8B7C",
            encryptedUserSecret = encryptedSecret,
            aesKeyUtf8 = "",
            pepperUtf8 = "",
        )
        assertEquals(SparCodeReadiness.MissingTotpInteropConfig("9A8B7C"), missingKeyState)

        // 4. Wrong AES key -> CryptoVerificationFailed (GCM auth tag fails; never emits fake barcode!)
        val wrongKeyState = generator.evaluateReadiness(
            sparIntegrationEnabled = true,
            lifecycleState = AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED,
            auid = "9A8B7C",
            encryptedUserSecret = encryptedSecret,
            aesKeyUtf8 = "WRONG_KEY_32_BYTES_0123456789ABC",
            pepperUtf8 = testPepper16,
        )
        assertIs<SparCodeReadiness.CryptoVerificationFailed>(wrongKeyState)

        // 5. Valid credentials & keys -> Ready("267" + auid + 6-digit TOTP)
        val ready1 = generator.evaluateReadiness(
            sparIntegrationEnabled = true,
            lifecycleState = AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED,
            auid = "9A8B7C",
            encryptedUserSecret = encryptedSecret,
            aesKeyUtf8 = testAesKey32,
            pepperUtf8 = testPepper16,
        ) as SparCodeReadiness.Ready

        assertEquals("9A8B7C", ready1.displayAuid)
        assertTrue(ready1.scannablePayload.startsWith("2679A8B7C"), ready1.scannablePayload)
        assertEquals(3 + 6 + 6, ready1.scannablePayload.length)
        assertFalse(ready1.toString().contains(ready1.scannablePayload), ready1.toString())

        // Verify pepper interleaving order matches secret[0:4] + pepper[0:4] + secret[4:] + pepper[4:]
        val interleaved = SparCodeGenerator.interleavePepper("ABCD_REST", "1234_PEPPER_TAIL").decodeToString()
        assertEquals("ABCD1234_REST_PEPPER_TAIL", interleaved)

        // Advance 15 seconds to next TOTP step -> counter increments & code rotates
        nowMs += 15_000L
        val ready2 = generator.evaluateReadiness(
            sparIntegrationEnabled = true,
            lifecycleState = AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED,
            auid = "9A8B7C",
            encryptedUserSecret = encryptedSecret,
            aesKeyUtf8 = testAesKey32,
            pepperUtf8 = testPepper16,
        ) as SparCodeReadiness.Ready
        assertEquals(ready1.counterStep + 1L, ready2.counterStep)
        assertNotEquals(ready1.scannablePayload, ready2.scannablePayload)
    }

    @Test
    fun `rendered Code 128 SPAR-Code rasters decode accurately via optical scanline`() {
        val clock = ServerTimeClock({ 1_796_905_365_000L })
        val generator = SparCodeGenerator(clock)
        val encryptedSecret = SparCodeGenerator.encryptUserSecretForTesting(
            plaintextSecret = "SPAR_LIVE_STYLE_SECRET_2026",
            aesKeyUtf8 = testAesKey32,
            ivBytes = testIv12,
        )

        // Test both live-verified 6-char alphanumeric AUIDs and 10-digit numeric AUIDs
        val testAuids = listOf("9A8b7C", "K4m9P2", "1234567890", "0049182736")

        for (auid in testAuids) {
            val ready = generator.evaluateReadiness(
                sparIntegrationEnabled = true,
                lifecycleState = AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED,
                auid = auid,
                encryptedUserSecret = encryptedSecret,
                aesKeyUtf8 = testAesKey32,
                pepperUtf8 = testPepper16,
            ) as SparCodeReadiness.Ready

            val raster = Code128Barcode.renderHighContrastRaster(
                payload = ready.scannablePayload,
                moduleWidthPx = 5,
                targetAspectRatio = 1.76f,
            )

            // Check familiar horizontal proportions (~1.76:1)
            val ratio = raster.widthPx.toFloat() / raster.heightPx.toFloat()
            assertTrue(abs(ratio - 1.76f) <= 0.05f, "ratio $ratio")

            // 1. Independent ISO/IEC 15417 optical scanline verification across center row
            val centerY = raster.heightPx / 2
            val scanRow = raster.extractRow(centerY)
            val opticalDecoded = Code128Barcode.decodeOpticalScanline(scanRow)
            assertEquals(ready.scannablePayload, opticalDecoded)
        }
    }
}
