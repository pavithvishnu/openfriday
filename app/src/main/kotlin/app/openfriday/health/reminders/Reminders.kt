package app.openfriday.health.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.openfriday.R
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.ReminderEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.health.ReminderSchedule
import app.openfriday.health.data.HealthRepository
import app.openfriday.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Exact alarms for medicine and habit reminders, one alarm per reminder, re-armed after each one fires. */
@Singleton
class ReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: HealthDao,
) {
    private val alarms get() = context.getSystemService(AlarmManager::class.java)

    private fun pending(id: Long, flags: Int = PendingIntent.FLAG_UPDATE_CURRENT): PendingIntent? = PendingIntent.getBroadcast(
        context, (40_000 + id).toInt(),
        Intent(context, ReminderReceiver::class.java).setAction(ReminderReceiver.FIRE).putExtra(ReminderReceiver.EXTRA_ID, id),
        flags or PendingIntent.FLAG_IMMUTABLE,
    )

    fun schedule(r: ReminderEntity, now: LocalDateTime = LocalDateTime.now()) {
        cancel(r.id)
        if (!r.enabled) return
        val next = ReminderSchedule.next(r.daysMask, LocalTime.of(r.hour, r.minute), now) ?: return
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pi = pending(r.id) ?: return
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun cancel(id: Long) {
        pending(id, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
    }

    suspend fun rescheduleAll() = dao.allReminders().forEach { schedule(it) }
}

@AndroidEntryPoint
class ReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var dao: HealthDao
    @Inject lateinit var scheduler: ReminderScheduler
    @Inject lateinit var repo: HealthRepository
    @Inject lateinit var bus: app.openfriday.events.EventBus

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, 0L)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val r = dao.reminder(id) ?: return@launch
                when (intent.action) {
                    FIRE -> {
                        show(context, r)
                        bus.publish(app.openfriday.events.FridayEvent.reminder(r.id, r.kind, System.currentTimeMillis()))
                        // A small delay past the minute so the next run is tomorrow's, not this one again.
                        scheduler.schedule(r, LocalDateTime.now().plusMinutes(1))
                    }
                    DONE -> {
                        if (r.kind == "MEDICINE") repo.logMedicine(r.title)
                        NotificationManagerCompat.from(context).cancel(notificationId(id))
                    }
                    SNOOZE -> {
                        NotificationManagerCompat.from(context).cancel(notificationId(id))
                        val am = context.getSystemService(AlarmManager::class.java)
                        val pi = PendingIntent.getBroadcast(
                            context, (60_000 + id).toInt(),
                            Intent(context, ReminderReceiver::class.java).setAction(REFIRE).putExtra(EXTRA_ID, id),
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        )
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 15 * 60_000L, pi)
                    }
                    REFIRE -> show(context, r)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun show(context: Context, r: ReminderEntity) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        fun action(a: String, code: Int) = PendingIntent.getBroadcast(
            context, code, Intent(context, ReminderReceiver::class.java).setAction(a).putExtra(EXTRA_ID, r.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            context, (50_000 + r.id).toInt(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "health").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, Notifier.channelId(context, Notifier.Channel.REMINDERS))
            .setSmallIcon(R.drawable.ic_stat_friday)
            .setContentTitle(r.title)
            .setContentText(if (r.kind == "MEDICINE") "Time to take it" else "Reminder")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(0, if (r.kind == "MEDICINE") "Taken" else "Done", action(DONE, (70_000 + r.id).toInt()))
            .addAction(0, "In 15 min", action(SNOOZE, (80_000 + r.id).toInt()))
            .build()
        try { NotificationManagerCompat.from(context).notify(notificationId(r.id), n) } catch (_: SecurityException) {}
    }

    companion object {
        const val EXTRA_ID = "reminder_id"
        const val FIRE = "app.openfriday.reminder.FIRE"
        const val REFIRE = "app.openfriday.reminder.REFIRE"
        const val DONE = "app.openfriday.reminder.DONE"
        const val SNOOZE = "app.openfriday.reminder.SNOOZE"
        fun notificationId(id: Long) = (90_000 + id).toInt()
    }
}
