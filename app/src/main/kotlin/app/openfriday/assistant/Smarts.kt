package app.openfriday.assistant

import app.openfriday.core.TimeRange
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.SecureStore
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.health.formatMinutes
import app.openfriday.parsing.Money
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Things the person asked Friday to remember. Keystore-encrypted on the phone and never sent to any AI service. */
@Singleton
class FridayMemory @Inject constructor(private val store: SecureStore) {
    @Serializable data class Fact(val id: Long, val text: String, val at: Long)

    fun all(): List<Fact> = store.list(KEY, Fact.serializer()).sortedByDescending { it.at }

    fun remember(text: String): Fact {
        val clean = text.trim().removeSuffix(".").replaceFirstChar(Char::uppercase)
        val f = Fact(System.currentTimeMillis(), clean, System.currentTimeMillis())
        // A newer fact about the same thing replaces the old one ("my locker code is 4512" then "... is 7788").
        val subject = FactMatch.words(clean.substringBefore(" is ").substringBefore(" are "))
        store.update(KEY, Fact.serializer()) { l ->
            l.filterNot { old -> subject.isNotEmpty() && FactMatch.words(old.text.substringBefore(" is ").substringBefore(" are ")) == subject } + f
        }
        return f
    }

    fun recall(question: String): Fact? = FactMatch.best(question, all().map { it.text })?.let { t -> all().firstOrNull { it.text == t } }

    fun forget(what: String): Fact? {
        val f = recall(what) ?: return null
        store.update(KEY, Fact.serializer()) { l -> l.filter { it.id != f.id } }
        return f
    }

    fun delete(id: Long) { store.update(KEY, Fact.serializer()) { l -> l.filter { it.id != id } } }

    private companion object { const val KEY = "friday_memory" }
}

