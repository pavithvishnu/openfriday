package app.openfriday.finance

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/** Progress and pace for savings goals. */
object GoalMath {
    data class Pace(
        val fraction: Double,
        /** Where a straight line from start to target date says you should be today; null without a date. */
        val expectedPaise: Long?,
        /** Positive when ahead of that line, negative when behind. */
        val aheadPaise: Long?,
        /** Monthly saving still needed, with no returns. */
        val monthlyNoReturnPaise: Long?,
        /** Monthly SIP still needed at [annualReturn]. */
        val monthlyWithReturnPaise: Long?,
        val monthsLeft: Long?,
    )

    fun pace(havePaise: Long, targetPaise: Long, start: LocalDate, targetDate: LocalDate?, today: LocalDate, annualReturn: Double = 0.10): Pace {
        val fraction = if (targetPaise > 0) (havePaise.toDouble() / targetPaise).coerceIn(0.0, 1.0) else 0.0
        if (targetDate == null) return Pace(fraction, null, null, null, null, null)
        val total = ChronoUnit.DAYS.between(start, targetDate).coerceAtLeast(1)
        val done = ChronoUnit.DAYS.between(start, today).coerceIn(0, total)
        val expected = targetPaise * done / total
        val months = ChronoUnit.MONTHS.between(today, targetDate).coerceAtLeast(1)
        val gap = (targetPaise - havePaise).coerceAtLeast(0)
        // Future value of what you have, then the SIP that fills the rest: FV = P * ((1+r)^n - 1) / r * (1+r).
        val r = annualReturn / 12
        val grown = havePaise * (1 + r).pow(months.toDouble())
        val rest = (targetPaise - grown).coerceAtLeast(0.0)
        val sip = if (r == 0.0) rest / months else rest / (((1 + r).pow(months.toDouble()) - 1) / r * (1 + r))
        return Pace(fraction, expected, havePaise - expected, gap / months, sip.toLong(), months)
    }

    /** The highest of 25, 50, 75, 100 percent that [fraction] has reached, or 0. */
    fun milestone(fraction: Double): Int = listOf(100, 75, 50, 25).firstOrNull { fraction * 100 >= it } ?: 0

    /**
     * Whether a goal has slipped enough to say so: behind the straight line by at least 5% of the target or a
     * month's saving, whichever is smaller. New goals get two weeks, and one that is done or past saving for is left alone.
     */
    fun fallingBehind(p: Pace, targetPaise: Long, start: LocalDate, today: LocalDate): Boolean {
        val behind = -(p.aheadPaise ?: return false)
        if (p.fraction >= 1.0 || behind <= 0 || ChronoUnit.DAYS.between(start, today) < 14) return false
        return behind >= minOf(targetPaise / 20, (p.monthlyNoReturnPaise ?: Long.MAX_VALUE).coerceAtLeast(1))
    }
}
