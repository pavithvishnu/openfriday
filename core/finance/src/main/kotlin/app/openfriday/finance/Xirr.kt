package app.openfriday.finance

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.pow

/** A dated cash flow. Money put in is negative, money taken out (or current value) is positive. */
data class CashFlow(val date: LocalDate, val amount: Double)

/** Annualised return of irregular cash flows (same as Excel's XIRR). */
object Xirr {
    fun compute(flows: List<CashFlow>): Double? {
        if (flows.size < 2 || flows.none { it.amount < 0 } || flows.none { it.amount > 0 }) return null
        val start = flows.minOf { it.date }
        val t = flows.map { ChronoUnit.DAYS.between(start, it.date) / 365.0 }
        val a = flows.map { it.amount }
        fun npv(r: Double) = a.indices.sumOf { a[it] / (1 + r).pow(t[it]) }
        fun dnpv(r: Double) = a.indices.sumOf { -t[it] * a[it] / (1 + r).pow(t[it] + 1) }

        // Newton first, from a 10% guess.
        var r = 0.1
        repeat(100) {
            val f = npv(r)
            val d = dnpv(r)
            if (d == 0.0 || f.isNaN()) return@repeat
            val next = r - f / d
            if (next <= -0.9999 || next.isNaN()) return@repeat
            if (abs(next - r) < 1e-9) return next
            r = next
        }
        // Bisection fallback between -99.99% and +10000%.
        var lo = -0.9999
        var hi = 100.0
        var flo = npv(lo)
        if (flo * npv(hi) > 0) return null
        repeat(300) {
            val mid = (lo + hi) / 2
            val fm = npv(mid)
            if (abs(fm) < 1e-7) return mid
            if (flo * fm < 0) hi = mid else { lo = mid; flo = fm }
        }
        return (lo + hi) / 2
    }
}
