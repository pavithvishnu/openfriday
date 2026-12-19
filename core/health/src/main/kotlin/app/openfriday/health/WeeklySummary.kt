package app.openfriday.health

import kotlin.math.abs
import kotlin.math.roundToInt

/** Last 7 days versus the 7 before: steps, sleep and resting heart rate in a few plain lines. */
object WeeklySummary {
    data class Day(val steps: Long?, val sleepMin: Int?, val restingHr: Int?)
    data class Line(val label: String, val value: String, val change: String?, val good: Boolean?)

    fun summarize(week: List<Day>, before: List<Day>, stepGoal: Long, sleepGoalMin: Int): List<Line> {
        fun avgL(l: List<Long>) = if (l.isEmpty()) null else l.average()
        fun avgI(l: List<Int>) = if (l.isEmpty()) null else l.average()
        val out = mutableListOf<Line>()

        val steps = week.mapNotNull { it.steps }.filter { it > 0 }
        avgL(steps)?.let { a ->
            val b = avgL(before.mapNotNull { it.steps }.filter { it > 0 })
            val pct = b?.takeIf { it > 0 }?.let { ((a - it) * 100 / it).roundToInt() }
            out += Line(
                "Steps", "%,d a day · goal hit %d of %d days".format(a.roundToInt(), steps.count { it >= stepGoal }, steps.size),
                pct?.takeIf { abs(it) >= 5 }?.let { (if (it > 0) "▲ " else "▼ ") + "${abs(it)}% vs last week" }, pct?.let { it >= 0 },
            )
        }
        val sleep = week.mapNotNull { it.sleepMin }.filter { it > 0 }
        avgI(sleep)?.let { a ->
            val b = avgI(before.mapNotNull { it.sleepMin }.filter { it > 0 })
            val diff = b?.let { (a - it).roundToInt() }
            out += Line(
                "Sleep", formatMinutes(a.roundToInt()) + " a night · %d of %d nights on goal".format(sleep.count { it >= sleepGoalMin }, sleep.size),
                diff?.takeIf { abs(it) >= 10 }?.let { (if (it > 0) "▲ " else "▼ ") + "${abs(it)} min vs last week" }, diff?.let { it >= 0 },
            )
        }
        val hr = week.mapNotNull { it.restingHr }
        avgI(hr)?.let { a ->
            val b = avgI(before.mapNotNull { it.restingHr })
            val diff = b?.let { (a - it).roundToInt() }
            out += Line(
                "Resting heart rate", "${a.roundToInt()} bpm",
                diff?.takeIf { it != 0 }?.let { (if (it > 0) "▲ " else "▼ ") + "${abs(it)} bpm vs last week" }, diff?.let { it <= 0 },
            )
        }
        return out
    }
}
