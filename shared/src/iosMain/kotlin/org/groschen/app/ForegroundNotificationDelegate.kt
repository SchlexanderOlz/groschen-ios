package org.groschen.app

import platform.darwin.NSObject
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionList
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol

/**
 * iOS shows no notification while the app is in the foreground unless a delegate asks for it. The reminder for a
 * benefit that is already inside the 36-hour window fires 10 seconds after a refresh, when the app is usually open,
 * and is recorded as shown: so it must be shown now.
 */
internal class ForegroundNotificationDelegate : NSObject(), UNUserNotificationCenterDelegateProtocol {
    override fun userNotificationCenter(
        center: UNUserNotificationCenter,
        willPresentNotification: UNNotification,
        withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
    ) {
        withCompletionHandler(PRESENTATION_IN_FOREGROUND)
    }
}

private val PRESENTATION_IN_FOREGROUND: UNNotificationPresentationOptions =
    UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionList or UNNotificationPresentationOptionSound

/** Sets the delegate. The centre holds its delegate weakly, so this object keeps the strong reference. */
internal object NotificationDelegateHolder {
    private val delegate = ForegroundNotificationDelegate()

    fun install() {
        UNUserNotificationCenter.currentNotificationCenter().delegate = delegate
    }
}
