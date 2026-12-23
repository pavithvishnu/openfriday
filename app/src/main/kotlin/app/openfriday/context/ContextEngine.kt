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
import app.openfriday.assistant.AgentDomain
import app.openfriday.assistant.AgentFact
import app.openfriday.assistant.FridayMemory
import app.openfriday.core.db.DeviceEntity
import app.openfriday.core.db.HealthDao
import app.openfriday.health.Readiness
import app.openfriday.health.data.HealthPrefs
import app.openfriday.health.data.HealthRepository
import app.openfriday.health.formatMinutes
import app.openfriday.home.Capabilities
import app.openfriday.home.DeviceKind
import app.openfriday.home.HomeState
import app.openfriday.home.data.HomeRepository
import app.openfriday.life.CalendarRepository
import app.openfriday.life.HabitStore
import app.openfriday.life.JournalStore
import app.openfriday.life.SmartInbox
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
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
            if (d <= end) out += DueItem(app.openfriday.parsing.MerchantNormalizer.tidy(b.name), b.amountPaise, d, if (b.kind == "CARD_DUE") "Card" else if (b.kind == "SUBSCRIPTION") "Subscription" else "Bill")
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

/** Where each number came from, so answers can say so. */
data class MoneyContext(
    val picture: Affordability.Picture,
    val dueRest: List<DueItem>,
    val goalsBehind: List<String>,
    val cashAsOf: Long?,
)

/** One part of the person's life, as short facts. Each of Friday's agents is given exactly one of these. */
interface ContextSource {
    val domain: AgentDomain
    suspend fun facts(): List<AgentFact>
}

/** Balances, spending, what's due and goals. */
@Singleton
class MoneySource @Inject constructor(
    private val db: AppDatabase,
    private val portfolio: PortfolioRepository,
    private val goals: GoalTracker,
    private val dues: DueList,
) : ContextSource {
    override val domain = AgentDomain.FINANCE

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

    override suspend fun facts(): List<AgentFact> {
        val m = money()
        val p = m.picture
        val v = Affordability.check(null, p)
        fun rs(x: Long) = Money.formatInr(x, false)
        val today = LocalDate.now(TimeRange.zone)
        val month = TimeRange.month(YearMonth.from(today))
        val last = TimeRange.month(YearMonth.from(today).minusMonths(1))
        val tx = db.transactions()
        val spentLast = tx.spent(last.first, last.last)
        return buildList {
            add(AgentFact("spent", "Spent this month so far: ${rs(p.spentThisMonthPaise)}"))
            tx.byCategory(month.first, month.last).filter { it.totalPaise > 0 }.take(6).takeIf { it.isNotEmpty() }?.let { l ->
                add(AgentFact("categories", "By category this month: " + l.joinToString { "${it.name ?: "Other"} ${rs(it.totalPaise)}" }))
            }
            if (spentLast > 0) {
                // Small models mix up which figure is bigger, so the comparison is worked out here.
                val diff = p.spentThisMonthPaise - spentLast
                add(AgentFact("last_month", "Spent last month: ${rs(spentLast)}. This month so far is " + when {
                    diff < 0 -> "${rs(-diff)} LESS than all of last month"; diff > 0 -> "${rs(diff)} MORE than all of last month"; else -> "the same as last month"
                }))
            }
            if (p.typicalMonthPaise > 0) add(AgentFact("typical", "Typical monthly spending: ${rs(p.typicalMonthPaise)}"))
            p.budgetPaise?.let { add(AgentFact("budget", "Monthly budget: ${rs(it)}")) }
            p.cashPaise?.let { c -> add(AgentFact("cash", "Bank and wallet balance: ${rs(c)}" + (m.cashAsOf?.let { " (as of ${Instant.ofEpochMilli(it).atZone(TimeRange.zone).toLocalDate()})" } ?: ""))) }
            if (v.level != Affordability.Level.UNKNOWN) add(AgentFact("safe", "Safe to spend on extras for the rest of this month: ${rs(v.safePaise)}"))
            if (m.dueRest.isNotEmpty()) {
                add(AgentFact("due", "Still due this month: ${rs(p.dueRestOfMonthPaise)} (" + m.dueRest.take(5).joinToString { "${it.title} ${it.date.dayOfMonth}" } + ")"))
                m.dueRest.filter { it.date <= today.plusDays(7) }.takeIf { it.isNotEmpty() }?.let { add(AgentFact("bills_soon", "${it.size} payments due within a week", shared = "${it.size} ${if (it.size == 1) "payment is" else "payments are"} due within a week")) }
            }
            if (m.goalsBehind.isNotEmpty()) add(AgentFact("goal_behind", "Goals behind schedule: ${m.goalsBehind.joinToString()}", shared = "a savings goal is behind schedule"))
            runCatching { portfolio.state() }.getOrNull()?.takeIf { it.holdings.isNotEmpty() }?.let { s ->
                add(AgentFact("net_worth", "Net worth: ${rs(s.netWorthPaise)}; invested ${rs(s.investedPaise)}; today ${rs(s.dayChangePaise)}"))
            }
        }
    }
}

