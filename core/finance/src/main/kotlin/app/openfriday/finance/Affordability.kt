package app.openfriday.finance

/**
 * "Can I afford a laptop this month?": one answer from balances, what's still due this month (bills, SIPs, EMIs),
 * the usual spending for the days left, what the goals need, and a safety cushion.
 */
object Affordability {
    data class Picture(
        /** Bank and wallet balances (cards excluded); null when no balance is known. */
        val cashPaise: Long?,
        val spentThisMonthPaise: Long,
        /** Typical spending for a whole month (average of recent months). */
        val typicalMonthPaise: Long,
        /** Bills, SIPs and EMIs still to be paid from today to the month's end. */
        val dueRestOfMonthPaise: Long,
        /** Monthly saving the goals still need. */
        val goalsMonthlyPaise: Long,
        /** Overall monthly budget, if set. */
        val budgetPaise: Long?,
        val dayOfMonth: Int,
        val daysInMonth: Int,
    )

    enum class Level { YES, TIGHT, NO, UNKNOWN }

    data class Verdict(
        val level: Level,
        /** What can go on extras this month without touching bills, usual spending, goals or the cushion. */
        val safePaise: Long,
        val cushionPaise: Long,
        /** Spending still expected for the rest of the month, outside the bills. */
        val usualRestPaise: Long,
        /** Left in the budget after this, when a budget is set. */
        val budgetAfterPaise: Long?,
    )

    /** [pricePaise] null: only how much is safe to spend. */
    fun check(pricePaise: Long?, p: Picture): Verdict {
        val cash = p.cashPaise
        val daysLeft = (p.daysInMonth - p.dayOfMonth + 1).coerceAtLeast(0)
        // Usual day-to-day spending for the days left; the bills are counted on their own.
        val usualRest = if (p.typicalMonthPaise > 0) p.typicalMonthPaise * daysLeft / p.daysInMonth else 0L
        val cushion = maxOf(500_000L, p.typicalMonthPaise / 10)
        val budgetAfter = p.budgetPaise?.let { b -> b - p.spentThisMonthPaise - (pricePaise ?: 0L) }
        if (cash == null) return Verdict(Level.UNKNOWN, 0, cushion, usualRest, budgetAfter)
        val safe = (cash - p.dueRestOfMonthPaise - usualRest - p.goalsMonthlyPaise - cushion).coerceAtLeast(0)
        val level = when {
            pricePaise == null -> if (safe > 0) Level.YES else Level.NO
            pricePaise <= safe && (budgetAfter == null || budgetAfter >= 0) -> Level.YES
            pricePaise <= safe + cushion -> Level.TIGHT
            pricePaise <= safe && budgetAfter != null && budgetAfter < 0 -> Level.TIGHT
            else -> Level.NO
        }
        return Verdict(level, safe, cushion, usualRest, budgetAfter)
    }
}
