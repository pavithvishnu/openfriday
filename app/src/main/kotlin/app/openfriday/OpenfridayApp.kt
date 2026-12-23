package app.openfriday

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.openfriday.brief.MorningBriefScheduler
import app.openfriday.core.BackgroundJobs
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.AppLockManager
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.expenses.capture.TransactionIngestor
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class OpenfridayApp : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var lock: AppLockManager
    @Inject lateinit var jobs: BackgroundJobs
    @Inject lateinit var brief: MorningBriefScheduler
    @Inject lateinit var evening: app.openfriday.brief.EveningScheduler
    @Inject lateinit var water: app.openfriday.health.reminders.WaterReminders
    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var ingestor: TransactionIngestor
    @Inject lateinit var routines: app.openfriday.life.Routines
    @Inject lateinit var tasks: app.openfriday.life.TaskReminders
    @Inject lateinit var bus: app.openfriday.events.EventBus

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        lock.start()
        runCatching { app.openfriday.assistant.PhoneControl(this).restoreAfterUpdate() }
        // Finish any event a handler hadn't finished when Android stopped the app.
        runCatching { bus.replay() }
        scope.launch {
            jobs.ensureScheduled()
            brief.reschedule(settings.current(), replace = false)
            evening.reschedule()
            water.schedule()
            // Re-check "Not parsed" SMS with the current parser: drops promos, picks up bank formats added since.
            runCatching { ingestor.reparseUnparsedAfterUpdate() }
            runCatching { ingestor.findPastTransfersOnce() }
            runCatching { tasks.rescheduleAll() }
            runCatching { routines.rearm() }
            // First start after a restore: the same set-up as after a reboot, from the restored data.
            if (app.openfriday.core.backup.BackupManager.takeRearm(this@OpenfridayApp))
                sendBroadcast(android.content.Intent(this@OpenfridayApp, app.openfriday.core.BootReceiver::class.java))
        }
    }
}
