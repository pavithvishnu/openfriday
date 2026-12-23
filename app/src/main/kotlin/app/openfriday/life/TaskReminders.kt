package app.openfriday.life

import androidx.glance.appwidget.updateAll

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
import app.openfriday.core.db.LifeDao
import app.openfriday.core.db.TaskReminderEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** One-off reminders ("remind me to pay rent on the 1st"), each an exact alarm. */
@Singleton
class TaskReminders @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: LifeDao,
) {
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    val open = dao.observeOpenReminders()

    private fun pending(id: Long, action: String, flags: Int = PendingIntent.FLAG_UPDATE_CURRENT): PendingIntent? = PendingIntent.getBroadcast(
        context, (200_000 + id * 4 + when (action) { TaskReminderReceiver.FIRE -> 0; TaskReminderReceiver.DONE -> 1; else -> 2 }).toInt(),
        Intent(context, TaskReminderReceiver::class.java).setAction(action).putExtra(TaskReminderReceiver.EXTRA_ID, id),
        flags or PendingIntent.FLAG_IMMUTABLE,
    )

    suspend fun add(text: String, at: Long): TaskReminderEntity {
        val id = dao.upsertTaskReminder(TaskReminderEntity(text = text.trim().replaceFirstChar(Char::uppercase), at = at))
        val r = dao.taskReminder(id)!!
        schedule(r)
        widgets()
        return r
    }

    private suspend fun widgets() = runCatching { app.openfriday.expenses.widget.RemindersWidget().updateAll(context) }

    suspend fun delete(id: Long) {
        val old = dao.taskReminder(id)
        cancel(id); dao.deleteTaskReminder(id); widgets()
        if (old != null) app.openfriday.ui.common.Undo.offer("Reminder deleted") { dao.upsertTaskReminder(old); schedule(old); widgets() }
    }

    suspend fun complete(id: Long) {
        cancel(id)
        val old = dao.taskReminder(id)
        old?.let { dao.upsertTaskReminder(it.copy(done = true)) }
        NotificationManagerCompat.from(context).cancel(notificationId(id))
        widgets()
    }

    fun schedule(r: TaskReminderEntity, at: Long = r.at) {
        if (r.done) return
        val pi = pending(r.id, TaskReminderReceiver.FIRE) ?: return
        val time = maxOf(at, System.currentTimeMillis() + 2_000)
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pi)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pi)
    }

    fun cancel(id: Long) {
        pending(id, TaskReminderReceiver.FIRE, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
    }

    suspend fun rescheduleAll() = dao.openReminders().forEach { schedule(it) }

    fun show(r: TaskReminderEntity) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            context, (300_000 + r.id).toInt(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "my_reminders").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, Notifier.channelId(context, Notifier.Channel.REMINDERS))
            .setSmallIcon(R.drawable.ic_stat_friday)
            .setContentTitle(r.text)
            .setContentText("Reminder from Friday")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(0, "Done", pending(r.id, TaskReminderReceiver.DONE))
            .addAction(0, "In 1 hour", pending(r.id, TaskReminderReceiver.SNOOZE))
            .build()
        try { NotificationManagerCompat.from(context).notify(notificationId(r.id), n) } catch (_: SecurityException) {}
    }

    companion object {
        fun notificationId(id: Long) = (310_000 + id).toInt()
    }
}

@AndroidEntryPoint
class TaskReminderReceiver : BroadcastReceiver() {
    @Inject lateinit var dao: LifeDao
    @Inject lateinit var reminders: TaskReminders

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, 0L)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                val r = dao.taskReminder(id) ?: return@launch
                when (intent.action) {
                    FIRE -> reminders.show(r)
                    DONE -> reminders.complete(id)
                    SNOOZE -> {
                        NotificationManagerCompat.from(context).cancel(TaskReminders.notificationId(id))
                        val later = System.currentTimeMillis() + 60 * 60_000L
                        dao.upsertTaskReminder(r.copy(at = later))
                        reminders.schedule(r, later)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_ID = "task_reminder_id"
        const val FIRE = "app.openfriday.task.FIRE"
        const val DONE = "app.openfriday.task.DONE"
        const val SNOOZE = "app.openfriday.task.SNOOZE"
    }
}
