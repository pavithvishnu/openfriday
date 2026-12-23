package app.openfriday.expenses.recurring

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.RecurringBillEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.parsing.Money
import app.openfriday.parsing.Payment
import app.openfriday.parsing.RecurringDetector
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Once a day: finds new recurring bills and subscriptions in the last year of spending, moves paid bills on,
 * asks about overdue ones, and reminds the user about bills due in the next few days.
 */
@HiltWorker
class DailyMaintenanceWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val notifier: Notifier,
    private val owed: app.openfriday.expenses.ui.MoneyOwed,
    private val renewals: app.openfriday.life.Renewals,
    private val reports: app.openfriday.report.MonthlyReports,
    private val goals: app.openfriday.portfolio.data.GoalTracker,
    private val epf: app.openfriday.portfolio.data.EpfSync,
    private val nudges: app.openfriday.portfolio.data.PortfolioNudges,
    private val bus: app.openfriday.events.EventBus,
    private val expenses: app.openfriday.expenses.data.ExpenseRepository,
    private val smallPayments: app.openfriday.expenses.capture.SmallPayments,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        detectRecurring()
        runCatching { expenses.settlePaidBills() }
        runCatching { checkOverdue() }
        remind()
        runCatching { owed.matchCredits() }
        runCatching { renewals.scanOnce(); renewals.remind() }
        runCatching { reports.notifyIfDue() }
        runCatching { goals.checkMilestones() }
        runCatching {
            goals.fallingBehind().forEach { bus.publish(app.openfriday.events.FridayEvent.goalBehind(it.goal.id, it.goal.name, -(it.pace.aheadPaise ?: 0L), it.pace.monthlyNoReturnPaise)) }
        }
        runCatching { epf.scanOnce() }
        runCatching { nudges.run() }
        runCatching { smallPayments.warnIfNeeded() }
        return Result.success()
    }

    private suspend fun detectRecurring() {
        val since = System.currentTimeMillis() - 400L * DAY
        val merchants = db.merchants().all().associateBy { it.id }
        val payments = db.transactions().debitsSince(since).mapNotNull { t ->
            val m = merchants[t.merchantId] ?: return@mapNotNull null
            Payment(m.key, m.displayName, t.amountPaise, t.occurredAt)
        }
        for (c in RecurringDetector.detect(payments)) {
            val merchant = db.merchants().byKey(c.merchantKey) ?: continue
            val existing = db.bills().byMerchant(merchant.id)
            if (existing == null) {
                db.bills().insert(
                    RecurringBillEntity(
                        name = c.merchantName, amountPaise = c.amountPaise, cycle = c.cycle.name, nextDue = c.nextDueAt,
                        merchantId = merchant.id, kind = "SUBSCRIPTION", origin = "DETECTED",
                    ),
                )
            } else if (existing.origin == "DETECTED" && (existing.active || prefs.getBoolean("stopped_${existing.id}", false)) && c.nextDueAt > existing.nextDue) {
                // A new payment also brings back one that was paused because it looked stopped.
                prefs.edit().remove("stopped_${existing.id}").apply()
                db.bills().update(existing.copy(active = true, nextDue = c.nextDueAt, amountPaise = c.amountPaise, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    private val prefs get() = applicationContext.getSharedPreferences("bill_days", Context.MODE_PRIVATE)

    /**
     * Bills whose date passed with no matching payment: asks once whether it was paid and leaves it overdue. A
     * subscription Friday found by itself that stays unpaid for a whole cycle has probably ended, so it's paused.
     */
    private suspend fun checkOverdue() {
        val zone = ZoneId.systemDefault()
        val today = java.time.LocalDate.now(zone)
        val hide = settings.current().hideAmounts
        for (b in db.bills().all().filter { it.active }) {
            val due = Instant.ofEpochMilli(b.nextDue).atZone(zone).toLocalDate()
            if (!due.isBefore(today)) continue
            val id = (7_000_000 + b.id).toInt()
            if (b.origin == "DETECTED" && app.openfriday.finance.BillDates.next(due, b.cycle).plusDays(3).isBefore(today)) {
                db.bills().update(b.copy(active = false, updatedAt = System.currentTimeMillis()))
                prefs.edit().putBoolean("stopped_${b.id}", true).apply()
                notifier.post(Notifier.Channel.BILLS, id, "${b.name} looks stopped", "No payment for a whole cycle, so I paused its reminders. Tap to change that.", route = "bills")
            } else if (prefs.getLong("asked_${b.id}", 0L) != b.nextDue) {
                prefs.edit().putLong("asked_${b.id}", b.nextDue).apply()
                val amount = b.amountPaise?.let { if (hide) " (₹•••)" else " (${Money.formatInr(it, false)})" }.orEmpty()
                notifier.post(Notifier.Channel.BILLS, id, "Did you pay ${b.name}$amount?",
                    "It was due and I haven't seen a payment. Tap to mark it paid; until then it stays overdue.", route = "bills")
            }
        }
    }

    private suspend fun remind() {
        val s = settings.current()
        val now = System.currentTimeMillis()
        val fmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH).withZone(ZoneId.systemDefault())
        db.bills().dueBetween(now, now + s.billReminderDays * DAY).forEach { b ->
            bus.publish(app.openfriday.events.FridayEvent.bill(b.id, b.name, b.amountPaise, b.nextDue))
        }
        db.bills().dueBetween(now, now + s.billReminderDays * DAY).filter { it.remindedForDue != it.nextDue }.forEach { b ->
            val amount = b.amountPaise?.let { if (s.hideAmounts) " (₹•••)" else " (${Money.formatInr(it, false)})" }.orEmpty()
            notifier.post(
                Notifier.Channel.BILLS, (7_000_000 + b.id).toInt(),
                "${b.name}$amount due ${fmt.format(Instant.ofEpochMilli(b.nextDue))}",
                if (b.kind == "CARD_DUE") "Credit card payment reminder." else "Upcoming bill reminder.",
                route = "bills",
            )
            db.bills().update(b.copy(remindedForDue = b.nextDue, updatedAt = now))
        }
    }

    companion object { private const val DAY = 86_400_000L }
}
