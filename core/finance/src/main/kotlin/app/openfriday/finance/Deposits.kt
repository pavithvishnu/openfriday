package app.openfriday.finance

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/** Interest maths for fixed deposits and small savings schemes. */
object Deposits {
    /**
     * Value of a cumulative deposit: [principalPaise] at [ratePct] a year, compounded [timesPerYear] times a year
     * (Indian bank FDs compound quarterly), from [start] to [asOf] (capped at [maturity]).
     */
    fun cumulativeValue(
        principalPaise: Long,
        ratePct: Double,
        start: LocalDate,
        asOf: LocalDate,
        maturity: LocalDate? = null,
        timesPerYear: Int = 4,
    ): Long {
        val end = if (maturity != null && asOf.isAfter(maturity)) maturity else asOf
        if (!end.isAfter(start)) return principalPaise
        val years = ChronoUnit.DAYS.between(start, end) / 365.0
        val value = principalPaise * (1 + ratePct / 100 / timesPerYear).pow(timesPerYear * years)
        return value.toLong()
    }

    /** Maturity amount of a cumulative FD. */
    fun maturityValue(principalPaise: Long, ratePct: Double, start: LocalDate, maturity: LocalDate, timesPerYear: Int = 4): Long =
        cumulativeValue(principalPaise, ratePct, start, maturity, maturity, timesPerYear)

    /**
     * Estimate for EPF/PPF style balances: the last known [balancePaise] on [balanceDate] grows at [ratePct] a year,
     * compounded yearly, with simple interest for the part year. Contributions after that date are not included.
     */
    fun estimateBalance(balancePaise: Long, ratePct: Double, balanceDate: LocalDate, asOf: LocalDate): Long {
        if (!asOf.isAfter(balanceDate)) return balancePaise
        val days = ChronoUnit.DAYS.between(balanceDate, asOf)
        val fullYears = (days / 365).toInt()
        val rest = (days % 365) / 365.0
        val v = balancePaise * (1 + ratePct / 100).pow(fullYears) * (1 + ratePct / 100 * rest)
        return v.toLong()
    }
}

/** Loan maths. */
object Loans {
    /** Standard EMI for [principalPaise] at [ratePct] a year over [months]. */
    fun emi(principalPaise: Long, ratePct: Double, months: Int): Long {
        if (months <= 0) return principalPaise
        val r = ratePct / 12 / 100
        if (r == 0.0) return principalPaise / months
        val f = (1 + r).pow(months)
        return (principalPaise * r * f / (f - 1)).toLong()
    }

    /** Outstanding principal after [paidMonths] EMIs of [emiPaise]. */
    fun outstanding(principalPaise: Long, ratePct: Double, emiPaise: Long, paidMonths: Int): Long {
        val r = ratePct / 12 / 100
        var bal = principalPaise.toDouble()
        repeat(paidMonths.coerceAtLeast(0)) {
            bal = bal * (1 + r) - emiPaise
            if (bal <= 0) return 0
        }
        return bal.toLong()
    }

    fun monthsPaid(start: LocalDate, asOf: LocalDate): Int =
        ChronoUnit.MONTHS.between(start.withDayOfMonth(1), asOf.withDayOfMonth(1)).toInt().coerceAtLeast(0)
}
