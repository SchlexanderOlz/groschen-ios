package org.groschen.app

import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import org.groschen.spar.notifications.ExpiryReminderPlanner
import org.groschen.spar.notifications.ExpiryReminderScheduler
import org.groschen.spar.promotions.PromotionArchiveState

internal enum class NotificationAuthorization { NOT_DETERMINED, DENIED, ALLOWED }

/** The system's notification permission. */
internal interface NotificationPermission {
    suspend fun authorization(): NotificationAuthorization

    /** Shows the system dialog and returns whether the user allowed notifications. */
    suspend fun request(): Boolean
}

/**
 * Ask only when the user was never asked (iOS shows the dialog once per install, an answer is final) and there is
 * something to remind of: the permission request comes with the first refresh that brought a benefit with an end date.
 */
internal fun shouldAskForNotificationPermission(
    authorization: NotificationAuthorization,
    somethingToRemindOf: Boolean,
): Boolean = authorization == NotificationAuthorization.NOT_DETERMINED && somethingToRemindOf

/**
 * Wraps the platform scheduler: before the first reminders are scheduled it asks for the notification permission,
 * without making the promotions refresh wait for the answer. After "Allow" it schedules the reminders of that refresh;
 * after "Don't allow" nothing is scheduled and the dialog never comes back (the system would not show it again, and
 * this class does not ask unless the status is still undecided). Declining breaks nothing.
 */
internal class PermissionRequestingReminderScheduler(
    private val delegate: ExpiryReminderScheduler,
    private val permission: NotificationPermission,
    private val scope: CoroutineScope,
    private val nowEpochMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : ExpiryReminderScheduler {
    private val asking = Mutex()

    override suspend fun reschedule(state: PromotionArchiveState) {
        val somethingToRemindOf = ExpiryReminderPlanner.plan(state, nowEpochMs()).isNotEmpty()
        if (shouldAskForNotificationPermission(permission.authorization(), somethingToRemindOf) && asking.tryLock()) {
            scope.launch {
                try {
                    if (permission.request()) delegate.reschedule(state)
                } finally {
                    asking.unlock()
                }
            }
            return
        }
        delegate.reschedule(state)
    }
}
