package org.groschen.spar.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import org.groschen.spar.promotions.PromotionArchiveState
import org.groschen.spar.storage.StoredFileNames

/**
 * Local-only expiry checker via Android WorkManager (zero Firebase / FCM / external push tracking).
 */
class PromotionExpiryWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val archiveFile = File(applicationContext.noBackupFilesDir, ARCHIVE_FILENAME)
        if (!archiveFile.exists()) return Result.success()

        val state = runCatching {
            archiveJson.decodeFromString<PromotionArchiveState>(archiveFile.readText(Charsets.UTF_8))
        }.getOrNull() ?: return Result.success()

        val alerts = state.expiringSoonSummary(System.currentTimeMillis(), withinHours = 36L)
        if (alerts.isEmpty()) return Result.success()

        postLocalExpiryNotification(applicationContext, alerts.joinToString(" • "))
        return Result.success()
    }

    companion object {
        private val archiveJson = Json { ignoreUnknownKeys = true }
        const val ARCHIVE_FILENAME = StoredFileNames.PROMOTIONS_ARCHIVE
        const val CHANNEL_ID = "groschen_benefit_expiry"
        private const val WORK_NAME = "groschen_periodic_expiry_check"
        private const val NOTIFICATION_ID = 26701

        fun schedulePeriodicCheck(context: Context) {
            ensureNotificationChannel(context)
            val req = PeriodicWorkRequestBuilder<PromotionExpiryWorker>(12, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                req,
            )
        }

        fun ensureNotificationChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Ablaufende Joker & Gutscheine",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Lokale Erinnerungen vor Ablauf gespeicherter SPAR-Joker und Gutscheine"
            }
            nm.createNotificationChannel(channel)
        }

        private fun postLocalExpiryNotification(context: Context, message: String) {
            ensureNotificationChannel(context)
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Groschen — Vorteile laufen bald ab")
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .build()

            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }
}
