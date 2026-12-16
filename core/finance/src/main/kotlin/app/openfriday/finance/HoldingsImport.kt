package app.openfriday.finance

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Imports holdings exported by Groww, INDmoney or any broker as CSV or XLSX. Columns are found by their header names,
 * so the exact layout does not matter.
 */
object HoldingsImport {
    enum class Kind { STOCK, MUTUAL_FUND }

    data class Row(
        val kind: Kind,
        val name: String,
        val isin: String?,
        val symbol: String?,
        val quantity: Double,
        val avgPrice: Double?,
        val investedPaise: Long?,
        val currentValuePaise: Long?,
        val folio: String?,
        /** "USD" for US-stock exports (INDmoney US, Vested…): amounts are in dollars and tickers have no exchange suffix. */
        val currency: String = "INR",
    )

    private val nameCols = listOf("stock name", "scheme name", "fund name", "company name", "security name", "instrument", "name", "scheme", "stock", "company")
    private val qtyCols = listOf("quantity", "units", "qty", "balance units", "shares", "holding")
    private val avgCols = listOf("cost price", "average buy price", "avg. buy price", "avg buy price", "average price", "avg price", "avg. cost", "avg cost", "average cost", "buy avg")
    private val investedCols = listOf("invested value", "buy value", "invested amount", "investment", "invested", "cost value", "total cost")
    private val currentCols = listOf("current value", "closing value", "market value", "present value", "value")
    private val isinCols = listOf("isin")
    private val symbolCols = listOf("symbol", "ticker", "nse symbol", "trading symbol")
    private val folioCols = listOf("folio no.", "folio number", "folio")

    fun parseCsv(text: String): List<Row> = parseTable(text.lines().filter { it.isNotBlank() }.map(::splitCsv))

    fun parseXlsx(bytes: ByteArray): List<Row> = parseTable(Xlsx.firstSheet(bytes))

    fun parseTable(rows: List<List<String>>): List<Row> {
        val headerIndex = rows.indexOfFirst { r ->
            val lower = r.map { it.trim().lowercase() }
            lower.any { c -> nameCols.any { c == it || c.startsWith(it) } } && lower.any { c -> qtyCols.any { c == it || c.startsWith(it) } }
        }
        if (headerIndex < 0) return emptyList()
        val rawHeader = rows[headerIndex].map { it.trim().lowercase() }
        // Drop currency marks so "($) Invested Value" matches "invested value".
        val header = rawHeader.map { it.replace(Regex("\\((\\$|usd|₹|inr|rs\\.?)\\)"), "").replace("$", "").trim() }
        fun col(names: List<String>): Int? {
            names.forEach { n -> header.indexOfFirst { it == n }.takeIf { it >= 0 }?.let { return it } }
            names.forEach { n -> header.indexOfFirst { it.startsWith(n) }.takeIf { it >= 0 }?.let { return it } }
            return null
        }
        val iName = col(nameCols) ?: return emptyList()
        val iQty = col(qtyCols) ?: return emptyList()
        val iAvg = col(avgCols)
        val iInv = col(investedCols)
        val iCur = col(currentCols)
        val iIsin = col(isinCols)
        val iSym = col(symbolCols)
        val iFolio = col(folioCols)
        // "($) Market Price", "Value (USD)", or a US broker column mark a dollar report.
        val usd = rawHeader.any { it.contains("($)") || it.contains("(usd)") || it.contains("usd") || it.startsWith("$") } ||
            rows.drop(headerIndex + 1).any { r -> r.any { c -> c.trim().uppercase().let { it == "INDMONEY GLOBAL" || it == "VESTED" || it.endsWith("USD") } } }
        val isMf = header.any { it.contains("scheme") || it.contains("folio") || it.contains("units") || it.contains("amc") }

        return rows.drop(headerIndex + 1).mapNotNull { r ->
            fun cell(i: Int?) = i?.let { r.getOrNull(it)?.trim() }?.takeIf { it.isNotEmpty() && it != "-" }
            val name = cell(iName) ?: return@mapNotNull null
            if (name.lowercase().startsWith("total")) return@mapNotNull null
            val qty = cell(iQty)?.num() ?: return@mapNotNull null
            if (qty <= 0) return@mapNotNull null
            Row(
                kind = if (isMf || cell(iIsin)?.startsWith("INF") == true) Kind.MUTUAL_FUND else Kind.STOCK,
                name = name,
                isin = cell(iIsin)?.uppercase()?.takeIf { Regex("^IN[A-Z0-9]{10}$").matches(it) },
                symbol = cell(iSym)?.uppercase(),
                quantity = qty,
                avgPrice = cell(iAvg)?.num(),
                investedPaise = cell(iInv)?.num()?.let { Math.round(it * 100) },
                currentValuePaise = cell(iCur)?.num()?.let { Math.round(it * 100) },
                folio = cell(iFolio),
                currency = if (usd) "USD" else "INR",
            )
        }
    }

    private fun String.num(): Double? = replace(",", "").replace("₹", "").replace("Rs.", "").replace("$", "").trim().toDoubleOrNull()

    internal fun splitCsv(line: String): List<String> {
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }
}

/** Just enough XLSX reading for broker exports: the first worksheet as rows of strings. */
object Xlsx {
    /** Every worksheet, in workbook order (sheet1, sheet2, …). */
    fun allSheets(bytes: ByteArray): List<List<List<String>>> {
        val names = mutableListOf<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) { val e = z.nextEntry ?: break; if (e.name.startsWith("xl/worksheets/sheet") && e.name.endsWith(".xml")) names += e.name }
        }
        return names.sortedWith(compareBy({ it.length }, { it })).map { sheet(bytes, it) }
    }

    fun firstSheet(bytes: ByteArray): List<List<String>> = sheet(bytes, null)

    private fun sheet(bytes: ByteArray, wanted: String?): List<List<String>> {
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.name == "xl/sharedStrings.xml" || e.name.startsWith("xl/worksheets/sheet")) files[e.name] = z.readBytes()
            }
        }
        val shared = files["xl/sharedStrings.xml"]?.let { xml ->
            val doc = dom(xml)
            val si = doc.getElementsByTagName("si")
            (0 until si.length).map { i ->
                val ts = (si.item(i) as Element).getElementsByTagName("t")
                (0 until ts.length).joinToString("") { ts.item(it).textContent }
            }
        } ?: emptyList()
        val sheetName = wanted ?: files.keys.filter { it.startsWith("xl/worksheets/sheet") }
            .minWithOrNull(compareBy({ it.length }, { it })) ?: return emptyList()
        val doc = dom(files.getValue(sheetName))
        val rows = doc.getElementsByTagName("row")
        return (0 until rows.length).map { ri ->
            val cells = (rows.item(ri) as Element).getElementsByTagName("c")
            val out = mutableListOf<String>()
            for (ci in 0 until cells.length) {
                val c = cells.item(ci) as Element
                val col = colIndex(c.getAttribute("r"))
                while (out.size < col) out += ""
                val type = c.getAttribute("t")
                val v = c.getElementsByTagName("v").item(0)?.textContent
                val text = when (type) {
                    "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) }.orEmpty()
                    "inlineStr" -> c.getElementsByTagName("t").item(0)?.textContent.orEmpty()
                    else -> v.orEmpty()
                }
                if (col < out.size) out[col] = text else out += text
            }
            out
        }
    }

    private fun dom(bytes: ByteArray) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        .newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (!ch.isLetter()) break
            n = n * 26 + (ch.uppercaseChar() - 'A' + 1)
        }
        return (n - 1).coerceAtLeast(0)
    }
}
