package org.groschen.core.model

import kotlinx.serialization.Serializable

/**
 * Logical SPAR account modes (Layer 3 of the 7-layer identity separation).
 */
@Serializable
enum class AccountMode {
    GUEST,
    ANONYMOUS,
    SIGNED_IN,
    NOT_VERIFIED,
}

/**
 * Explicit separation between identity authentication state and SPAR-Code checkout readiness.
 *
 * Ensures Groschen never conflates "logged into SAP CDC" with "able to render a valid POS barcode"
 * and never renders a stale, fake, or unverified barcode.
 */
@Serializable
enum class AuthLifecycleState {
    /** No SPAR identity connected; app runs as a local privacy-first savings archive. */
    UNCONNECTED_GUEST,

    /** Crash-safe staged UUIDs exist from an interrupted onboarding attempt; awaiting user choice. */
    ONBOARDING_RECOVERY_PENDING,

    /** Stored credentials exist locally, but the user explicitly logged out of the active session. */
    LOGGED_OUT_CREDENTIALS_STORED,

    /** Authenticated with SAP CDC (valid session/JWT), SPAR ID Service not yet initialized. */
    AUTHENTICATED_NO_SPAR_ID,

    /** Authenticated with SAP CDC + SPAR ID (`auid` & `userSecret`) provisioned. */
    AUTHENTICATED_SPAR_ID_PROVISIONED,

    /** Session expired or invalidated (e.g. 404000/403005 while offline); re-authentication required. */
    SESSION_EXPIRED_OR_INVALID,
}

/**
 * Checkout barcode readiness state — strictly separated from [AuthLifecycleState].
 */
sealed interface SparCodeReadiness {
    /** User has disabled SPAR network integration (Ledger-Only Mode). */
    data object IntegrationDisabled : SparCodeReadiness

    /** No active authenticated identity (`GUEST` or logged out). */
    data class NotAuthenticated(val lifecycleState: AuthLifecycleState) : SparCodeReadiness

    /** Session is expired or invalid; refusing to display any stale barcode. */
    data class SessionInvalid(val reason: String) : SparCodeReadiness

    /** Identity is authenticated, but SPAR ID (`auid` / `userSecret`) is not yet provisioned. */
    data object MissingSparId : SparCodeReadiness

    /**
     * Identity is authenticated and `auid` + encrypted `userSecret` are provisioned,
     * but the 32-byte AES-GCM decryption key / 16-char TOTP pepper are not configured.
     * Displays `auid` status clearly while refusing to display an unverified barcode.
     */
    data class MissingTotpInteropConfig(val displayAuid: String) : SparCodeReadiness

    /**
     * `userSecret` decryption failed (wrong interop key or corrupted ciphertext).
     * Never falls back to a fake barcode.
     */
    data class CryptoVerificationFailed(val reason: String) : SparCodeReadiness

    /**
     * Valid, cryptographically verified 15-second SPAR-Code ready for optical POS scanning.
     */
    data class Ready(
        val scannablePayload: String,
        val displayAuid: String,
        val counterStep: Long,
        val validUntilEpochMs: Long,
        val remainingMillis: Long,
        val isServerTimeSynced: Boolean,
        val isOfflineCachedSession: Boolean,
        val renderAsQrCode: Boolean = false,
    ) : SparCodeReadiness {
        override fun toString(): String =
            "SparCodeReadiness.Ready(payload=[REDACTED], auid=[REDACTED], step=$counterStep, remainingMs=$remainingMillis)"
    }
}

/**
 * Explicit classification of user-initiated session/identity exit operations.
 */
@Serializable
enum class IdentityExitOperation {
    /** Calls SAP CDC `accounts.logout` and clears active tokens, keeping local encrypted credentials. */
    LOCAL_LOGOUT,

    /** Logs out (if active) and wipes local encrypted credentials & SPAR ID; preserves personal ledger. */
    LOCAL_CREDENTIAL_RESET,

    /** Explicit remote account deletion (`DELETE users/{cdcId}`); never invoked unless explicitly requested. */
    EXPLICIT_REMOTE_ACCOUNT_DELETION,
}

/**
 * Non-secret summary of a historical or active identity recorded in Groschen's local identity archive.
 */
@Serializable
data class IdentityHistoryRecord(
    val localIdentityId: String,
    val label: String,
    val accountMode: AccountMode,
    val cdcFingerprint: String,
    val auidFingerprint: String?,
    val createdAtEpochMs: Long,
    val lastActiveAtEpochMs: Long,
    val endedAtEpochMs: Long? = null,
    val status: IdentityArchiveStatus = IdentityArchiveStatus.ACTIVE,
    val importedReceiptCount: Int = 0,
    val associatedSavingsCents: Long = 0L,
)

@Serializable
enum class IdentityArchiveStatus {
    ACTIVE,
    LOGGED_OUT,
    LOCAL_CREDENTIALS_RESET,
    REMOTE_DELETED_BY_USER,
}
