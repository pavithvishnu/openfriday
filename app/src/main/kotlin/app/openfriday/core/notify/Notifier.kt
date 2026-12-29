package app.openfriday.core.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.openfriday.R
import app.openfriday.ui.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Notification channels and helpers. Every notification opens the app, which asks for the lock first. */
@Singleton
class Notifier @Inject constructor(@ApplicationContext private val context: Context) {

    enum class Channel(val id: String, val title: String, val importance: Int) {
        TRANSACTIONS("transactions", "New transactions", NotificationManager.IMPORTANCE_LOW),
        BUDGETS("budgets", "Budget alerts", NotificationManager.IMPORTANCE_DEFAULT),
        BILLS("bills", "Bill reminders", NotificationManager.IMPORTANCE_DEFAULT),
        UNUSUAL("unusual", "Unusual spending", NotificationManager.IMPORTANCE_HIGH),
        BRIEF("brief", "Morning brief", NotificationManager.IMPORTANCE_DEFAULT),
        BACKUP("backup", "Backup", NotificationManager.IMPORTANCE_LOW),
        REMINDERS("reminders", "Reminders", NotificationManager.IMPORTANCE_HIGH),
        ROUTINES("routines", "Home routines", NotificationManager.IMPORTANCE_LOW),
        HOME("home_devices", "Home devices", NotificationManager.IMPORTANCE_DEFAULT),
        PRICES("item_prices", "Tracked prices", NotificationManager.IMPORTANCE_DEFAULT),
        CAMERA("camera", "Camera motion", NotificationManager.IMPORTANCE_HIGH),
    }

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(Channel.entries.map { build(it) })
    }

    private fun build(c: Channel): NotificationChannel = NotificationChannel(channelId(context, c), c.title, c.importance).apply {
        val p = prefs(context)
        if (p.getBoolean("custom_${c.id}", false)) {
            val uri = p.getString("sound_${c.id}", null)?.let(android.net.Uri::parse)
            setSound(uri, android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        }
    }

    /** The sound picked for this channel: null = phone default, "" = silent. */
    fun soundOf(c: Channel): String? = prefs(context).let { p -> if (p.getBoolean("custom_${c.id}", false)) p.getString("sound_${c.id}", null) ?: "" else null }

    /**
     * Android fixes a channel's sound when it is created, so a new sound means a new channel id:
     * the old channel is deleted and a fresh one made with the sound (null uri = silent).
     */
    fun setSound(c: Channel, uri: android.net.Uri?, useDefault: Boolean = false) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val p = prefs(context)
        nm.deleteNotificationChannel(channelId(context, c))
        p.edit().putString("id_${c.id}", "${c.id}_${System.currentTimeMillis() % 1_000_000}")
            .putBoolean("custom_${c.id}", !useDefault)
            .putString("sound_${c.id}", uri?.toString()).apply()
        nm.createNotificationChannel(build(c))
    }

    fun test(c: Channel) = post(c, 9_990_000 + c.ordinal, "Test: ${c.title}", "This is how ${c.title.lowercase()} will sound.")

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("notification_sounds", Context.MODE_PRIVATE)
        /** The live channel id for [c]; changes each time its sound is changed. */
        fun channelId(context: Context, c: Channel): String = prefs(context).getString("id_${c.id}", null) ?: c.id
    }

    private fun openIntent(route: String?, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            route?.let { putExtra(MainActivity.EXTRA_ROUTE, it) }
        }
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun post(
        channel: Channel,
        id: Int,
        title: String,
        text: String,
        route: String? = null,
        actionLabel: String? = null,
        actionRoute: String? = null,
        bigText: String? = null,
    ) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val builder = NotificationCompat.Builder(context, channelId(context, channel))
            .setSmallIcon(R.drawable.ic_stat_friday)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText ?: text))
            .setContentIntent(openIntent(route, id))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        if (actionLabel != null && actionRoute != null) {
            builder.addAction(0, actionLabel, openIntent(actionRoute, id + 1_000_000))
        }
        try {
            NotificationManagerCompat.from(context).notify(id, builder.build())
        } catch (_: SecurityException) {
        }
    }
}