/** Sleep, heart, activity, workouts and mood. */
data class HealthContext(
    val sleepMin: Int?, val sleepScore: Int?, val sleepGoalMin: Int, val avgSleepMin: Int?, val shortNights: Int,
    val steps: Long?, val stepsGoal: Long, val avgSteps: Long?,
    val restingHr: Int?, val baselineHr: Double?, val readiness: Readiness.Result?,
    val workouts7d: Int, val workoutsInARow: Int, val daysSinceWorkout: Int?, val mood: Double?,
)

@Singleton
class HealthSource @Inject constructor(
    private val repo: HealthRepository,
    private val prefs: HealthPrefs,
    private val dao: HealthDao,
) : ContextSource {
    override val domain = AgentDomain.HEALTH

    suspend fun health(): HealthContext {
        val today = LocalDate.now(TimeRange.zone)
        val goals = prefs.goalsNow()
        val d = repo.today()
        val week = dao.dailySince(today.minusDays(6).toString())
        fun ms(x: LocalDate) = x.atStartOfDay(TimeRange.zone).toInstant().toEpochMilli()
        val since = ms(today.minusDays(60))
        val days = (dao.allWorkouts().filter { it.start >= since }.map { it.start } + dao.logsSince("WORKOUT", since).map { it.at })
            .map { Instant.ofEpochMilli(it).atZone(TimeRange.zone).toLocalDate() }.toSortedSet()
        return HealthContext(
            sleepMin = d?.sleepMin, sleepScore = d?.sleepScore, sleepGoalMin = goals.sleepMin,
            avgSleepMin = week.mapNotNull { it.sleepMin }.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            shortNights = week.takeLastWhile { (it.sleepMin ?: 999) < 360 }.size,
            steps = d?.steps, stepsGoal = goals.steps,
            avgSteps = week.filter { it.date != today.toString() }.mapNotNull { it.steps }.takeIf { it.isNotEmpty() }?.average()?.toLong(),
            restingHr = d?.restingHr, baselineHr = repo.baselineRestingHr(), readiness = repo.readiness(d),
            workouts7d = days.count { it > today.minusDays(7) },
            workoutsInARow = generateSequence(today.minusDays(1)) { it.minusDays(1) }.takeWhile { it in days }.count(),
            daysSinceWorkout = days.lastOrNull()?.let { ChronoUnit.DAYS.between(it, today).toInt() },
            mood = dao.logsSince("MOOD", ms(today.minusDays(7))).map { it.value }.takeIf { it.isNotEmpty() }?.average(),
        )
    }

    override suspend fun facts(): List<AgentFact> {
        val h = health()
        return buildList {
            h.sleepMin?.let { s ->
                add(AgentFact("sleep", "Slept ${formatMinutes(s)} last night (goal ${formatMinutes(h.sleepGoalMin)})" + (h.sleepScore?.let { ", score $it" } ?: "")))
                if (s < 360) add(AgentFact("short_sleep", "Last night was short", shared = "last night's sleep was short"))
            }
            h.avgSleepMin?.let { add(AgentFact("sleep_week", "Average sleep over 7 days: ${formatMinutes(it)}" + if (h.shortNights >= 2) "; ${h.shortNights} nights under 6 hours in a row" else "")) }
            h.readiness?.let { add(AgentFact("readiness", "Readiness today: ${it.score} of 100, ${it.text}")) }
            h.restingHr?.let { add(AgentFact("heart", "Resting heart rate $it" + (h.baselineHr?.let { b -> ", usual ${b.toInt()}" } ?: ""))) }
            h.steps?.let { add(AgentFact("steps", "Steps today: $it of ${h.stepsGoal}")) }
            h.avgSteps?.let { add(AgentFact("steps_week", "Average steps over the last week: $it a day")) }
            add(AgentFact("workouts", "Workouts in the last 7 days: ${h.workouts7d}" + (h.daysSinceWorkout?.let { if (it == 0) ", one today" else ", last one $it days ago" } ?: "")))
            h.mood?.let { add(AgentFact("mood", "Mood this week: %.1f out of 5".format(it))) }
        }
    }
}

