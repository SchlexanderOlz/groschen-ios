@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package org.groschen.spar.notifications

import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Clock
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import org.groschen.spar.promotions.PromotionArchiveState
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarUnitDay
import platform.Foundation.NSCalendarUnitHour
import platform.Foundation.NSCalendarUnitMinute
import platform.Foundation.NSCalendarUnitMonth
import platform.Foundation.NSCalendarUnitSecond
import platform.Foundation.NSCalendarUnitYear
import platform.Foundation.NSDate
import platform.Foundation.NSUserDefaults
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.UserNotifications.UNCalendarNotificationTrigger
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNTimeIntervalNotificationTrigger
import platform.UserNotifications.UNUserNotificationCenter

/**
 * Translates [ExpiryReminderPlanner] into local notifications: one per benefit, calendar trigger at
 * `validTo - 36 h`, or a short time trigger for benefits that are already inside the window and were not
 * reminded yet. All pending requests with our identifier prefix are replaced on every call.
 *
 * Notification permission is requested by the UI. Without it `addNotificationRequest` fails; that is
 * swallowed and nothing is recorded as reminded, so a later refresh after permission was granted tries again.
 */
class IosExpiryReminderScheduler(
    private val center: UNUserNotificationCenter = UNUserNotificationCenter.currentNotificationCenter(),
    private val defaults: NSUserDefaults = NSUserDefaults.standardUserDefaults,
    private val nowEpochMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : ExpiryReminderScheduler {

    override suspend fun reschedule(state: PromotionArchiveState) {
        val pendingOurs = pendingIdentifiers().filter { it.startsWith(ExpiryReminderPlanner.IDENTIFIER_PREFIX) }
        // A request that is still pending was never shown, so it does not count as reminded.
        val reminded = storedRemindedIds() - pendingOurs.toSet()
        val planned = ExpiryReminderPlanner.plan(state, nowEpochMs(), reminded)

        center.removePendingNotificationRequestsWithIdentifiers(pendingOurs)

        val scheduled = planned.filter { add(it) }.map { it.identifier }.toSet()
        // Forget benefits that are gone from the archive, so the set cannot grow without bound.
        val inArchive = (state.activeJokers.map { ExpiryReminderPlanner.identifier(ReminderKind.JOKER, it.id) } +
            state.activeVouchers.map { ExpiryReminderPlanner.identifier(ReminderKind.VOUCHER, it.id) }).toSet()
        storeRemindedIds((reminded + scheduled).filter { it in inArchive }.toSet())
    }

    private suspend fun pendingIdentifiers(): List<String> = suspendCoroutine { cont ->
        center.getPendingNotificationRequestsWithCompletionHandler { requests ->
            cont.resume(requests.orEmpty().mapNotNull { (it as? UNNotificationRequest)?.identifier })
        }
    }

    private suspend fun add(reminder: PlannedReminder): Boolean {
        val content = UNMutableNotificationContent().apply {
            setTitle(reminder.title)
            setBody(reminder.body)
            setSound(UNNotificationSound.defaultSound)
        }
        val trigger = if (reminder.immediate) {
            UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(
                ExpiryReminderPlanner.IMMEDIATE_DELAY_MS / 1000.0,
                repeats = false,
            )
        } else {
            val date = NSDate.dateWithTimeIntervalSince1970(reminder.fireAtEpochMs / 1000.0)
            val units = NSCalendarUnitYear or NSCalendarUnitMonth or NSCalendarUnitDay or
                NSCalendarUnitHour or NSCalendarUnitMinute or NSCalendarUnitSecond
            val components = NSCalendar.currentCalendar.components(units, fromDate = date)
            UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(components, repeats = false)
        }
        val request = UNNotificationRequest.requestWithIdentifier(reminder.identifier, content, trigger)
        return suspendCoroutine { cont ->
            center.addNotificationRequest(request) { error -> cont.resume(error == null) }
        }
    }

    private fun storedRemindedIds(): Set<String> =
        defaults.stringArrayForKey(REMINDED_KEY).orEmpty().filterIsInstance<String>().toSet()

    private fun storeRemindedIds(ids: Set<String>) {
        defaults.setObject(ids.sorted(), forKey = REMINDED_KEY)
    }

    private companion object {
        const val REMINDED_KEY = "org.groschen.expiry.remindedIdentifiers"
    }
}
