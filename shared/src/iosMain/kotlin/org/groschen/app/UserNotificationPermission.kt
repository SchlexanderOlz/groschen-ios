package org.groschen.app

import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusDenied
import platform.UserNotifications.UNAuthorizationStatusNotDetermined
import platform.UserNotifications.UNUserNotificationCenter

/** The iOS notification permission: alerts and sound, the two things the expiry reminders use. */
internal class UserNotificationPermission(
    private val center: UNUserNotificationCenter = UNUserNotificationCenter.currentNotificationCenter(),
) : NotificationPermission {

    override suspend fun authorization(): NotificationAuthorization = suspendCoroutine { cont ->
        center.getNotificationSettingsWithCompletionHandler { settings ->
            cont.resume(
                when (settings?.authorizationStatus) {
                    UNAuthorizationStatusNotDetermined -> NotificationAuthorization.NOT_DETERMINED
                    UNAuthorizationStatusDenied -> NotificationAuthorization.DENIED
                    // Authorized, provisional and ephemeral can all deliver the reminders.
                    else -> NotificationAuthorization.ALLOWED
                },
            )
        }
    }

    override suspend fun request(): Boolean = suspendCoroutine { cont ->
        center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { granted, _ ->
            cont.resume(granted)
        }
    }
}
