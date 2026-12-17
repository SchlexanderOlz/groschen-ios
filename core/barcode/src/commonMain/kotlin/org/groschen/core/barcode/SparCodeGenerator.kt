package org.groschen.core.barcode

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.DelicateCryptographyApi
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.algorithms.HMAC
import dev.whyoleg.cryptography.algorithms.SHA1
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.Redactor
import org.groschen.core.model.SparCodeReadiness
import org.groschen.core.model.StrictBase64
import org.groschen.core.model.toJvmCompatibleUtf8

class SparCodeCryptoException(rawMessage: String, cause: Throwable? = null) :
    RuntimeException(Redactor.redactText(rawMessage), cause)

/**
 * Implements the verified SPAR Austria POS checkout code protocol:
 * 1. Decrypts `userSecret` (`"<base64_iv>]<base64_ciphertext_and_tag>"`) with 256-bit `AES/GCM/NoPadding`.
 * 2. Interleaves the 16-character pepper (`secret[0..3] + pepper[0..3] + secret[4..] + pepper[4..]`).
 * 3. Computes a 15-second RFC 6238 `HMAC-SHA1` 6-digit TOTP synchronized to [ServerTimeClock].
 * 4. Produces `"267" + auid + <6-digit TOTP>`.
 *
 * Strictly enforces checkout safety: never emits a stale, placeholder, or unverified payload.
 */
