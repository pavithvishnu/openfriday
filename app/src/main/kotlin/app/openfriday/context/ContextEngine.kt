package app.openfriday.context

import app.openfriday.core.TimeRange
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.PortfolioDao
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.finance.Affordability
import app.openfriday.finance.Loans
import app.openfriday.parsing.Money
import app.openfriday.finance.SipTracker
import app.openfriday.portfolio.data.GoalTracker
import app.openfriday.portfolio.data.PortfolioRepository
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

/** One payment due this month: a bill, card due, subscription, SIP or EMI. */
data class DueItem(val title: String, val amountPaise: Long?, val date: LocalDate, val kind: String, val note: String? = null) {
    /** SIPs and EMIs go out by themselves, so a past date means paid; everything else stays due until it is marked paid. */
    val automatic get() = kind == "SIP" || kind == "EMI"
    val route get() = when (kind) { "SIP" -> "invest"; "EMI" -> "loans"; "Renewal", "Warranty" -> "renewals"; "Subscription" -> "subscriptions"; else -> "bills" }
}

/** Bills, SIPs and EMIs for the current month (shared by the "This month's payments" screen and the context engine). */
class DueList @Inject constructor(private val bills: RecurringBillDao, private val portfolio: PortfolioDao, private val life: app.openfriday.core.db.LifeDao) {
    suspend fun thisMonth(today: LocalDate = LocalDate.now(TimeRange.zone)): List<DueItem> {
        val end = today.withDayOfMonth(today.lengthOfMonth())
        val out = mutableListOf<DueItem>()
        bills.all().filter { it.active }.forEach { b ->
            val d = Instant.ofEpochMilli(b.nextDue).atZone(TimeRange.zone).toLocalDate()
            if (d <= end) out += DueItem(b.name, b.amountPaise, d, if (b.kind == "CARD_DUE") "Card" else if (b.kind == "SUBSCRIPTION") "Subscription" else "Bill")
        }
        val holdings = portfolio.allHoldings().associateBy { it.id }
        val purchases = portfolio.allTxns().filter { it.type == "SIP" || it.type == "BUY" }.map { SipTracker.Purchase(it.holdingId, LocalDate.parse(it.date), it.amountPaise) }
        SipTracker.detect(purchases, today).forEach { s ->
            val d = if (s.nextDate.monthValue == today.monthValue) s.nextDate else today.withDayOfMonth(minOf(s.dayOfMonth, today.lengthOfMonth()))
            out += DueItem("SIP · " + (holdings[s.holdingId]?.name ?: "Fund"), s.amountPaise, d, "SIP", if (s.missed) "missed last time" else null)
        }
        portfolio.allLiabilities().forEach { l ->
            val start = LocalDate.parse(l.start)
            if (Loans.monthsPaid(start, today) < l.tenureMonths) out += DueItem("EMI · ${l.name}", l.emiPaise, today.withDayOfMonth(minOf(start.dayOfMonth, today.lengthOfMonth())), "EMI")
        }
        return out.sortedBy { it.date }
    }

    /** Everything for the Due page: overdue and this month's payments, the next two weeks, and renewals and warranty ends in 45 days. */
    suspend fun everything(today: LocalDate = LocalDate.now(TimeRange.zone)): List<DueItem> {
        val next = today.plusMonths(1).withDayOfMonth(1)
        val soon = if (today.plusDays(14) >= next) thisMonth(next).filter { it.date >= next && it.date <= today.plusDays(14) } else emptyList()
        val renewals = life.renewals().filter { !it.done }.mapNotNull { r ->
            val d = runCatching { LocalDate.parse(r.dueDate) }.getOrNull()?.takeIf { it <= today.plusDays(45) } ?: return@mapNotNull null
            DueItem(r.title, null, d, if (r.source == "WARRANTY") "Warranty" else "Renewal")
        }
        return (thisMonth(today) + soon + renewals).distinctBy { it.title to it.date }.sortedBy { it.date }
    }
}

