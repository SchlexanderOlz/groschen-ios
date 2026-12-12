package org.groschen.core.barcode

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.SparCodeReadiness
import org.junit.Test

class SparCodeAndScannerVerificationTest {

    private val testAesKey32 = "0123456789ABCDEF0123456789ABCDEF"
    private val testPepper16 = "PEPPER_16_CHARS!"
    private val testIv12 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
    private val zxingVerifyBin = File(
        "/home/stefan/.gemini/antigravity/brain/4b06d77c-e651-439c-b222-88cf142f3ad8/scratch/zxing_verify"
    )

    @Test
    fun `serverTimeClock enforces 5000ms deadband and applies larger HTTP Date skew`() {
        val localMs = 1_796_905_365_000L // Thu, 10 Dec 2026 12:22:45 GMT
        val clock = ServerTimeClock({ localMs })

        // +3 seconds is within 5000ms deadband -> 0ms skew
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:22:48 GMT")
        assertThat(clock.isSyncedWithServer).isTrue()
        assertThat(clock.currentSkewMillis).isEqualTo(0L)

        // +20 seconds exceeds 5000ms deadband -> +20_000ms skew applied
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:23:05 GMT")
        assertThat(clock.currentSkewMillis).isEqualTo(20_000L)
        assertThat(clock.nowEpochMillis()).isEqualTo(localMs + 20_000L)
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
        assertThat(
            generator.evaluateReadiness(
                sparIntegrationEnabled = true,
                lifecycleState = AuthLifecycleState.UNCONNECTED_GUEST,
                auid = "9A8B7C",
                encryptedUserSecret = encryptedSecret,
                aesKeyUtf8 = testAesKey32,
                pepperUtf8 = testPepper16,
            )
        ).isInstanceOf(SparCodeReadiness.NotAuthenticated::class.java)

        // 2. Expired/invalid session -> never emits a stale barcode
        assertThat(
            generator.evaluateReadiness(
                sparIntegrationEnabled = true,
                lifecycleState = AuthLifecycleState.SESSION_EXPIRED_OR_INVALID,
                auid = "9A8B7C",
                encryptedUserSecret = encryptedSecret,
                aesKeyUtf8 = testAesKey32,
                pepperUtf8 = testPepper16,
            )
        ).isInstanceOf(SparCodeReadiness.SessionInvalid::class.java)

        // 3. Authenticated with SPAR ID, but TOTP AES key/pepper unset -> MissingTotpInteropConfig (no fake barcode!)
        val missingKeyState = generator.evaluateReadiness(
            sparIntegrationEnabled = true,
            lifecycleState = AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED,
            auid = "9A8B7C",
            encryptedUserSecret = encryptedSecret,
            aesKeyUtf8 = "",
            pepperUtf8 = "",
        )
        assertThat(missingKeyState).isEqualTo(SparCodeReadiness.MissingTotpInteropConfig("9A8B7C"))

        // 4. Wrong AES key -> CryptoVerificationFailed (GCM auth tag fails; never emits fake barcode!)
        val wrongKeyState = generator.evaluateReadiness(
            sparIntegrationEnabled = true,
            lifecycleState = AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED,
            auid = "9A8B7C",
            encryptedUserSecret = encryptedSecret,
            aesKeyUtf8 = "WRONG_KEY_32_BYTES_0123456789ABC",
            pepperUtf8 = testPepper16,
        )
        assertThat(wrongKeyState).isInstanceOf(SparCodeReadiness.CryptoVerificationFailed::class.java)

        // 5. Valid credentials & keys -> Ready("267" + auid + 6-digit TOTP)
        val ready1 = generator.evaluateReadiness(
            sparIntegrationEnabled = true,
            lifecycleState = AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED,
            auid = "9A8B7C",
            encryptedUserSecret = encryptedSecret,
            aesKeyUtf8 = testAesKey32,
            pepperUtf8 = testPepper16,
        ) as SparCodeReadiness.Ready

        assertThat(ready1.displayAuid).isEqualTo("9A8B7C")
        assertThat(ready1.scannablePayload).startsWith("2679A8B7C")
        assertThat(ready1.scannablePayload).hasLength(3 + 6 + 6)
        assertThat(ready1.toString()).doesNotContain(ready1.scannablePayload)

        // Verify pepper interleaving order matches secret[0:4] + pepper[0:4] + secret[4:] + pepper[4:]
        val interleaved = SparCodeGenerator.interleavePepper("ABCD_REST", "1234_PEPPER_TAIL").toString(StandardCharsets.UTF_8)
        assertThat(interleaved).isEqualTo("ABCD1234_REST_PEPPER_TAIL")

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
        assertThat(ready2.counterStep).isEqualTo(ready1.counterStep + 1L)
        assertThat(ready2.scannablePayload).isNotEqualTo(ready1.scannablePayload)
    }

    @Test
    fun `rendered Code 128 SPAR-Code rasters decode accurately via optical scanline AND zxing-cpp scanner`() {
        val clock = ServerTimeClock({ 1_796_905_365_000L })
        val generator = SparCodeGenerator(clock)
        val encryptedSecret = SparCodeGenerator.encryptUserSecretForTesting(
            plaintextSecret = "SPAR_LIVE_STYLE_SECRET_2026",
            aesKeyUtf8 = testAesKey32,
            ivBytes = testIv12,
        )

        // Test both live-verified 6-char alphanumeric AUIDs and 10-digit numeric AUIDs
        val testAuids = listOf("9A8b7C", "K4m9P2", "1234567890", "0049182736")
        val hasExternalZxingBin = zxingVerifyBin.canExecute()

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
            assertThat(ratio).isWithin(0.05f).of(1.76f)

            // 1. Independent ISO/IEC 15417 optical scanline verification across center row
            val centerY = raster.heightPx / 2
            val scanRow = raster.extractRow(centerY)
            val opticalDecoded = Code128Barcode.decodeOpticalScanline(scanRow)
            assertThat(opticalDecoded).isEqualTo(ready.scannablePayload)

            // 2. Hardware-grade external scanner verification via local zxing-cpp binary when present
            if (hasExternalZxingBin) {
                val pgmFile = writeRasterToTempPgm(raster)
                try {
                    val proc = ProcessBuilder(zxingVerifyBin.absolutePath, pgmFile.absolutePath)
                        .redirectErrorStream(true)
                        .start()
                    val output = proc.inputStream.bufferedReader().readText().trim()
                    val exitCode = proc.waitFor()
                    assertThat(exitCode).isEqualTo(0)
                    // ISO/IEC 15417 Code 128 symbology identifier is "]C0"
                    assertThat(output).isEqualTo("]C0|${ready.scannablePayload}")
                } finally {
                    pgmFile.delete()
                }
            }
        }
    }

    private fun writeRasterToTempPgm(raster: Code128Barcode.BarcodeRaster): File {
        val w = raster.widthPx
        val h = raster.heightPx
        val header = "P5\n$w $h\n255\n".toByteArray(StandardCharsets.US_ASCII)
        val lum = ByteArray(w * h) { idx ->
            val px = raster.argbPixels[idx]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            ((r * 299 + g * 587 + b * 114) / 1000).toByte()
        }

        val out = ByteArrayOutputStream(header.size + lum.size)
        out.write(header)
        out.write(lum)
        val file = File.createTempFile("groschen-sparcode-", ".pgm")
        file.writeBytes(out.toByteArray())
        return file
    }
}
