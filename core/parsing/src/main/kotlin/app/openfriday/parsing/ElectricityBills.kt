package app.openfriday.parsing

import java.time.YearMonth

/** Spots electricity bills and payments by the board's or company's name, and sums them by month. */
object ElectricityBills {
    private val boards = listOf(
        "electricity", "bescom", "hescom", "mescom", "gescom", "cesc", "tneb", "tangedco", "tnpdcl", "msedcl", "mahadiscom", "mahavitaran",
        "tata power", "adani electricity", "bses", "kseb", "tsspdcl", "tgspdcl", "apspdcl", "apepdcl", "uppcl", "pspcl", "dhbvn", "uhbvn",
        "wbsedcl", "jvvnl", "avvnl", "jdvvnl", "mpez", "mppkvvcl", "cspdcl", "torrent power", "noida power", "npcl", "bijli", "power bill",
        "electric bill", "power distribution", "discom",
    )

    fun matches(text: String?): Boolean {
        val t = text?.lowercase() ?: return false
        return boards.any { it in t }
    }

    data class Month(val month: YearMonth, val amountPaise: Long)

    /** One amount per month (largest single bill or payment that month, so a bill mail and its payment aren't added twice). */
    fun byMonth(entries: List<Pair<YearMonth, Long>>): List<Month> =
        entries.groupBy({ it.first }, { it.second }).map { (m, l) -> Month(m, l.max()) }.sortedBy { it.month }

    fun lines(months: List<Month>): List<String> {
        if (months.isEmpty()) return emptyList()
        val out = mutableListOf<String>()
        val last = months.last()
        months.dropLast(1).lastOrNull()?.let { prev ->
            if (prev.amountPaise > 0) {
                val pct = (last.amountPaise - prev.amountPaise) * 100.0 / prev.amountPaise
                out += "Latest bill is %s%.0f%% vs the month before.".format(if (pct >= 0) "+" else "", pct)
            }
        }
        months.firstOrNull { it.month == last.month.minusYears(1) }?.let { ly ->
            if (ly.amountPaise > 0) out += "Same month last year: ${Money.formatInr(ly.amountPaise, false)}."
        }
        val recent = months.takeLast(12)
        out += "12-month average: ${Money.formatInr(recent.sumOf { it.amountPaise } / recent.size, false)}."
        recent.maxByOrNull { it.amountPaise }?.let { out += "Highest: ${Money.formatInr(it.amountPaise, false)} in ${it.month.month.name.lowercase().replaceFirstChar(Char::uppercase)} ${it.month.year}." }
        return out
    }
}
