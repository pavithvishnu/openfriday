package app.openfriday.life

import android.content.Context
import app.openfriday.core.db.LifeDao
import app.openfriday.core.db.RenewalEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.parsing.Money
import app.openfriday.parsing.RenewalDetector
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Things that expire: insurance, PUC, licence, service. Found in SMS and email or added by hand, with a reminder
 * a week before (and 3 days, 1 day and on the day). Also warns when the FASTag balance runs low.
 */
@Singleton
class Renewals @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: LifeDao,
    private val notifier: Notifier,
    private val settings: SettingsRepository,
) {
    val all = dao.observeRenewals()
    private val prefs get() = context.getSharedPreferences("renewals", Context.MODE_PRIVATE)

    /** Looks at one message for an expiry date or a low FASTag balance. [quiet] when scanning old messages. */
    suspend fun onMessage(sender: String, body: String, receivedAt: Long, quiet: Boolean) {
        val received = Instant.ofEpochMilli(receivedAt).atZone(ZoneId.systemDefault()).toLocalDate()
        when (val h = RenewalDetector.detect(sender, body, received)) {
            is RenewalDetector.Renewal -> addFound(h)
            is RenewalDetector.LowBalance -> if (!quiet && received == LocalDate.now()) lowBalance(h)
            null -> Unit
        }
    }

    private suspend fun addFound(h: RenewalDetector.Renewal) {
        if (h.dueDate.isBefore(LocalDate.now())) return
        val existing = dao.renewals().filter { it.kind == h.kind && it.title.equals(h.title, ignoreCase = true) }
        if (existing.any { it.dueDate == h.dueDate.toString() }) return
        // A later date for the same thing means it was renewed: move the open entry forward.
        val open = existing.firstOrNull { !it.done && it.dueDate < h.dueDate.toString() }
        if (open != null) {
            dao.upsertRenewal(open.copy(dueDate = h.dueDate.toString(), amountPaise = h.amountPaise ?: open.amountPaise, lastNotifiedDate = null))
        } else if (existing.none { !it.done }) {
            dao.upsertRenewal(RenewalEntity(title = h.title, kind = h.kind, dueDate = h.dueDate.toString(), amountPaise = h.amountPaise, source = "SMS"))
        }
    }

    private suspend fun lowBalance(h: RenewalDetector.LowBalance) {
        val today = LocalDate.now().toString()
        if (prefs.getString("low_${h.wallet}", null) == today) return
        prefs.edit().putString("low_${h.wallet}", today).apply()
        val hide = settings.current().hideAmounts
        val bal = if (h.balancePaise <= 0) "" else if (hide) " (₹•••)" else " (${Money.formatInr(h.balancePaise, false)})"
        notifier.post(Notifier.Channel.BILLS, 7_900_000 + Math.floorMod(h.wallet.hashCode(), 1000), "${h.wallet} balance is low$bal", "Top it up before your next toll.")
    }

    /** Reads the last [months] of SMS for expiry dates only. Returns how many renewals exist afterwards. */
    suspend fun scanInbox(months: Int = 13): Int = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_SMS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return@withContext dao.renewals().size
        val since = System.currentTimeMillis() - months * 31L * 86_400_000L
        val sms = android.provider.Telephony.Sms.Inbox.CONTENT_URI
        context.contentResolver.query(sms, arrayOf("address", "body", "date"), "date > ?", arrayOf(since.toString()), "date ASC")?.use { c ->
            while (c.moveToNext()) {
                val sender = c.getString(0) ?: continue
                val body = c.getString(1) ?: continue
                runCatching { onMessage(sender, body, c.getLong(2), quiet = true) }
            }
        }
        prefs.edit().putBoolean("scanned", true).apply()
        dao.renewals().size
    }

    /** The first time only: looks back through the inbox so existing policies show up. */
    suspend fun scanOnce() { if (!prefs.getBoolean("scanned", false)) scanInbox() }

    suspend fun save(r: RenewalEntity) { dao.upsertRenewal(r.copy(title = r.title.trim())) }
    suspend fun delete(id: Long) {
        val old = dao.renewals().firstOrNull { it.id == id }
        dao.deleteRenewal(id)
        if (old != null) app.openfriday.ui.common.Undo.offer("Deleted ${old.title}") { dao.upsertRenewal(old) }
    }
    /** The reminders made for warranties. */
    suspend fun fromWarranty(): List<RenewalEntity> = dao.renewals().filter { it.source == "WARRANTY" }

    /** Marks it renewed until [next], or done for good when [next] is null. */
    suspend fun renewed(r: RenewalEntity, next: LocalDate?) {
        dao.upsertRenewal(if (next == null) r.copy(done = true) else r.copy(dueDate = next.toString(), lastNotifiedDate = null))
    }

    /** Due within [days] (overdue ones included), soonest first. */
    suspend fun dueWithin(days: Long): List<RenewalEntity> {
        val limit = LocalDate.now().plusDays(days).toString()
        return dao.renewals().filter { !it.done && it.dueDate <= limit }.sortedBy { it.dueDate }
    }

    /** Called once a day. */
    suspend fun remind() {
        val today = LocalDate.now()
        val hide = settings.current().hideAmounts
        for (r in dao.renewals()) {
            if (r.done || r.lastNotifiedDate == today.toString()) continue
            val due = runCatching { LocalDate.parse(r.dueDate) }.getOrNull() ?: continue
            val left = ChronoUnit.DAYS.between(today, due)
            val fire = left == r.remindDaysBefore.toLong() || left in listOf(3L, 1L, 0L) ||
                (left in 0..r.remindDaysBefore.toLong() && r.lastNotifiedDate == null) || (left < 0 && -left % 7 == 0L)
            if (!fire) continue
            val amount = r.amountPaise?.let { if (hide) " (₹•••)" else " (${Money.formatInr(it, false)})" }.orEmpty()
            notifier.post(
                Notifier.Channel.BILLS, (7_800_000 + r.id).toInt(),
                "${r.title}$amount " + when {
                    left < 0 -> "expired ${-left} day${if (left == -1L) "" else "s"} ago"
                    left == 0L -> "expires today"
                    left == 1L -> "expires tomorrow"
                    else -> "expires ${describe(due)}"
                },
                "Renew it in time. Tap to mark it renewed.", route = "renewals",
            )
            dao.upsertRenewal(r.copy(lastNotifiedDate = today.toString()))
        }
    }

    companion object {
        private val fmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
        fun describe(d: LocalDate): String = d.format(fmt) + if (d.year != LocalDate.now().year) " ${d.year}" else ""

        /** How long a renewal usually lasts, to suggest the next date. */
        fun nextPeriod(kind: String, from: LocalDate): LocalDate = when (kind) {
            "PUC", "VEHICLE_SERVICE" -> from.plusMonths(6)
            "SUBSCRIPTION" -> from.plusMonths(1)
            "PASSPORT" -> from.plusYears(10)
            "LICENCE" -> from.plusYears(20)
            else -> from.plusYears(1)
        }

        val kinds = listOf(
            "INSURANCE" to "Insurance", "PUC" to "PUC", "VEHICLE_SERVICE" to "Vehicle service", "LICENCE" to "Licence",
            "PASSPORT" to "Passport", "SUBSCRIPTION" to "Subscription", "OTHER" to "Other",
        )
    }
}
