package org.groschen.spar.notifications

import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.io.files.Path
import org.groschen.core.barcode.ServerTimeClock
import org.groschen.spar.auth.CdcSession
import org.groschen.spar.auth.RawHttpResponse
import org.groschen.spar.auth.SapCdcClient
import org.groschen.spar.auth.SparTokenManager
import org.groschen.spar.config.SparInteropConfig
import org.groschen.spar.http.AuthenticatedSparHttpClient
import org.groschen.spar.promotions.PromotionArchiveState
import org.groschen.spar.promotions.PromotionIntelligenceRepository
import org.groschen.spar.promotions.SparPromotionsService
import org.groschen.spar.storage.withTempDir

class RepositoryReminderTest {
    private class Recorder(private val failWith: Throwable? = null) : ExpiryReminderScheduler {
        val calls = mutableListOf<PromotionArchiveState>()
        override suspend fun reschedule(state: PromotionArchiveState) {
            calls += state
            failWith?.let { throw it }
        }
    }

    private fun jwt(uid: String): String {
        fun part(json: String) = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(json.encodeToByteArray())
        return part("""{"alg":"RS256","typ":"JWT"}""") + "." +
            part("""{"UID":"$uid","exp":1900000000,"iat":1700000000}""") + ".SIG"
    }

    private fun repository(file: Path, scheduler: ExpiryReminderScheduler): PromotionIntelligenceRepository {
        val clock = ServerTimeClock({ 1_796_905_365_000L })
        val cfg = SparInteropConfig(cdcApiKey = "K_A", cdcJwtApiKey = "K_B")
        val cdc = SapCdcClient(configProvider = { cfg }, serverClock = clock, transport = { _, _, _ ->
            RawHttpResponse(200, emptyMap(), """{"errorCode":0,"id_token":"${jwt("cdc-r")}"}""")
        })
        val tm = SparTokenManager(cdc, clock, { CdcSession("cdc-r", "tok", "c2VjcmV0") })
        val http = AuthenticatedSparHttpClient(
            configProvider = { cfg },
            tokenManager = tm,
            serverClock = clock,
            transport = { _, url, _, _ ->
                when {
                    url.endsWith("/jokers") -> RawHttpResponse(
                        200,
                        emptyMap(),
                        """{"jokers":[{"id":"j1","validTo":"2026-12-12T22:59:59Z","validFrom":"2026-12-06T23:00:00Z","promotionType":"joker4","isScratched":false,"redeemed":false,"transferType":1}]}""",
                    )
                    url.endsWith("/promotions/vouchers") -> RawHttpResponse(200, emptyMap(), """{"items":[]}""")
                    else -> RawHttpResponse(404, emptyMap(), "{}")
                }
            },
        )
        return PromotionIntelligenceRepository(
            file,
            SparPromotionsService(http, { cfg }, clock),
            clock,
            reminderScheduler = scheduler,
        )
    }

    @Test
    fun `a successful refresh hands the new archive to the scheduler once`() = runTest {
        withTempDir { dir ->
            val recorder = Recorder()
            val repo = repository(Path(dir, "promos.json"), recorder)

            val state = repo.refreshAllForIdentity("cdc-r", "ID-R")

            assertEquals(listOf(state), recorder.calls)
            assertEquals("j1", recorder.calls.single().activeJokers.single().id)
        }
    }

    @Test
    fun `clearing hands an empty archive to the scheduler`() = runTest {
        withTempDir { dir ->
            val recorder = Recorder()
            val repo = repository(Path(dir, "promos.json"), recorder)
            repo.refreshAllForIdentity("cdc-r", "ID-R")

            repo.clearPromotionCacheOnly()

            assertEquals(2, recorder.calls.size)
            assertEquals(PromotionArchiveState(), recorder.calls.last())
        }
    }

    @Test
    fun `a scheduler that fails does not fail the refresh or the clearing`() = runTest {
        withTempDir { dir ->
            val repo = repository(Path(dir, "promos.json"), Recorder(failWith = IllegalStateException("kein Recht")))

            val state = repo.refreshAllForIdentity("cdc-r", "ID-R")
            assertEquals(1, state.activeJokers.size)
            repo.clearPromotionCacheOnly()
            assertTrue(repo.state.value.activeJokers.isEmpty())
        }
    }

    @Test
    fun `cancellation inside the scheduler is not swallowed`() = runTest {
        withTempDir { dir ->
            val repo = repository(Path(dir, "promos.json"), Recorder(failWith = CancellationException("weg")))
            assertFailsWith<CancellationException> { repo.refreshAllForIdentity("cdc-r", "ID-R") }
        }
    }

    @Test
    fun `without a scheduler nothing happens`() = runTest {
        withTempDir { dir ->
            val clockRepo = repository(Path(dir, "promos.json"), ExpiryReminderScheduler.None)
            assertEquals(1, clockRepo.refreshAllForIdentity("cdc-r", "ID-R").activeJokers.size)
        }
    }
}
