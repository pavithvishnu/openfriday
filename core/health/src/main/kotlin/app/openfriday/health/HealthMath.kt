package app.openfriday.health

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.roundToInt

/** Sleep stage minutes for one night. Unknown means the source didn't report stages. */
data class SleepNight(
    val totalMin: Int,
    val deepMin: Int = 0,
    val remMin: Int = 0,
    val lightMin: Int = 0,
    val awakeMin: Int = 0,
)

object SleepScore {
    /**
     * Openfriday's own 0–100 score (not Samsung's): duration against the goal (up to 50), deep + REM share
     * (up to 30, full marks at 40% of sleep) and little time awake (up to 20). Without stages, duration counts
     * for the whole score.
     */
    fun score(n: SleepNight, goalMin: Int = 450): Int? {
        if (n.totalMin <= 0) return null
        val durationPart = (n.totalMin.toDouble() / goalMin).coerceAtMost(1.0)
        val staged = n.deepMin + n.remMin + n.lightMin
        if (staged == 0) return (durationPart * 100).roundToInt()
        val restorative = ((n.deepMin + n.remMin).toDouble() / staged / 0.40).coerceAtMost(1.0)
        val awakeFrac = n.awakeMin.toDouble() / (n.totalMin + n.awakeMin)
        val calm = (1.0 - awakeFrac / 0.15).coerceIn(0.0, 1.0)
        return (durationPart * 50 + restorative * 30 + calm * 20).roundToInt()
    }

    fun label(score: Int) = when {
        score >= 85 -> "Excellent"
        score >= 70 -> "Good"
        score >= 55 -> "Fair"
        else -> "Poor"
    }

    /**
     * The night a sleep session belongs to: the date it ends on, if it ends before 4 PM (so a nap at 2 PM
     * counts for today, and a night from 11 PM to 7 AM counts for the morning it ends).
     */
    fun nightOf(end: LocalDateTime): LocalDate = if (end.toLocalTime() < LocalTime.of(16, 0)) end.toLocalDate() else end.toLocalDate().plusDays(1)
}

/** Readiness: a simple morning signal from sleep and resting heart rate against the last weeks' baseline. */
object Readiness {
    data class Result(val score: Int, val text: String)

    fun compute(sleepScore: Int?, restingHr: Int?, baselineRestingHr: Double?): Result? {
        if (sleepScore == null && restingHr == null) return null
        val hrPart = if (restingHr != null && baselineRestingHr != null && baselineRestingHr > 0) {
            // Each beat above the baseline costs 6 points; below the baseline is a small bonus.
            (75 - (restingHr - baselineRestingHr) * 6).coerceIn(0.0, 100.0)
        } else null
        val s = listOfNotNull(sleepScore?.toDouble(), hrPart).average().roundToInt()
        val text = when {
            s >= 80 -> "ready for a hard day"
            s >= 60 -> "fine for a normal day"
            else -> "take it easy today"
        }
        return Result(s, text)
    }
}

data class DayValue(val date: LocalDate, val value: Double)

object Trends {
    /** Average of the days that have data, or null. */
    fun average(values: List<DayValue>): Double? = values.takeIf { it.isNotEmpty() }?.map { it.value }?.average()

    /** Change between the latest 7 days' average and the 7 days before, as a percentage. */
    fun weekOverWeekPct(values: List<DayValue>, today: LocalDate): Double? {
        val thisWeek = values.filter { it.date > today.minusDays(7) && it.date <= today }
        val lastWeek = values.filter { it.date > today.minusDays(14) && it.date <= today.minusDays(7) }
        val a = average(thisWeek) ?: return null
        val b = average(lastWeek) ?: return null
        if (b == 0.0) return null
        return (a - b) / b * 100
    }

    /** Days in a row, ending today or yesterday, where the value met the goal. */
    fun streak(values: List<DayValue>, goal: Double, today: LocalDate): Int {
        val byDate = values.associate { it.date to it.value }
        var d = if ((byDate[today] ?: 0.0) >= goal) today else today.minusDays(1)
        var n = 0
        while ((byDate[d] ?: 0.0) >= goal) { n++; d = d.minusDays(1) }
        return n
    }

    /** Fills missing days with null so charts show gaps. */
    fun daily(values: List<DayValue>, from: LocalDate, to: LocalDate): List<Pair<LocalDate, Double?>> {
        val byDate = values.associate { it.date to it.value }
        return generateSequence(from) { it.plusDays(1) }.takeWhile { it <= to }.map { it to byDate[it] }.toList()
    }
}

/** Repeating reminders, such as a medicine at 9 PM on weekdays. */
object ReminderSchedule {
    /** Bit 0 = Monday … bit 6 = Sunday. 127 = every day. */
    fun isOn(mask: Int, day: DayOfWeek) = mask and (1 shl (day.value - 1)) != 0

    fun next(mask: Int, time: LocalTime, now: LocalDateTime): LocalDateTime? {
        if (mask and 127 == 0) return null
        for (i in 0..7) {
            val d = now.toLocalDate().plusDays(i.toLong())
            val at = d.atTime(time)
            if (at.isAfter(now) && isOn(mask, d.dayOfWeek)) return at
        }
        return null
    }

    fun describe(mask: Int): String = when (mask and 127) {
        127 -> "Every day"
        31 -> "Weekdays"
        96 -> "Weekends"
        else -> DayOfWeek.entries.filter { isOn(mask, it) }.joinToString(" ") { it.name.take(3).lowercase().replaceFirstChar(Char::uppercase) }
    }
}

fun formatMinutes(min: Int): String = "${min / 60}h ${min % 60}m"
