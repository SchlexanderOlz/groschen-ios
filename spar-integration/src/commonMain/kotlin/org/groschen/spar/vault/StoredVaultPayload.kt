package org.groschen.spar.vault

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable
import org.groschen.core.model.AccountMode
import org.groschen.core.model.Redactor

/**
 * Encrypted persistent payload for the user's currently configured SPAR identity & interop overrides.
 *
 * Never logged or exposed via [toString]. Stored exclusively in Android's `noBackupFilesDir`
 * encrypted with a 256-bit `AES/GCM/NoPadding` key held in `AndroidKeyStore`.
 */
@OptIn(ExperimentalUuidApi::class)
@Serializable
data class StoredVaultPayload(
    val localInstallId: String = Uuid.random().toString(),
    val localIdentityRecordId: String = "",
    val identityLabel: String = "",
    val accountMode: AccountMode = AccountMode.GUEST,
    val createdAtEpochMs: Long = 0L,
    val lastActiveAtEpochMs: Long = 0L,
    val username: String = "",
    val password: String = "",
    val tempUsername: String = "",
    val tempPassword: String = "",
    val cdcUid: String = "",
    val isAnonymous: Boolean = true,
    val isVerified: Boolean? = null,
    val sessionToken: String = "",
    val sessionSecret: String = "",
    val gmid: String? = null,
    val ucid: String? = null,
    val gmidRefreshTimeMs: Long = 0L,
    val auid: String = "",
    val userSecret: String = "",
    val sparIdAppId: String = "at.spar.mapp",
    // Optional user-configured runtime interop overrides (kept inside the encrypted vault)
    val overrideCdcApiKey: String = "",
    val overrideCdcJwtApiKey: String = "",
    val overrideCdcDomain: String = "",
    val overrideTotpAesKey: String = "",
    val overrideTotpPepper: String = "",
    val sparNetworkEnabled: Boolean = true,
) {
    val hasCommittedCredentials: Boolean
        get() = username.isNotBlank() && password.isNotBlank()

    val hasStagedTempCredentials: Boolean
        get() = tempUsername.isNotBlank() && tempPassword.isNotBlank()

    val hasActiveSessionTokens: Boolean
        get() = cdcUid.isNotBlank() && sessionToken.isNotBlank() && sessionSecret.isNotBlank()

    val hasSparIdProvisioned: Boolean
        get() = auid.isNotBlank() && userSecret.isNotBlank()

    /**
     * Clears only the active SAP CDC session tokens (local logout), retaining stored credentials
     * and user interop settings so the user can re-authenticate explicitly later.
     */
    fun clearedActiveSessionOnly(): StoredVaultPayload = copy(
        sessionToken = "",
        sessionSecret = "",
    )

    /**
     * Clears all SPAR account credentials, staged UUIDs, session secrets, and SPAR ID (`auid`/`userSecret`)
     * for an explicit local identity reset, while preserving the local installation ID and interop config.
     */
    fun clearedIdentityKeepInteropSettings(): StoredVaultPayload = StoredVaultPayload(
        localInstallId = localInstallId,
        overrideCdcApiKey = overrideCdcApiKey,
        overrideCdcJwtApiKey = overrideCdcJwtApiKey,
        overrideCdcDomain = overrideCdcDomain,
        overrideTotpAesKey = overrideTotpAesKey,
        overrideTotpPepper = overrideTotpPepper,
        sparNetworkEnabled = sparNetworkEnabled,
    )

    override fun toString(): String =
        "StoredVaultPayload(mode=$accountMode, hasCredentials=$hasCommittedCredentials, " +
            "hasTemp=$hasStagedTempCredentials, hasSession=$hasActiveSessionTokens, " +
            "hasSparId=$hasSparIdProvisioned, secrets=${Redactor.REDACTED})"
}

/**
 * The vault exists but cannot be read right now: the file is protected while the phone is locked, or the key store
 * refuses the key. Not a broken vault. Whoever gets this must not save an empty payload over it.
 */
class VaultUnavailableException(cause: Throwable) : IllegalStateException(
    "Die gespeicherten Zugangsdaten sind gerade nicht lesbar. Bitte das Gerät entsperren und noch einmal versuchen.",
    cause,
)

interface CredentialVault {
    /** Throws [VaultUnavailableException] when a later attempt may succeed, anything else when the vault is broken. */
    fun load(): StoredVaultPayload
    fun save(payload: StoredVaultPayload)
    fun wipeIdentityPreservingInteropSettings(): StoredVaultPayload
    fun wipeAll()
}