/** What the home is doing, as last read from SmartThings. */
data class HomeContext(
    val connected: Boolean, val devices: List<DeviceEntity>, val on: List<String>, val offline: List<String>, val openOrUnlocked: List<String>,
    val acOn: List<String>, val routines: List<String>, val asOf: Long?,
)

@Singleton
class HomeSource @Inject constructor(private val home: HomeRepository, private val life: app.openfriday.core.db.LifeDao) : ContextSource {
    override val domain = AgentDomain.HOME

    /** [fresh] reads the devices again first; otherwise these are the states saved at [HomeContext.asOf]. */
    suspend fun home(fresh: Boolean = false): HomeContext {
        if (fresh && home.hasToken()) runCatching { home.refreshStatus(home.allDevices().map { it.id }) }
        val all = home.allDevices()
        // An offline device's last state says nothing about now.
        val live = all.filter { it.online != false }
        fun names(want: String) = live.filter { HomeState.isIn(home.status(it), want) == true }.map { it.name }
        // A fridge is always on, so it isn't something left on.
        val on = live.filter { home.kind(it) != DeviceKind.FRIDGE && Capabilities.isOn(home.status(it)) == true }
        return HomeContext(
            connected = home.hasToken(), devices = all, on = on.map { it.name }, offline = all.filter { it.online == false }.map { it.name },
            openOrUnlocked = names("open") + names("unlocked"), acOn = on.filter { home.kind(it) == DeviceKind.AC }.map { it.name },
            routines = life.routines().filter { it.enabled }.map { it.name }, asOf = all.mapNotNull { it.statusAt }.maxOrNull(),
        )
    }

    fun summary(d: DeviceEntity) = "${d.name}: " + if (d.online == false) "offline" else Capabilities.summary(home.kind(d), home.status(d))

    override suspend fun facts(): List<AgentFact> {
        val h = home()
        if (h.devices.isEmpty()) return listOf(AgentFact("none", if (h.connected) "No devices found yet" else "SmartThings isn't connected"))
        return buildList {
            add(AgentFact("devices", "Devices: " + h.devices.take(20).joinToString("; ") { summary(it) }))
            add(AgentFact("on", if (h.on.isEmpty()) "Nothing is switched on" else "Switched on: ${h.on.joinToString()}"))
            if (h.acOn.isNotEmpty()) add(AgentFact("ac_on", "AC running: ${h.acOn.joinToString()}", shared = "an AC is running at home"))
            if (h.offline.isNotEmpty()) add(AgentFact("offline", "Offline: ${h.offline.joinToString()}", shared = "${h.offline.size} home ${if (h.offline.size == 1) "device is" else "devices are"} offline"))
            if (h.openOrUnlocked.isNotEmpty()) add(AgentFact("open_or_unlocked", "Open or unlocked: ${h.openOrUnlocked.joinToString()}", shared = "something at home is open or unlocked"))
            if (h.routines.isNotEmpty()) add(AgentFact("routines", "Routines: ${h.routines.joinToString()}"))
            h.asOf?.let { add(AgentFact("as_of", "Device states read at ${app.openfriday.life.CalendarRepository.time(it)}, ${app.openfriday.life.SmartInbox.friendly(Instant.ofEpochMilli(it).atZone(TimeRange.zone).toLocalDate())}")) }
        }
    }
}

