package app.openfriday.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.openfriday.brief.MorningBriefScheduler
import app.openfriday.core.settings.SettingsRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Re-arms the morning brief and daily jobs after a reboot or an app update. */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var brief: MorningBriefScheduler
    @Inject lateinit var evening: app.openfriday.brief.EveningScheduler
    @Inject lateinit var jobs: BackgroundJobs
    @Inject lateinit var reminders: app.openfriday.health.reminders.ReminderScheduler
    @Inject lateinit var tasks: app.openfriday.life.TaskReminders
    @Inject lateinit var water: app.openfriday.health.reminders.WaterReminders
    @Inject lateinit var places: app.openfriday.life.Places
    @Inject lateinit var cameras: app.openfriday.home.camera.Cameras
    @Inject lateinit var routines: app.openfriday.life.Routines

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                jobs.ensureScheduled()
                brief.reschedule(settings.current(), replace = true)
                evening.reschedule(androidx.work.ExistingWorkPolicy.REPLACE)
                reminders.rescheduleAll()
                tasks.rescheduleAll()
                water.schedule()
                app.openfriday.health.ui.BedtimeNudge.schedule(context)
                places.rearm()
                runCatching { cameras.syncService() }
                runCatching { routines.rearm() }
            } finally {
                pending.finish()
            }
        }
    }
}
