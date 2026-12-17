package org.groschen.spar.identity

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds
import kotlinx.io.files.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.assertThrowsSuspending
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
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * `synchronized` was reentrant, [kotlinx.coroutines.sync.Mutex] is not. The only nesting is
 * token-manager lock -> identity lock (re-login); these tests fail by timeout when that nesting
 * deadlocks, and by assertion when a refresh is not shared or a lock is not released.
 */
class IdentityLockOrderTest {

    private val secret = Base64.getEncoder()
        .encodeToString("unit-test-cdc-session-secret-32b".toByteArray(StandardCharsets.UTF_8))
    private val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
    private val clock = ServerTimeClock({ 1_750_000_000_000L })
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("groschen-lock-order").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun jwt(): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val payload = enc.encodeToString(
            buildJsonObject {
                put("UID", "cdc-1")
                put("exp", 1_900_000_000L)
            }.toString().toByteArray()
        )
        return "${enc.encodeToString("""{"alg":"RS256"}""".toByteArray())}.$payload.SIG"
    }

    private val loginResponse = """{"errorCode":0,"UID":"cdc-1","isVerified":false,
        "sessionInfo":{"sessionToken":"st-new","sessionSecret":"$secret"}}""".trimIndent()

    private class Counters {
        val logins = AtomicInteger()
        val jwts = AtomicInteger()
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
        val vault = EncryptedFileCredentialVault(Path(File(dir, "vault.enc").path), RawKeyAesGcmCipherProvider())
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

        assertThat(token).isNotEmpty()
        assertThat(counters.logins.get()).isEqualTo(1)
        assertThat(mgr.activeLocalIdentityIdOrNull()).isEqualTo("rec-1")
        assertThat(mgr.currentCdcUidOrNull()).isEqualTo("cdc-1") // the re-login was persisted
    }

    @Test
    fun `an invalidated session logs in again under the token lock and retries the JWT`() = runTest(timeout = 30.seconds) {
        val counters = Counters()
        val withSession = loggedOutWithCredentials.copy(sessionToken = "st-old", sessionSecret = secret)
        val mgr = manager(withSession, counters, jwtErrors = listOf("""{"errorCode":404000,"errorMessage":"invalid"}"""))

        val token = withTimeout(5.seconds) { mgr.tokenManager.getValidToken() }

        assertThat(token).isNotEmpty()
        assertThat(counters.logins.get()).isEqualTo(1)
        assertThat(counters.jwts.get()).isEqualTo(2)
    }

    @Test
    fun `ten parallel callers with an expired token cause exactly one JWT request`() = runTest(timeout = 30.seconds) {
        val jwtRequests = AtomicInteger()
        val cdc = SapCdcClient(
            { cfg },
            clock,
            transport = { url, _, _ ->
                if (url.endsWith("/accounts.getJWT")) {
                    jwtRequests.incrementAndGet()
                    Thread.sleep(150) // wide window for the other callers to pile up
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

        assertThat(results.toSet()).hasSize(1)
        assertThat(jwtRequests.get()).isEqualTo(1)
    }

    @Test
    fun `the token lock is released after a failed refresh`() = runTest(timeout = 30.seconds) {
        val counters = Counters()
        val withSession = loggedOutWithCredentials.copy(sessionToken = "st-old", sessionSecret = secret)
        val mgr = manager(withSession, counters, jwtErrors = listOf("""{"errorCode":403043,"errorMessage":"rejected"}"""))

        assertThrowsSuspending<TokenRefreshException> { withTimeout(5.seconds) { mgr.tokenManager.getValidToken() } }

        // Second attempt must not hang behind the failed one.
        val token = withTimeout(5.seconds) { mgr.tokenManager.getValidToken() }
        assertThat(token).isNotEmpty()
    }
}
