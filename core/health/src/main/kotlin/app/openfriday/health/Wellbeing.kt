package app.openfriday.health

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** Compares two groups of days, e.g. mood after good sleep vs after short sleep. */
object Compare {
    data class Split(val label: String, val withAvg: Double, val withoutAvg: Double, val withDays: Int, val withoutDays: Int)

    /** Needs at least [min] days on each side, else null (too little to say anything). */
    fun split(label: String, pairs: List<Pair<Boolean, Double>>, min: Int = 3): Split? {
        val a = pairs.filter { it.first }.map { it.second }
        val b = pairs.filter { !it.first }.map { it.second }
        if (a.size < min || b.size < min) return null
        return Split(label, a.average(), b.average(), a.size, b.size)
    }
}

/** Mood and energy check-ins (1–5) against sleep and steps. */
object MoodInsights {
    data class Day(val date: LocalDate, val mood: Double?, val energy: Double?, val sleepMin: Int?, val steps: Long?, val screenMin: Int? = null)

    fun lines(days: List<Day>, sleepGoalMin: Int, stepGoal: Long): List<String> {
        val out = mutableListOf<String>()
        fun say(s: Compare.Split?, what: String, yes: String, no: String) {
            s ?: return
            val diff = s.withAvg - s.withoutAvg
            if (kotlin.math.abs(diff) < 0.3) out += "Your $what is about the same whether or not $yes."
            else out += "Your $what averages %.1f when %s, against %.1f when %s.".format(s.withAvg, yes, s.withoutAvg, no)
        }
        val mood = days.filter { it.mood != null }
        val energy = days.filter { it.energy != null }
        say(Compare.split("sleep", mood.filter { it.sleepMin != null }.map { (it.sleepMin!! >= sleepGoalMin) to it.mood!! }), "mood",
            "you sleep ${formatMinutes(sleepGoalMin)} or more", "you sleep less")
        say(Compare.split("sleep", energy.filter { it.sleepMin != null }.map { (it.sleepMin!! >= sleepGoalMin) to it.energy!! }), "energy",
            "you sleep ${formatMinutes(sleepGoalMin)} or more", "you sleep less")
        say(Compare.split("steps", mood.filter { it.steps != null }.map { (it.steps!! >= stepGoal) to it.mood!! }), "mood",
            "you reach %,d steps".format(stepGoal), "you don't")
        say(Compare.split("screen", mood.filter { it.screenMin != null }.map { (it.screenMin!! >= 240) to it.mood!! }), "mood",
            "screen time is 4 hours or more", "it's less")
        return out
    }
}

/** Phone use against sleep. Late use = minutes on the phone between 11 PM and the time you fell asleep. */
object ScreenSleep {
    data class Night(val date: LocalDate, val screenMin: Int, val lateMin: Int, val sleepScore: Int?, val sleepMin: Int?)

    fun lines(nights: List<Night>): List<String> {
        val out = mutableListOf<String>()
        val scored = nights.filter { it.sleepScore != null }
        Compare.split("late", scored.map { (it.lateMin >= 30) to it.sleepScore!!.toDouble() })?.let {
            out += "After nights with 30+ minutes on the phone after 11 PM, your sleep score averaged %.0f, against %.0f on other nights.".format(it.withAvg, it.withoutAvg)
        }
        Compare.split("screen", nights.filter { it.sleepMin != null }.map { (it.screenMin >= 300) to it.sleepMin!!.toDouble() })?.let {
            out += "On days with 5+ hours of screen time you slept ${formatMinutes(it.withAvg.roundToInt())} on average, against ${formatMinutes(it.withoutAvg.roundToInt())} otherwise."
        }
        if (nights.isNotEmpty()) out += "Average screen time: ${formatMinutes(nights.map { it.screenMin }.average().roundToInt())} a day."
        return out
    }
}

/** Period dates to predict the next one. */
object CycleMath {
    data class Prediction(val averageLength: Int, val next: LocalDate, val daysAway: Long)

    /** Uses gaps between the last few starts, ignoring gaps outside 15–60 days (missed logs). */
    fun predict(starts: List<LocalDate>, today: LocalDate): Prediction? {
        val s = starts.distinct().sorted()
        if (s.isEmpty()) return null
        val gaps = s.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }.filter { it in 15..60 }.takeLast(6)
        val avg = if (gaps.isEmpty()) 28 else gaps.average().roundToInt()
        var next = s.last().plusDays(avg.toLong())
        while (next.isBefore(today)) next = next.plusDays(avg.toLong())
        return Prediction(avg, next, ChronoUnit.DAYS.between(today, next))
    }
}

/** Habit streaks. [days] is the set of dates a habit was done; [weekdays] the days it is due (1 = Monday … 7 = Sunday). */
object Habits {
    fun streak(done: Set<LocalDate>, weekdays: Set<Int>, today: LocalDate): Int {
        val due = weekdays.ifEmpty { (1..7).toSet() }
        var d = today
        // Today doesn't break the streak until it's over.
        if (d.dayOfWeek.value in due && d !in done) d = d.minusDays(1)
        var n = 0
        var guard = 0
        while (guard++ < 1000) {
            if (d.dayOfWeek.value !in due) { d = d.minusDays(1); continue }
            if (d in done) { n++; d = d.minusDays(1) } else break
        }
        return n
    }

    fun best(done: Set<LocalDate>, weekdays: Set<Int>): Int {
        val due = weekdays.ifEmpty { (1..7).toSet() }
        val sorted = done.sorted()
        if (sorted.isEmpty()) return 0
        var best = 0; var run = 0
        var d = sorted.first()
        val end = sorted.last()
        while (!d.isAfter(end)) {
            if (d.dayOfWeek.value in due) { if (d in done) { run++; best = maxOf(best, run) } else run = 0 }
            d = d.plusDays(1)
        }
        return best
    }
}
