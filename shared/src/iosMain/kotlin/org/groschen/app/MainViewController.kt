@file:OptIn(ExperimentalForeignApi::class)

package org.groschen.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier

import androidx.compose.ui.window.ComposeUIViewController
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.cinterop.ExperimentalForeignApi
import org.groschen.app.ui.GroschenApp
import org.groschen.app.ui.GroschenViewModel
import org.groschen.app.ui.theme.GroschenTheme
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationProtectedDataDidBecomeAvailable
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIViewController
import platform.posix.fflush

/**
 * The one function of this framework that Swift calls (`MainViewControllerKt.MainViewController(...)`).
 *
 * Release builds pass `nil` and `false`. Debug launches of the CI run pass a route of
 * [org.groschen.app.ui.GroschenDestination] (unknown values are ignored) and/or ask for the Keychain self-check;
 * either one makes the app print `GROSCHEN_FIRST_FRAME` when the first screen is on display.
 */
fun MainViewController(debugStartRoute: String?, debugKeychainSelfCheck: Boolean): UIViewController {
    NotificationDelegateHolder.install()
    if (debugKeychainSelfCheck) IosAppRuntime.runKeychainSelfCheckOnce()
    // Built before the first frame when the data is readable; otherwise the root waits for the notification.
    IosAppRuntime.containerGate.createIfAvailable()
    val announceFirstFrame = debugStartRoute != null || debugKeychainSelfCheck
    return ComposeUIViewController {
        IosAppRoot(startRoute = debugStartRoute, announceFirstFrame = announceFirstFrame)
    }
}

/** Everything that lives once per process on iOS. */
internal object IosAppRuntime {
    /**
     * The same default as the Android app: `groschen.sparIntegrationDefaultEnabled`, which `androidApp/build.gradle.kts`
     * reads with `?: true` and `gradle.properties` sets to `true`. A change there must be made here as well.
     */
    const val SPAR_INTEGRATION_DEFAULT_ENABLED = true

    /** The container, built once per process and only when protected data can be read (see [ProtectedDataGate]). */
    val containerGate: ProtectedDataGate<GroschenAppContainer> = ProtectedDataGate(
        isProtectedDataAvailable = { UIApplication.sharedApplication.protectedDataAvailable },
        create = { GroschenAppContainer.create(IosPlatformServices(), SPAR_INTEGRATION_DEFAULT_ENABLED) },
    )

    private var selfCheckDone = false
    private var firstFrameAnnounced = false

    fun runKeychainSelfCheckOnce() {
        if (selfCheckDone) return
        selfCheckDone = true
        printLine(KeychainSelfCheck.run(AppleSelfCheckKeychain(), KeychainSelfCheck.randomTestBytes()))
    }

    fun announceFirstFrameOnce() {
        if (firstFrameAnnounced) return
        firstFrameAnnounced = true
        printLine("GROSCHEN_FIRST_FRAME")
    }

    private fun printLine(line: String) {
        println(line)
        fflush(null)
    }
}

@Composable
private fun IosAppRoot(startRoute: String?, announceFirstFrame: Boolean) {
    val gate = IosAppRuntime.containerGate
    var container by remember { mutableStateOf(gate.created) }

    OnProtectedDataAvailable { container = gate.createIfAvailable() }

    GroschenTheme {
        val current = container
        if (current == null) {
            // Until the phone was unlocked once: an empty background, nothing is read or written.
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        } else {
            val viewModel: GroschenViewModel = viewModel(factory = GroschenViewModel.Factory(current))
            OnReturnToForeground { viewModel.onAppForeground() }
            GroschenApp(viewModel = viewModel, startRoute = startRoute)
            if (announceFirstFrame) {
                LaunchedEffect(Unit) {
                    withFrameNanos { }
                    withFrameNanos { }
                    IosAppRuntime.announceFirstFrameOnce()
                }
            }
        }
    }
}

/** Calls [action] now and every time `UIApplicationProtectedDataDidBecomeAvailable` arrives. */
@Composable
private fun OnProtectedDataAvailable(action: () -> Unit) {
    val current by rememberUpdatedState(action)
    DisposableEffect(Unit) {
        val center = NSNotificationCenter.defaultCenter
        val observer = center.addObserverForName(
            UIApplicationProtectedDataDidBecomeAvailable,
            null,
            NSOperationQueue.mainQueue,
        ) { current() }
        current() // it may have become available between the first look and this registration
        onDispose { center.removeObserver(observer) }
    }
}

/** Calls [action] when the app comes back from the background (not at launch). */
@Composable
private fun OnReturnToForeground(action: () -> Unit) {
    val current by rememberUpdatedState(action)
    DisposableEffect(Unit) {
        val center = NSNotificationCenter.defaultCenter
        val observer = center.addObserverForName(
            UIApplicationWillEnterForegroundNotification,
            null,
            NSOperationQueue.mainQueue,
        ) { current() }
        onDispose { center.removeObserver(observer) }
    }
}
