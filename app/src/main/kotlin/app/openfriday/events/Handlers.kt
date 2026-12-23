package app.openfriday.events

import app.openfriday.assistant.NudgePrefs
import app.openfriday.context.ContextEngine
import app.openfriday.core.db.HealthDao
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.finance.Affordability
import app.openfriday.parsing.Money
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

/** Turns paise into text, or dots when amounts are hidden. */
private suspend fun SettingsRepository.rs(p: Long) = if (current().hideAmounts) "₹•••" else Money.formatInr(p, false)

/**
 * Reacts to payments as they arrive: a heads-up the first time this month's bills and usual spending need more
 * than the bank balance, and a plan for the month when the salary comes in.
 */
class MoneyEventHandler @Inject constructor(
    private val context: ContextEngine,
    private val notifier: Notifier,
    private val settings: SettingsRepository,
    private val nudges: NudgePrefs,
) : EventHandler {
    override val name = "money"
    override fun wants(e: FridayEvent) = e is FridayEvent.TransactionDetected && !e.quiet

    override suspend fun handle(e: FridayEvent) {
        val t = e as FridayEvent.TransactionDetected
        val p = nudges.get()
        if (!p.enabled || !p.spending) return
        val m = context.money()
        val cash = m.picture.cashPaise ?: return
        val v = Affordability.check(null, m.picture)
        val month = YearMonth.now().toString()
        if (t.debit && v.safePaise <= 0 && nudges.once("short_$month", 31)) {
            notifier.post(
                Notifier.Channel.BUDGETS, 3201, "Money is getting tight this month",
                "Bills still due (${settings.rs(m.picture.dueRestOfMonthPaise)}) and usual spending to month end need about all of your " +
                    "${settings.rs(cash)} balance. Tap to see what's due.",
                route = "due_month",
            )
        }
        val salary = !t.debit && (t.category?.contains("salary", true) == true ||
            (m.picture.typicalMonthPaise > 0 && t.amountPaise >= m.picture.typicalMonthPaise / 2 && t.amountPaise >= 2_000_000))
        if (salary && nudges.once("salary_$month", 20)) {
            notifier.post(
                Notifier.Channel.BUDGETS, 3202, "Money in: here's the month",
                "${settings.rs(m.picture.dueRestOfMonthPaise)} is still due for bills, SIPs and EMIs. About ${settings.rs(v.safePaise)} is safe to spend on extras.",
                route = "due_month",
            )
        }
    }
}

/** Short nights: says so as soon as the third short night syncs, not only in the next morning's nudge. */
class SleepEventHandler @Inject constructor(
    private val health: HealthDao,
    private val notifier: Notifier,
    private val nudges: NudgePrefs,
) : EventHandler {
    override val name = "sleep"
    override fun wants(e: FridayEvent) = e is FridayEvent.SleepUpdated

    override suspend fun handle(e: FridayEvent) {
        val s = e as FridayEvent.SleepUpdated
        val p = nudges.get()
        if (!p.enabled || !p.sleep) return
        if (s.date != LocalDate.now().toString()) return
        val last3 = health.dailySince(LocalDate.now().minusDays(2).toString()).mapNotNull { it.sleepMin }
        // Shares its "once" key with the morning nudge, so it's never said twice.
        if (last3.size == 3 && last3.all { it in 1 until 360 } && nudges.once("sleep", 3)) {
            notifier.post(
                Notifier.Channel.BRIEF, 3102, "3 short nights in a row",
                "Under 6 hours each. Want an earlier bedtime reminder tonight? Tap to set it in Sleep coach.", route = "health_detail/sleep",
            )
        }
    }
}

/** A bill coming up that the bank balance may not cover, after the other payments due before it. */
class BillEventHandler @Inject constructor(
    private val context: ContextEngine,
    private val notifier: Notifier,
    private val settings: SettingsRepository,
    private val nudges: NudgePrefs,
) : EventHandler {
    override val name = "bills"
    override fun wants(e: FridayEvent) = e is FridayEvent.BillDue

    override suspend fun handle(e: FridayEvent) {
        val b = e as FridayEvent.BillDue
        val amount = b.amountPaise ?: return
        if (!nudges.get().enabled) return
        val m = context.money()
        val cash = m.picture.cashPaise ?: return
        val dueDay = java.time.Instant.ofEpochMilli(b.dueAt).atZone(app.openfriday.core.TimeRange.zone).toLocalDate()
        val before = m.dueRest.filter { it.date < dueDay }.sumOf { it.amountPaise ?: 0L }
        if (cash - before < amount && nudges.once("bill_short_${b.billId}_${dueDay}", 40)) {
            notifier.post(
                Notifier.Channel.BILLS, (3300 + b.billId % 500).toInt(), "${b.name} may not be covered",
                "It's ${settings.rs(amount)}, due ${dueDay.dayOfMonth} ${dueDay.month.name.lowercase().replaceFirstChar(Char::uppercase).take(3)}. " +
                    "Your balance is ${settings.rs(cash)}, with ${settings.rs(before)} due before it.",
                route = "bills",
            )
        }
    }
}

/** A device came or went: starts or ends the wait before an offline alert. */
class DeviceEventHandler @Inject constructor(private val watch: app.openfriday.home.data.HomeWatch) : EventHandler {
    override val name = "devices"
    override fun wants(e: FridayEvent) = e is FridayEvent.DeviceStateChanged && e.online != null
    override suspend fun handle(e: FridayEvent) = watch.check()
}

/** A savings goal has slipped behind its plan: says so once a month, with what it takes to catch up. */
class GoalEventHandler @Inject constructor(
    private val notifier: Notifier,
    private val settings: SettingsRepository,
    private val nudges: NudgePrefs,
) : EventHandler {
    override val name = "goals"
    override fun wants(e: FridayEvent) = e is FridayEvent.GoalBehind

    override suspend fun handle(e: FridayEvent) {
        val g = e as FridayEvent.GoalBehind
        if (!nudges.get().goals || !nudges.once("goal_behind_${g.goalId}", 27)) return
        notifier.post(
            Notifier.Channel.BUDGETS, (7_600_000 + g.goalId).toInt(), "${g.name} is falling behind",
            "It's ${settings.rs(g.behindPaise)} short of where it should be by now." +
                (g.monthlyPaise?.takeIf { it > 0 }?.let { " About ${settings.rs(it)} a month from here still gets you there." } ?: ""),
            route = "goals",
        )
    }
}
