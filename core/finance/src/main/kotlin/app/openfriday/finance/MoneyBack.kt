package app.openfriday.finance

import kotlin.math.abs

/** Money you expect back (refunds, deposits, loans to friends) and how a credit settles it. */
object MoneyBack {
    enum class Kind(val label: String) { REFUND("Refund"), DEPOSIT("Deposit"), LENT("Lent"), CASHBACK("Cashback"), OTHER("Other") }

    data class Expected(val id: Long, val kind: Kind, val from: String, val amountPaise: Long, val since: Long)
    data class Credit(val id: Long, val amountPaise: Long, val at: Long, val name: String?)

    /** The credit that settles [e]: after it was added, same amount within 1% (or ₹2), and a name match when there is one. */
    fun match(e: Expected, credits: List<Credit>, used: Set<Long> = emptySet()): Credit? {
        val tol = maxOf(200L, e.amountPaise / 100)
        val words = e.from.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
        val candidates = credits.filter { it.id !in used && it.at >= e.since && abs(it.amountPaise - e.amountPaise) <= tol }
        return candidates.firstOrNull { c -> val n = c.name?.lowercase().orEmpty(); words.any { it in n } }
            ?: candidates.singleOrNull()?.takeIf { e.kind == Kind.REFUND || e.kind == Kind.CASHBACK }
    }

    /** Subscription cost per year, and whether the latest charge is higher than the usual one. */
    fun yearly(amountPaise: Long, cycleDays: Int): Long = amountPaise * 365 / cycleDays.coerceAtLeast(1)
    fun priceRise(usualPaise: Long, latestPaise: Long): Boolean = latestPaise > usualPaise + maxOf(100L, usualPaise / 20)
}
