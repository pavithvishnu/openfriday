package app.openfriday.finance

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Realised capital gains for the Indian financial year (April to March), matched first-in-first-out.
 *
 * Rules (from 23 July 2024): listed equity and equity funds are long term after 12 months, taxed at 12.5% above
 * ₹1.25 lakh a year, and 20% short term. Equity bought before 1 Feb 2018 uses the grandfathered cost:
 * max(actual cost, min(fair value on 31 Jan 2018, sale price)). Debt funds bought from 1 Apr 2023 are taxed at slab
 * rate whatever the holding period. Gold and other assets are long term after 24 months at 12.5%.
 */
object CapitalGains {
    enum class Term { SHORT, LONG, SLAB }

    data class Lot(val date: LocalDate, val units: Double, val price: Double)
    data class Sale(val date: LocalDate, val units: Double, val price: Double)

    data class Gain(
        val holdingId: Long,
        val saleDate: LocalDate,
        val buyDate: LocalDate,
        val units: Double,
        val costPaise: Long,
        val proceedsPaise: Long,
        val term: Term,
    ) {
        val gainPaise get() = proceedsPaise - costPaise
    }

    val GRANDFATHER_DATE: LocalDate = LocalDate.of(2018, 1, 31)
    private val DEBT_SLAB_FROM: LocalDate = LocalDate.of(2023, 4, 1)
    const val LTCG_EXEMPTION_PAISE = 1_25_000_00L
    const val EQUITY_LTCG_RATE = 12.5
    const val EQUITY_STCG_RATE = 20.0

    fun fyOf(date: LocalDate): Int = if (date.monthValue >= 4) date.year else date.year - 1
    fun fyLabel(fy: Int) = "FY $fy-${(fy + 1) % 100}"
    fun fyRange(fy: Int): ClosedRange<LocalDate> = LocalDate.of(fy, 4, 1)..LocalDate.of(fy + 1, 3, 31)

    fun realised(
        holdingId: Long,
        assetClass: AssetClass,
        buys: List<Lot>,
        sales: List<Sale>,
        fmv2018: Double? = null,
    ): List<Gain> {
        val queue = ArrayDeque(buys.sortedBy { it.date }.map { it.copy() })
        val out = mutableListOf<Gain>()
        for (s in sales.sortedBy { it.date }) {
            var left = s.units
            while (left > 1e-9 && queue.isNotEmpty()) {
                val lot = queue.removeFirst()
                val take = minOf(left, lot.units)
                var costPrice = lot.price
                if (assetClass.equityTax && lot.date.isBefore(LocalDate.of(2018, 2, 1)) && fmv2018 != null) {
                    costPrice = maxOf(lot.price, minOf(fmv2018, s.price))
                }
                out += Gain(holdingId, s.date, lot.date, take, Math.round(take * costPrice * 100), Math.round(take * s.price * 100),
                    termOf(assetClass, lot.date, s.date))
                left -= take
                if (lot.units - take > 1e-9) queue.addFirst(lot.copy(units = lot.units - take))
            }
        }
        return out
    }

    fun termOf(assetClass: AssetClass, buy: LocalDate, sell: LocalDate): Term {
        val months = ChronoUnit.MONTHS.between(buy, sell)
        return when {
            assetClass == AssetClass.DEBT_FUND && !buy.isBefore(DEBT_SLAB_FROM) -> Term.SLAB
            assetClass.equityTax -> if (months >= 12 && sell.isAfter(buy.plusMonths(12))) Term.LONG else Term.SHORT
            assetClass in setOf(AssetClass.FD, AssetClass.RD, AssetClass.EPF, AssetClass.PPF, AssetClass.CASH) -> Term.SLAB
            else -> if (sell.isAfter(buy.plusMonths(24))) Term.LONG else Term.SLAB
        }
    }

    data class FySummary(
        val fy: Int,
        val equityStcgPaise: Long,
        val equityLtcgPaise: Long,
        val otherLtcgPaise: Long,
        val slabGainsPaise: Long,
        val estimatedTaxPaise: Long,
    )

    /** Tax estimate before cess and surcharge; slab-rate gains are listed, not taxed here. */
    fun summary(fy: Int, gains: List<Gain>, classes: Map<Long, AssetClass>): FySummary {
        val inFy = gains.filter { fyOf(it.saleDate) == fy }
        fun sum(pred: (Gain) -> Boolean) = inFy.filter(pred).sumOf { it.gainPaise }
        val eq = { g: Gain -> classes[g.holdingId]?.equityTax == true }
        val stcg = sum { eq(it) && it.term == Term.SHORT }
        val ltcg = sum { eq(it) && it.term == Term.LONG }
        val otherLt = sum { !eq(it) && it.term == Term.LONG }
        val slab = sum { it.term == Term.SLAB || (!eq(it) && it.term == Term.SHORT) }
        val tax = (maxOf(0, stcg) * EQUITY_STCG_RATE / 100) +
            (maxOf(0, ltcg - LTCG_EXEMPTION_PAISE) * EQUITY_LTCG_RATE / 100) +
            (maxOf(0, otherLt) * EQUITY_LTCG_RATE / 100)
        return FySummary(fy, stcg, ltcg, otherLt, slab, tax.toLong())
    }
}
