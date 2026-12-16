package app.openfriday.report

import android.content.Context
import app.openfriday.core.TimeRange
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.db.TransactionRow
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.parsing.Money
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** A month of money in one place: spending against last month, where it went, income, and what renews by itself. */
data class MonthReport(
    val month: YearMonth,
    val spentPaise: Long,
    val prevSpentPaise: Long,
    val incomePaise: Long,
    val categories: List<Line>,
    val merchants: List<Line>,
    val biggest: TransactionRow?,
    val spendDays: Int,
    val days: Int,
    val subscriptions: List<Autopay>,
    val mandates: List<Autopay>,
) {
    data class Line(val name: String, val paise: Long, val prevPaise: Long = 0, val count: Int = 0)
    data class Autopay(val name: String, val paise: Long?, val cycle: String, val note: String)

    val savedPaise: Long get() = incomePaise - spentPaise
    /** Subscriptions and autopays as a monthly cost. */
    val autopayMonthlyPaise: Long get() = subscriptions.sumOf { a ->
        val p = a.paise ?: 0
        when (a.cycle) { "WEEKLY" -> p * 52 / 12; "QUARTERLY" -> p / 3; "YEARLY" -> p / 12; else -> p }
    }
}

@Singleton
class MonthlyReports @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transactions: TransactionDao,
    private val bills: RecurringBillDao,
    private val notifier: Notifier,
    private val settings: SettingsRepository,
) {
    private val prefs get() = context.getSharedPreferences("month_report", Context.MODE_PRIVATE)

    suspend fun build(month: YearMonth): MonthReport {
        val range = TimeRange.month(month)
        val end = minOf(range.last, System.currentTimeMillis())
        val prev = TimeRange.month(month.minusMonths(1))
        val rows = transactions.observeRows(range.first, range.last).first()
        val prevByCat = transactions.byCategory(prev.first, prev.last).associate { (it.name ?: "Other") to it.totalPaise }
        val categories = transactions.byCategory(range.first, range.last).map {
            val n = it.name ?: "Other"
            MonthReport.Line(n, it.totalPaise, prevByCat[n] ?: 0)
        }
        val debits = rows.filter { it.direction == "DEBIT" && !it.isTransfer }
        val merchants = debits.groupBy { it.merchantName ?: it.note ?: "Unknown" }
            .map { (n, l) -> MonthReport.Line(n, l.sumOf { it.amountPaise }, count = l.size) }
            .sortedByDescending { it.paise }.take(5)
        val income = rows.filter { it.direction == "CREDIT" && !it.isTransfer }.sumOf { it.amountPaise }
        val zone = TimeRange.zone
        val spendDays = debits.map { Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate() }.distinct().size
        val days = if (month == YearMonth.now(zone)) LocalDate.now(zone).dayOfMonth else month.lengthOfMonth()

        val subs = bills.all().filter { it.active && it.kind != "CARD_DUE" }.map {
            MonthReport.Autopay(it.name, it.amountPaise, it.cycle, if (it.origin == "DETECTED") "found in your spending" else "added by you")
        }.sortedByDescending { it.paise ?: 0 }

        // Autopay mandates (UPI AutoPay, NACH, ACH, standing instructions) in the last 90 days.
        val since = end - 90L * 86_400_000L
        val mandateWords = Regex("mandate|\\bn?ach\\b|autopay|auto[- ]?debit|standing instruction|\\bSI\\b|e-?mandate|\\bUMRN\\b", RegexOption.IGNORE_CASE)
        val recent = transactions.observeRows(since, end).first()
        val subNames = subs.map { it.name.lowercase() }.toSet()
        val mandates = recent.filter { it.direction == "DEBIT" && listOfNotNull(it.note, it.refNo).any { s -> mandateWords.containsMatchIn(s) } }
            .groupBy { it.merchantName ?: "Autopay" }
            .filterKeys { it.lowercase() !in subNames }
            .map { (n, l) ->
                val last = l.maxBy { it.occurredAt }
                MonthReport.Autopay(n, last.amountPaise, "MONTHLY", "${l.size} payment${if (l.size == 1) "" else "s"} in 90 days")
            }

        return MonthReport(
            month = month, spentPaise = transactions.spent(range.first, end), prevSpentPaise = transactions.spent(prev.first, prev.last),
            incomePaise = income, categories = categories, merchants = merchants,
            biggest = debits.maxByOrNull { it.amountPaise }, spendDays = spendDays, days = days,
            subscriptions = subs, mandates = mandates,
        )
    }

    /** On the 1st (or the first run after it), sends last month's report as a notification, once. */
    suspend fun notifyIfDue() {
        val today = LocalDate.now(TimeRange.zone)
        if (today.dayOfMonth > 5) return
        val last = YearMonth.from(today).minusMonths(1)
        if (prefs.getString("sent", null) == last.toString()) return
        val r = build(last)
        prefs.edit().putString("sent", last.toString()).apply()
        if (r.spentPaise <= 0 && r.incomePaise <= 0) return
        val hide = settings.current().hideAmounts
        notifier.post(
            Notifier.Channel.BRIEF, 7_700_000, "Your ${monthName(last)} money report",
            summary(r, hide), route = "month_report", bigText = summary(r, hide),
        )
    }

    companion object {
        private val fmt = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)
        fun monthName(m: YearMonth): String = m.format(fmt) + if (m.year != YearMonth.now().year) " ${m.year}" else ""

        fun summary(r: MonthReport, hide: Boolean): String {
            fun rs(p: Long) = if (hide) "₹•••" else Money.formatInr(p, false)
            val parts = mutableListOf("Spent ${rs(r.spentPaise)}")
            if (r.prevSpentPaise > 0) {
                val pct = ((r.spentPaise - r.prevSpentPaise) * 100 / r.prevSpentPaise)
                parts[0] += if (pct >= 0) ", $pct% more than the month before" else ", ${-pct}% less than the month before"
            }
            r.categories.firstOrNull()?.let { parts += "most on ${it.name} (${rs(it.paise)})" }
            if (r.incomePaise > 0) parts += "saved ${rs(r.savedPaise)} of ${rs(r.incomePaise)} coming in"
            if (r.subscriptions.isNotEmpty()) parts += "${r.subscriptions.size} subscriptions cost about ${rs(r.autopayMonthlyPaise)} a month"
            return parts.joinToString("; ") + "."
        }
    }
}
