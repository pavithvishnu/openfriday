package app.openfriday.finance

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Credit card billing cycles: when the statement closes, when it's due, and how long a swipe today stays interest-free. */
object CardCycle {
    data class Card(val name: String, val statementDay: Int, val dueDay: Int, val rewardPct: Double)
    data class Plan(
        val card: Card,
        val lastStatement: LocalDate,
        val nextStatement: LocalDate,
        val nextDue: LocalDate,
        /** Days from [today] until a purchase made today must be paid. */
        val interestFreeDays: Long,
    )

    private fun onDay(year: Int, month: Int, day: Int): LocalDate {
        val first = LocalDate.of(year, month, 1)
        return first.withDayOfMonth(minOf(day, first.lengthOfMonth()))
    }

    /** The first statement date on or after [from]. */
    fun statementOnOrAfter(from: LocalDate, day: Int): LocalDate {
        val d = onDay(from.year, from.monthValue, day)
        return if (d >= from) d else onDay(from.plusMonths(1).year, from.plusMonths(1).monthValue, day)
    }

    /** The due date for a statement: the first [dueDay] strictly after it. */
    fun dueAfter(statement: LocalDate, dueDay: Int): LocalDate {
        val d = onDay(statement.year, statement.monthValue, dueDay)
        return if (d > statement) d else onDay(statement.plusMonths(1).year, statement.plusMonths(1).monthValue, dueDay)
    }

    fun plan(card: Card, today: LocalDate): Plan {
        // A purchase today lands on the next statement (one closing today counts as today's).
        val next = statementOnOrAfter(today, card.statementDay)
        val last = statementOnOrAfter(today.minusMonths(1), card.statementDay).let { if (it >= next) next.minusMonths(1) else it }
        val dueOfPrevious = dueAfter(last, card.dueDay)
        val nextDue = if (dueOfPrevious >= today) dueOfPrevious else dueAfter(next, card.dueDay)
        return Plan(card, last, next, nextDue, ChronoUnit.DAYS.between(today, dueAfter(next, card.dueDay)))
    }

    /** Cards sorted best-first for spending today: the longest interest-free period, then the higher reward. */
    fun bestToday(cards: List<Card>, today: LocalDate): List<Plan> =
        cards.map { plan(it, today) }.sortedWith(compareByDescending<Plan> { it.interestFreeDays }.thenByDescending { it.card.rewardPct })

    fun rewardPaise(spentPaise: Long, pct: Double): Long = (spentPaise * pct / 100).toLong()
}
