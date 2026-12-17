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
import app.openfriday.core.notify.Notifier
import app.openfriday.health.data.HealthRepository
import app.openfriday.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** "Drink water" nudges every few hours during the day, skipped once the day's goal is met. They show on the watch too. */
@Singleton
class WaterReminders @Inject constructor(@ApplicationContext private val context: Context) {
    data class Config(val enabled: Boolean, val everyHours: Int, val fromHour: Int, val toHour: Int)

    private val prefs get() = context.getSharedPreferences("water_reminders", Context.MODE_PRIVATE)

    fun config() = Config(prefs.getBoolean("on", false), prefs.getInt("every", 2), prefs.getInt("from", 9), prefs.getInt("to", 21))

    fun save(c: Config) {
        prefs.edit().putBoolean("on", c.enabled).putInt("every", c.everyHours).putInt("from", c.fromHour).putInt("to", c.toHour).apply()
        schedule()
    }

    /** The next nudge strictly after [now]. */
    fun next(c: Config, now: LocalDateTime): LocalDateTime {
        var day = now.toLocalDate()
        repeat(2) {
            var h = c.fromHour
            while (h <= c.toHour) {
                val t = day.atTime(h, 0)
                if (t > now) return t
                h += c.everyHours.coerceAtLeast(1)
            }
            day = day.plusDays(1)
        }
        return day.atTime(c.fromHour, 0)
    }

    private fun pending() = PendingIntent.getBroadcast(
        context, 61_000, Intent(context, WaterReceiver::class.java).setAction(WaterReceiver.FIRE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun schedule() {
        val am = context.getSystemService(AlarmManager::class.java)
        am.cancel(pending())
        val c = config()
        if (!c.enabled) return
        val at = next(c, LocalDateTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending())
    }
}

@AndroidEntryPoint
class WaterReceiver : BroadcastReceiver() {
    @Inject lateinit var reminders: WaterReminders
    @Inject lateinit var repo: HealthRepository
    @Inject lateinit var dao: HealthDao
    @Inject lateinit var healthPrefs: app.openfriday.health.data.HealthPrefs

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                when (intent.action) {
                    FIRE -> {
                        reminders.schedule()
                        val zone = ZoneId.systemDefault()
                        val start = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
                        val drunk = maxOf(repo.today()?.hydrationMl ?: 0.0, dao.logsSince("WATER", start).sumOf { it.value })
                        val goal = healthPrefs.goalsNow().waterMl
                        if (drunk < goal) show(context, drunk, goal.toDouble())
                    }
                    LOG -> {
                        repo.logWater(intent.getDoubleExtra(EXTRA_ML, 250.0))
                        NotificationManagerCompat.from(context).cancel(NOTIFICATION)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun show(context: Context, drunk: Double, goal: Double) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        fun log(ml: Int) = PendingIntent.getBroadcast(
            context, 62_000 + ml, Intent(context, WaterReceiver::class.java).setAction(LOG).putExtra(EXTRA_ML, ml.toDouble()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            context, 63_000, Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "health_detail/water").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val left = ((goal - drunk) / 1000).coerceAtLeast(0.0)
        val n = NotificationCompat.Builder(context, Notifier.channelId(context, Notifier.Channel.REMINDERS))
            .setSmallIcon(R.drawable.ic_stat_friday)
            .setContentTitle("Time for some water")
            .setContentText("%.1f L of %.1f L so far · %.1f L to go".format(drunk / 1000, goal / 1000, left))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(0, "+250 ml", log(250))
            .addAction(0, "+500 ml", log(500))
            .extend(NotificationCompat.WearableExtender().setHintContentIntentLaunchesActivity(false))
            .build()
        try { NotificationManagerCompat.from(context).notify(NOTIFICATION, n) } catch (_: SecurityException) {}
    }

    companion object {
        const val FIRE = "app.openfriday.water.FIRE"
        const val LOG = "app.openfriday.water.LOG"
        const val EXTRA_ML = "ml"
        const val NOTIFICATION = 64_000
    }
}
