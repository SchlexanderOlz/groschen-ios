package org.groschen.spar.notifications

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.groschen.core.model.JokerBenefit
import org.groschen.core.model.ViennaTime
import org.groschen.core.model.VoucherBenefit
import org.groschen.spar.promotions.PromotionArchiveState
import kotlin.time.Instant

class ExpiryReminderPlannerTest {
    private val hour = 3_600_000L
    private val now = Instant.parse("2026-12-10T12:00:00Z").toEpochMilliseconds()

    private fun iso(epochMs: Long) = Instant.fromEpochMilliseconds(epochMs).toString()

    private fun joker(id: String, validToMs: Long?, redeemed: Boolean = false, transferType: Int? = 1) = JokerBenefit(
        id = id,
        promotionType = "joker4",
        validFromIso = "2026-12-01T00:00:00Z",
        validToIso = validToMs?.let(::iso) ?: "",
        isScratched = false,
        redeemed = redeemed,
        transferType = transferType,
    )

    private fun voucher(id: String, validToMs: Long, preview: Boolean = false) = VoucherBenefit(
        id = id,
        title = "Gutschein $id",
        validFromIso = "2026-12-01T00:00:00Z",
        validToIso = iso(validToMs),
        isPreview = preview,
    )

    private fun plan(state: PromotionArchiveState, reminded: Set<String> = emptySet(), at: Long = now) =
        ExpiryReminderPlanner.plan(state, at, reminded)

    @Test
    fun `a benefit outside the window is reminded exactly 36 hours before it ends`() {
        val validTo = now + 100 * hour
        val planned = plan(PromotionArchiveState(activeJokers = listOf(joker("j1", validTo)))).single()

        assertEquals("groschen.expiry.joker.j1", planned.identifier)
        assertEquals(validTo - 36 * hour, planned.fireAtEpochMs)
        assertEquals(validTo, planned.validToEpochMs)
        assertEquals(false, planned.immediate)
        assertEquals(ReminderKind.JOKER, planned.kind)
    }

    @Test
    fun `spring DST change in between moves nothing because 36 hours is an absolute duration`() {
        // Vienna switches to summer time on 2027-03-28 at 01:00 UTC.
        val validTo = Instant.parse("2027-03-28T05:00:00Z").toEpochMilliseconds() // 07:00 CEST
        val planned = plan(PromotionArchiveState(activeJokers = listOf(joker("j1", validTo)))).single()

        assertEquals(validTo - 36 * hour, planned.fireAtEpochMs)
        assertEquals("26.03.2027 18:00", ViennaTime.formatViennaDateTime(planned.fireAtEpochMs))
    }

    @Test
    fun `autumn DST change in between moves nothing`() {
        // Vienna switches back on 2027-10-31 at 01:00 UTC.
        val validTo = Instant.parse("2027-10-31T05:00:00Z").toEpochMilliseconds() // 06:00 CET
        val planned = plan(
            PromotionArchiveState(activeVouchers = listOf(voucher("v1", validTo))),
            at = Instant.parse("2027-10-01T00:00:00Z").toEpochMilliseconds(),
        ).single()

        assertEquals(validTo - 36 * hour, planned.fireAtEpochMs)
        assertEquals("29.10.2027 19:00", ViennaTime.formatViennaDateTime(planned.fireAtEpochMs))
    }

    @Test
    fun `a benefit inside the window gets one reminder shortly after the refresh`() {
        val planned = plan(PromotionArchiveState(activeJokers = listOf(joker("j1", now + 10 * hour)))).single()

        assertEquals(true, planned.immediate)
        assertEquals(now + ExpiryReminderPlanner.IMMEDIATE_DELAY_MS, planned.fireAtEpochMs)
    }

    @Test
    fun `a benefit inside the window that was reminded already gets none`() {
        val state = PromotionArchiveState(
            activeJokers = listOf(joker("j1", now + 10 * hour)),
            activeVouchers = listOf(voucher("v1", now + 20 * hour)),
        )

        val planned = plan(state, reminded = setOf("groschen.expiry.joker.j1"))

        assertEquals(listOf("groschen.expiry.voucher.v1"), planned.map { it.identifier })
    }

    @Test
    fun `the reminded set does not touch a benefit that is still outside the window`() {
        val state = PromotionArchiveState(activeJokers = listOf(joker("j1", now + 100 * hour)))

        assertEquals(1, plan(state, reminded = setOf("groschen.expiry.joker.j1")).size)
    }

