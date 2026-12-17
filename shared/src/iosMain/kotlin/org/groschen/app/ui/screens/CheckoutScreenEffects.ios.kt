@file:OptIn(ExperimentalForeignApi::class)

package org.groschen.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationState
import platform.UIKit.UIApplicationUserDidTakeScreenshotNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIScreen
import platform.UIKit.UIWindowScene

/**
 * iOS: brightness (raised to 0.9 only when lower) and `idleTimerDisabled` while the code is shown, restored when the
 * code is hidden and also when the app is no longer active, applied again when it is. iOS brightness is one setting
 * for the whole phone, so it must never stay raised while another app is in front.
 */
@Composable
internal actual fun CheckoutScreenEffects(isCodeVisible: Boolean, onScreenCaptured: () -> Unit) {
    val currentOnScreenCaptured by rememberUpdatedState(onScreenCaptured)
    val lock = remember {
        CheckoutScreenLock(
            controls = IosScreenControls,
            startsInForeground = UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive,
        )
    }

    DisposableEffect(isCodeVisible) {
        if (!isCodeVisible) {
            onDispose {}
        } else {
            val center = NSNotificationCenter.defaultCenter
            val queue = NSOperationQueue.mainQueue
            val observers = listOf(
                center.addObserverForName(UIApplicationWillResignActiveNotification, null, queue) { lock.onLeftForeground() },
                center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, queue) { lock.onLeftForeground() },
                center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, queue) { lock.onReturnedToForeground() },
                center.addObserverForName(UIApplicationUserDidTakeScreenshotNotification, null, queue) { currentOnScreenCaptured() },
            )
            lock.onCodeShown()
            onDispose {
                observers.forEach { center.removeObserver(it) }
                lock.onCodeHidden()
            }
        }
    }
}

private object IosScreenControls : ScreenControls {
    override val brightness: Float
        get() = activeScreen().brightness.toFloat()

    override val keepAwake: Boolean
        get() = UIApplication.sharedApplication.idleTimerDisabled

    override fun setBrightnessTo(value: Float) {
        activeScreen().brightness = value.toDouble()
    }

    override fun setKeepAwakeTo(value: Boolean) {
        UIApplication.sharedApplication.idleTimerDisabled = value
    }
}

/**
 * The screen of the window scene that is in front. `UIScreen.mainScreen` is deprecated since iOS 16 (a scene can be on
 * another screen), so it is only the fallback for a moment without a scene.
 */
private fun activeScreen(): UIScreen {
    val windowScenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
    val scene = windowScenes.firstOrNull { it.activationState == UISceneActivationStateForegroundActive }
        ?: windowScenes.firstOrNull()
    @Suppress("DEPRECATION")
    return scene?.screen ?: UIScreen.mainScreen
}
