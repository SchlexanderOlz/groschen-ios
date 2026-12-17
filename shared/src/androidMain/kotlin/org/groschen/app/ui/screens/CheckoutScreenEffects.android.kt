package org.groschen.app.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun CheckoutScreenEffects(isCodeVisible: Boolean, onScreenCaptured: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val currentOnScreenCaptured by rememberUpdatedState(onScreenCaptured)

    // Boost brightness and keep screen awake while the barcode is visible at checkout.
    DisposableEffect(activity, isCodeVisible) {
        val window = activity?.window
        if (window != null && isCodeVisible) {
            val prevBrightness = window.attributes.screenBrightness
            val prevKeepOn = (window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
            val lp = window.attributes
            if (prevBrightness < 0.9f) {
                lp.screenBrightness = 0.9f
                window.attributes = lp
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose {
                val restoreLp = window.attributes
                restoreLp.screenBrightness = prevBrightness
                window.attributes = restoreLp
                if (!prevKeepOn) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        } else {
            onDispose {}
        }
    }

    // Android 14+ screenshot callback so users know a static screenshot expires after 15 seconds.
    DisposableEffect(activity, isCodeVisible) {
        if (activity != null && isCodeVisible && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val callback = Activity.ScreenCaptureCallback { currentOnScreenCaptured() }
            val registered = runCatching {
                activity.registerScreenCaptureCallback(activity.mainExecutor, callback)
                true
            }.getOrDefault(false)
            onDispose {
                if (registered) {
                    runCatching { activity.unregisterScreenCaptureCallback(callback) }
                }
            }
        } else {
            onDispose {}
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
