package org.groschen.spar.identity

import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.AccountMode
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.core.model.IdentityHistoryRecord
import org.groschen.core.model.Redactor
import org.groschen.spar.auth.CdcAuthException
import org.groschen.spar.auth.CdcConfigurationException
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.CdcSessionInvalidException
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.auth.TokenRefreshException
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.id.SparIdServiceClient
import org.groschen.spar.util.runCatchingExceptCancellation
import org.groschen.spar.vault.CredentialVault
import org.groschen.spar.vault.StoredVaultPayload
import org.groschen.spar.vault.VaultUnavailableException

/**
 * Decoupled bridge allowing [IdentityLifecycleManager] to record non-secret identity lifecycle
 * milestones into `:core:ledger`'s persistent local archive without coupling `:core:ledger` to `:spar-integration`.
 */
interface IdentityArchiveBridge {
    suspend fun upsertIdentityHistory(record: IdentityHistoryRecord)
    suspend fun updateIdentityStatus(
        localIdentityId: String,
        status: IdentityArchiveStatus,
        lastActiveAtEpochMs: Long,
        endedAtEpochMs: Long?,
    )
}

data class IdentityStatusSnapshot(
    val lifecycleState: AuthLifecycleState,
    val accountMode: AccountMode,
    val localInstallId: String,
    val activeIdentityRecordId: String?,
    val identityLabel: String?,
    val cdcFingerprint: String?,
    val auidFingerprint: String?,
    val hasStoredCredentials: Boolean,
    val hasStagedRecoveryCredentials: Boolean,
    val hasActiveCdcSession: Boolean,
    val hasValidJwt: Boolean,
    val jwtExpiresAtEpochSec: Long?,
    val hasSparIdProvisioned: Boolean,
    val hasTotpInteropConfigured: Boolean,
    val sparNetworkEnabled: Boolean,
    val hasCdcInteropConfigured: Boolean,
    val serverClockSkewMs: Long,
    val isServerClockSynced: Boolean,
    val isOfflineCachedSession: Boolean = false,
    val lastAuthenticatedAtEpochMs: Long? = null,
    val lastErrorRedacted: String? = null,
)

/**
 * Manages the user-controlled SPAR identity lifecycle with strict guarantees:
 * 1. Never creates identities automatically in the background or on login failure.
 * 2. Crash-safe onboarding stages UUIDs to the encrypted vault before calling `accounts.register`.
 * 3. Strictly separates local logout, local credential reset, and explicit remote account deletion.
 * 4. Preserves local identity history and never touches the Lifetime Savings Ledger on logout/reset.
 */
