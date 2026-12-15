package app.openfriday.finance

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Reads the text of a CAMS/KFintech consolidated account statement (CAS) for mutual funds, and demat holdings lines
 * from an NSDL/CDSL CAS. The PDF is opened (with its password) on the phone; only this text parser sees it.
 */
object CasParser {
    data class Txn(val date: LocalDate, val description: String, val amountPaise: Long, val units: Double, val nav: Double?, val type: TxnType)

    enum class TxnType { BUY, SIP, SELL, SWITCH_IN, SWITCH_OUT, DIVIDEND_REINVEST, DIVIDEND_PAYOUT, OTHER }

    data class Scheme(
        val folio: String?,
        val name: String,
        val isin: String?,
        val amc: String?,
        val closingUnits: Double?,
        val nav: Double?,
        val navDate: LocalDate?,
        val costPaise: Long?,
        val marketValuePaise: Long?,
        val transactions: List<Txn>,
    )

    data class DematHolding(val isin: String, val name: String, val quantity: Double, val pricePerUnit: Double?, val valuePaise: Long?)

    data class Result(val schemes: List<Scheme>, val demat: List<DematHolding>)

    private val opt = setOf(RegexOption.IGNORE_CASE)
    private val dateFmt = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH)
    private val folioRe = Regex("Folio\\s*No\\s*:\\s*([A-Z0-9/ ]+?)(?:\\s{2,}|\\s+PAN|\\s+KYC|$)", opt)
    private val isinRe = Regex("ISIN\\s*:\\s*(IN[A-Z0-9]{10})", opt)
    private val schemeStart = Regex("^[A-Z0-9]{2,12}-(.+?)(?:\\(Advisor|\\(Non-Demat|Registrar|ISIN|$)", opt)
    private val closingRe = Regex("Closing\\s+Unit\\s+Balance\\s*:\\s*([0-9,]+\\.?[0-9]*)", opt)
    private val navRe = Regex("NAV\\s+on\\s+(\\d{2}-[A-Za-z]{3}-\\d{4})\\s*:\\s*INR\\s*([0-9,]+\\.?[0-9]*)", opt)
    private val costRe = Regex("(?:Total\\s+)?Cost\\s+Value\\s*:\\s*(?:INR\\s*)?([0-9,]+\\.?[0-9]*)", opt)
    private val marketRe = Regex("Market\\s+Value\\s+on\\s+\\d{2}-[A-Za-z]{3}-\\d{4}\\s*:\\s*INR\\s*([0-9,]+\\.?[0-9]*)", opt)
    private val num = "\\(?-?[0-9][0-9,]*\\.?[0-9]*\\)?"
    private val txnRe = Regex("^(\\d{2}-[A-Za-z]{3}-\\d{4})\\s+(.+?)\\s+($num)\\s+($num)\\s+($num)\\s+($num)\\s*$")
    private val dematRe = Regex("^(IN[EF][A-Z0-9]{9})\\s+(.+?)\\s+([0-9][0-9,]*\\.?[0-9]*)\\s+(?:.*?\\s)?([0-9][0-9,]*\\.[0-9]{2})\\s+([0-9][0-9,]*\\.[0-9]{2})\\s*$")
    private val amcRe = Regex("^([A-Za-z .&]+(?:Mutual Fund|MF))\\s*$", opt)

    fun parse(text: String): Result {
        val lines = text.lines().map { it.replace(' ', ' ').trim() }.filter { it.isNotEmpty() }
        val schemes = mutableListOf<Scheme>()
        val demat = mutableListOf<DematHolding>()
        var folio: String? = null
        var amc: String? = null
        var cur: MutableScheme? = null

        fun flush() {
            cur?.let { schemes += it.build() }
            cur = null
        }

        for (line in lines) {
            amcRe.matchEntire(line)?.let { amc = it.groupValues[1].trim() }
            folioRe.find(line)?.let { folio = it.groupValues[1].trim().replace(" ", "") }

            val isin = isinRe.find(line)?.groupValues?.get(1)
            val start = schemeStart.find(line)
            if (start != null && (isin != null || line.contains("Registrar", true) || line.contains("Advisor", true))) {
                flush()
                cur = MutableScheme(folio, start.groupValues[1].trim().trimEnd('-', ' '), isin, amc)
                continue
            }
            if (isin != null && cur != null && cur!!.isin == null) cur!!.isin = isin

            val c = cur
            if (c != null) {
                closingRe.find(line)?.let { c.closing = it.groupValues[1].toDoubleClean() }
                navRe.find(line)?.let {
                    c.navDate = runCatching { LocalDate.parse(capMonth(it.groupValues[1]), dateFmt) }.getOrNull()
                    c.nav = it.groupValues[2].toDoubleClean()
                }
                costRe.find(line)?.let { c.cost = it.groupValues[1].toPaise() }
                marketRe.find(line)?.let { c.market = it.groupValues[1].toPaise() }
                if (closingRe.containsMatchIn(line)) continue
                txnRe.matchEntire(line)?.let { m ->
                    val date = runCatching { LocalDate.parse(capMonth(m.groupValues[1]), dateFmt) }.getOrNull() ?: return@let
                    val desc = m.groupValues[2].trim()
                    val amount = m.groupValues[3].toSignedDouble()
                    val units = m.groupValues[4].toSignedDouble()
                    val nav = m.groupValues[5].toSignedDouble()
                    c.txns += Txn(date, desc, (amount * 100).toLong(), units, nav, classify(desc, units))
                }
            }

            dematRe.matchEntire(line)?.let { m ->
                demat += DematHolding(
                    isin = m.groupValues[1], name = m.groupValues[2].trim(),
                    quantity = m.groupValues[3].toDoubleClean() ?: return@let,
                    pricePerUnit = m.groupValues[4].toDoubleClean(), valuePaise = m.groupValues[5].toPaise(),
                )
            }
        }
        flush()
        return Result(schemes.filter { it.isin != null || it.closingUnits != null }, demat)
    }

    private fun classify(desc: String, units: Double): TxnType {
        val d = desc.lowercase()
        return when {
            "switch" in d && units >= 0 -> TxnType.SWITCH_IN
            "switch" in d -> TxnType.SWITCH_OUT
            "reinvest" in d -> TxnType.DIVIDEND_REINVEST
            ("idcw" in d || "dividend" in d) && "paid" in d -> TxnType.DIVIDEND_PAYOUT
            "redemption" in d || "redeem" in d || units < 0 -> TxnType.SELL
            "sip" in d || "systematic" in d -> TxnType.SIP
            "purchase" in d || "investment" in d || units > 0 -> TxnType.BUY
            else -> TxnType.OTHER
        }
    }

    private class MutableScheme(val folio: String?, val name: String, var isin: String?, val amc: String?) {
        var closing: Double? = null
        var nav: Double? = null
        var navDate: LocalDate? = null
        var cost: Long? = null
        var market: Long? = null
        val txns = mutableListOf<Txn>()
        fun build() = Scheme(folio, name, isin, amc, closing, nav, navDate, cost, market, txns.toList())
    }

    private fun capMonth(s: String): String {
        val p = s.split('-')
        return if (p.size == 3) "${p[0]}-${p[1].lowercase().replaceFirstChar { it.uppercase() }}-${p[2]}" else s
    }

    private fun String.toDoubleClean(): Double? = replace(",", "").toDoubleOrNull()
    private fun String.toPaise(): Long? = toDoubleClean()?.let { Math.round(it * 100) }
    private fun String.toSignedDouble(): Double {
        val neg = startsWith("(") || startsWith("-")
        val v = replace("(", "").replace(")", "").replace(",", "").removePrefix("-").toDoubleOrNull() ?: 0.0
        return if (neg) -v else v
    }
}
