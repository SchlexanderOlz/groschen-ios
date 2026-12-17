package org.groschen.spar.identity

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.io.encoding.Base64
import org.groschen.spar.AtomicCounter
import org.groschen.spar.storage.deleteRecursivelyQuietly
import org.groschen.spar.storage.newTempDir
import kotlin.time.Duration.Companion.seconds
import kotlinx.io.files.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.FormPostTransport
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.auth.TokenRefreshException
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.vault.EncryptedFileCredentialVault
import org.groschen.spar.vault.RawKeyAesGcmCipherProvider
import org.groschen.spar.vault.StoredVaultPayload
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * `synchronized` was reentrant, [kotlinx.coroutines.sync.Mutex] is not. The only nesting is
 * token-manager lock -> identity lock (re-login); these tests fail by timeout when that nesting
 * deadlocks, and by assertion when a refresh is not shared or a lock is not released.
 */
class IdentityLockOrderTest {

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

    private val loginResponse = """{"errorCode":0,"UID":"cdc-1","isVerified":false,
        "sessionInfo":{"sessionToken":"st-new","sessionSecret":"$secret"}}""".trimIndent()

    private class Counters {
        val logins = AtomicCounter()
        val jwts = AtomicCounter()
    }

    /** [jwtErrors] lists the CDC responses served for the first getJWT calls before it succeeds. */
    private fun cdcTransport(counters: Counters, jwtErrors: List<String> = emptyList()) =
        FormPostTransport { url, _, _ ->
            when {
                url.endsWith("/socialize.getIDs") ->
                    RawHttpResponse(200, emptyMap(), """{"errorCode":0,"gcid":"g","ucid":"u","refreshTime":1999999999000}""")
                url.endsWith("/accounts.login") -> {
                    counters.logins.incrementAndGet()
                    RawHttpResponse(200, emptyMap(), loginResponse)
                }
                url.endsWith("/accounts.getJWT") -> {
                    val n = counters.jwts.incrementAndGet()
                    if (n <= jwtErrors.size) {
                        RawHttpResponse(200, emptyMap(), jwtErrors[n - 1])
                    } else {
                        RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${jwt()}"}""")
                    }
                }
                else -> RawHttpResponse(404, emptyMap(), "{}")
            }
        }

    private fun manager(payload: StoredVaultPayload, counters: Counters, jwtErrors: List<String> = emptyList()): IdentityLifecycleManager {
        val vault = EncryptedFileCredentialVault(Path(dir, "vault.enc"), RawKeyAesGcmCipherProvider())
        vault.save(payload)
        val cdc = SapCdcClient({ cfg }, clock, transport = cdcTransport(counters, jwtErrors))
        return IdentityLifecycleManager(vault, cfg, clock, cdc, null, { 1_750_000_000_000L })
    }

    private val loggedOutWithCredentials = StoredVaultPayload(
        localIdentityRecordId = "rec-1",
        username = "user-1",
        password = "pass-1",
        cdcUid = "cdc-1",
    )

    @Test
    fun `a missing session logs in again under the token lock and returns a token`() = runTest(timeout = 30.seconds) {
        val counters = Counters()
        val mgr = manager(loggedOutWithCredentials, counters)

        val token = withTimeout(5.seconds) { mgr.tokenManager.getValidToken() }

        assertTrue(token.isNotEmpty())
        assertEquals(1, counters.logins.get())
        assertEquals("rec-1", mgr.activeLocalIdentityIdOrNull())
        assertEquals("cdc-1", mgr.currentCdcUidOrNull()) // the re-login was persisted
    }

    @Test
    fun `an invalidated session logs in again under the token lock and retries the JWT`() = runTest(timeout = 30.seconds) {
        val counters = Counters()
        val withSession = loggedOutWithCredentials.copy(sessionToken = "st-old", sessionSecret = secret)
        val mgr = manager(withSession, counters, jwtErrors = listOf("""{"errorCode":404000,"errorMessage":"invalid"}"""))

        val token = withTimeout(5.seconds) { mgr.tokenManager.getValidToken() }

        assertTrue(token.isNotEmpty())
        assertEquals(1, counters.logins.get())
        assertEquals(2, counters.jwts.get())
    }

    @Test
    fun `ten parallel callers with an expired token cause exactly one JWT request`() = runTest(timeout = 30.seconds) {
        val jwtRequests = AtomicCounter()
        val cdc = SapCdcClient(
            { cfg },
            clock,
            transport = { url, _, _ ->
                if (url.endsWith("/accounts.getJWT")) {
                    jwtRequests.incrementAndGet()
                    delay(150) // wide window (real time: this runs on Dispatchers.Default) for the other callers to pile up
                    RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${jwt()}"}""")
                } else {
                    RawHttpResponse(404, emptyMap(), "{}")
                }
            },
        )
        val tokens = SparTokenManager(cdc, clock, { CdcSession("cdc-1", "tok", secret) })

        val results = withContext(Dispatchers.Default) {
            (1..10).map { async { tokens.getValidToken() } }.awaitAll()
        }

        assertEquals(1, results.toSet().size)
        assertEquals(1, jwtRequests.get())
    }

    @Test
    fun `the token lock is released after a failed refresh`() = runTest(timeout = 30.seconds) {
        val counters = Counters()
        val withSession = loggedOutWithCredentials.copy(sessionToken = "st-old", sessionSecret = secret)
        val mgr = manager(withSession, counters, jwtErrors = listOf("""{"errorCode":403043,"errorMessage":"rejected"}"""))

        assertFailsWith<TokenRefreshException> { withTimeout(5.seconds) { mgr.tokenManager.getValidToken() } }

        // Second attempt must not hang behind the failed one.
        val token = withTimeout(5.seconds) { mgr.tokenManager.getValidToken() }
        assertTrue(token.isNotEmpty())
    }
}
