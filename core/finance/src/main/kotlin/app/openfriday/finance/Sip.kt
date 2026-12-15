package app.openfriday.finance

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Finds monthly SIPs in mutual fund purchase history and flags a missed one. */
object SipTracker {
    data class Purchase(val holdingId: Long, val date: LocalDate, val amountPaise: Long)
    data class Sip(val holdingId: Long, val amountPaise: Long, val dayOfMonth: Int, val lastDate: LocalDate, val nextDate: LocalDate, val missed: Boolean)

    fun detect(purchases: List<Purchase>, today: LocalDate): List<Sip> = purchases.groupBy { it.holdingId }.mapNotNull { (id, list) ->
        val sorted = list.sortedBy { it.date }.takeLast(6)
        if (sorted.size < 3) return@mapNotNull null
        val gaps = sorted.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date, b.date) }
        if (gaps.count { it in 25..35 } < sorted.size - 2) return@mapNotNull null
        val amounts = sorted.map { it.amountPaise }.sorted()
        val median = amounts[amounts.size / 2]
        if (sorted.takeLast(3).any { kotlin.math.abs(it.amountPaise - median) > median / 10 }) return@mapNotNull null
        val day = sorted.map { it.date.dayOfMonth }.sorted()[sorted.size / 2]
        val last = sorted.last().date
        var next = last.plusMonths(1).let { it.withDayOfMonth(minOf(day, it.lengthOfMonth())) }
        var missed = false
        if (today.isAfter(next.plusDays(5))) {
            missed = true
            while (today.isAfter(next.plusDays(5))) next = next.plusMonths(1).let { it.withDayOfMonth(minOf(day, it.lengthOfMonth())) }
        }
        Sip(id, median, day, last, next, missed)
    }.sortedBy { it.nextDate }
}
