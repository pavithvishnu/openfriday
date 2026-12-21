package app.openfriday.finance

import java.time.LocalDate

/** Asset classes Openfriday tracks, with the allocation bucket each belongs to. */
enum class AssetClass(val label: String, val bucket: Bucket, val equityTax: Boolean) {
    MUTUAL_FUND("Mutual fund", Bucket.EQUITY, true),
    DEBT_FUND("Debt fund", Bucket.DEBT, false),
    STOCK("Stock", Bucket.EQUITY, true),
    ETF("ETF", Bucket.EQUITY, true),
    /** US and other foreign stocks and ETFs, priced in their own currency and converted to rupees. Taxed like debt (no equity rates). */
    US_STOCK("US stock", Bucket.EQUITY, false),
    FD("Fixed deposit", Bucket.DEBT, false),
    RD("Recurring deposit", Bucket.DEBT, false),
    EPF("EPF", Bucket.DEBT, false),
    PPF("PPF", Bucket.DEBT, false),
    NPS("NPS", Bucket.EQUITY, false),
    GOLD("Gold", Bucket.GOLD, false),
    SGB("Sovereign gold bond", Bucket.GOLD, false),
    DIGITAL_GOLD("Digital gold", Bucket.GOLD, false),
    CRYPTO("Crypto", Bucket.OTHER, false),
    CASH("Cash and savings", Bucket.CASH, false),
    REAL_ESTATE("Real estate", Bucket.OTHER, false),
    OTHER("Other", Bucket.OTHER, false),
}

enum class Bucket(val label: String) { EQUITY("Equity"), DEBT("Debt"), GOLD("Gold"), CASH("Cash"), OTHER("Other") }

/** How a holding is valued today. */
enum class Valuation {
    /** units × latest market price (MF NAV, stock, ETF, crypto, gold grams). */
    MARKET,
    /** Cumulative deposit interest from principal, rate and dates (FD, RD). */
    DEPOSIT,
    /** Last known balance grown at a rate (EPF, PPF). */
    BALANCE_GROWTH,
    /** A value the user types in (real estate, NPS, other). */
    MANUAL,
}

fun AssetClass.defaultValuation(): Valuation = when (this) {
    AssetClass.FD, AssetClass.RD -> Valuation.DEPOSIT
    AssetClass.EPF, AssetClass.PPF -> Valuation.BALANCE_GROWTH
    AssetClass.REAL_ESTATE, AssetClass.OTHER, AssetClass.NPS, AssetClass.CASH -> Valuation.MANUAL
    else -> Valuation.MARKET
}

/** Holding values needed for maths, independent of the database. */
data class HoldingInput(
    val id: Long,
    val assetClass: AssetClass,
    val units: Double,
    val investedPaise: Long,
    val latestPrice: Double?,
    val previousPrice: Double?,
    val principalPaise: Long?,
    val ratePct: Double?,
    val startDate: LocalDate?,
    val maturityDate: LocalDate?,
    val manualValuePaise: Long?,
    val manualValueDate: LocalDate?,
)

data class HoldingValue(val valuePaise: Long, val investedPaise: Long, val dayChangePaise: Long?) {
    val gainPaise get() = valuePaise - investedPaise
    val gainPct get() = if (investedPaise > 0) gainPaise * 100.0 / investedPaise else null
}

object Valuer {
    fun value(h: HoldingInput, today: LocalDate): HoldingValue {
        val valuation = h.assetClass.defaultValuation()
        return when {
            valuation == Valuation.MARKET && h.latestPrice != null -> {
                val v = Math.round(h.units * h.latestPrice * 100)
                val prev = h.previousPrice?.let { Math.round(h.units * it * 100) }
                HoldingValue(v, h.investedPaise, prev?.let { v - it })
            }
            valuation == Valuation.DEPOSIT && h.principalPaise != null && h.ratePct != null && h.startDate != null -> {
                val v = Deposits.cumulativeValue(h.principalPaise, h.ratePct, h.startDate, today, h.maturityDate)
                HoldingValue(v, h.principalPaise, null)
            }
            valuation == Valuation.BALANCE_GROWTH && h.manualValuePaise != null && h.ratePct != null && h.manualValueDate != null -> {
                HoldingValue(Deposits.estimateBalance(h.manualValuePaise, h.ratePct, h.manualValueDate, today), h.investedPaise, null)
            }
            else -> HoldingValue(h.manualValuePaise ?: h.investedPaise, h.investedPaise, null)
        }
    }
}

