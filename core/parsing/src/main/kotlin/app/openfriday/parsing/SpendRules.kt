package app.openfriday.parsing

/** Budget thresholds and unusual-spend checks. */
object SpendRules {

    /**
     * Returns the highest alert threshold (in percent) that [after] crossed and [before] had not,
     * or null. Thresholds are [alertAtPct] (default 80) and 100.
     */
    fun crossedThreshold(beforePaise: Long, afterPaise: Long, limitPaise: Long, alertAtPct: Int = 80): Int? {
        if (limitPaise <= 0) return null
        val thresholds = listOf(alertAtPct, 100).distinct().sortedDescending()
        return thresholds.firstOrNull { pct ->
            val line = limitPaise * pct / 100
            beforePaise < line && afterPaise >= line
        }
    }

    /**
     * A charge is unusual when it is at least [factor] times the median of earlier charges at the same
     * merchant, with at least [minHistory] earlier charges.
     */
    fun isUnusual(amountPaise: Long, history: List<Long>, factor: Double = 3.0, minHistory: Int = 3): Boolean {
        if (history.size < minHistory) return false
        val median = RecurringDetector.median(history.map { it.toDouble() })
        return median > 0 && amountPaise >= median * factor
    }
}
