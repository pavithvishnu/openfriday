package app.openfriday.wear

import android.content.Context
import app.openfriday.core.TimeRange
import app.openfriday.core.db.BudgetDao
import app.openfriday.core.db.CategoryDao
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.health.data.HealthPrefs
import app.openfriday.portfolio.data.PortfolioRepository
import app.openfriday.wearproto.WatchCategory
import app.openfriday.wearproto.WatchSummary
import app.openfriday.wearproto.WearJson
import app.openfriday.wearproto.WearPaths
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Builds the watch summary and publishes it as a DataItem the watch app, tiles and complications read. */
@Singleton
class WatchSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transactions: TransactionDao,
    private val budgets: BudgetDao,
    private val bills: RecurringBillDao,
    private val categories: CategoryDao,
    private val health: HealthDao,
    private val healthPrefs: HealthPrefs,
    private val portfolio: PortfolioRepository,
    private val settings: SettingsRepository,
    private val home: app.openfriday.home.data.HomeRepository,
    private val calendar: app.openfriday.life.CalendarRepository,
    private val life: app.openfriday.core.db.LifeDao,
    private val renewals: dagger.Lazy<app.openfriday.life.Renewals>,
    private val habitStore: app.openfriday.life.HabitStore,
) {
    /** Events and reminders in the next 24 hours, then renewals due within a week. */
    private suspend fun upNext(now: Long): List<String> {
        val day = now + 86_400_000L
        val timed = runCatching { calendar.events(now, day) }.getOrDefault(emptyList()).filter { !it.allDay || it.begin <= now + 12 * 3600_000L }
            .map { it.begin to (if (it.allDay) "${it.title} (all day)" else "${app.openfriday.life.CalendarRepository.time(it.begin)} ${it.title}") } +
            life.openReminders().filter { it.at in (now - 3600_000L)..day }.map { it.at to "${app.openfriday.life.CalendarRepository.time(it.at)} ${it.text}" }
        val today = java.time.LocalDate.now()
        val ren = runCatching { renewals.get().dueWithin(7) }.getOrDefault(emptyList()).map { r ->
            val left = java.time.temporal.ChronoUnit.DAYS.between(today, java.time.LocalDate.parse(r.dueDate))
            r.title + when { left < 0 -> " expired"; left == 0L -> " expires today"; left == 1L -> " tomorrow"; else -> " in $left days" }
        }
        return (timed.sortedBy { it.first }.map { it.second } + ren).take(4).map { it.take(40) }
    }

    suspend fun summary(): WatchSummary {
        val s = settings.current()
        val today = TimeRange.day(LocalDate.now(TimeRange.zone))
        val month = TimeRange.month()
        val now = System.currentTimeMillis()
        val bill = bills.dueBetween(now - 45 * 86_400_000L, now + 30L * 86_400_000L).minByOrNull { it.nextDue }
        val p = runCatching { portfolio.state() }.getOrNull()
        val h = health.daily(LocalDate.now(TimeRange.zone).toString())
        return WatchSummary(
            updatedAt = now,
            hideAmounts = s.hideAmounts,
            spentTodayPaise = transactions.spent(today.first, today.last),
            monthSpentPaise = transactions.spent(month.first, now),
            monthBudgetPaise = budgets.overall()?.limitPaise,
            nextBillName = bill?.name,
            nextBillPaise = bill?.amountPaise,
            nextBillDue = bill?.nextDue,
            netWorthPaise = p?.takeIf { it.holdings.isNotEmpty() || it.liabilities.isNotEmpty() || it.cashPaise > 0 }?.netWorthPaise,
            netWorthDayChangePaise = p?.takeIf { it.holdings.isNotEmpty() }?.dayChangePaise,
            steps = h?.steps,
            stepsGoal = healthPrefs.goalsNow().steps,
            sleepMinutes = h?.sleepMin,
            restingHr = h?.restingHr,
            devices = home.allDevices().filter { it.favourite }.take(6).map { d ->
                val st = home.status(d)
                app.openfriday.wearproto.WatchDevice(d.id, d.name, app.openfriday.home.Capabilities.isOn(st), app.openfriday.home.Capabilities.summary(home.kind(d), st))
            },
            scenes = home.allScenes().sortedByDescending { it.favourite }.take(4).map { app.openfriday.wearproto.WatchScene(it.id, it.name) },
            upNext = runCatching { upNext(now) }.getOrDefault(emptyList()),
            habits = habitStore.habits.value.take(8).map { app.openfriday.wearproto.WatchHabit(it.id, it.name, it.streak(), it.doneToday(), it.dueToday()) },
            categories = categories.all().filter { it.isSpending && it.parentId == null }.take(12).map { WatchCategory(it.id, it.name) },
        )
    }

    /** Publishes the latest summary. Does nothing (quietly) when no watch is paired. */
    suspend fun push() {
        val json = WearJson.encodeToString(WatchSummary.serializer(), summary())
        val req = PutDataMapRequest.create(WearPaths.SUMMARY).apply {
            dataMap.putString(WearPaths.KEY_JSON, json)
        }.asPutDataRequest().setUrgent()
        runCatching { Wearable.getDataClient(context).putDataItem(req).await() }
    }
}
