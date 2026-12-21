package app.openfriday.expenses.recurring

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.RecurringBillEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.parsing.Cycle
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
 * Once a day: finds new recurring bills and subscriptions in the last year of spending, rolls past due dates
 * forward, and reminds the user about bills due in the next few days.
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
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        detectRecurring()
        rollForward()
        remind()
        runCatching { owed.matchCredits() }
        runCatching { renewals.scanOnce(); renewals.remind() }
        runCatching { reports.notifyIfDue() }
        runCatching { goals.checkMilestones() }
        runCatching { epf.scanOnce() }
        runCatching { nudges.run() }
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
            } else if (existing.origin == "DETECTED" && existing.active && c.nextDueAt > existing.nextDue) {
                db.bills().update(existing.copy(nextDue = c.nextDueAt, amountPaise = c.amountPaise, updatedAt = System.currentTimeMillis()))
            }
        }
    }

    /** A due date more than a day in the past moves to the next cycle (card dues wait for the next statement SMS). */
    private suspend fun rollForward() {
        val now = System.currentTimeMillis()
        db.bills().all().filter { it.active && it.kind != "CARD_DUE" && it.nextDue < now - DAY }.forEach { b ->
            val cycle = runCatching { Cycle.valueOf(b.cycle) }.getOrDefault(Cycle.MONTHLY)
            var next = Instant.ofEpochMilli(b.nextDue).atZone(ZoneId.systemDefault())
            while (next.toInstant().toEpochMilli() < now - DAY) {
                next = when (cycle) {
                    Cycle.WEEKLY -> next.plusWeeks(1)
                    Cycle.MONTHLY -> next.plusMonths(1)
                    Cycle.QUARTERLY -> next.plusMonths(3)
                    Cycle.YEARLY -> next.plusYears(1)
                }
            }
            db.bills().update(b.copy(nextDue = next.toInstant().toEpochMilli(), updatedAt = now))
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
