package app.openfriday.finance

/** Suggests a monthly limit from what was actually spent, so a budget doesn't start as a guess. */
object BudgetHints {
    /**
     * [months] is the spending of the last few full months, in paise. Returns their average rounded up to a tidy amount
     * (₹100 steps below ₹5,000, ₹500 above), or null when fewer than two months had any spending.
     */
    fun suggest(months: List<Long>): Long? {
        if (months.count { it > 0 } < 2) return null
        val avg = months.sum() / months.size
        val step = if (avg < 500_000) 10_000L else 50_000L
        return (avg + step - 1) / step * step
    }
}
