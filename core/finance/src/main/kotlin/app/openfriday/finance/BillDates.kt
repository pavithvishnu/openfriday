package app.openfriday.finance

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Due dates of repeating bills, and which payment settled one. */
object BillDates {
    /**
     * The due date after [due]. [day] is the day of the month the bill really falls on: a bill due on the 31st goes
     * 31 Jan, 28 Feb, 31 Mar instead of staying on the 28th.
     */
    fun next(due: LocalDate, cycle: String, day: Int = due.dayOfMonth): LocalDate {
        val moved = when (cycle) {
            "WEEKLY" -> return due.plusWeeks(1)
            "QUARTERLY" -> due.plusMonths(3)
            "YEARLY" -> due.plusYears(1)
            else -> due.plusMonths(1)
        }
        return moved.withDayOfMonth(day.coerceIn(1, moved.lengthOfMonth()))
    }

    /** The day to remember for a bill: null when every month has it. */
    fun anchor(due: LocalDate): Int? = due.dayOfMonth.takeIf { it > 28 }

    data class Payment(val on: LocalDate, val name: String?, val merchantId: Long?, val amountPaise: Long)

    /**
     * The payment that settles a bill due on [due]: to the same merchant (or one whose name shares a word with the
     * bill's), for about the same amount, not long before the due date or any time after it.
     */
    fun paidBy(name: String, merchantId: Long?, amountPaise: Long?, due: LocalDate, cycle: String, payments: List<Payment>): Payment? {
        val early = if (cycle == "WEEKLY") 3L else 10L
        val words = words(name)
        return payments.filter { ChronoUnit.DAYS.between(it.on, due) <= early }.sortedBy { it.on }.firstOrNull { p ->
            val same = if (merchantId != null && p.merchantId != null) merchantId == p.merchantId else p.name != null && words(p.name).any { it in words }
            same && (amountPaise == null || kotlin.math.abs(p.amountPaise - amountPaise) <= amountPaise * 3 / 10)
        }
    }

    private val common = setOf("bill", "payment", "monthly", "limited", "private", "india", "services", "online", "bank", "recharge", "subscription")
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 && it !in common }.toSet()
}
