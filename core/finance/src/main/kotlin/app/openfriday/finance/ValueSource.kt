package app.openfriday.finance

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Where a holding's number comes from and how fresh it is, so every value on screen can say "AMFI · 18 Dec". */
object ValueSource {
    data class Info(val source: String, val asOf: LocalDate?, val stale: Boolean) {
        fun short(today: LocalDate = LocalDate.now()): String = source + (asOf?.let { " · " + day(it, today) } ?: "")
    }

    /**
     * [priceDate]: date of the feed price used, null if none. [manualPrice]: a price the user typed.
     * [manualValueDate]: date of a typed or imported value (EPF/PPF balance, NPS, property). [epfFromSms]: the EPF value came from EPFO SMS.
     */
    fun of(cls: AssetClass, priceDate: LocalDate?, manualPrice: Boolean, manualValueDate: LocalDate?, epfFromSms: Boolean = false, today: LocalDate = LocalDate.now()): Info {
        fun market(feed: String, staleDays: Long) = when {
            priceDate != null -> Info(feed, priceDate, ChronoUnit.DAYS.between(priceDate, today) > staleDays)
            manualPrice -> Info("Your price", null, false)
            else -> Info("No price yet", null, true)
        }
        return when (cls) {
            AssetClass.MUTUAL_FUND, AssetClass.DEBT_FUND -> market("AMFI NAV", 4)
            AssetClass.STOCK, AssetClass.ETF, AssetClass.SGB -> market("Yahoo Finance", 4)
            AssetClass.US_STOCK -> market("Yahoo Finance, in ₹", 4)
            AssetClass.CRYPTO -> market("CoinGecko", 1)
            AssetClass.GOLD, AssetClass.DIGITAL_GOLD -> market("Gold spot × USD/INR + duty", 3)
            AssetClass.FD, AssetClass.RD -> Info("Worked out from rate and dates", today, false)
            AssetClass.EPF -> Info(if (epfFromSms) "EPFO SMS, grown at 8.25%" else "Last balance, grown at 8.25%", manualValueDate, manualValueDate?.let { ChronoUnit.DAYS.between(it, today) > 400 } ?: true)
            AssetClass.PPF -> Info("Last balance, grown at the PPF rate", manualValueDate, manualValueDate?.let { ChronoUnit.DAYS.between(it, today) > 400 } ?: true)
            AssetClass.NPS, AssetClass.REAL_ESTATE, AssetClass.OTHER, AssetClass.CASH ->
                Info("Your entry", manualValueDate, manualValueDate?.let { ChronoUnit.DAYS.between(it, today) > 180 } ?: false)
        }
    }

    private val monthFmt = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
    private val yearFmt = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH)

    fun day(d: LocalDate, today: LocalDate = LocalDate.now()): String = when (ChronoUnit.DAYS.between(d, today)) {
        0L -> "today"; 1L -> "yesterday"
        else -> if (d.year == today.year) d.format(monthFmt) else d.format(yearFmt)
    }
}
