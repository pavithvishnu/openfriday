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
    }

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(Channel.entries.map { NotificationChannel(it.id, it.title, it.importance) })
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
        val builder = NotificationCompat.Builder(context, channel.id)
            .setSmallIcon(R.drawable.ic_add_expense)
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