/**
 * The Personal Context Engine: one place that gathers what Friday knows about the person across money, plans and
 * goals, so a question like "can I afford a laptop this month?" is answered from all of it together.
 *
 * Everything here is personal and stays on the phone: [promptLines] is only for the on-device model, and nothing
 * from this class is ever passed to a cloud model.
 */
@Singleton
class ContextEngine @Inject constructor(
    private val db: AppDatabase,
    private val portfolio: PortfolioRepository,
    private val goals: GoalTracker,
    private val dues: DueList,
) {
    /** Where each number came from, so answers can say so. */
    data class MoneyContext(
        val picture: Affordability.Picture,
        val dueRest: List<DueItem>,
        val goalsBehind: List<String>,
        val cashAsOf: Long?,
    )

    suspend fun money(): MoneyContext {
        val today = LocalDate.now(TimeRange.zone)
        val month = YearMonth.from(today)
        val tx = db.transactions()
        val (from, to) = TimeRange.month(month).let { it.first to it.last }
        val spent = tx.spent(from, to)
        // Typical month: average of the last three full months that had any spending.
        val past = (1..3L).map { m -> TimeRange.month(month.minusMonths(m)).let { r -> tx.spent(r.first, r.last) } }.filter { it > 0 }
        val typical = if (past.isNotEmpty()) past.average().toLong() else if (today.dayOfMonth >= 7) spent * month.lengthOfMonth() / today.dayOfMonth else 0L
        val accounts = db.accounts().all().filter { (it.type == "BANK" || it.type == "WALLET") && it.balancePaise != null }
        val cash = if (accounts.isEmpty()) null else portfolio.state().cashPaise
        val dueRest = dues.thisMonth(today).filter { it.date >= today }
        val progress = runCatching { goals.progress() }.getOrDefault(emptyList())
        val goalsMonthly = progress.filter { it.pace.fraction < 1.0 }.sumOf { it.pace.monthlyNoReturnPaise ?: 0L }
        val behind = progress.filter { (it.pace.aheadPaise ?: 0L) < 0 }.map { it.goal.name }
        val picture = Affordability.Picture(
            cashPaise = cash,
            spentThisMonthPaise = spent,
            typicalMonthPaise = typical,
            dueRestOfMonthPaise = dueRest.sumOf { it.amountPaise ?: 0L },
            goalsMonthlyPaise = goalsMonthly,
            budgetPaise = db.budgets().overall()?.limitPaise,
            dayOfMonth = today.dayOfMonth,
            daysInMonth = month.lengthOfMonth(),
        )
        return MoneyContext(picture, dueRest, behind, accounts.mapNotNull { it.balanceAt }.minOrNull())
    }

    /** Short lines for the on-device model's view of the person's money picture. */
    suspend fun promptLines(): String = runCatching {
        val m = money()
        val v = Affordability.check(null, m.picture)
        buildString {
            m.picture.cashPaise?.let { appendLine("Bank and wallet balance: ${Money.formatInr(it, false)}") }
            if (m.dueRest.isNotEmpty()) appendLine("Still due this month: ${Money.formatInr(m.picture.dueRestOfMonthPaise, false)} (" +
                m.dueRest.take(5).joinToString { "${it.title} ${it.date.dayOfMonth}" } + ")")
            if (m.picture.typicalMonthPaise > 0) appendLine("Typical monthly spending: ${Money.formatInr(m.picture.typicalMonthPaise, false)}")
            if (v.level != Affordability.Level.UNKNOWN) appendLine("Safe to spend on extras for the rest of this month: ${Money.formatInr(v.safePaise, false)}")
            if (m.goalsBehind.isNotEmpty()) appendLine("Goals behind schedule: ${m.goalsBehind.joinToString()}")
        }
    }.getOrDefault("")
}
