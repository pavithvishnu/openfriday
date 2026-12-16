package app.openfriday.expenses.capture

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.openfriday.parsing.NotificationParser
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Reads payment notifications from Google Pay, Amazon Pay, PhonePe, Samsung Wallet and the HDFC, ICICI and
 * Canara apps. Every other app's notifications are ignored without being read.
 */
@AndroidEntryPoint
class PaymentNotificationListener : NotificationListenerService() {
    @Inject lateinit var ingestor: TransactionIngestor
    @Inject lateinit var routines: app.openfriday.life.Routines
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val seen = object : LinkedHashMap<String, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > 200
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName ?: return
        if (!NotificationParser.isSupported(pkg)) return
        val extras = sbn.notification?.extras ?: return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        val fingerprint = "$pkg|$title|$text"
        synchronized(seen) {
            if (seen.containsKey(fingerprint)) return
            seen[fingerprint] = Unit
        }
        scope.launch { runCatching { ingestor.onNotification(pkg, title, text, sbn.postTime) } }
    }

    /** Sleep mode / Do Not Disturb changes drive the "going to sleep" and "waking up" home routines. */
    override fun onInterruptionFilterChanged(interruptionFilter: Int) {
        scope.launch { runCatching { routines.onInterruptionFilter(interruptionFilter) } }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