    @Test
    fun `window edges are exactly 36 hours and the end of validity`() {
        val atEdge = plan(PromotionArchiveState(activeJokers = listOf(joker("edge", now + 36 * hour)))).single()
        assertEquals(true, atEdge.immediate)

        val justOutside = plan(PromotionArchiveState(activeJokers = listOf(joker("out", now + 36 * hour + 1)))).single()
        assertEquals(false, justOutside.immediate)
        assertEquals(now + 1, justOutside.fireAtEpochMs)
    }

    @Test
    fun `expired benefits get none`() {
        val state = PromotionArchiveState(
            activeJokers = listOf(joker("past", now - hour), joker("now", now)),
            activeVouchers = listOf(voucher("vpast", now - 1)),
        )
        assertTrue(plan(state).isEmpty())
    }

    @Test
    fun `redeemed transferred and preview benefits and the historical lists get none`() {
        val state = PromotionArchiveState(
            activeJokers = listOf(
                joker("redeemed", now + 50 * hour, redeemed = true),
                joker("given-away", now + 50 * hour, transferType = 2),
            ),
            activeVouchers = listOf(voucher("preview", now + 50 * hour, preview = true)),
            historicalJokers = listOf(joker("old", now + 50 * hour)),
            historicalVouchers = listOf(voucher("oldv", now + 50 * hour)),
        )
        assertTrue(plan(state).isEmpty())
    }

    @Test
    fun `a benefit without a usable end date gets none`() {
        val state = PromotionArchiveState(
            activeJokers = listOf(joker("none", null), joker("garbage", null).copy(validToIso = "bald")),
            activeVouchers = listOf(voucher("v", now + 50 * hour).copy(validToIso = "  ")),
        )
        assertTrue(plan(state).isEmpty())
    }

    @Test
    fun `duplicates make one reminder but the same id as Joker and as voucher makes two`() {
        val state = PromotionArchiveState(
            activeJokers = listOf(joker("x", now + 50 * hour), joker("x", now + 60 * hour)),
            activeVouchers = listOf(voucher("x", now + 70 * hour), voucher("x", now + 80 * hour)),
        )
        val planned = plan(state)

        assertEquals(listOf("groschen.expiry.joker.x", "groschen.expiry.voucher.x"), planned.map { it.identifier })
        assertEquals(now + 50 * hour - 36 * hour, planned.first().fireAtEpochMs)
    }

    @Test
    fun `at most 64 are planned and the soonest ones win`() {
        val jokers = (0 until 70).map { joker("j$it", now + (100 + it) * hour) }
        val planned = plan(PromotionArchiveState(activeJokers = jokers.reversed()))

        assertEquals(ExpiryReminderPlanner.MAX_PENDING, planned.size)
        assertEquals((0 until 64).map { "groschen.expiry.joker.j$it" }, planned.map { it.identifier })
    }

    @Test
    fun `reminders inside the window come before calendar ones when the limit cuts`() {
        val jokers = (0 until 64).map { joker("far$it", now + (100 + it) * hour) } + joker("near", now + 5 * hour)
        val planned = plan(PromotionArchiveState(activeJokers = jokers))

        assertEquals(64, planned.size)
        assertEquals("groschen.expiry.joker.near", planned.first().identifier)
        assertEquals("groschen.expiry.joker.far62", planned.last().identifier)
    }

    @Test
    fun `an empty archive plans nothing`() {
        assertTrue(plan(PromotionArchiveState()).isEmpty())
    }

    @Test
    fun `texts are the German ones of the Android notification`() {
        val state = PromotionArchiveState(
            activeJokers = listOf(joker("j", now + 100 * hour)),
            activeVouchers = listOf(voucher("v", now + 100 * hour)),
        )
        val planned = plan(state).associateBy { it.kind }

        assertEquals("Groschen \u2014 Vorteile laufen bald ab", planned.getValue(ReminderKind.JOKER).title)
        assertEquals("1 aktive SPAR-Joker laufen innerhalb von 36 Std. ab", planned.getValue(ReminderKind.JOKER).body)
        assertEquals("1 Gutscheine laufen innerhalb von 36 Std. ab", planned.getValue(ReminderKind.VOUCHER).body)
    }

    @Test
    fun `the sentences are the ones expiringSoonSummary writes for one benefit`() {
        val state = PromotionArchiveState(
            activeJokers = listOf(joker("j", now + 10 * hour)),
            activeVouchers = listOf(voucher("v", now + 10 * hour)),
        )
        val android = state.expiringSoonSummary(now, withinHours = 36L)
        val planned = plan(state).map { it.body }

        assertEquals(android.sorted(), planned.sorted())
    }
}
