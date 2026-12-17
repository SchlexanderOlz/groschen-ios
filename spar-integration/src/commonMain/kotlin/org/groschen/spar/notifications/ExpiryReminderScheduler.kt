package org.groschen.spar.notifications

import org.groschen.core.model.ViennaTime
import org.groschen.spar.promotions.PromotionArchiveState

/**
 * Keeps the platform's local expiry reminders in step with the promotions archive. Called after every
 * successful promotions refresh and after the archive was cleared.
 *
 * Android keeps its periodic WorkManager worker and does nothing here. iOS schedules one local notification
 * per benefit. Asking for notification permission is the UI's job; without permission nothing breaks.
 */
interface ExpiryReminderScheduler {
    suspend fun reschedule(state: PromotionArchiveState)

    /** Does nothing. */
    object None : ExpiryReminderScheduler {
        override suspend fun reschedule(state: PromotionArchiveState) = Unit
    }
}

enum class ReminderKind(val idPart: String) { JOKER("joker"), VOUCHER("voucher") }

/** One local notification to schedule. [fireAtEpochMs] is an absolute instant. */
data class PlannedReminder(
    val identifier: String,
    val kind: ReminderKind,
    val benefitId: String,
    val validToEpochMs: Long,
    val fireAtEpochMs: Long,
    /** `true` when the benefit is already inside the reminder window: shown shortly after the refresh. */
    val immediate: Boolean,
    val title: String,
    val body: String,
)

/**
 * What to remind about and when. Pure: no clock, no platform.
 *
 * Rules: one reminder per unredeemed active Joker and per active non-preview voucher, at `validTo - 36 h`
 * (an absolute duration, so a DST change in between moves nothing). Benefits without a parsable end date or
 * already expired get none. Inside the window the reminder comes [IMMEDIATE_DELAY_MS] after [nowEpochMs], but
 * only when [alreadyRemindedIds] does not name it. Soonest first, at most [MAX_PENDING].
 */
object ExpiryReminderPlanner {
    const val IDENTIFIER_PREFIX = "groschen.expiry."
    const val WINDOW_HOURS = 36L
    const val MAX_PENDING = 64
    const val IMMEDIATE_DELAY_MS = 10_000L
    const val TITLE = "Groschen — Vorteile laufen bald ab"

    private const val WINDOW_MS = WINDOW_HOURS * 3_600_000L

    fun identifier(kind: ReminderKind, benefitId: String): String = "$IDENTIFIER_PREFIX${kind.idPart}.$benefitId"

    fun plan(
        state: PromotionArchiveState,
        nowEpochMs: Long,
        alreadyRemindedIds: Set<String> = emptySet(),
    ): List<PlannedReminder> {
        val candidates = buildList {
            state.activeJokers.filter { it.isActiveUnredeemed }.forEach { add(Triple(ReminderKind.JOKER, it.id, it.validToIso)) }
            state.activeVouchers.filter { !it.isPreview }.forEach { add(Triple(ReminderKind.VOUCHER, it.id, it.validToIso)) }
        }
        val seen = HashSet<String>()
        val planned = mutableListOf<PlannedReminder>()
        for ((kind, id, validToIso) in candidates) {
            val identifier = identifier(kind, id)
            if (!seen.add(identifier)) continue
            val validTo = ViennaTime.parseIsoToInstantOrNull(validToIso)?.toEpochMilliseconds() ?: continue
            if (validTo <= nowEpochMs) continue
            val fireAt = validTo - WINDOW_MS
            val inWindow = fireAt <= nowEpochMs
            if (inWindow && identifier in alreadyRemindedIds) continue
            planned += PlannedReminder(
                identifier = identifier,
                kind = kind,
                benefitId = id,
                validToEpochMs = validTo,
                fireAtEpochMs = if (inWindow) nowEpochMs + IMMEDIATE_DELAY_MS else fireAt,
                immediate = inWindow,
                title = TITLE,
                body = bodyFor(kind),
            )
        }
        return planned.sortedWith(compareBy({ it.fireAtEpochMs }, { it.identifier })).take(MAX_PENDING)
    }

    /** The sentences of the Android notification (see `PromotionArchiveState.expiringSoonSummary`), for one benefit. */
    private fun bodyFor(kind: ReminderKind): String = when (kind) {
        ReminderKind.JOKER -> "1 aktive SPAR-Joker laufen innerhalb von $WINDOW_HOURS Std. ab"
        ReminderKind.VOUCHER -> "1 Gutscheine laufen innerhalb von $WINDOW_HOURS Std. ab"
    }
}