@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
class IdentityLifecycleManager(
    private val vault: CredentialVault,
    private val baseInteropDefaults: SparInteropConfig,
    private val serverClock: ServerTimeClock,
    private val cdcClient: SapCdcClient,
    private val archiveBridge: IdentityArchiveBridge? = null,
    private val localClockEpochMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /**
     * Context for the blocking vault I/O. Production passes `Dispatchers.IO` so the vault is never read or
     * written on the main thread; the default keeps the caller's context.
     */
    private val ioContext: CoroutineContext = EmptyCoroutineContext,
) {
    /**
     * Guards [vaultState] and the vault file. [Mutex] is not reentrant: the `withLock` bodies below call only
     * [persistLocked] (which does not lock) and never another locking function.
     *
     * Lock order (always): token manager lock -> this lock. The token manager calls
     * [reauthenticateCommittedIdentity] while it holds its own lock, so nothing under this lock may call the
     * token manager (`getValidToken`, `refreshToken`, `clear`, ...).
     */
    private val lock = Mutex()

    /**
     * The vault could not be read at start (phone locked, key store refuses the key). [vaultState] is then only a
     * placeholder and must never be saved: [loadVaultIfUnavailable] reads the vault again before anything changes.
     */
    @Volatile
    private var vaultUnavailable: Boolean = false

    @Volatile
    private var vaultState: StoredVaultPayload = runCatching { vault.load() }.getOrElse { exc ->
        vaultUnavailable = exc is VaultUnavailableException
        StoredVaultPayload()
    }

    @Volatile
    private var sessionInvalidated: Boolean = false

    @Volatile
    private var offlineCachedSession: Boolean = false

    val tokenManager: SparTokenManager = SparTokenManager(
        cdcClient = cdcClient,
        serverClock = serverClock,
        sessionProvider = { currentCdcSessionOrNull() },
        reauthenticateExistingCallback = { reauthenticateCommittedIdentity() },
    )

    private val _status = MutableStateFlow(computeSnapshot(lastError = null))
    val status: StateFlow<IdentityStatusSnapshot> = _status.asStateFlow()

    private val _interopConfig = MutableStateFlow(effectiveInteropConfig())

    /**
     * [effectiveInteropConfig] as state. [status] only says whether keys are configured, so it stays equal when a key,
     * the domain or the pepper is replaced by another valid value; this one changes with every save.
     */
    val interopConfig: StateFlow<SparInteropConfig> = _interopConfig.asStateFlow()

    init {
        seedDeviceTokens()
    }

    private fun seedDeviceTokens() {
        val v = vaultState
        cdcClient.seedDeviceTokens(gmid = v.gmid, ucid = v.ucid, refreshTimeMs = v.gmidRefreshTimeMs)
    }

    /**
     * Reads the vault again if it was not readable so far. Every operation that uses or changes the stored identity
     * starts with this. Throws [VaultUnavailableException] while the vault stays unreadable.
     */
    private suspend fun loadVaultIfUnavailable() {
        if (!vaultUnavailable) return
        lock.withLock {
            if (!vaultUnavailable) return
            withContext(NonCancellable + ioContext) {
                vaultState = runCatching { vault.load() }.getOrElse { exc ->
                    if (exc is VaultUnavailableException) throw exc
                    StoredVaultPayload()
                }
                vaultUnavailable = false
                seedDeviceTokens()
            }
        }
        emitSnapshot(lastError = null)
    }

    /**
     * `true` while the vault could not be read yet (see [loadVaultIfUnavailable]). The app asks when it comes to the
     * foreground again, to run the session resume once more.
     */
    fun isVaultUnavailable(): Boolean = vaultUnavailable

    fun effectiveInteropConfig(): SparInteropConfig {
        val v = vaultState
        return baseInteropDefaults.copy(
            cdcApiDomain = v.overrideCdcDomain.ifBlank { baseInteropDefaults.cdcApiDomain },
            cdcApiKey = v.overrideCdcApiKey.ifBlank { baseInteropDefaults.cdcApiKey },
            cdcJwtApiKey = v.overrideCdcJwtApiKey.ifBlank { baseInteropDefaults.cdcJwtApiKey },
            totpAesKeyUtf8 = v.overrideTotpAesKey.ifBlank { baseInteropDefaults.totpAesKeyUtf8 },
            totpPepperUtf8 = v.overrideTotpPepper.ifBlank { baseInteropDefaults.totpPepperUtf8 },
            sparNetworkEnabled = v.sparNetworkEnabled,
        )
    }

    /**
     * Retrieves the currently provisioned `(auid, userSecret)` pair exclusively for the checkout
     * barcode generator, returning null whenever unauthenticated or logged out.
     */
    fun activeSparIdMaterialOrNull(): Pair<String, String>? {
        val v = vaultState
        if (!v.hasActiveSessionTokens || !v.hasSparIdProvisioned) return null
        return v.auid to v.userSecret
    }

    fun currentCdcUidOrNull(): String? =
        vaultState.cdcUid.takeIf { it.isNotBlank() && vaultState.hasActiveSessionTokens }

    fun activeLocalIdentityIdOrNull(): String? =
        vaultState.localIdentityRecordId.takeIf { it.isNotBlank() }

    fun activeIdentityFingerprintOrNull(): String? =
        vaultState.cdcUid.takeIf { it.isNotBlank() }?.let { Redactor.nonReversibleIdentityFingerprint(it) }

    suspend fun updateInteropSettings(
        cdcApiKey: String? = null,
        cdcJwtApiKey: String? = null,
        cdcDomain: String? = null,
        totpAesKey: String? = null,
        totpPepper: String? = null,
        sparNetworkEnabled: Boolean? = null,
    ) {
        loadVaultIfUnavailable()
        lock.withLock {
            val cur = vaultState
            val updated = cur.copy(
                overrideCdcApiKey = cdcApiKey?.trim() ?: cur.overrideCdcApiKey,
                overrideCdcJwtApiKey = cdcJwtApiKey?.trim() ?: cur.overrideCdcJwtApiKey,
                overrideCdcDomain = cdcDomain?.trim() ?: cur.overrideCdcDomain,
                overrideTotpAesKey = totpAesKey ?: cur.overrideTotpAesKey,
                overrideTotpPepper = totpPepper ?: cur.overrideTotpPepper,
                sparNetworkEnabled = sparNetworkEnabled ?: cur.sparNetworkEnabled,
            )
            persistLocked(updated)
        }
        emitSnapshot()
    }

    /**
     * Resumes an already-persisted active session across application restarts if network is enabled.
     * NEVER creates a new identity on startup or failure.
     */
    suspend fun resumeExistingSessionIfAuthorized(sparIdClient: SparIdServiceClient): IdentityStatusSnapshot {
        try {
            loadVaultIfUnavailable()
        } catch (exc: VaultUnavailableException) {
            return emitSnapshot(lastError = exc.message)
        }
        val v = vaultState
        val cfg = effectiveInteropConfig()
        if (!cfg.sparNetworkEnabled || !v.hasActiveSessionTokens || !cfg.hasCdcCredentialsConfigured) {
            return emitSnapshot()
        }
        return try {
            tokenManager.getValidToken()
            if (!v.hasSparIdProvisioned && v.cdcUid.isNotBlank()) {
                val sparId = sparIdClient.initializeIdentity(v.cdcUid, allowCreatePost = true)
                recordSparIdProvisioned(sparId.auid, sparId.userSecret)
            } else {
                touchActivityTimestamp()
            }
            sessionInvalidated = false
            offlineCachedSession = false
            syncActiveIdentityToArchive()
            emitSnapshot(lastError = null)
        } catch (exc: Exception) {
            // Cancelling the resume is neither "offline" nor "session invalid": leave the status as it is.
            if (exc is CancellationException) throw exc
            val isAuthRejection = isAuthOrSessionRejection(exc)
            if (isAuthRejection) {
                sessionInvalidated = true
                offlineCachedSession = false
            } else {
                offlineCachedSession = true
            }
            emitSnapshot(lastError = Redactor.redactText(exc.message ?: "Session refresh failed"))
        }
    }

    private fun isAuthOrSessionRejection(exc: Throwable): Boolean {
        var cur: Throwable? = exc
        while (cur != null) {
            if (cur is CdcSessionInvalidException || cur is CdcAuthException) return true
            if (cur is TokenRefreshException && cur.cause == null) return true
            cur = cur.cause
        }
        return false
    }

    /**
     * Explicit user-initiated anonymous identity onboarding with crash-safe UUID staging.
     */
    suspend fun onboardNewAnonymousIdentityExplicitly(
        sparIdClient: SparIdServiceClient,
        termsAccepted: Boolean,
        customLabel: String? = null,
    ): IdentityStatusSnapshot {
        if (!termsAccepted) {
            throw CdcConfigurationException("SPAR app terms consent is required to onboard an anonymous identity.")
        }
        loadVaultIfUnavailable()
        val staged = lock.withLock {
            val cur = vaultState
            if (cur.hasCommittedCredentials) {
                throw IllegalStateException(
                    "An existing identity is already stored locally. Reset local credentials explicitly before creating a new identity."
                )
            }
            val nextTempUser = cur.tempUsername.ifBlank { Uuid.random().toString() }
            val nextTempPass = cur.tempPassword.ifBlank { Uuid.random().toString() }
            val nextRecordId = cur.localIdentityRecordId.ifBlank { Uuid.random().toString() }
            val nowMs = localClockEpochMs()
            val label = customLabel?.trim()?.takeIf { it.isNotEmpty() }
                ?: cur.identityLabel.ifBlank { "SPAR-Begleitkonto" }
            val stagedPayload = cur.copy(
                localIdentityRecordId = nextRecordId,
                identityLabel = label,
                createdAtEpochMs = if (cur.createdAtEpochMs > 0L) cur.createdAtEpochMs else nowMs,
                lastActiveAtEpochMs = nowMs,
                tempUsername = nextTempUser,
                tempPassword = nextTempPass,
            )
            persistLocked(stagedPayload)
            stagedPayload
        }
        emitSnapshot()

        // Not cancellable: once the server has created the account, its credentials must be saved.
        val session = withContext(NonCancellable) {
            val newSession = cdcClient.registerAnonymousOnboarding(
                username = staged.tempUsername,
                password = staged.tempPassword,
                termsAccepted = true,
            )

            val nowMs = localClockEpochMs()
            lock.withLock {
                val committed = vaultState.copy(
                    accountMode = AccountMode.ANONYMOUS,
                    username = staged.tempUsername,
                    password = staged.tempPassword,
                    tempUsername = "",
                    tempPassword = "",
                    cdcUid = newSession.cdcUid,
                    isAnonymous = newSession.isAnonymous,
                    isVerified = newSession.isVerified,
                    sessionToken = newSession.sessionToken,
                    sessionSecret = newSession.sessionSecret,
                    gmid = cdcClient.gmid,
                    ucid = cdcClient.ucid,
                    gmidRefreshTimeMs = cdcClient.gmidRefreshTimeMs,
                    lastActiveAtEpochMs = nowMs,
                )
                persistLocked(committed)
            }
            newSession
        }
        currentCoroutineContext().ensureActive()

        tokenManager.refreshToken()
        val sparId = sparIdClient.initializeIdentity(session.cdcUid, allowCreatePost = true)
        recordSparIdProvisioned(sparId.auid, sparId.userSecret)
        sessionInvalidated = false
        offlineCachedSession = false
        syncActiveIdentityToArchive()
        return emitSnapshot(lastError = null)
    }

    /**
     * Discards interrupted staged onboarding credentials at explicit user request.
     */
    suspend fun discardStagedOnboardingExplicitly(): IdentityStatusSnapshot {
        loadVaultIfUnavailable()
        lock.withLock {
            val cleaned = vaultState.copy(
                tempUsername = "",
                tempPassword = "",
                localIdentityRecordId = if (vaultState.hasCommittedCredentials) vaultState.localIdentityRecordId else "",
            )
            persistLocked(cleaned)
        }
        return emitSnapshot(lastError = null)
    }

    /**
     * Explicit user-initiated login using stored local credentials (e.g. after local logout).
     */
    suspend fun loginStoredCredentialsExplicitly(sparIdClient: SparIdServiceClient): IdentityStatusSnapshot {
        loadVaultIfUnavailable()
        val session = reauthenticateCommittedIdentity()
        tokenManager.refreshToken()
        if (!vaultState.hasSparIdProvisioned) {
            val sparId = sparIdClient.initializeIdentity(session.cdcUid, allowCreatePost = true)
            recordSparIdProvisioned(sparId.auid, sparId.userSecret)
        }
        sessionInvalidated = false
        offlineCachedSession = false
        syncActiveIdentityToArchive()
        return emitSnapshot(lastError = null)
    }

    /**
     * Local Logout: terminates active SAP CDC session and clears JWT/session tokens while
     * retaining encrypted credentials for future re-login and preserving all ledger history.
     */
    suspend fun logoutActiveSessionExplicitly(): IdentityStatusSnapshot {
        loadVaultIfUnavailable()
        val activeSession = currentCdcSessionOrNull()
        val recordId = vaultState.localIdentityRecordId
        if (activeSession != null && effectiveInteropConfig().sparNetworkEnabled) {
            runCatchingExceptCancellation { cdcClient.logout(activeSession) }
        }
        tokenManager.clear()
        sessionInvalidated = false
        offlineCachedSession = false
        val nowMs = localClockEpochMs()
        lock.withLock {
            persistLocked(vaultState.clearedActiveSessionOnly().copy(lastActiveAtEpochMs = nowMs))
        }
        if (recordId.isNotBlank()) {
            archiveBridge?.updateIdentityStatus(
                localIdentityId = recordId,
                status = IdentityArchiveStatus.LOGGED_OUT,
                lastActiveAtEpochMs = nowMs,
                endedAtEpochMs = null,
            )
        }
        return emitSnapshot(lastError = null)
    }

    /**
     * Local Identity Reset: requires explicit confirmation (`confirmed == true`), logs out active
     * session if connected, permanently wipes local encrypted credentials & SPAR ID, records the
     * reset milestone in Identity History, NEVER deletes the remote SPAR account, and 100%
     * preserves the personal Lifetime Savings Ledger.
     */
    suspend fun resetLocalIdentityExplicitly(confirmed: Boolean): IdentityStatusSnapshot {
        require(confirmed) { "Explicit user confirmation is required before resetting local identity credentials." }
        loadVaultIfUnavailable()
        val activeSession = currentCdcSessionOrNull()
        val previousRecordId = vaultState.localIdentityRecordId
        if (activeSession != null && effectiveInteropConfig().sparNetworkEnabled) {
            runCatchingExceptCancellation { cdcClient.logout(activeSession) }
        }
        tokenManager.clear()
        sessionInvalidated = false
        offlineCachedSession = false
        val nowMs = localClockEpochMs()
        lock.withLock {
            wipeLocked()
        }
        if (previousRecordId.isNotBlank()) {
            archiveBridge?.updateIdentityStatus(
                localIdentityId = previousRecordId,
                status = IdentityArchiveStatus.LOCAL_CREDENTIALS_RESET,
                lastActiveAtEpochMs = nowMs,
                endedAtEpochMs = nowMs,
            )
        }
        return emitSnapshot(lastError = null)
    }

    /**
     * Explicit Remote Account Deletion (`DELETE users/{cdcId}`):
     * NEVER called by logout or reset. Requires exact confirmation phrase `"REMOTE-DELETE"`.
     * Still preserves Groschen's local Lifetime Savings Ledger.
     */
    suspend fun deleteRemoteAccountExplicitly(
        httpClient: AuthenticatedSparHttpClient,
        confirmationPhrase: String,
    ): IdentityStatusSnapshot {
        require(confirmationPhrase == REMOTE_DELETE_CONFIRMATION_PHRASE) {
            "Remote account deletion requires exact confirmation phrase '$REMOTE_DELETE_CONFIRMATION_PHRASE'."
        }
        loadVaultIfUnavailable()
        val uid = vaultState.cdcUid
        require(uid.isNotBlank()) { "No active SPAR identity is connected." }
        val previousRecordId = vaultState.localIdentityRecordId
        val cfg = effectiveInteropConfig()

        // Not cancellable: once the server has deleted the account, the local credentials must go too.
        return withContext(NonCancellable) {
            val resp = httpClient.request(
                endpointKey = "delete_remote_account",
                method = "DELETE",
                baseUrl = cfg.appBaseUrl,
                relativePath = "users/$uid",
                authenticated = true,
            )
            if (!resp.isSuccess2xx) {
                throw IllegalStateException("Remote account deletion failed (HTTP ${resp.statusCode}).")
            }

            tokenManager.clear()
            sessionInvalidated = false
            offlineCachedSession = false
            val nowMs = localClockEpochMs()
            lock.withLock {
                wipeLocked()
            }
            if (previousRecordId.isNotBlank()) {
                archiveBridge?.updateIdentityStatus(
                    localIdentityId = previousRecordId,
                    status = IdentityArchiveStatus.REMOTE_DELETED_BY_USER,
                    lastActiveAtEpochMs = nowMs,
                    endedAtEpochMs = nowMs,
                )
            }
            emitSnapshot(lastError = null)
        }
    }

    private suspend fun recordSparIdProvisioned(auid: String, userSecret: String) {
        val nowMs = localClockEpochMs()
        lock.withLock {
            persistLocked(
                vaultState.copy(
                    auid = auid,
                    userSecret = userSecret,
                    lastActiveAtEpochMs = nowMs,
                )
            )
        }
    }

    private suspend fun touchActivityTimestamp() {
        val nowMs = localClockEpochMs()
        lock.withLock {
            persistLocked(vaultState.copy(lastActiveAtEpochMs = nowMs))
        }
    }

    private suspend fun syncActiveIdentityToArchive() {
        val v = vaultState
        if (v.localIdentityRecordId.isBlank() || v.cdcUid.isBlank()) return
        val nowMs = localClockEpochMs()
        archiveBridge?.upsertIdentityHistory(
            IdentityHistoryRecord(
                localIdentityId = v.localIdentityRecordId,
                label = v.identityLabel.ifBlank { "SPAR-Begleitkonto" },
                accountMode = v.accountMode,
                cdcFingerprint = Redactor.nonReversibleIdentityFingerprint(v.cdcUid),
                auidFingerprint = v.auid.takeIf { it.isNotBlank() }?.let { Redactor.nonReversibleIdentityFingerprint(it) },
                createdAtEpochMs = if (v.createdAtEpochMs > 0L) v.createdAtEpochMs else nowMs,
                lastActiveAtEpochMs = if (v.lastActiveAtEpochMs > 0L) v.lastActiveAtEpochMs else nowMs,
                endedAtEpochMs = null,
                status = IdentityArchiveStatus.ACTIVE,
            )
        )
    }

    private fun currentCdcSessionOrNull(): CdcSession? {
        val v = vaultState
        if (!v.hasActiveSessionTokens) return null
        return CdcSession(
            cdcUid = v.cdcUid,
            sessionToken = v.sessionToken,
            sessionSecret = v.sessionSecret,
            gmid = v.gmid,
            ucid = v.ucid,
            gmidRefreshTimeMs = v.gmidRefreshTimeMs,
            isAnonymous = v.isAnonymous,
            isVerified = v.isVerified,
        )
    }

    private suspend fun reauthenticateCommittedIdentity(): CdcSession = lock.withLock {
        val cur = vaultState
        if (!cur.hasCommittedCredentials) {
            throw CdcConfigurationException(
                "No stored anonymous credentials exist; automatic background registration is disabled."
            )
        }
        val renewed = cdcClient.loginExistingAnonymous(cur.username, cur.password)
        val nowMs = localClockEpochMs()
        val updated = cur.copy(
            accountMode = if (renewed.isAnonymous) AccountMode.ANONYMOUS else AccountMode.SIGNED_IN,
            cdcUid = renewed.cdcUid,
            sessionToken = renewed.sessionToken,
            sessionSecret = renewed.sessionSecret,
            isAnonymous = renewed.isAnonymous,
            isVerified = renewed.isVerified,
            gmid = cdcClient.gmid,
            ucid = cdcClient.ucid,
            gmidRefreshTimeMs = cdcClient.gmidRefreshTimeMs,
            lastActiveAtEpochMs = nowMs,
        )
        persistLocked(updated)
        renewed
    }

    /**
     * Saves the vault (atomic file replace inside the vault) off the caller's thread and then publishes
     * [next]. Must be called with [lock] held. Not cancellable: a vault write that has been decided
     * (staged credentials, a committed session, a wipe) is never dropped halfway.
     */
    private suspend fun persistLocked(next: StoredVaultPayload) {
        check(!vaultUnavailable) { "The vault was never read; saving now would overwrite the stored credentials." }
        withContext(NonCancellable + ioContext) {
            vault.save(next)
            vaultState = next
        }
    }

    private suspend fun wipeLocked() {
        withContext(NonCancellable + ioContext) {
            vaultState = vault.wipeIdentityPreservingInteropSettings()
        }
    }

    private fun emitSnapshot(lastError: String? = _status.value.lastErrorRedacted): IdentityStatusSnapshot {
        val snap = computeSnapshot(lastError)
        _interopConfig.value = effectiveInteropConfig()
        _status.value = snap
        return snap
    }

    private fun computeSnapshot(lastError: String?): IdentityStatusSnapshot {
        val v = vaultState
        val cfg = effectiveInteropConfig()
        val tok = tokenManager.currentState
        val hasValidJwt = tok != null && !tokenManager.isExpiredOrExpiring()

        val lifecycle = when {
            sessionInvalidated && v.hasActiveSessionTokens -> AuthLifecycleState.SESSION_EXPIRED_OR_INVALID
            v.hasActiveSessionTokens && v.hasSparIdProvisioned -> AuthLifecycleState.AUTHENTICATED_SPAR_ID_PROVISIONED
            v.hasActiveSessionTokens -> AuthLifecycleState.AUTHENTICATED_NO_SPAR_ID
            v.hasCommittedCredentials -> AuthLifecycleState.LOGGED_OUT_CREDENTIALS_STORED
            v.hasStagedTempCredentials -> AuthLifecycleState.ONBOARDING_RECOVERY_PENDING
            else -> AuthLifecycleState.UNCONNECTED_GUEST
        }

        return IdentityStatusSnapshot(
            lifecycleState = lifecycle,
            accountMode = if (v.hasActiveSessionTokens) v.accountMode else AccountMode.GUEST,
            localInstallId = v.localInstallId,
            activeIdentityRecordId = v.localIdentityRecordId.takeIf { it.isNotBlank() },
            identityLabel = v.identityLabel.takeIf { it.isNotBlank() },
            cdcFingerprint = v.cdcUid.takeIf { it.isNotBlank() }?.let { Redactor.nonReversibleIdentityFingerprint(it) },
            auidFingerprint = v.auid.takeIf { it.isNotBlank() }?.let { Redactor.nonReversibleIdentityFingerprint(it) },
            hasStoredCredentials = v.hasCommittedCredentials,
            hasStagedRecoveryCredentials = v.hasStagedTempCredentials,
            hasActiveCdcSession = v.hasActiveSessionTokens && !sessionInvalidated,
            hasValidJwt = hasValidJwt && !sessionInvalidated,
            jwtExpiresAtEpochSec = tok?.claims?.expEpochSec,
            hasSparIdProvisioned = v.hasSparIdProvisioned,
            hasTotpInteropConfigured = cfg.hasTotpCryptoConfigured,
            sparNetworkEnabled = cfg.sparNetworkEnabled,
            hasCdcInteropConfigured = cfg.hasCdcCredentialsConfigured,
            serverClockSkewMs = serverClock.currentSkewMillis,
            isServerClockSynced = serverClock.isSyncedWithServer,
            isOfflineCachedSession = offlineCachedSession && v.hasActiveSessionTokens,
            lastAuthenticatedAtEpochMs = v.lastActiveAtEpochMs.takeIf { it > 0L },
            lastErrorRedacted = lastError,
        )
    }

    companion object {
        const val REMOTE_DELETE_CONFIRMATION_PHRASE = "REMOTE-DELETE"
    }
}
