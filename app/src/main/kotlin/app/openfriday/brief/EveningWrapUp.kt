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
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.notify.Notifier
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.health.WeeklySummary
import app.openfriday.health.data.HealthPrefs
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** One evening message at the time the user picks: the day, a journal nudge if wanted, and on Sundays the whole week. */
@Singleton
class EveningScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    data class Config(val wrapUp: Boolean, val weeklyHealth: Boolean, val hour: Int, val journal: Boolean = false)

    private val prefs get() = context.getSharedPreferences("evening", Context.MODE_PRIVATE)
    fun config() = Config(prefs.getBoolean("wrap", true), prefs.getBoolean("weekly", true), prefs.getInt("hour", 21),
        app.openfriday.life.JournalPrompt.enabled(context))
    fun save(c: Config) {
        prefs.edit().putBoolean("wrap", c.wrapUp).putBoolean("weekly", c.weeklyHealth).putInt("hour", c.hour).apply()
        reschedule(ExistingWorkPolicy.REPLACE, LocalDateTime.now())
    }

    fun reschedule(policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP, from: LocalDateTime = LocalDateTime.now()) {
        val c = config()
        val wm = WorkManager.getInstance(context)
        if (!c.wrapUp && !c.weeklyHealth && !c.journal) { wm.cancelUniqueWork(WORK); return }
        val delay = BackgroundJobs.delayUntil(LocalTime.of(c.hour, 0), from)
            .plus(java.time.Duration.between(LocalDateTime.now(), from).coerceAtLeast(java.time.Duration.ZERO))
        wm.enqueueUniqueWork(WORK, policy, OneTimeWorkRequestBuilder<EveningWorker>().setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS).build())
    }

    companion object { const val WORK = "evening" }
}

@Singleton
class EveningBuilder @Inject constructor(
    private val transactions: TransactionDao,
    private val bills: RecurringBillDao,
    private val health: app.openfriday.health.data.HealthRepository,
    private val healthPrefs: HealthPrefs,
    private val healthDao: HealthDao,
    private val calendar: app.openfriday.life.CalendarRepository,
    private val life: app.openfriday.core.db.LifeDao,
    private val settings: SettingsRepository,
) {
    suspend fun wrapUp(): List<String> {
        val hide = settings.current().hideAmounts
        fun rs(p: Long) = if (hide) "₹•••" else "₹" + "%,d".format(p / 100)
        val today = LocalDate.now(TimeRange.zone)
        val day = TimeRange.day(today)
        val lines = mutableListOf<String>()
        val spent = transactions.spent(day.first, System.currentTimeMillis())
        val top = transactions.byCategory(day.first, System.currentTimeMillis()).firstOrNull()
        lines += if (spent > 0) "Spent ${rs(spent)} today" + (top?.name?.let { " (mostly $it)" } ?: "") + "." else "No spending today."
        val month = TimeRange.month()
        val prev = TimeRange.month(java.time.YearMonth.now(TimeRange.zone).minusMonths(1))
        val now = System.currentTimeMillis()
        fun map(l: List<app.openfriday.core.db.CategoryTotal>) = l.groupBy { it.name ?: "Other" }.mapValues { (_, v) -> v.sumOf { it.totalPaise } }
        app.openfriday.finance.SpendInsights.compare(
            map(transactions.byCategory(month.first, now)), map(transactions.byCategory(prev.first, minOf(prev.last, prev.first + (now - month.first)))), 1,
        ).firstOrNull()?.let { lines += if (hide) it.text.replace(Regex("₹[\\d,]+"), "₹•••") else it.text }
        health.today()?.let { d ->
            val goal = healthPrefs.goalsNow().steps
            d.steps?.let { s -> lines += "%,d steps".format(s) + if (s >= goal) ", goal done." else ", %,d short of your goal.".format(goal - s) }
        }
        val tomorrow = today.plusDays(1)
        val events = calendar.eventsOn(tomorrow).map { app.openfriday.life.CalendarRepository.describe(it) }
        val zone = java.time.ZoneId.systemDefault()
        val rem = life.openReminders().filter { java.time.Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == tomorrow }
            .map { "${app.openfriday.life.CalendarRepository.time(it.at)} ${it.text}" }
        val items = events + rem
        if (items.isNotEmpty()) lines += "Tomorrow: " + items.take(4).joinToString("; ") + "."
        val t0 = tomorrow.atStartOfDay(TimeRange.zone).toInstant().toEpochMilli()
        bills.dueBetween(t0, t0 + 86_400_000L - 1).takeIf { it.isNotEmpty() }?.let { b -> lines += "Due tomorrow: " + b.joinToString(", ") { it.name } + "." }
        return lines
    }

    suspend fun weeklyHealth(): List<WeeklySummary.Line> {
        val today = LocalDate.now(TimeRange.zone)
        val all = healthDao.dailySince(today.minusDays(13).toString())
        fun d(e: app.openfriday.core.db.HealthDailyEntity) = WeeklySummary.Day(e.steps, e.sleepMin, e.restingHr)
        val split = today.minusDays(6).toString()
        val g = healthPrefs.goalsNow()
        return WeeklySummary.summarize(all.filter { it.date >= split }.map(::d), all.filter { it.date < split }.map(::d), g.steps, g.sleepMin)
    }
}

@HiltWorker
class EveningWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val scheduler: EveningScheduler,
    private val builder: EveningBuilder,
    private val notifier: Notifier,
    private val smarts: app.openfriday.assistant.Smarts,
    private val journal: app.openfriday.life.JournalStore,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = scheduler.config()
        val sunday = LocalDate.now(TimeRange.zone).dayOfWeek == DayOfWeek.SUNDAY
        val day = if (c.wrapUp) builder.wrapUp() else emptyList()
        val week = if (sunday) weekLines(c.weeklyHealth) else emptyList()
        val written = journal.wroteToday()
        val nudge = if (c.journal && !written) "How was today? Say \"Friday, journal …\" or tap to write." else null
        val lines = day + (if (week.isNotEmpty()) listOf("This week") + week else emptyList()) + listOfNotNull(nudge)
        if (lines.isNotEmpty()) notifier.post(
            Notifier.Channel.BRIEF, 3002, if (week.isNotEmpty()) "Your day and your week" else if (day.isNotEmpty()) "Your day, wrapped up" else "How was today?",
            if (day.isEmpty() && week.isNotEmpty()) week.first() else lines.first(),
            route = if (week.isNotEmpty()) "life_review" else if (nudge != null) "journal" else "today", bigText = lines.joinToString("\n"),
        )
        scheduler.reschedule(ExistingWorkPolicy.APPEND_OR_REPLACE, LocalDateTime.now().plusMinutes(5))
        return Result.success()
    }

    /** The week in review, the heart-rate trend it doesn't have, and what the journal said. */
    private suspend fun weekLines(health: Boolean): List<String> {
        val review = runCatching { smarts.weeklyReviewLines() }.getOrDefault(emptyList())
        val body = if (health) builder.weeklyHealth().filter { h -> review.none { it.startsWith(h.label, true) } }
            .map { "${it.label}: ${it.value}" + (it.change?.let { ch -> " ($ch)" } ?: "") } else emptyList()
        val notes = journal.thisWeek()?.let { listOf(app.openfriday.assistant.Journal.spoken(it)) }.orEmpty()
        return review + body + notes
    }
}
