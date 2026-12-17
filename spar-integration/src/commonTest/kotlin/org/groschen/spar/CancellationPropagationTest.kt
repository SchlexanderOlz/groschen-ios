package org.groschen.spar

import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertIs
import kotlin.io.encoding.Base64
import org.groschen.spar.storage.deleteRecursivelyQuietly
import org.groschen.spar.storage.newTempDir
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.core.model.AuthLifecycleState
import org.groschen.core.model.IdentityArchiveStatus
import org.groschen.spar.auth.CdcException
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.auth.TokenRefreshException
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.diagnostics.ResearchDiagnosticRecorder
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.id.SparIdServiceClient
import org.groschen.spar.identity.IdentityArchiveBridge
import org.groschen.spar.identity.IdentityLifecycleManager
import org.groschen.spar.promotions.PromotionIntelligenceRepository
import org.groschen.spar.promotions.SparPromotionsService
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import org.groschen.spar.vault.StoredVaultPayload
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Cancelling a coroutine that is waiting for the network must end in cancellation: no [CdcException], no
 * "offline" or "session invalid" state, no diagnostics entry that claims a network error, no half-done
 * logout, and every lock free afterwards.
 */
class CancellationPropagationTest {

    private val secret = Base64.encode("unit-test-cdc-session-secret-32b".encodeToByteArray())
    private val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
    private val clock = ServerTimeClock({ 1_750_000_000_000L })
    private lateinit var dir: Path

    @BeforeTest
    fun setUp() {
        dir = newTempDir()
    }

    @AfterTest
    fun tearDown() {
        deleteRecursivelyQuietly(dir)
    }

