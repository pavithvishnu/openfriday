package app.openfriday.brief

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.openfriday.core.BackgroundJobs
import app.openfriday.core.TimeRange
import app.openfriday.core.db.BudgetDao
import app.openfriday.core.db.MerchantDao
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.AppSettings
import app.openfriday.core.settings.BriefCard
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.parsing.BriefComposer
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Schedules the morning brief for the time the user picks in settings (default 7:30 AM). */
@Singleton
class MorningBriefScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    fun reschedule(settings: AppSettings, replace: Boolean) =
        reschedule(settings, if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, java.time.LocalDateTime.now())

    fun reschedule(settings: AppSettings, policy: ExistingWorkPolicy, from: java.time.LocalDateTime) {
        val wm = WorkManager.getInstance(context)
        if (!settings.briefEnabled) {
            wm.cancelUniqueWork(WORK)
            return
        }
        val delay = BackgroundJobs.delayUntil(LocalTime.of(settings.briefHour, settings.briefMinute), from)
            .plus(java.time.Duration.between(java.time.LocalDateTime.now(), from).coerceAtLeast(java.time.Duration.ZERO))
        val req = OneTimeWorkRequestBuilder<MorningBriefWorker>()
            .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
            .build()
        wm.enqueueUniqueWork(WORK, policy, req)
    }

    companion object { const val WORK = "morning_brief" }
}

