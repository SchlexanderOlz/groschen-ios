package org.groschen.core.barcode

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertEquals
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.SparCodeReadiness

/**
 * Optional second opinion from a local zxing-cpp binary: it only exists on the original developer machine and
 * the test is a no-op everywhere else. (Split off from SparCodeAndScannerVerificationTest, which runs on every
 * platform and keeps the optical-scanline check.)
 */
class ExternalZxingScannerTest {

    private val testAesKey32 = "0123456789ABCDEF0123456789ABCDEF"
    private val testPepper16 = "PEPPER_16_CHARS!"
    private val testIv12 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
    private val zxingVerifyBin = File(
        "/home/stefan/.gemini/antigravity/brain/4b06d77c-e651-439c-b222-88cf142f3ad8/scratch/zxing_verify"
    )

    @Test
    fun `rendered Code 128 SPAR-Code rasters decode accurately via zxing-cpp scanner when present`() {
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

            // Hardware-grade external scanner verification via local zxing-cpp binary when present
            if (hasExternalZxingBin) {
                val pgmFile = writeRasterToTempPgm(raster)
                try {
                    val proc = ProcessBuilder(zxingVerifyBin.absolutePath, pgmFile.absolutePath)
                        .redirectErrorStream(true)
                        .start()
                    val output = proc.inputStream.bufferedReader().readText().trim()
                    val exitCode = proc.waitFor()
                    assertEquals(0, exitCode)
                    // ISO/IEC 15417 Code 128 symbology identifier is "]C0"
                    assertEquals("]C0|${ready.scannablePayload}", output)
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