/** Calendar, reminders, trips, parcels, renewals, habits, and what the person asked Friday to remember. */
@Singleton
class LifeSource @Inject constructor(
    private val calendar: CalendarRepository,
    private val life: app.openfriday.core.db.LifeDao,
    private val inbox: SmartInbox,
    private val habits: HabitStore,
    private val journal: JournalStore,
    private val memory: FridayMemory,
) : ContextSource {
    override val domain = AgentDomain.LIFE

    override suspend fun facts(): List<AgentFact> {
        val today = LocalDate.now(TimeRange.zone)
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(TimeRange.zone).toLocalDate()
        val soon = SmartInbox::friendly
        return buildList {
            if (calendar.hasPermission()) {
                val now = calendar.eventsOn(today)
                add(AgentFact("today", if (now.isEmpty()) "Nothing on the calendar today" else "Today: " + now.take(8).joinToString("; ") { CalendarRepository.describe(it) }))
                val next = calendar.eventsOn(today.plusDays(1))
                if (next.isNotEmpty()) add(AgentFact("tomorrow", "Tomorrow: " + next.take(6).joinToString("; ") { CalendarRepository.describe(it) }))
                val busyMin = now.filter { !it.allDay }.sumOf { (it.end - it.begin) / 60_000 }
                if (busyMin >= 300 || now.count { !it.allDay } >= 5) add(AgentFact("busy_day", "${now.size} events today, about ${busyMin / 60} hours", shared = "today's calendar is busy"))
            }
            life.openReminders().filter { day(it.at) <= today.plusDays(7) }.takeIf { it.isNotEmpty() }?.let { l -> add(AgentFact("reminders", "Reminders this week: " + l.take(8).joinToString("; ") { "${it.text} (${soon(day(it.at), today)})" })) }
            inbox.upcomingTrips(today).filter { (it.day ?: return@filter false) <= today.plusDays(30) }.takeIf { it.isNotEmpty() }?.let { l ->
                add(AgentFact("trips", "Trips: " + l.take(4).joinToString("; ") { "${it.title} ${soon(it.day!!, today)}" }))
                l.firstOrNull { it.day!! <= today.plusDays(7) }?.let { add(AgentFact("trip_soon", "A trip starts ${soon(it.day!!, today)}", shared = "a trip starts ${soon(it.day!!, today)}")) }
            }
            inbox.parcels().filter { !it.done && it.parcelStatus?.name !in setOf("DELIVERED", "CANCELLED") }.takeIf { it.isNotEmpty() }?.let { l -> add(AgentFact("parcels", "Parcels on the way: " + l.take(5).joinToString("; ") { it.title })) }
            life.renewals().filter { !it.done && it.dueDate <= today.plusDays(45).toString() }.takeIf { it.isNotEmpty() }?.let { l ->
                add(AgentFact("renewals_due", "Renewals due: " + l.take(5).joinToString("; ") { "${it.title} ${it.dueDate}" }, shared = "${l.size} ${if (l.size == 1) "renewal is" else "renewals are"} due in the next weeks"))
            }
            habits.habits.value.filter { it.dueToday(today) }.takeIf { it.isNotEmpty() }?.let { l -> add(AgentFact("habits", "Habits today: " + l.joinToString { it.name + if (it.doneToday(today)) " (done)" else " (not done)" })) }
            journal.entries.value.take(3).takeIf { it.isNotEmpty() }?.let { l -> add(AgentFact("journal", "Latest journal notes: " + l.joinToString("; ") { "${soon(day(it.at), today)}: ${it.text.take(120)}" })) }
            memory.all().take(12).takeIf { it.isNotEmpty() }?.let { l -> add(AgentFact("remembered", "The person asked you to remember: " + l.joinToString("; ") { it.text })) }
        }
    }
}

/**
 * The Personal Context Engine: one place that gathers what Friday knows about the person across money, health,
 * home and plans, so a question like "can I afford a laptop this month?" or "should I work out today?" is answered
 * from all of it together.
 *
 * Everything here is personal and stays on the phone: it is only for rules and the on-device model, and nothing
 * from this class is ever passed to a cloud model.
 */
@Singleton
class ContextEngine @Inject constructor(
    private val moneySource: MoneySource,
    private val healthSource: HealthSource,
    private val homeSource: HomeSource,
    private val lifeSource: LifeSource,
) {
    suspend fun money(): MoneyContext = moneySource.money()
    suspend fun health(): HealthContext = healthSource.health()
    suspend fun home(fresh: Boolean = false): HomeContext = homeSource.home(fresh)

    /** Facts by area. An area that can't be read is empty rather than stopping the rest. */
    suspend fun facts(domains: Collection<AgentDomain> = AgentDomain.entries): Map<AgentDomain, List<AgentFact>> =
        listOf(moneySource, healthSource, homeSource, lifeSource).filter { it.domain in domains }.associate { s -> s.domain to runCatching { s.facts() }.getOrDefault(emptyList()) }
}
