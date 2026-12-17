package org.groschen.app

import android.app.Application
import org.groschen.spar.notifications.PromotionExpiryWorker

class GroschenApplication : Application() {

    lateinit var container: GroschenAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = GroschenAppContainer.createProduction(
            context = this,
            sparIntegrationDefaultEnabled = BuildConfig.SPAR_INTEGRATION_DEFAULT_ENABLED,
        )
        // Schedule purely local expiry reminders (zero external push / FCM SDKs)
        runCatching { PromotionExpiryWorker.schedulePeriodicCheck(this) }
    }
}
