package app.openfriday.finance

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.pow

/** Old-regime deduction limits and what is left to use. Amounts in paise. */
object TaxPlan {
    enum class Section(val label: String) {
        C80("80C"), CCD1B("80CCD(1B) NPS"), D_SELF("80D self and family"), D_PARENTS("80D parents")
    }

    fun limit(s: Section, selfSenior: Boolean = false, parentsSenior: Boolean = false): Long = when (s) {
        Section.C80 -> 1_50_000_00L
        Section.CCD1B -> 50_000_00L
        Section.D_SELF -> if (selfSenior) 50_000_00L else 25_000_00L
        Section.D_PARENTS -> if (parentsSenior) 50_000_00L else 25_000_00L
    }

    data class Line(val section: Section, val usedPaise: Long, val limitPaise: Long) {
        val leftPaise get() = (limitPaise - usedPaise).coerceAtLeast(0)
        val counted get() = usedPaise.coerceAtMost(limitPaise)
    }

    /** Plain suggestions for the room left in each section. */
    fun suggestions(lines: List<Line>, monthsLeftInFy: Int): List<String> = lines.filter { it.leftPaise > 0 }.map { l ->
        val left = rupees(l.leftPaise)
        val perMonth = if (monthsLeftInFy > 0) " (about ${rupees(l.leftPaise / monthsLeftInFy)} a month till March)" else ""
        when (l.section) {
            Section.C80 -> "$left of 80C is unused$perMonth. ELSS has the shortest lock-in (3 years); PPF, a tax-saver FD, life insurance premiums, home loan principal and children's tuition fees also count."
            Section.CCD1B -> "$left more in NPS Tier 1 is deductible on top of 80C."
            Section.D_SELF -> "$left of 80D is unused for your own health insurance. Preventive check-ups count up to ₹5,000 within this."
            Section.D_PARENTS -> "$left of 80D is unused for parents' health insurance or, for senior citizens without cover, their medical bills."
        }
    }

    /** Months left in the Indian financial year (April to March), counting this one. */
    fun monthsLeft(today: LocalDate): Int {
        val fyEnd = if (today.monthValue >= 4) YearMonth.of(today.year + 1, 3) else YearMonth.of(today.year, 3)
        return (fyEnd.year * 12 + fyEnd.monthValue) - (today.year * 12 + today.monthValue) + 1
    }

    /** Tax saved by a deduction at a slab rate, plus 4% cess. */
    fun taxSaved(deductionPaise: Long, slabPct: Double) = Math.round(deductionPaise * slabPct / 100 * 1.04)

    internal fun rupees(paise: Long) = "₹" + "%,d".format(paise / 100)
}

/** Retirement / FIRE maths. Rates are yearly percentages; amounts in paise. */
object Fire {
    data class Input(
        val age: Int,
        val retireAge: Int,
        val monthlyExpensePaise: Long,
        val currentCorpusPaise: Long,
        val monthlyInvestPaise: Long,
        val inflationPct: Double = 6.0,
        val returnPct: Double = 11.0,
        /** Safe withdrawal rate: 3.5% suits India's higher inflation better than the US 4%. */
        val withdrawalPct: Double = 3.5,
    )

    data class Result(
        val years: Int,
        val expenseAtRetirePaise: Long,
        val corpusNeededPaise: Long,
        val projectedPaise: Long,
        val sipNeededPaise: Long,
        /** Age at which the projected corpus first covers the need, at the current investing rate; null if not by 75. */
        val fireAge: Int?,
    ) { val onTrack get() = projectedPaise >= corpusNeededPaise }

    fun plan(i: Input): Result {
        val years = (i.retireAge - i.age).coerceAtLeast(0)
        val need = { y: Int -> i.monthlyExpensePaise * 12 * (1 + i.inflationPct / 100).pow(y) / (i.withdrawalPct / 100) }
        val expense = i.monthlyExpensePaise * (1 + i.inflationPct / 100).pow(years)
        val corpus = need(years)
        val projected = futureValue(i.currentCorpusPaise.toDouble(), i.monthlyInvestPaise.toDouble(), i.returnPct, years)
        val gap = corpus - futureValue(i.currentCorpusPaise.toDouble(), 0.0, i.returnPct, years)
        val sip = if (gap <= 0) 0.0 else gap / annuityFactor(i.returnPct, years)
        val fireAge = (0..(75 - i.age).coerceAtLeast(0)).firstOrNull { y ->
            futureValue(i.currentCorpusPaise.toDouble(), i.monthlyInvestPaise.toDouble(), i.returnPct, y) >= need(y)
        }?.let { i.age + it }
        return Result(years, Math.round(expense), Math.round(corpus), Math.round(projected), Math.round(sip), fireAge)
    }

    private fun monthlyRate(pct: Double) = (1 + pct / 100).pow(1.0 / 12) - 1

