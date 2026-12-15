package app.openfriday.finance

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Parses AMFI's daily NAV file (https://www.amfiindia.com/spages/NAVAll.txt):
 *   Scheme Code;ISIN Div Payout/ ISIN Growth;ISIN Div Reinvestment;Scheme Name;Net Asset Value;Date
 */
object AmfiNav {
    const val URL = "https://www.amfiindia.com/spages/NAVAll.txt"

    data class Nav(val schemeCode: String, val isins: List<String>, val name: String, val nav: Double, val date: LocalDate)

    private val dateFmt = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH)
    private val isin = Regex("^IN[A-Z0-9]{10}$")

    fun parse(text: String): List<Nav> = text.lineSequence().mapNotNull { line ->
        val p = line.split(';')
        if (p.size < 6) return@mapNotNull null
        val nav = p[4].trim().toDoubleOrNull() ?: return@mapNotNull null
        val date = runCatching { LocalDate.parse(p[5].trim(), dateFmt) }.getOrNull() ?: return@mapNotNull null
        val isins = listOf(p[1].trim(), p[2].trim()).filter { isin.matches(it) }
        Nav(p[0].trim(), isins, p[3].trim(), nav, date)
    }.toList()

    /** ISIN -> NAV, for quick lookup. */
    fun byIsin(navs: List<Nav>): Map<String, Nav> = buildMap { navs.forEach { n -> n.isins.forEach { put(it, n) } } }
}