    private fun jwt(): String {
        val enc = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val payload = enc.encode(
            buildJsonObject {
                put("UID", "cdc-1")
                put("exp", 1_900_000_000L)
            }.toString().encodeToByteArray()
        )
        return "${enc.encode("""{"alg":"RS256"}""".encodeToByteArray())}.$payload.SIG"
    }

    /**
     * Scriptable CDC + SPAR backend. APIs in [hang] never answer, APIs in [slow] answer once [answer] completes;
     * the first one to be reached completes [reached].
     */
    private inner class Backend {
        val hang = mutableSetOf<String>()
        val slow = mutableSetOf<String>()
        val answer = CompletableDeferred<Unit>()
        var reached = CompletableDeferred<String>()
        val cdcCalls = mutableListOf<String>()
        val sparCalls = AtomicCounter()
        var sparStatus = 200
        val diagnostics = ResearchDiagnosticRecorder()

        suspend fun cdc(url: String): RawHttpResponse {
            val api = url.substringAfterLast('/')
            cdcCalls += api
            if (api in hang) {
                reached.complete(api)
                awaitCancellation()
            }
            if (api in slow) {
                reached.complete(api)
                answer.await()
            }
            return when (api) {
                "socialize.getIDs" -> RawHttpResponse(200, emptyMap(), """{"errorCode":0,"gcid":"g","ucid":"u","refreshTime":1999999999000}""")
                "accounts.initRegistration" -> RawHttpResponse(200, emptyMap(), """{"errorCode":0,"regToken":"rt"}""")
                "accounts.register", "accounts.login" -> RawHttpResponse(
                    200,
                    emptyMap(),
                    """{"errorCode":0,"UID":"cdc-1","isVerified":false,"sessionInfo":{"sessionToken":"st-new","sessionSecret":"$secret"}}""",
                )
                "accounts.getJWT" -> RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${jwt()}"}""")
                "accounts.logout" -> RawHttpResponse(200, emptyMap(), """{"errorCode":0}""")
                else -> RawHttpResponse(404, emptyMap(), "{}")
            }
        }

        val cdcClient = SapCdcClient({ cfg }, clock, diagnostics, transport = { url, _, _ -> cdc(url) })
    }

    private suspend fun Backend.awaitReached() = withTimeout(5.seconds) { reached.await() }

    /** Starts [block], waits until the backend is hanging, cancels, lets slow calls answer and returns what the block threw. */
    private suspend fun TestScope.cancelWhileHanging(
        backend: Backend,
        beforeCancel: () -> Unit = {},
        block: suspend () -> Unit,
    ): Throwable? {
        var thrown: Throwable? = null
        val job: Job = launch {
            try {
                block()
            } catch (t: Throwable) {
                thrown = t
                throw t
            }
        }
        backend.awaitReached()
        beforeCancel()
        job.cancel()
        backend.answer.complete(Unit)
        job.join()
        return thrown
    }

    private fun assertCancellationOnly(thrown: Throwable?) {
        assertIs<CancellationException>(thrown)
        assertFalse(thrown is CdcException)
        assertFalse(thrown is TokenRefreshException)
    }

    private val session = CdcSession("cdc-1", "tok", secret)

    private val activeVault = StoredVaultPayload(
        localIdentityRecordId = "rec-1",
        username = "user-1",
        password = "pass-1",
        cdcUid = "cdc-1",
        sessionToken = "st-old",
        sessionSecret = secret,
        auid = "9A8B7C",
        userSecret = "iv]cipher",
    )

    private val cipher = RawKeyAesGcmCipherProvider()

    private fun vault() = EncryptedFileCredentialVault(Path(dir, "vault.enc"), cipher)

    private class RecordingBridge : IdentityArchiveBridge {
        val statusUpdates = mutableListOf<IdentityArchiveStatus>()
        override suspend fun upsertIdentityHistory(record: org.groschen.core.model.IdentityHistoryRecord) = Unit
        override suspend fun updateIdentityStatus(
            localIdentityId: String,
            status: IdentityArchiveStatus,
            lastActiveAtEpochMs: Long,
            endedAtEpochMs: Long?,
        ) {
            statusUpdates += status
        }
    }

    private fun manager(backend: Backend, payload: StoredVaultPayload, bridge: IdentityArchiveBridge? = null): IdentityLifecycleManager {
        val v = vault()
        v.save(payload)
        return IdentityLifecycleManager(v, cfg, clock, backend.cdcClient, bridge, { 1_750_000_000_000L })
    }

    private fun idClient(backend: Backend, mgr: IdentityLifecycleManager) = SparIdServiceClient(
        AuthenticatedSparHttpClient(
            { cfg },
            mgr.tokenManager,
            clock,
            backend.diagnostics,
            transport = { _, _, _, _ ->
                backend.sparCalls.incrementAndGet()
                RawHttpResponse(200, emptyMap(), """{"auid":"9A8B7C","userSecret":"iv]cipher"}""")
            },
        )
    ) { cfg }

    // --- SapCdcClient / AuthenticatedSparHttpClient -------------------------------------------------------

    @Test
    fun `cancelling a CDC request ends in cancellation without CdcException or diagnostics entry`() = runTest(timeout = 30.seconds) {
        val backend = Backend().apply { hang += "accounts.getJWT" }

        val thrown = cancelWhileHanging(backend) { backend.cdcClient.getJwt(session) }

        assertCancellationOnly(thrown)
        assertTrue(backend.diagnostics.entries.value.isEmpty())
    }

    @Test
    fun `cancelling an SPAR request ends in cancellation without a network-error diagnostics entry`() = runTest(timeout = 30.seconds) {
        val backend = Backend()
        val reached = CompletableDeferred<String>()
        backend.reached = reached
        val tokens = SparTokenManager(backend.cdcClient, clock, { session })
        val http = AuthenticatedSparHttpClient(
            { cfg },
            tokens,
            clock,
            backend.diagnostics,
            transport = { _, _, _, _ ->
                reached.complete("spar")
                awaitCancellation()
            },
        )

        val thrown = cancelWhileHanging(backend) {
            http.request("test", "GET", cfg.appBaseUrl, "users/cdc-1/jokers")
        }

        assertCancellationOnly(thrown)
        assertTrue(backend.diagnostics.entries.value.filter { it.endpointKey == "test" }.isEmpty())
    }

    @Test
    fun `cancelling the token refresh behind a 401 does not turn the 401 into a result`() = runTest(timeout = 30.seconds) {
        val backend = Backend()
        val tokens = SparTokenManager(backend.cdcClient, clock, { session })
        tokens.getValidToken() // cached; the refresh after the 401 is the one that hangs
        backend.hang += "accounts.getJWT"
        val http = AuthenticatedSparHttpClient(
            { cfg },
            tokens,
            clock,
            backend.diagnostics,
            transport = { _, _, _, _ ->
                backend.sparCalls.incrementAndGet()
                RawHttpResponse(401, emptyMap(), "{}")
            },
        )

        val thrown = cancelWhileHanging(backend) {
            http.request("test", "GET", cfg.appBaseUrl, "users/cdc-1/jokers")
        }

        assertCancellationOnly(thrown)
        assertEquals(1, backend.sparCalls.get())
        assertTrue(backend.diagnostics.entries.value.filter { it.endpointKey == "test" }.isEmpty())
    }

    // --- SparTokenManager ---------------------------------------------------------------------------------

    @Test
    fun `cancelling a re-authentication ends in cancellation and frees the token lock`() = runTest(timeout = 30.seconds) {
        val backend = Backend()
        val reauth = CompletableDeferred<Unit>()
        var hang = true
        val tokens = SparTokenManager(
            backend.cdcClient,
            clock,
            sessionProvider = { null },
            reauthenticateExistingCallback = {
                if (hang) {
                    reauth.complete(Unit)
                    awaitCancellation()
                }
                session
            },
        )
        backend.reached = CompletableDeferred<String>().also { r -> reauth.invokeOnCompletion { r.complete("reauth") } }

        val thrown = cancelWhileHanging(backend) { tokens.getValidToken() }
        assertCancellationOnly(thrown)

        hang = false
        assertTrue(withTimeout(5.seconds) { tokens.getValidToken() }.isNotEmpty())
    }

    @Test
    fun `cancelling the re-login after an invalidated session ends in cancellation`() = runTest(timeout = 30.seconds) {
        val reauth = CompletableDeferred<Unit>()
        val cdc = SapCdcClient(
            { cfg },
            clock,
            transport = { _, _, _ -> RawHttpResponse(200, emptyMap(), """{"errorCode":404000,"errorMessage":"invalid"}""") },
        )
        val tokens = SparTokenManager(
            cdc,
            clock,
            sessionProvider = { session },
            reauthenticateExistingCallback = {
                reauth.complete(Unit)
                awaitCancellation()
            },
        )
        val backend = Backend().apply { reached = CompletableDeferred<String>().also { r -> reauth.invokeOnCompletion { r.complete("reauth") } } }

        val thrown = cancelWhileHanging(backend) { tokens.getValidToken() }

        assertCancellationOnly(thrown)
    }

    // --- IdentityLifecycleManager -------------------------------------------------------------------------

    @Test
    fun `cancelling the session resume neither marks the session offline nor invalid and frees both locks`() = runTest(timeout = 30.seconds) {
        val backend = Backend().apply { hang += "accounts.getJWT" }
        val mgr = manager(backend, activeVault)

        val thrown = cancelWhileHanging(backend) { mgr.resumeExistingSessionIfAuthorized(idClient(backend, mgr)) }

        assertCancellationOnly(thrown)
        val status = mgr.status.value
        assertFalse(status.isOfflineCachedSession)
        assertNotEquals(AuthLifecycleState.SESSION_EXPIRED_OR_INVALID, status.lifecycleState)
        assertNull(status.lastErrorRedacted)

        backend.hang.clear()
        withTimeout(5.seconds) {
            mgr.updateInteropSettings(sparNetworkEnabled = true) // identity lock is free
            mgr.tokenManager.getValidToken() // token lock is free
        }
    }

    @Test
    fun `cancelling the remote part of a logout leaves the local session untouched`() = runTest(timeout = 30.seconds) {
        val backend = Backend().apply { hang += "accounts.logout" }
        val bridge = RecordingBridge()
        val mgr = manager(backend, activeVault, bridge)

        val thrown = cancelWhileHanging(backend) { mgr.logoutActiveSessionExplicitly() }

        assertCancellationOnly(thrown)
        assertEquals("cdc-1", mgr.currentCdcUidOrNull())
        assertTrue(bridge.statusUpdates.isEmpty())
    }

    @Test
    fun `cancelling the remote part of a local reset keeps the credentials`() = runTest(timeout = 30.seconds) {
        val backend = Backend().apply { hang += "accounts.logout" }
        val bridge = RecordingBridge()
        val mgr = manager(backend, activeVault, bridge)

        val thrown = cancelWhileHanging(backend) { mgr.resetLocalIdentityExplicitly(confirmed = true) }

        assertCancellationOnly(thrown)
        assertTrue(mgr.status.value.hasStoredCredentials)
        assertTrue(bridge.statusUpdates.isEmpty())
    }

    @Test
    fun `onboarding stages the credentials before the network call and saves the account even when cancelled`() = runTest(timeout = 30.seconds) {
        val backend = Backend().apply { slow += "accounts.register" }
        val mgr = manager(backend, StoredVaultPayload())
        var onDiskWhileRegistering = StoredVaultPayload()

        val thrown = cancelWhileHanging(backend, beforeCancel = { onDiskWhileRegistering = vault().load() }) {
            mgr.onboardNewAnonymousIdentityExplicitly(idClient(backend, mgr), termsAccepted = true, customLabel = "T")
        }

        assertCancellationOnly(thrown)
        // Staged on disk before accounts.register was called, so even a killed process could recover.
        assertTrue(onDiskWhileRegistering.hasStagedTempCredentials)
        assertFalse(onDiskWhileRegistering.hasCommittedCredentials)
        // The server created the account, so its credentials must not get lost.
        val reloaded = vault().load()
        assertEquals(onDiskWhileRegistering.tempUsername, reloaded.username)
        assertEquals(onDiskWhileRegistering.tempPassword, reloaded.password)
        assertEquals("cdc-1", reloaded.cdcUid)
        assertFalse(reloaded.hasStagedTempCredentials)
    }

    @Test
    fun `remote account deletion also wipes the local credentials when cancelled`() = runTest(timeout = 30.seconds) {
        val backend = Backend()
        val bridge = RecordingBridge()
        val mgr = manager(backend, activeVault, bridge)
        val http = AuthenticatedSparHttpClient(
            { cfg },
            mgr.tokenManager,
            clock,
            backend.diagnostics,
            transport = { method, _, _, _ ->
                backend.reached.complete(method)
                backend.answer.await()
                RawHttpResponse(204, emptyMap(), "")
            },
        )

        cancelWhileHanging(backend) {
            mgr.deleteRemoteAccountExplicitly(http, IdentityLifecycleManager.REMOTE_DELETE_CONFIRMATION_PHRASE)
        }

        assertFalse(vault().load().hasCommittedCredentials)
        assertNull(mgr.currentCdcUidOrNull())
        assertEquals(listOf(IdentityArchiveStatus.REMOTE_DELETED_BY_USER), bridge.statusUpdates.toList())
    }

    // --- PromotionIntelligenceRepository ------------------------------------------------------------------

    @Test
    fun `cancelling a promotions refresh stops at the request in flight`() = runTest(timeout = 30.seconds) {
        val backend = Backend()
        val requests = AtomicCounter()
        val reached = CompletableDeferred<String>()
        backend.reached = reached
        val tokens = SparTokenManager(backend.cdcClient, clock, { session })
        val http = AuthenticatedSparHttpClient(
            { cfg },
            tokens,
            clock,
            backend.diagnostics,
            transport = { _, _, _, _ ->
                requests.incrementAndGet()
                reached.complete("spar")
                awaitCancellation()
            },
        )
        val repo = PromotionIntelligenceRepository(
            Path(dir, "promos.json"),
            SparPromotionsService(http, { cfg }, clock),
            clock,
        )

        val thrown = cancelWhileHanging(backend) { repo.refreshAllForIdentity("cdc-1", "FP") }

        assertCancellationOnly(thrown)
        // runCatching around the first call would have swallowed the cancellation and started the next requests.
        assertEquals(1, requests.get())
        assertNull(repo.state.value.lastRefreshedAtEpochMs)
        assertFalse(SystemFileSystem.exists(Path(dir, "promos.json")))
    }
}
