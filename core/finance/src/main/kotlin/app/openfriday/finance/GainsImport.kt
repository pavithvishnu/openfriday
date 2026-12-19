package app.openfriday.finance

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Reads realised profit and loss / capital gains reports from Groww, INDmoney, Zerodha and others (Excel or CSV).
 * Each row is one matched buy and sell. Columns are found by header names, so layouts can differ.
 */
object GainsImport {
    data class Row(
        val name: String,
        val isin: String?,
        val quantity: Double,
        val buyDate: LocalDate,
        val buyPrice: Double,
        val sellDate: LocalDate,
        val sellPrice: Double,
    ) {
        val isFund get() = isin?.startsWith("INF") == true
    }

    private val nameCols = listOf("stock name", "scheme name", "fund name", "security name", "company name", "instrument", "symbol", "name", "scrip", "stock", "scheme")
    private val isinCols = listOf("isin")
    private val qtyCols = listOf("quantity", "matched quantity", "qty", "units", "redeemed units", "sold quantity")
    private val buyDateCols = listOf("buy date", "purchase date", "date of purchase", "acquisition date", "date of acquisition", "entry date", "buy trade date")
    private val buyPriceCols = listOf("buy price", "purchase price", "avg. buy price", "average buy price", "buy rate", "purchase nav", "cost price", "entry price")
    private val buyValueCols = listOf("buy value", "purchase value", "acquisition cost", "cost of acquisition", "purchase amount", "invested value", "buy amount")
    private val sellDateCols = listOf("sell date", "sale date", "date of sale", "redeem date", "redemption date", "exit date", "sell trade date", "date of transfer")
    private val sellPriceCols = listOf("sell price", "sale price", "redeem price", "redemption price", "sell rate", "redemption nav", "exit price")
    private val sellValueCols = listOf("sell value", "sale value", "redemption value", "redeem value", "sale consideration", "sell amount", "full value of consideration")

    fun parseSheets(sheets: List<List<List<String>>>): List<Row> = sheets.flatMap(::parseTable)

    fun parseCsv(text: String): List<Row> = parseTable(text.lines().filter { it.isNotBlank() }.map(HoldingsImport::splitCsv))

    fun parseTable(rows: List<List<String>>): List<Row> {
        fun norm(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ").replace(Regex("\\((₹|rs\\.?|inr)\\)"), "").trim()
        val headerIndex = rows.indexOfFirst { r ->
            val h = r.map(::norm)
            h.any { c -> buyDateCols.any { c.startsWith(it) } } && h.any { c -> sellDateCols.any { c.startsWith(it) } }
        }
        if (headerIndex < 0) return emptyList()
        val header = rows[headerIndex].map(::norm)
        fun col(names: List<String>): Int? {
            names.forEach { n -> header.indexOfFirst { it == n }.takeIf { it >= 0 }?.let { return it } }
            names.forEach { n -> header.indexOfFirst { it.startsWith(n) }.takeIf { it >= 0 }?.let { return it } }
            return null
        }
        val iName = col(nameCols) ?: return emptyList()
        val iQty = col(qtyCols) ?: return emptyList()
        val iBuyD = col(buyDateCols)!!
        val iSellD = col(sellDateCols)!!
        val iBuyP = col(buyPriceCols); val iBuyV = col(buyValueCols)
        val iSellP = col(sellPriceCols); val iSellV = col(sellValueCols)
        val iIsin = col(isinCols)
        if ((iBuyP == null && iBuyV == null) || (iSellP == null && iSellV == null)) return emptyList()

        return rows.drop(headerIndex + 1).mapNotNull { r ->
            fun cell(i: Int?) = i?.let { r.getOrNull(it)?.trim() }?.takeIf { it.isNotEmpty() && it != "-" }
            val name = cell(iName) ?: return@mapNotNull null
            if (name.lowercase().startsWith("total")) return@mapNotNull null
            val qty = cell(iQty)?.num()?.let { kotlin.math.abs(it) }?.takeIf { it > 0 } ?: return@mapNotNull null
            val buyD = cell(iBuyD)?.let(::date) ?: return@mapNotNull null
            val sellD = cell(iSellD)?.let(::date) ?: return@mapNotNull null
            val buyP = cell(iBuyP)?.num() ?: cell(iBuyV)?.num()?.div(qty) ?: return@mapNotNull null
            val sellP = cell(iSellP)?.num() ?: cell(iSellV)?.num()?.div(qty) ?: return@mapNotNull null
            Row(name, cell(iIsin)?.uppercase()?.takeIf { Regex("^IN[A-Z0-9]{10}$").matches(it) }, qty, buyD, buyP, sellD, sellP)
        }
    }

    private fun String.num(): Double? = replace(",", "").replace("₹", "").replace("Rs.", "").trim().toDoubleOrNull()

    private val formats = listOf("dd-MM-yyyy", "dd/MM/yyyy", "yyyy-MM-dd", "dd-MMM-yyyy", "dd MMM yyyy", "dd-MMM-yy", "dd/MM/yy", "d-M-yyyy", "d/M/yyyy", "MMM dd, yyyy", "dd.MM.yyyy")
        .map { DateTimeFormatter.ofPattern(it, Locale.ENGLISH) }

    /** Text dates in the usual layouts, or Excel serial day numbers. */
    fun date(s: String): LocalDate? {
        var t = s.trim()
        t.toDoubleOrNull()?.let { n -> return if (n in 20_000.0..80_000.0) LocalDate.of(1899, 12, 30).plusDays(n.toLong()) else null }
        t = t.substringBefore('T')
        // Drop a trailing time ("15-07-2025 10:30:00").
        t = t.replace(Regex("\\s+\\d{1,2}:\\d{2}(:\\d{2})?(\\s*[AaPp][Mm])?$"), "")
        // "15-JUL-2025" / "15 jul 2025" -> "15-Jul-2025"
        t = t.replace(Regex("[A-Za-z]{3,}")) { m -> m.value.lowercase().replaceFirstChar(Char::uppercase).let { if (it.length > 3 && it != "Sept") it.take(3) else it.take(3) } }
        for (f in formats) runCatching { return LocalDate.parse(t, f) }
        return null
    }
}
