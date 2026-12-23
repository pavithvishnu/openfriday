package app.openfriday.expenses.capture

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.notify.Notifier
import app.openfriday.parsing.CaptureCheck
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Watches whether payments of ₹500 or less still arrive, and says what to turn on when they seem to have stopped. */
@Singleton
class SmallPayments @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val gmail: GmailAlertReader,
    private val notifier: Notifier,
) {
    val otherSourceOn: Boolean
        get() = gmail.state.value.enabled || context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

    suspend fun check(now: Long = System.currentTimeMillis()): CaptureCheck.Result =
        CaptureCheck.check(db.transactions().rows(now - 57L * 86_400_000, now).filter { it.direction == "DEBIT" }.map { CaptureCheck.Seen(it.occurredAt, it.amountPaise, it.source) }, now, otherSourceOn)

    /** One message, at most every 30 days. */
    suspend fun warnIfNeeded() {
        // Without SMS and notification access, only Gmail can go quiet.
        if (!app.openfriday.core.Edition.FULL && !gmail.state.value.enabled) return
        val r = check()
        val (title, text) = when (r.state) {
            CaptureCheck.State.QUIET -> "Small payments have gone quiet" to
                (if (gmail.state.value.enabled) "I haven't seen a payment under ₹500 for two weeks. Tap to check what's connected." else "I haven't seen a payment under ₹500 for two weeks. Many banks are ending SMS for these. Bank emails in Gmail can catch them.")
            CaptureCheck.State.SMS_ONLY -> "Small payments may stop showing up" to "Yours all arrive by SMS, and many banks are ending SMS for payments up to ₹500. Tap to use bank emails as well."
            else -> return
        }
        val prefs = context.getSharedPreferences("ingest", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("small_warned", 0L) < 30L * 86_400_000) return
        prefs.edit().putLong("small_warned", now).apply()
        notifier.post(Notifier.Channel.TRANSACTIONS, 7_700_001, title, text, route = if (gmail.state.value.enabled) "connection_health" else "gmail_alerts")
    }
}