class SparCodeGenerator(
    private val serverClock: ServerTimeClock,
) {
    /**
     * Evaluates checkout readiness and generates the active 15-second SPAR-Code when all
     * authentication and cryptographic preconditions are satisfied.
     */
    fun evaluateReadiness(
        sparIntegrationEnabled: Boolean,
        lifecycleState: AuthLifecycleState,
        auid: String?,
        encryptedUserSecret: String?,
        aesKeyUtf8: String,
        pepperUtf8: String,
        isOfflineCachedSession: Boolean = false,
        renderAsQrCode: Boolean = false,
    ): SparCodeReadiness {
        if (!sparIntegrationEnabled) {
            return SparCodeReadiness.IntegrationDisabled
        }
        if (lifecycleState == AuthLifecycleState.SESSION_EXPIRED_OR_INVALID) {
            return SparCodeReadiness.SessionInvalid(
                "Sitzung abgelaufen oder ungültig. Bitte erneut anmelden, bevor ein SPAR-Code angezeigt wird."
            )
        }
        if (lifecycleState != AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED &&
            lifecycleState != AuthLifecycleState.AUTHENTICATED_NO_SPAR_ID
        ) {
            return SparCodeReadiness.NotAuthenticated(lifecycleState)
        }
        if (auid.isNullOrBlank() || encryptedUserSecret.isNullOrBlank()) {
            return SparCodeReadiness.MissingSparId
        }
        if (aesKeyUtf8.toJvmCompatibleUtf8().size != EXPECTED_AES_KEY_BYTES ||
            pepperUtf8.length != EXPECTED_PEPPER_LENGTH
        ) {
            return SparCodeReadiness.MissingTotpInteropConfig(displayAuid = auid)
        }

        return try {
            val plaintextSecret = decryptUserSecret(encryptedUserSecret, aesKeyUtf8)
            val interleavedKey = interleavePepper(plaintextSecret, pepperUtf8)
            val nowMs = serverClock.nowEpochMillis()
            val window = compute15SecondTotp(interleavedKey, nowMs)
            val payload = AUSTRIA_SPAR_CODE_PREFIX + auid + window.totp6Digits

            SparCodeReadiness.Ready(
                scannablePayload = payload,
                displayAuid = auid,
                counterStep = window.counterStep,
                validUntilEpochMs = window.validUntilEpochMs,
                remainingMillis = window.remainingMillis,
                isServerTimeSynced = serverClock.isSyncedWithServer,
                isOfflineCachedSession = isOfflineCachedSession,
                renderAsQrCode = renderAsQrCode,
            )
        } catch (exc: Exception) {
            SparCodeReadiness.CryptoVerificationFailed(
                Redactor.redactText(exc.message ?: "Entschlüsselung des SPAR-Code-Geheimnisses fehlgeschlagen.")
            )
        }
    }

    data class TotpWindowResult(
        val totp6Digits: String,
        val counterStep: Long,
        val validUntilEpochMs: Long,
        val remainingMillis: Long,
    )

    companion object {
        const val AUSTRIA_SPAR_CODE_PREFIX = "267"
        const val TOTP_STEP_MILLIS = 15_000L
        const val EXPECTED_AES_KEY_BYTES = 32
        const val EXPECTED_PEPPER_LENGTH = 16

        // The SPAR protocol fixes the IV (taken from the envelope) and HMAC-SHA1: both are "delicate" in the library.
        @OptIn(DelicateCryptographyApi::class)
        fun decryptUserSecret(encryptedUserSecret: String, aesKeyUtf8: String): String {
            val keyBytes = aesKeyUtf8.toJvmCompatibleUtf8()
            if (keyBytes.size != EXPECTED_AES_KEY_BYTES) {
                throw SparCodeCryptoException("SPAR-Code AES-GCM key must be exactly 32 UTF-8 bytes.")
            }
            val parts = encryptedUserSecret.split(']', limit = 2)
            if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) {
                throw SparCodeCryptoException("Malformed userSecret format (expected '<iv_b64>]<cipher_b64>').")
            }
            val iv = try {
                StrictBase64.decode(parts[0].trim())
            } catch (exc: Exception) {
                throw SparCodeCryptoException("Invalid Base64 IV in userSecret.", exc)
            }
            val cipherAndTag = try {
                StrictBase64.decode(parts[1].trim())
            } catch (exc: Exception) {
                throw SparCodeCryptoException("Invalid Base64 ciphertext in userSecret.", exc)
            }

            val plaintextBytes = try {
                // AES-GCM with the IV from the envelope and the default 128-bit tag at the end of the ciphertext.
                CryptographyProvider.Default.get(AES.GCM).keyDecoder()
                    .decodeFromByteArrayBlocking(AES.Key.Format.RAW, keyBytes)
                    .cipher()
                    .decryptWithIvBlocking(iv, cipherAndTag)
            } catch (exc: Exception) {
                throw SparCodeCryptoException("AES-GCM authentication/decryption of userSecret failed.", exc)
            }

            val secret = plaintextBytes.decodeToString()
            if (secret.length < 4) {
                throw SparCodeCryptoException("Decrypted userSecret is unexpectedly shorter than 4 characters.")
            }
            return secret
        }

        fun interleavePepper(plaintextSecret: String, pepper16: String): ByteArray {
            if (plaintextSecret.length < 4) {
                throw SparCodeCryptoException("Decrypted secret must be at least 4 characters.")
            }
            if (pepper16.length != EXPECTED_PEPPER_LENGTH) {
                throw SparCodeCryptoException("TOTP pepper must be exactly 16 characters.")
            }
            val combined = buildString(plaintextSecret.length + EXPECTED_PEPPER_LENGTH) {
                append(plaintextSecret, 0, 4)
                append(pepper16, 0, 4)
                append(plaintextSecret, 4, plaintextSecret.length)
                append(pepper16, 4, EXPECTED_PEPPER_LENGTH)
            }
            return combined.toJvmCompatibleUtf8()
        }

        @OptIn(DelicateCryptographyApi::class)
        fun compute15SecondTotp(interleavedKeyBytes: ByteArray, nowEpochMillis: Long): TotpWindowResult {
            val counter = nowEpochMillis.floorDiv(TOTP_STEP_MILLIS)
            // The 8-byte big-endian counter of RFC 4226.
            val counterBytes = ByteArray(8) { index -> (counter ushr (56 - 8 * index)).toByte() }

            val digest = CryptographyProvider.Default.get(HMAC)
                .keyDecoder(SHA1)
                .decodeFromByteArrayBlocking(HMAC.Key.Format.RAW, interleavedKeyBytes)
                .signatureGenerator()
                .generateSignatureBlocking(counterBytes)

            val offset = digest[digest.size - 1].toInt() and 0x0F
            val binary = ((digest[offset].toInt() and 0x7F) shl 24) or
                ((digest[offset + 1].toInt() and 0xFF) shl 16) or
                ((digest[offset + 2].toInt() and 0xFF) shl 8) or
                (digest[offset + 3].toInt() and 0xFF)

            val codeInt = binary % 1_000_000
            val totp6 = codeInt.toString().padStart(6, '0')
            val validUntilMs = (counter + 1L) * TOTP_STEP_MILLIS - 1L
            val remainingMs = maxOf(0L, validUntilMs - nowEpochMillis)

            return TotpWindowResult(
                totp6Digits = totp6,
                counterStep = counter,
                validUntilEpochMs = validUntilMs,
                remainingMillis = remainingMs,
            )
        }
    }
}
