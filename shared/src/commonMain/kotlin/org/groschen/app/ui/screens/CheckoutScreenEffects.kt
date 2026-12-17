package org.groschen.app.ui.screens

import androidx.compose.runtime.Composable

/**
 * What the SPAR-Code screen does to the phone while the barcode is shown at the checkout:
 * - the screen brightness is at least 0.9 and the screen stays on, both restored afterwards;
 * - [onScreenCaptured] is called when the user takes a screenshot (a screenshot of the code is useless after 15 s).
 *
 * Android: window brightness and `FLAG_KEEP_SCREEN_ON` of the activity window, `ScreenCaptureCallback` from
 * Android 14. iOS: `UIScreen.brightness`, `idleTimerDisabled` and the screenshot notification, all given back when
 * the app leaves the foreground and applied again when it returns.
 */
@Composable
internal expect fun CheckoutScreenEffects(isCodeVisible: Boolean, onScreenCaptured: () -> Unit)