    /** Lump sum grown for [years] plus a monthly SIP invested at the start of each month. */
    fun futureValue(lump: Double, monthly: Double, pct: Double, years: Int): Double {
        val n = years * 12
        val r = monthlyRate(pct)
        return lump * (1 + r).pow(n) + monthly * annuityFactorMonths(r, n)
    }

    private fun annuityFactor(pct: Double, years: Int) = annuityFactorMonths(monthlyRate(pct), years * 12)

    private fun annuityFactorMonths(r: Double, n: Int): Double =
        if (n == 0) 0.0 else if (r == 0.0) n.toDouble() else ((1 + r).pow(n) - 1) / r * (1 + r)
}

/** Groups funds that likely hold the same stocks, judged from the scheme name (no holdings data is downloaded). */
object FundOverlap {
    data class Group(val category: String, val funds: List<String>, val note: String)

    private val categories = listOf(
        "Nifty 50 index" to listOf("nifty 50 index", "nifty50 index", "nifty 50 etf", "niftybees", "nifty bees"),
        "Sensex index" to listOf("sensex"),
        "Nifty Next 50 index" to listOf("next 50", "junior bees", "juniorbees"),
        "Midcap 150 index" to listOf("midcap 150"),
        "Smallcap 250 index" to listOf("smallcap 250"),
        "Large cap" to listOf("large cap", "largecap", "bluechip", "blue chip", "top 100", "frontline"),
        "Large and mid cap" to listOf("large & mid", "large and mid", "large & midcap"),
        "Flexi cap" to listOf("flexi cap", "flexicap"),
        "Multi cap" to listOf("multi cap", "multicap"),
        "Mid cap" to listOf("mid cap", "midcap", "emerging"),
        "Small cap" to listOf("small cap", "smallcap"),
        "ELSS" to listOf("elss", "tax saver", "taxsaver", "long term equity", "tax relief"),
        "Value / contra" to listOf("value", "contra"),
        "Focused" to listOf("focused", "focus"),
        "Nasdaq / US" to listOf("nasdaq", "s&p 500", "us equity", "fang"),
    )

    fun category(name: String): String? {
        val n = name.lowercase()
        return categories.firstOrNull { (_, keys) -> keys.any { it in n } }?.first
    }

    fun groups(fundNames: List<String>): List<Group> = fundNames.distinct().groupBy { category(it) }
        .filterKeys { it != null }.filterValues { it.size > 1 }
        .map { (cat, funds) ->
            val note = when {
                cat!!.endsWith("index") -> "Index funds on the same index hold the same stocks: keep the one with the lowest expense ratio."
                cat in setOf("Large cap", "ELSS", "Flexi cap", "Large and mid cap", "Focused") -> "Funds in this category usually share many of their top holdings (often 50% or more)."
                else -> "Funds in the same category often share holdings; check their portfolios before adding more."
            }
            Group(cat, funds, note)
        }
}

/** Fixed deposits laid out by maturity, to spot bunching and gaps. */
object FdLadder {
    data class Rung(val name: String, val maturity: LocalDate, val valuePaise: Long)
    data class Quarter(val label: String, val rungs: List<Rung>) { val totalPaise get() = rungs.sumOf { it.valuePaise } }

    fun quarters(rungs: List<Rung>, today: LocalDate, count: Int = 8): List<Quarter> {
        val start = YearMonth.from(today).let { it.minusMonths(((it.monthValue - 1) % 3).toLong()) }
        return (0 until count).map { q ->
            val from = start.plusMonths(q * 3L).atDay(1)
            val to = start.plusMonths(q * 3L + 2).atEndOfMonth()
            val label = "Q${(from.monthValue - 1) / 3 + 1} ${from.year} (${from.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }}–${to.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }})"
            Quarter(label, rungs.filter { !it.maturity.isBefore(from) && !it.maturity.isAfter(to) }.sortedBy { it.maturity })
        }
    }

    /** Hints: too much maturing in one quarter, or long gaps with nothing maturing. */
    fun hints(quarters: List<Quarter>): List<String> {
        val total = quarters.sumOf { it.totalPaise }
        if (total == 0L) return emptyList()
        val out = mutableListOf<String>()
        quarters.filter { it.totalPaise * 2 > total && quarters.count { q -> q.totalPaise > 0 } > 1 }.forEach {
            out += "Over half of your FD money matures in ${it.label}. Spreading renewals across quarters keeps some cash free every few months."
        }
        var run = 0
        var longest = 0
        for (q in quarters) { if (q.totalPaise == 0L) { run++; longest = maxOf(longest, run) } else run = 0 }
        if (longest >= 3) out += "Nothing matures for $longest quarters in a row. When the next FD matures, consider splitting it into shorter and longer terms."
        return out
    }
}
