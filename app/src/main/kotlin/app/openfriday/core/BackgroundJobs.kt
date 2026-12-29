package app.openfriday.core

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.openfriday.core.backup.BackupWorker
import app.openfriday.expenses.recurring.DailyMaintenanceWorker
import app.openfriday.portfolio.prices.PriceRefreshWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackgroundJobs @Inject constructor(@ApplicationContext private val context: Context) {
    private val wm get() = WorkManager.getInstance(context)

    fun ensureScheduled() {
        // Nightly backup: Wi-Fi (unmetered) and charging, first run around 2 AM.
        val backup = PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresCharging(true)
                    .build(),
            )
            .setInitialDelay(delayUntil(LocalTime.of(2, 0)).toMinutes(), TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork("nightly_backup", ExistingPeriodicWorkPolicy.KEEP, backup)

        // Bill detection and reminders, early morning.
        val daily = PeriodicWorkRequestBuilder<DailyMaintenanceWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delayUntil(LocalTime.of(6, 0)).toMinutes(), TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork("daily_maintenance", ExistingPeriodicWorkPolicy.KEEP, daily)

        // Prices and net worth snapshot, after AMFI publishes NAVs.
        val prices = PeriodicWorkRequestBuilder<PriceRefreshWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delayUntil(LocalTime.of(23, 30)).toMinutes(), TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork("price_refresh", ExistingPeriodicWorkPolicy.KEEP, prices)

        // Prices of tracked items, late morning. Reads only shops that allow it.
        val items = PeriodicWorkRequestBuilder<app.openfriday.shopping.PriceCheckWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delayUntil(LocalTime.of(10, 30)).toMinutes(), TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork("item_prices", ExistingPeriodicWorkPolicy.KEEP, items)

        // Health Connect sync and watch update, every 3 hours (needs background health access to read).
        val health = PeriodicWorkRequestBuilder<app.openfriday.health.data.HealthSyncWorker>(3, TimeUnit.HOURS).build()
        wm.enqueueUniquePeriodicWork("health_sync", ExistingPeriodicWorkPolicy.KEEP, health)

        // SmartThings devices that dropped off. Skips itself without a token or with the alert off.
        val home = PeriodicWorkRequestBuilder<app.openfriday.home.data.HomeCheckWorker>(1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork("home_check", ExistingPeriodicWorkPolicy.KEEP, home)

        // Bank alert emails in Gmail (catches UPI payments of ₹500 or less, which banks no longer SMS). Skips itself when off.
        val gmail = PeriodicWorkRequestBuilder<app.openfriday.expenses.capture.GmailAlertWorker>(1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork("gmail_alerts", ExistingPeriodicWorkPolicy.KEEP, gmail)
    }

    fun backUpNow() {
        val req = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniqueWork("backup_now", ExistingWorkPolicy.REPLACE, req)
    }

    /** Checks Gmail now as background work, so it keeps going after the screen is closed. */
    fun checkGmailNow() {
        val req = OneTimeWorkRequestBuilder<app.openfriday.expenses.capture.GmailAlertWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        wm.enqueueUniqueWork("gmail_now", ExistingWorkPolicy.KEEP, req)
    }

    fun runMaintenanceNow() {
        wm.enqueueUniqueWork("maintenance_now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<DailyMaintenanceWorker>().build())
    }

    companion object {
        fun delayUntil(time: LocalTime, now: LocalDateTime = LocalDateTime.now()): Duration {
            var next = now.toLocalDate().atTime(time)
            if (!next.isAfter(now)) next = next.plusDays(1)
            return Duration.between(now, next)
        }
    }
}