/** Answers that join several kinds of data, the weekly life review and the morning insights. All on the phone. */
@Singleton
class Smarts @Inject constructor(
    private val transactions: TransactionDao,
    private val healthDao: HealthDao,
    private val store: SecureStore,
    private val settings: SettingsRepository,
    private val notifier: Notifier,
    private val habits: app.openfriday.life.HabitStore,
    private val journal: app.openfriday.life.JournalStore,
    private val goals: app.openfriday.portfolio.data.GoalTracker,
    private val world: WorldRepository,
    private val nudgePrefs: NudgePrefs,
) {
    private val zone get() = TimeRange.zone
    private fun ms(d: LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
    private suspend fun rs(p: Long) = if (settings.current().hideAmounts) "₹•••" else Money.formatInr(p, false)

    @Serializable private data class VehicleEntry(
        val id: Long, val vehicleId: Long, val kind: String, val date: String, val amountPaise: Long,
        val odometerKm: Int? = null, val litres: Double? = null, val fullTank: Boolean = true, val note: String? = null,
        val nextDue: String? = null, val txId: Long? = null,
    )

    suspend fun across(kind: app.openfriday.assistant.AcrossKind): Pair<String, String?> = when (kind) {
        AcrossKind.FUEL_SINCE_SERVICE -> {
            val log = store.list("vehicle_log", VehicleEntry.serializer())
            val service = log.filter { it.kind == "SERVICE" }.maxByOrNull { it.date }
            if (service == null) "I don't have a service in your vehicle log yet. Add one under Vehicles and I can count from there." to "vehicles"
            else {
                val from = LocalDate.parse(service.date)
                val bank = transactions.byCategory(ms(from), System.currentTimeMillis()).filter { it.name == "Fuel" }.sumOf { it.totalPaise }
                val logged = log.filter { it.kind == "FUEL" && it.date >= service.date }
                val litres = logged.mapNotNull { it.litres }.sum()
                val spent = maxOf(bank, logged.sumOf { it.amountPaise })
                val km = service.odometerKm?.let { s -> logged.mapNotNull { it.odometerKm }.maxOrNull()?.minus(s) }?.takeIf { it > 0 }
                ("Since the service on ${from.dayOfMonth} ${from.month.name.lowercase().replaceFirstChar(Char::uppercase).take(3)} you've spent ${rs(spent)} on fuel" +
                    (if (litres > 0) ", about ${"%.0f".format(litres)} litres" else "") + (km?.let { ", over $it km" } ?: "") + ".") to "vehicles"
            }
        }
        AcrossKind.SLEEP_WORKOUT -> {
            val days = healthDao.dailySince(LocalDate.now(zone).minusDays(60).toString())
            val workoutDays = healthDao.allWorkouts().map { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }.toMutableSet()
            workoutDays += healthDao.logsSince("WORKOUT", ms(LocalDate.now(zone).minusDays(61))).map { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
            days.filter { (it.exerciseMin ?: 0) >= 20 }.forEach { workoutDays += LocalDate.parse(it.date) }
            // Sleep is stored on the morning it ended, so a workout day's sleep is the next date's.
            val pairs = days.mapNotNull { d -> d.sleepMin?.let { s -> (LocalDate.parse(d.date).minusDays(1) in workoutDays) to s } }
            val avg = Insights.splitAverage(pairs)
            if (avg == null) "I need a few more nights with and without workouts to compare." to "fitness"
            else {
                val diff = avg.first - avg.second
                "After workout days you sleep ${formatMinutes(avg.first)} on average, against ${formatMinutes(avg.second)} on other days" +
                    (if (kotlin.math.abs(diff) >= 10) ", ${formatMinutes(kotlin.math.abs(diff))} ${if (diff > 0) "more" else "less"}." else ", about the same.") to "health_detail/sleep"
            }
        }
        AcrossKind.MOOD_SLEEP -> {
            val sleep = healthDao.dailySince(LocalDate.now(zone).minusDays(60).toString()).associate { it.date to it.sleepMin }
            val moods = healthDao.logsSince("MOOD", ms(LocalDate.now(zone).minusDays(60)))
            val pairs = moods.mapNotNull { m ->
                val d = Instant.ofEpochMilli(m.at).atZone(zone).toLocalDate().toString()
                sleep[d]?.let { s -> (s >= 420) to (m.value * 100).toInt() }
            }
            val avg = Insights.splitAverage(pairs)
            if (avg == null) "I need a few more mood check-ins to compare with your sleep." to "mood"
            else "Your mood averages ${"%.1f".format(avg.first / 100.0)} out of 5 after 7+ hours of sleep, and ${"%.1f".format(avg.second / 100.0)} after shorter nights." to "mood"
        }
        AcrossKind.WEEKEND_SPEND -> {
            val since = LocalDate.now(zone).minusDays(56)
            val tx = transactions.debitsSince(ms(since))
            val byDay = tx.groupBy { Instant.ofEpochMilli(it.occurredAt).atZone(zone).toLocalDate() }.mapValues { (_, v) -> v.sumOf { it.amountPaise } }
            val all = generateSequence(since) { it.plusDays(1) }.takeWhile { !it.isAfter(LocalDate.now(zone)) }.toList()
            val (we, wd) = all.partition { it.dayOfWeek == DayOfWeek.SATURDAY || it.dayOfWeek == DayOfWeek.SUNDAY }
            val weAvg = we.sumOf { byDay[it] ?: 0L } / we.size.coerceAtLeast(1)
            val wdAvg = wd.sumOf { byDay[it] ?: 0L } / wd.size.coerceAtLeast(1)
            "Over the last 8 weeks you spend about ${rs(weAvg)} a day at weekends and ${rs(wdAvg)} on weekdays." to "money"
        }
    }

    /** Extra lines for the on-device model's view of the person's data. */
    suspend fun contextLines(): String = buildString {
        habits.habits.value.takeIf { it.isNotEmpty() }?.let { l -> appendLine("Habits: " + l.joinToString { "${it.name} streak ${it.streak()}" }) }
        val moods = healthDao.logsSince("MOOD", ms(LocalDate.now(zone).minusDays(7)))
        if (moods.isNotEmpty()) appendLine("Mood this week (1-5): average ${"%.1f".format(moods.map { it.value }.average())}")
        val workouts = healthDao.allWorkouts().count { it.start >= ms(LocalDate.now(zone).minusDays(7)) }
        if (workouts > 0) appendLine("Workouts in the last 7 days: $workouts")
    }

    data class ReviewLine(val label: String, val value: String, val note: String? = null)

    /** The week that just ended (Monday to today), with last week to compare. */
    suspend fun weekReview(): List<ReviewLine> {
        val today = LocalDate.now(zone)
        val start = today.with(DayOfWeek.MONDAY)
        val prevStart = start.minusWeeks(1)
        val out = mutableListOf<ReviewLine>()
        val spent = transactions.spent(ms(start), ms(today.plusDays(1)))
        val prev = transactions.spent(ms(prevStart), ms(prevStart.plusDays((today.toEpochDay() - start.toEpochDay()) + 1)))
        out += ReviewLine("Spent", rs(spent), if (prev > 0) "${if (spent >= prev) "up" else "down"} ${kotlin.math.abs((spent - prev) * 100 / prev)}% on the same days last week" else null)
        transactions.byCategory(ms(start), ms(today.plusDays(1))).filter { it.totalPaise > 0 }.maxByOrNull { it.totalPaise }?.let {
            out += ReviewLine("Top category", "${it.name ?: "Other"} ${rs(it.totalPaise)}")
        }
        val days = healthDao.dailySince(prevStart.toString())
        val (thisW, lastW) = days.partition { it.date >= start.toString() }
        thisW.mapNotNull { it.sleepMin }.takeIf { it.isNotEmpty() }?.let { s ->
            val p = lastW.mapNotNull { it.sleepMin }.takeIf { it.isNotEmpty() }?.average()?.toInt()
            out += ReviewLine("Sleep", "${formatMinutes(s.average().toInt())} a night", p?.let { "last week ${formatMinutes(it)}" })
        }
        thisW.mapNotNull { it.steps }.takeIf { it.isNotEmpty() }?.let { s ->
            val p = lastW.mapNotNull { it.steps }.takeIf { it.isNotEmpty() }?.average()?.toLong()
            out += ReviewLine("Steps", "%,d a day".format(s.average().toLong()), p?.let { "last week %,d".format(it) })
        }
        val wk = healthDao.allWorkouts().count { it.start >= ms(start) } + healthDao.logsSince("WORKOUT", ms(start)).size
        out += ReviewLine("Workouts", "$wk")
        val hs = habits.habits.value
        if (hs.isNotEmpty()) {
            val due = hs.sumOf { h -> (0..(today.toEpochDay() - start.toEpochDay())).count { i -> h.dueToday(start.plusDays(i)) } }
            val done = hs.sumOf { h -> h.done.count { it >= start.toString() } }
            out += ReviewLine("Habits", "$done of $due done", hs.maxByOrNull { it.streak() }?.let { "best streak: ${it.name} ${it.streak()}" })
        }
        val moods = healthDao.logsSince("MOOD", ms(start))
        if (moods.isNotEmpty()) out += ReviewLine("Mood", "%.1f out of 5".format(moods.map { it.value }.average()))
        val notes = journal.entries.value.count { it.at >= ms(start) }
        if (notes > 0) out += ReviewLine("Journal", "$notes ${if (notes == 1) "entry" else "entries"}")
        runCatching { goals.progress() }.getOrNull()?.forEach { g ->
            val pct = if (g.goal.targetPaise > 0) (g.havePaise * 100 / g.goal.targetPaise).coerceIn(0, 999) else 0
            out += ReviewLine("Goal: ${g.goal.name}", "$pct%", g.pace.toString().lowercase().replace('_', ' '))
        }
        return out
    }

    /**
     * Morning nudges, at most one of each kind a day: a spending spike, a run of short nights and rain. Bills due
     * already have their own reminders. Each kind can be turned off in Settings → Assistant.
     */
    suspend fun morningNudges() {
        val p = nudgePrefs.get()
        if (!p.enabled) return
        val today = LocalDate.now(zone)
        if (p.spending) runCatching {
            val start = today.minusDays(6)
            fun cats(l: List<app.openfriday.core.db.CategoryTotal>) = l.groupBy { it.name ?: "Other" }.mapValues { (_, v) -> v.sumOf { it.totalPaise } }
            val now = cats(transactions.byCategory(ms(start), ms(today.plusDays(1))))
            val past = (1..6).map { w -> cats(transactions.byCategory(ms(start.minusWeeks(w.toLong())), ms(start.minusWeeks(w.toLong() - 1)))) }.filter { it.isNotEmpty() }
            Insights.spendingSpikes(now, past).firstOrNull()?.let { s ->
                if (nudgePrefs.once("spike_${s.category}", 6)) notifier.post(
                    Notifier.Channel.UNUSUAL, 3101, "${s.category} spending is up this week",
                    "${rs(s.nowPaise)} in the last 7 days, against about ${rs(s.usualPaise)} in a usual week.", route = "money",
                )
            }
        }
        if (p.sleep) runCatching {
            val nights = healthDao.dailySince(today.minusDays(4).toString()).map { it.sleepMin }
            val run = Insights.shortSleepRun(nights)
            if (run >= 3 && nudgePrefs.once("sleep", 3)) notifier.post(
                Notifier.Channel.BRIEF, 3102, "$run short nights in a row",
                "Under 6 hours each. Want an earlier bedtime reminder tonight? Tap to set it in Sleep coach.", route = "health_detail/sleep",
            )
        }
        if (p.weather) runCatching {
            val d = world.weather()?.forecast?.days?.firstOrNull()
            if ((d?.rainChance ?: 0) >= 60 && nudgePrefs.once("rain", 0)) notifier.post(
                Notifier.Channel.BRIEF, 3103, "Take an umbrella", "${d!!.rainChance}% chance of rain today.", route = "today",
            )
        }
    }

    suspend fun weeklyReviewNotification() {
        if (!nudgePrefs.get().review) return
        val l = weekReview()
        if (l.isEmpty()) return
        notifier.post(Notifier.Channel.BRIEF, 3104, "Your week in review", l.take(2).joinToString(" · ") { "${it.label} ${it.value}" },
            route = "life_review", bigText = l.joinToString("\n") { "${it.label}: ${it.value}" + (it.note?.let { n -> " ($n)" } ?: "") })
    }
}

/** On/off switches for the proactive nudges, and a once-per-period guard. */
@Singleton
class NudgePrefs @Inject constructor(@dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context) {
    data class Prefs(val enabled: Boolean, val spending: Boolean, val sleep: Boolean, val weather: Boolean, val review: Boolean)
    private val sp = context.getSharedPreferences("nudges", android.content.Context.MODE_PRIVATE)
    fun get() = Prefs(sp.getBoolean("on", true), sp.getBoolean("spending", true), sp.getBoolean("sleep", true), sp.getBoolean("weather", true),
        sp.getBoolean("review", true))
    fun set(key: String, on: Boolean) = sp.edit().putBoolean(key, on).apply()
    /** True the first time in [days]+1 days that [key] fires. */
    fun once(key: String, days: Int): Boolean {
        val today = LocalDate.now().toEpochDay()
        val last = sp.getLong("last_$key", -999)
        if (today - last <= days) return false
        sp.edit().putLong("last_$key", today).apply()
        return true
    }
}
