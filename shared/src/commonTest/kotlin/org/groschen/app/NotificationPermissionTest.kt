package org.groschen.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.groschen.core.model.JokerBenefit
import org.groschen.spar.notifications.ExpiryReminderScheduler
import org.groschen.spar.promotions.PromotionArchiveState

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationPermissionTest {

    private val now = 1_796_905_365_000L // 2026-12-10T12:09:25Z

    private class FakePermission(var authorization: NotificationAuthorization, val answer: Boolean = true) : NotificationPermission {
        var requests = 0
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun authorization(): NotificationAuthorization = authorization

        override suspend fun request(): Boolean {
            requests++
            gate?.await()
            if (answer) authorization = NotificationAuthorization.ALLOWED else authorization = NotificationAuthorization.DENIED
            return answer
        }
    }

    private class RecordingScheduler : ExpiryReminderScheduler {
        val states = mutableListOf<PromotionArchiveState>()
        override suspend fun reschedule(state: PromotionArchiveState) {
            states += state
        }
    }

    private fun joker(id: String, validToEpochMs: Long) = JokerBenefit(
        id = id,
        promotionType = "JOKER",
        validFromIso = Instant.fromEpochMilliseconds(validToEpochMs - 14 * 86_400_000L).toString(),
        validToIso = Instant.fromEpochMilliseconds(validToEpochMs).toString(),
        isScratched = true,
        redeemed = false,
    )

    private fun stateWith(vararg validTo: Long) = PromotionArchiveState(
        activeJokers = validTo.mapIndexed { i, v -> joker("j$i", v) },
    )

    @Test
    fun theDialogIsOnlyForAnUndecidedPermissionAndSomethingToRemindOf() {
        assertTrue(shouldAskForNotificationPermission(NotificationAuthorization.NOT_DETERMINED, somethingToRemindOf = true))
        assertFalse(shouldAskForNotificationPermission(NotificationAuthorization.NOT_DETERMINED, somethingToRemindOf = false))
        assertFalse(shouldAskForNotificationPermission(NotificationAuthorization.DENIED, somethingToRemindOf = true))
        assertFalse(shouldAskForNotificationPermission(NotificationAuthorization.ALLOWED, somethingToRemindOf = true))
    }

    @Test
    fun theFirstRefreshWithSomethingToRemindOfAsksAndSchedulesAfterTheAnswer() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val permission = FakePermission(NotificationAuthorization.NOT_DETERMINED)
        val delegate = RecordingScheduler()
        val scheduler = PermissionRequestingReminderScheduler(delegate, permission, TestScope(dispatcher), { now })
        val state = stateWith(now + 20 * 3_600_000L)

        scheduler.reschedule(state)
        advanceUntilIdle()

        assertEquals(1, permission.requests)
        assertEquals(listOf(state), delegate.states)
    }

    @Test
    fun theRefreshDoesNotWaitForTheAnswerOfTheUser() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val permission = FakePermission(NotificationAuthorization.NOT_DETERMINED).also { it.gate = CompletableDeferred() }
        val delegate = RecordingScheduler()
        val scope = TestScope(dispatcher)
        val scheduler = PermissionRequestingReminderScheduler(delegate, permission, scope, { now })

        scheduler.reschedule(stateWith(now + 20 * 3_600_000L)) // returns although the dialog is still open
        advanceUntilIdle()
        assertEquals(1, permission.requests)
        assertTrue(delegate.states.isEmpty())

        permission.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, delegate.states.size)
    }

    @Test
    fun aDeclinedDialogSchedulesNothingAndIsNeverShownAgain() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val permission = FakePermission(NotificationAuthorization.NOT_DETERMINED, answer = false)
        val delegate = RecordingScheduler()
        val scheduler = PermissionRequestingReminderScheduler(delegate, permission, TestScope(dispatcher), { now })
        val state = stateWith(now + 20 * 3_600_000L)

        scheduler.reschedule(state)
        advanceUntilIdle()
        assertTrue(delegate.states.isEmpty())

        repeat(3) { scheduler.reschedule(state) }
        advanceUntilIdle()
        assertEquals(1, permission.requests)
    }

    @Test
    fun aRefreshWithNothingToRemindOfDoesNotAsk() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val permission = FakePermission(NotificationAuthorization.NOT_DETERMINED)
        val delegate = RecordingScheduler()
        val scheduler = PermissionRequestingReminderScheduler(delegate, permission, TestScope(dispatcher), { now })

        scheduler.reschedule(PromotionArchiveState())
        scheduler.reschedule(stateWith(now - 3_600_000L)) // already expired
        advanceUntilIdle()

        assertEquals(0, permission.requests)
        assertEquals(2, delegate.states.size)
    }

    @Test
    fun withPermissionGrantedTheRemindersAreScheduledWithoutADialog() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val permission = FakePermission(NotificationAuthorization.ALLOWED)
        val delegate = RecordingScheduler()
        val scheduler = PermissionRequestingReminderScheduler(delegate, permission, TestScope(dispatcher), { now })

        scheduler.reschedule(stateWith(now + 20 * 3_600_000L))

        assertEquals(0, permission.requests)
        assertEquals(1, delegate.states.size)
    }

    @Test
    fun withPermissionDeniedTheDelegateIsStillCalledAndNothingBreaks() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val permission = FakePermission(NotificationAuthorization.DENIED)
        val delegate = RecordingScheduler()
        val scheduler = PermissionRequestingReminderScheduler(delegate, permission, TestScope(dispatcher), { now })

        scheduler.reschedule(stateWith(now + 20 * 3_600_000L))

        assertEquals(0, permission.requests)
        assertEquals(1, delegate.states.size)
    }
}
