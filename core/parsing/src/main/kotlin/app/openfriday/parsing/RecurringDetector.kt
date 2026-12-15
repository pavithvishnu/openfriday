package app.openfriday.parsing

import kotlin.math.abs

enum class Cycle(val days: Int) { WEEKLY(7), MONTHLY(30), QUARTERLY(91), YEARLY(365) }

data class Payment(val merchantKey: String, val merchantName: String, val amountPaise: Long, val at: Long)

data class RecurringCandidate(
    val merchantKey: String,
    val merchantName: String,
    val amountPaise: Long,
    val cycle: Cycle,
    val lastPaidAt: Long,
    val nextDueAt: Long,
    val occurrences: Int,
)

/** Finds subscriptions and bills that repeat at a steady interval with a steady amount. */
object RecurringDetector {
    private const val DAY = 24 * 60 * 60 * 1000L

    fun detect(payments: List<Payment>): List<RecurringCandidate> =
        payments.groupBy { it.merchantKey }.mapNotNull { (_, group) -> analyse(group.sortedBy { it.at }) }
            .sortedBy { it.nextDueAt }

    private fun analyse(sorted: List<Payment>): RecurringCandidate? {
        if (sorted.size < 2) return null
        val gaps = sorted.zipWithNext { a, b -> (b.at - a.at).toDouble() / DAY }.filter { it >= 3 }
        if (gaps.isEmpty()) return null
        val medianGap = median(gaps)
        val cycle = Cycle.entries.firstOrNull { abs(medianGap - it.days) <= tolerance(it) } ?: return null
        val needed = if (cycle == Cycle.YEARLY || cycle == Cycle.QUARTERLY) 2 else 3
        if (sorted.size < needed) return null
        if (gaps.count { abs(it - cycle.days) <= tolerance(cycle) } < needed - 1) return null
        val amounts = sorted.map { it.amountPaise.toDouble() }
        val medianAmount = median(amounts)
        if (amounts.takeLast(needed).any { abs(it - medianAmount) > medianAmount * 0.15 }) return null
        val last = sorted.last()
        return RecurringCandidate(
            merchantKey = last.merchantKey,
            merchantName = last.merchantName,
            amountPaise = medianAmount.toLong(),
            cycle = cycle,
            lastPaidAt = last.at,
            nextDueAt = last.at + (medianGap * DAY).toLong(),
            occurrences = sorted.size,
        )
    }

    private fun tolerance(c: Cycle): Int = when (c) {
        Cycle.WEEKLY -> 1
        Cycle.MONTHLY -> 4
        Cycle.QUARTERLY -> 8
        Cycle.YEARLY -> 12
    }

    internal fun median(values: List<Double>): Double {
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