/** Builds the brief from the database and posts it, then books tomorrow's run. */
@Singleton
class MorningBriefBuilder @Inject constructor(
    private val transactions: TransactionDao,
    private val budgets: BudgetDao,
    private val bills: RecurringBillDao,
    private val health: app.openfriday.health.data.HealthRepository,
    private val portfolio: app.openfriday.core.db.PortfolioDao,
    private val calendar: app.openfriday.life.CalendarRepository,
    private val life: app.openfriday.core.db.LifeDao,
    private val renewals: app.openfriday.life.Renewals,
    private val world: app.openfriday.assistant.WorldRepository,
    private val accounts: app.openfriday.core.db.AccountDao,
) {
    suspend fun build(settings: AppSettings): BriefComposer.Brief {
        val today = LocalDate.now(TimeRange.zone)
        val yesterday = TimeRange.day(today.minusDays(1))
        val month = TimeRange.month()
        val yesterdaySpent = transactions.spent(yesterday.first, yesterday.last)
        val topCategory = transactions.byCategory(yesterday.first, yesterday.last).firstOrNull()?.name
        val monthSpent = transactions.spent(month.first, System.currentTimeMillis())
        val overall = budgets.overall()?.limitPaise
        val over80 = budgets.all().filter { it.categoryId != null }.mapNotNull { b ->
            val spent = transactions.spentInCategory(b.categoryId!!, month.first, month.last)
            if (b.limitPaise > 0 && spent * 100 >= b.limitPaise * b.alertAtPct) b to spent else null
        }
        val catNames = transactions.byCategory(month.first, month.last).associate { it.categoryId to (it.name ?: "Other") }
        val now = System.currentTimeMillis()
        val due = bills.dueBetween(now - 45 * 86_400_000L, now + settings.billReminderDays.coerceAtLeast(3) * 86_400_000L)

        val brief = BriefComposer.compose(
            BriefComposer.Input(
                yesterdaySpentPaise = yesterdaySpent,
                yesterdayTopCategory = topCategory,
                monthSpentPaise = monthSpent,
                monthBudgetPaise = overall,
                budgetsOver80 = if (BriefCard.BUDGET in settings.briefCards) {
                    over80.map { (b, s) -> BriefComposer.BudgetLine(catNames[b.categoryId] ?: "A category", s, b.limitPaise) }
                } else emptyList(),
                billsDueSoon = if (BriefCard.BILLS in settings.briefCards) {
                    due.map { BriefComposer.BillDue(it.name, it.amountPaise, it.nextDue) } +
                        renewals.dueWithin(settings.billReminderDays.coerceAtLeast(3).toLong()).map {
                            BriefComposer.BillDue(it.title + " renewal", it.amountPaise,
                                java.time.LocalDate.parse(it.dueDate).atStartOfDay(TimeRange.zone).toInstant().toEpochMilli())
                        }
                } else emptyList(),
                hideAmounts = settings.hideAmounts,
                zone = TimeRange.zone,
            ),
        )
        val lines = brief.lines.toMutableList()
        if (BriefCard.YESTERDAY !in settings.briefCards) lines.removeAt(0)
        if (BriefCard.BUDGET !in settings.briefCards && lines.isNotEmpty() && lines[0].startsWith("This month")) lines.removeAt(0)
        if (BriefCard.CALENDAR in settings.briefCards) calendarLine(today)?.let { lines.add(0, it) }
        if (BriefCard.WEATHER in settings.briefCards) weatherLine()?.let { lines.add(if (BriefCard.CALENDAR in settings.briefCards && lines.isNotEmpty()) 1 else 0, it) }
        if (BriefCard.BALANCE in settings.briefCards && !settings.hideAmounts) balanceLine()?.let { lines += it }
        if (BriefCard.NET_WORTH in settings.briefCards && !settings.hideAmounts) netWorthLine()?.let { lines += it }
        if (BriefCard.HEALTH in settings.briefCards) healthLine()?.let { lines += it }
        if (BriefCard.NEWS in settings.briefCards) newsLine()?.let { lines += it }
        return brief.copy(lines = lines.ifEmpty { listOf("Have a good day.") })
    }

    private suspend fun calendarLine(today: LocalDate): String? {
        val events = calendar.eventsOn(today)
        val zone = java.time.ZoneId.systemDefault()
        val rem = life.openReminders().filter { java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == today }
        val items = events.map { app.openfriday.life.CalendarRepository.describe(it) } + rem.map { "${app.openfriday.life.CalendarRepository.time(it.at)} ${it.text}" }
        if (items.isEmpty()) return if (calendar.hasPermission()) "Calendar is free today." else null
        return "Today: " + items.take(4).joinToString("; ") + if (items.size > 4) " and ${items.size - 4} more." else "."
    }

    private suspend fun weatherLine(): String? = runCatching {
        val w = kotlinx.coroutines.withTimeoutOrNull(8000) { world.weather() } ?: return null
        val f = w.forecast
        val d = f.days.firstOrNull()
        buildString {
            append("Weather" + (w.place?.let { " in $it" } ?: "") + ": ")
            append("%.0f°, ".format(f.temp) + app.openfriday.assistant.OpenMeteo.describe(f.code).lowercase())
            d?.let { append("; high %.0f°, low %.0f°".format(it.max, it.min)); it.rainChance?.takeIf { c -> c >= 20 }?.let { c -> append(", $c% chance of rain") } }
            f.aqi?.let { append(". Air quality $it") }
            append(".")
        }
    }.getOrNull()

    private suspend fun newsLine(): String? = runCatching {
        val (_, items) = kotlinx.coroutines.withTimeoutOrNull(8000) { world.news(app.openfriday.assistant.NewsScope.TOP) } ?: return null
        if (items.isEmpty()) null else "News: " + items.take(3).joinToString("; ") { it.title } + "."
    }.getOrNull()

    private suspend fun balanceLine(): String? {
        val withBal = accounts.all().filter { it.balancePaise != null }.sortedByDescending { it.balanceAt ?: 0 }
        if (withBal.isEmpty()) return null
        return "Balances: " + withBal.take(4).joinToString(", ") { a ->
            (a.bank ?: a.name) + (a.last4?.let { " ··$it" } ?: "") + " ₹" + "%,.0f".format(a.balancePaise!! / 100.0)
        } + "."
    }

    private suspend fun healthLine(): String? {
        val d = health.today() ?: return null
        val r = health.readiness(d)
        val parts = listOfNotNull(
            d.sleepMin?.let { "Slept ${app.openfriday.health.formatMinutes(it)}" + (d.sleepScore?.let { s -> " (score $s)" } ?: "") },
            d.restingHr?.let { "resting heart rate $it" },
        )
        if (parts.isEmpty()) return null
        return parts.joinToString(", ") + (r?.let { "; ${it.text}." } ?: ".")
    }

    private suspend fun netWorthLine(): String? {
        val snaps = portfolio.allSnapshots().takeLast(2)
        if (snaps.size < 2) return null
        val (a, b) = snaps
        val change = (b.assetsPaise - b.liabilitiesPaise) - (a.assetsPaise - a.liabilitiesPaise)
        if (change == 0L) return null
        val r = kotlin.math.abs(change) / 100.0
        return "Net worth " + (if (change > 0) "up" else "down") + " ₹" + "%,.0f".format(r) + " since the last update."
    }
}

@HiltWorker
class MorningBriefWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val settings: SettingsRepository,
    private val builder: MorningBriefBuilder,
    private val notifier: Notifier,
    private val scheduler: MorningBriefScheduler,
    private val healthRepo: app.openfriday.health.data.HealthRepository,
    private val healthSource: app.openfriday.health.data.HealthConnectSource,
    private val smarts: app.openfriday.assistant.Smarts,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val s = settings.current()
        // Pull last night's sleep first when background health access is on.
        runCatching { if (healthSource.canReadInBackground()) healthRepo.sync() }
        if (s.briefEnabled) {
            val brief = builder.build(s)
            notifier.post(
                Notifier.Channel.BRIEF, 3001, brief.title, brief.lines.first(),
                route = "today", bigText = brief.lines.joinToString("\n"),
            )
        }
        runCatching { smarts.morningNudges() }
        // Book tomorrow. Using a one-time job each day keeps the time exact to the minute the user chose.
        // APPEND_OR_REPLACE queues it behind this run instead of cancelling it; starting from a few minutes ahead
        // avoids a second brief today if this run fired a moment early.
        scheduler.reschedule(s, ExistingWorkPolicy.APPEND_OR_REPLACE, java.time.LocalDateTime.now().plusMinutes(5))
        return Result.success()
    }
}