/** How much of a holding counts towards each bucket, using the scheme name for funds (a gold fund is gold, not equity). */
object BucketSplit {
    fun of(cls: AssetClass, name: String): Map<Bucket, Double> {
        if (cls != AssetClass.MUTUAL_FUND && cls != AssetClass.ETF && cls != AssetClass.DEBT_FUND) return mapOf(cls.bucket to 1.0)
        val n = name.lowercase()
        fun has(vararg w: String) = w.any { n.contains(it) }
        return when {
            has("gold") -> mapOf(Bucket.GOLD to 1.0)
            has("silver") -> mapOf(Bucket.OTHER to 1.0)
            has("multi asset", "multi-asset") -> mapOf(Bucket.EQUITY to 0.65, Bucket.DEBT to 0.2, Bucket.GOLD to 0.15)
            has("balanced advantage", "dynamic asset allocation") -> mapOf(Bucket.EQUITY to 0.5, Bucket.DEBT to 0.5)
            has("conservative hybrid", "regular savings") -> mapOf(Bucket.EQUITY to 0.25, Bucket.DEBT to 0.75)
            has("equity savings") -> mapOf(Bucket.EQUITY to 0.35, Bucket.DEBT to 0.65)
            has("aggressive hybrid", "equity hybrid", "hybrid equity") -> mapOf(Bucket.EQUITY to 0.75, Bucket.DEBT to 0.25)
            has("arbitrage", "liquid", "overnight", "money market", "gilt", "bond", "debt", "corporate", "banking and psu", "banking & psu",
                "short duration", "short term", "ultra short", "low duration", "medium duration", "long duration", "credit risk", "floater",
                "income", "target maturity", "sdl", "treasury") -> mapOf(Bucket.DEBT to 1.0)
            else -> mapOf(cls.bucket to 1.0)
        }
    }
}

/** Allocation against a target mix. */
object Allocation {
    data class Line(val bucket: Bucket, val valuePaise: Long, val pct: Double, val targetPct: Double?, val diffPaise: Long?)

    val defaultTarget = mapOf(Bucket.EQUITY to 60.0, Bucket.DEBT to 25.0, Bucket.GOLD to 10.0, Bucket.CASH to 5.0, Bucket.OTHER to 0.0)

    fun compute(byBucket: Map<Bucket, Long>, target: Map<Bucket, Double>?): List<Line> {
        val total = byBucket.values.sum().coerceAtLeast(1)
        return Bucket.entries.map { b ->
            val v = byBucket[b] ?: 0L
            val t = target?.get(b)
            Line(b, v, v * 100.0 / total, t, t?.let { (total * it / 100).toLong() - v })
        }.filter { it.valuePaise > 0 || (it.targetPct ?: 0.0) > 0 }
    }

    /** Plain-language hints for buckets more than [tolerancePct] away from target. */
    fun hints(lines: List<Line>, tolerancePct: Double = 5.0): List<String> = lines.mapNotNull { l ->
        val t = l.targetPct ?: return@mapNotNull null
        val gap = l.pct - t
        when {
            gap > tolerancePct -> "${l.bucket.label} is ${"%.0f".format(l.pct)}% against a ${"%.0f".format(t)}% target. Consider moving ${rupees(-(l.diffPaise ?: 0))} out."
            gap < -tolerancePct -> "${l.bucket.label} is ${"%.0f".format(l.pct)}% against a ${"%.0f".format(t)}% target. Consider adding ${rupees(l.diffPaise ?: 0)}."
            else -> null
        }
    }

    private fun rupees(paise: Long) = "₹" + "%,d".format(paise / 100)
}
