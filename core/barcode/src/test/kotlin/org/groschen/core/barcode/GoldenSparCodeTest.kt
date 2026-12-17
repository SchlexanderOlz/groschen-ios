package org.groschen.core.barcode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.SparCodeReadiness

/**
 * Literal SPAR-Code outputs that must stay identical on every platform: one wrong digit is only
 * noticed at the till. Calculated independently of the app code (Python hmac and AES-GCM).
 */
class GoldenSparCodeTest {

    private val aesKey = "0123456789ABCDEF0123456789ABCDEF"
    private val pepper = "PEPPER_16_CHARS!"
    private val encryptedSecret = "AQIDBAUGBwgJCgsM]xdXVIIeIVF9vY4Cq5FbhxTAJ+X/wgn44ZUPfT1Ecx4OxmQMr"
    private val encryptedSecretWith16ByteIv = "AQIDBAUGBwgJCgsMDQ4PEA==]nxdB77uZ5h+97+UU4S/PjPKXH/kxLwcX8pMT0mpa820f6Yti"

    @Test
    fun totpCodes() {
        val expected = listOf(
            Triple("ABCD_USER_SECRET_XYZ", 0L, "476539"),
            Triple("ABCD_USER_SECRET_XYZ", 14_999L, "476539"),
            Triple("ABCD_USER_SECRET_XYZ", 15_000L, "604248"),
            Triple("ABCD_USER_SECRET_XYZ", 1_750_000_002_000L, "485255"),
            Triple("ABCD_USER_SECRET_XYZ", 1_750_000_017_000L, "811441"),
            Triple("ABCD_USER_SECRET_XYZ", 4_102_444_800_000L, "244153"),
            Triple("SPAR_LIVE_STYLE_SECRET_2026", 1_796_905_365_000L, "361355"),
            Triple("Grüße_€_secret", 1_796_905_365_000L, "013840"),
        )
        for ((secret, nowMs, code) in expected) {
            val key = SparCodeGenerator.interleavePepper(secret, pepper)
            assertEquals(code, SparCodeGenerator.compute15SecondTotp(key, nowMs).totp6Digits, "$secret at $nowMs")
        }
    }

    @Test
    fun totpWindow() {
        val window = SparCodeGenerator.compute15SecondTotp(ByteArray(20) { 1 }, 1_750_000_002_000L)
        assertEquals(116_666_666L, window.counterStep)
        assertEquals(1_750_000_004_999L, window.validUntilEpochMs)
        assertEquals(2_999L, window.remainingMillis)
    }

    @Test
    fun userSecretDecryption() {
        assertEquals("ABCD_USER_SECRET_XYZ", SparCodeGenerator.decryptUserSecret(encryptedSecret, aesKey))
        assertEquals("ABCD_USER_SECRET_XYZ", SparCodeGenerator.decryptUserSecret(encryptedSecretWith16ByteIv, aesKey))
        assertEquals(
            encryptedSecret,
            SparCodeGenerator.encryptUserSecretForTesting("ABCD_USER_SECRET_XYZ", aesKey, ByteArray(12) { (it + 1).toByte() }),
        )
    }

    @Test
    fun damagedUserSecretIsRejected() {
        val flippedTag = encryptedSecret.dropLast(1) + "s"
        for (damaged in listOf(flippedTag, "no-separator", "]", "AQID]", "!!!]AAAA", "AQIDBAUGBwgJCgsM]AAAA")) {
            assertFailsWith<SparCodeCryptoException>("input '$damaged'") {
                SparCodeGenerator.decryptUserSecret(damaged, aesKey)
            }
        }
    }

    @Test
    fun scannablePayload() {
        val generator = SparCodeGenerator(ServerTimeClock({ 1_750_000_002_000L }))
        val ready = assertIs<SparCodeReadiness.Ready>(
            generator.evaluateReadiness(
                sparIntegrationEnabled = true,
                lifecycleState = AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED,
                auid = "9A8B7C",
                encryptedUserSecret = encryptedSecret,
                aesKeyUtf8 = aesKey,
                pepperUtf8 = pepper,
            )
        )
        assertEquals("2679A8B7C485255", ready.scannablePayload)
    }

    @Test
    fun httpDateHeader() {
        val clock = ServerTimeClock({ 0L })
        clock.syncFromHttpDateHeader("Thu, 10 Dec 2026 12:22:45 GMT")
        assertEquals(1_796_905_365_000L, clock.currentSkewMillis)
        for (malformed in listOf(null, "", "gestern", "Thu, 32 Dec 2026 12:22:45 GMT", "Thu, 10 Foo 2026 12:22:45 GMT")) {
            clock.syncFromHttpDateHeader(malformed)
            assertEquals(1_796_905_365_000L, clock.currentSkewMillis, "input '$malformed'")
        }
    }
}
