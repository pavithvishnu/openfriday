package app.openfriday.portfolio.importer

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.HoldingEntity
import app.openfriday.core.db.InvestmentTxnEntity
import app.openfriday.core.db.PRICE_SCALE
import app.openfriday.core.db.PriceEntity
import app.openfriday.finance.AmfiNav
import app.openfriday.finance.AssetClass
import app.openfriday.finance.PriceFeeds
import app.openfriday.finance.CasParser
import app.openfriday.finance.HoldingsImport
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Imports holdings from a CAS PDF or a broker CSV/XLSX. The file is read on the phone and not kept. */
@Singleton
class PortfolioImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val epf: app.openfriday.portfolio.data.EpfSync,
) {
    private val dao = db.portfolio()

    class PasswordNeeded : Exception("This PDF is password protected")

    data class Summary(val holdingsAdded: Int, val holdingsUpdated: Int, val transactions: Int, val notes: List<String>) {
        override fun toString() = buildString {
            append("$holdingsAdded added, $holdingsUpdated updated")
            if (transactions > 0) append(", $transactions transactions")
            append(".")
            notes.forEach { append("\n").append(it) }
        }
    }

    suspend fun importFile(uri: Uri, password: String?): Summary = withContext(Dispatchers.IO) {
        val type = context.contentResolver.getType(uri).orEmpty()
        val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val isPdf = type == "application/pdf" || bytes.take(4).toByteArray().decodeToString() == "%PDF"
        val isZip = bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        when {
            isPdf -> pdfText(bytes, password).let { text ->
                if (app.openfriday.parsing.EpfParser.looksLikePassbook(text)) {
                    val line = epf.importPassbook(text) ?: "This looks like an EPF passbook, but no member ID or balance could be read."
                    Summary(0, if (line.startsWith("EPF")) 1 else 0, 0, listOf(line))
                } else importCas(text)
            }
            // A realised P&L / capital gains report has buy and sell dates; anything else is a holdings report.
            isZip -> app.openfriday.finance.GainsImport.parseSheets(app.openfriday.finance.Xlsx.allSheets(bytes)).takeIf { it.isNotEmpty() }?.let { importGains(it) }
                ?: importRows(HoldingsImport.parseXlsx(bytes))
            else -> app.openfriday.finance.GainsImport.parseCsv(bytes.decodeToString()).takeIf { it.isNotEmpty() }?.let { importGains(it) }
                ?: importRows(HoldingsImport.parseCsv(bytes.decodeToString()))
        }
    }

    private fun pdfText(bytes: ByteArray, password: String?): String {
        PDFBoxResourceLoader.init(context)
        val doc = try {
            PDDocument.load(bytes, password ?: "")
        } catch (e: InvalidPasswordException) {
            throw PasswordNeeded()
        }
        return doc.use {
            it.isAllSecurityToBeRemoved = true
            PDFTextStripper().apply { sortByPosition = true }.getText(it)
        }
    }

    suspend fun importCas(text: String): Summary = db.withTransaction {
        val r = CasParser.parse(text)
        var added = 0; var updated = 0; var txCount = 0
        val notes = mutableListOf<String>()
        if (r.schemes.isEmpty() && r.demat.isEmpty()) notes += "No holdings found. Is this a CAMS/KFintech or NSDL/CDSL statement?"

        for (s in r.schemes) {
            val isin = s.isin ?: continue
            val existing = dao.byIsin(isin, s.folio)
            val cls = if (isDebt(s.name)) AssetClass.DEBT_FUND else AssetClass.MUTUAL_FUND
            val units = s.closingUnits ?: existing?.units ?: 0.0
            val base = existing ?: HoldingEntity(assetClass = cls.name, name = s.name, isin = isin, symbol = isin, folioOrDemat = s.folio, platform = s.amc)
            val h = base.copy(
                units = units, investedPaise = s.costPaise ?: base.investedPaise,
                avgCost1e4 = s.costPaise?.takeIf { units > 0 }?.let { Math.round(it / 100.0 / units * PRICE_SCALE) },
                counts80c = base.counts80c || s.name.contains("ELSS", true) || s.name.contains("Tax Saver", true),
                closed = units <= 0.0005, updatedAt = System.currentTimeMillis(),
            )
            val id = if (existing == null) dao.insertHolding(h).also { added++ } else { dao.updateHolding(h); updated++; h.id }
            if (s.nav != null && s.navDate != null) dao.upsertPrice(PriceEntity(isin, s.navDate.toString(), Math.round(s.nav!! * PRICE_SCALE)))
            for (t in s.transactions) {
                val type = when (t.type) {
                    CasParser.TxnType.SIP -> "SIP"
                    CasParser.TxnType.BUY, CasParser.TxnType.DIVIDEND_REINVEST -> "BUY"
                    CasParser.TxnType.SELL -> "SELL"
                    CasParser.TxnType.SWITCH_IN -> "SWITCH_IN"
                    CasParser.TxnType.SWITCH_OUT -> "SWITCH_OUT"
                    CasParser.TxnType.DIVIDEND_PAYOUT -> "DIVIDEND"
                    CasParser.TxnType.OTHER -> continue
                }
                if (dao.txnExists(id, t.date.toString(), type, t.units) > 0) continue
                dao.insertTxn(InvestmentTxnEntity(holdingId = id, type = type, units = t.units, price1e4 = t.nav?.let { Math.round(it * PRICE_SCALE) },
                    amountPaise = kotlin.math.abs(t.amountPaise), date = t.date.toString(), source = "CAS"))
                txCount++
            }
        }
        for (d in r.demat) {
            val existing = dao.byIsin(d.isin, null)
            val cls = if (d.isin.startsWith("INF")) AssetClass.ETF else AssetClass.STOCK
            val price = d.pricePerUnit ?: d.valuePaise?.let { it / 100.0 / d.quantity }
            val h = (existing ?: HoldingEntity(assetClass = cls.name, name = d.name, isin = d.isin, platform = "Demat",
                investedPaise = d.valuePaise ?: 0L, note = "Cost not in the statement: edit the invested amount for correct returns."))
                .copy(units = d.quantity, closed = false, updatedAt = System.currentTimeMillis())
            if (existing == null) { dao.insertHolding(h); added++ } else { dao.updateHolding(h); updated++ }
            if (price != null) dao.upsertPrice(PriceEntity(d.isin, LocalDate.now().toString(), Math.round(price * PRICE_SCALE)))
        }
        if (r.demat.isNotEmpty()) notes += "Demat statements don't include purchase cost; edit each stock's invested amount for correct returns."
        Summary(added, updated, txCount, notes)
    }

    /**
     * Imports a broker's realised gains report as matched buy and sell trades, so the Tax screen can count them.
     * Holdings' current units are not touched. Funds that already have CAS history are skipped to avoid counting twice.
     */
    suspend fun importGains(rows: List<app.openfriday.finance.GainsImport.Row>): Summary = db.withTransaction {
        val existingTxns = dao.allTxns()
        val casHoldings = existingTxns.filter { it.source == "CAS" }.map { it.holdingId }.toSet()
        val seen = existingTxns.filter { it.source == "PNL" }.map { "${it.holdingId}|${it.type}|${it.date}|${kotlin.math.abs(it.units)}" }.toMutableSet()
        var added = 0; var trades = 0; var skipped = 0
        for (r in rows) {
            val cls = when {
                r.isFund && isDebt(r.name) -> AssetClass.DEBT_FUND
                r.isFund -> AssetClass.MUTUAL_FUND
                r.isin?.startsWith("IN") == false -> AssetClass.US_STOCK
                else -> AssetClass.STOCK
            }
            var h = r.isin?.let { dao.byIsin(it, null) } ?: dao.byName(r.name, cls.name)
            if (h != null && h.id in casHoldings) { skipped++; continue }
            if (h == null) {
                val id = dao.insertHolding(HoldingEntity(assetClass = cls.name, name = r.name, isin = r.isin, units = 0.0, platform = "Import", closed = true))
                h = HoldingEntity(id = id, assetClass = cls.name, name = r.name)
                added++
            }
            val buyKey = "${h.id}|BUY|${r.buyDate}|${r.quantity}"
            val sellKey = "${h.id}|SELL|${r.sellDate}|${r.quantity}"
            if (buyKey in seen && sellKey in seen) continue
            seen += buyKey; seen += sellKey
            dao.insertTxn(InvestmentTxnEntity(holdingId = h.id, type = "BUY", units = r.quantity, price1e4 = Math.round(r.buyPrice * PRICE_SCALE),
                amountPaise = Math.round(r.quantity * r.buyPrice * 100), date = r.buyDate.toString(), source = "PNL"))
            dao.insertTxn(InvestmentTxnEntity(holdingId = h.id, type = "SELL", units = -r.quantity, price1e4 = Math.round(r.sellPrice * PRICE_SCALE),
                amountPaise = Math.round(r.quantity * r.sellPrice * 100), date = r.sellDate.toString(), source = "PNL"))
            trades++
        }
        val notes = mutableListOf("Read as a capital gains report: $trades sales added. See Invest → Tax.")
        if (skipped > 0) notes += "$skipped rows skipped: those funds already have full history from your CAS."
        Summary(added, 0, trades * 2, notes)
    }

    suspend fun importRows(rows: List<HoldingsImport.Row>): Summary {
        if (rows.isEmpty()) return Summary(0, 0, 0, listOf("No holdings found. Export your holdings from Groww or INDmoney as Excel or CSV."))
        val navs = if (rows.any { it.kind == HoldingsImport.Kind.MUTUAL_FUND && it.isin == null }) {
            runCatching { fetch(AmfiNav.URL).let(AmfiNav::parse) }.getOrDefault(emptyList())
        } else emptyList()
        var added = 0; var updated = 0
        val notes = mutableListOf<String>()
        // Dollar reports: convert to rupees at today's rate. Live prices replace the file's price on the next refresh.
        val usdInr = if (rows.any { it.currency == "USD" }) {
            runCatching { PriceFeeds.parseYahooChart(fetch(PriceFeeds.yahooChartUrl(PriceFeeds.fxSymbol("USD"))))?.price }.getOrNull()
                ?: FALLBACK_USD_INR.also { notes += "Couldn't get today's dollar rate, so ₹$it per $ was used until prices refresh." }
        } else 1.0
        db.withTransaction {
            for (row in rows) {
                val isMf = row.kind == HoldingsImport.Kind.MUTUAL_FUND
                val isin = row.isin ?: if (isMf) matchScheme(row.name, navs) else null
                val isUsd = row.currency == "USD"
                val fx = if (isUsd) usdInr else 1.0
                val cls = when {
                    isUsd -> AssetClass.US_STOCK
                    isMf && isDebt(row.name) -> AssetClass.DEBT_FUND
                    isMf -> AssetClass.MUTUAL_FUND
                    isin?.startsWith("INF") == true -> AssetClass.ETF
                    // US ISINs start with "US" (INDmoney US stocks); their tickers have no exchange suffix.
                    isin != null && !isin.startsWith("IN") -> AssetClass.US_STOCK
                    else -> AssetClass.STOCK
                }
                val invested = Math.round((row.investedPaise ?: row.avgPrice?.let { Math.round(it * row.quantity * 100) } ?: row.currentValuePaise ?: 0L) * fx)
                // Earlier versions saved dollar rows as Indian stocks ("AAPL.NS"): pick those up and fix them.
                val existing = isin?.let { dao.byIsin(it, row.folio) } ?: dao.byName(row.name, cls.name)
                    ?: if (isUsd) dao.byName(row.name, AssetClass.STOCK.name) else null
                val cv = row.currentValuePaise?.let { Math.round(it * fx) }
                val manualPrice = if (isin == null && cv != null) Math.round(cv / 100.0 / row.quantity * PRICE_SCALE) else null
                val fixUs = isUsd && existing != null && existing.assetClass != cls.name
                val h = (existing ?: HoldingEntity(assetClass = cls.name, name = row.name, platform = if (isUsd) "INDmoney US" else "Import"))
                    .copy(
                        assetClass = cls.name,
                        isin = isin ?: existing?.isin,
                        symbol = existing?.symbol?.takeUnless { fixUs } ?: row.symbol?.let { if (cls == AssetClass.US_STOCK) PriceFeeds.usSymbol(it) else if (it.contains('.')) it else "$it.NS" } ?: if (isMf) isin else null,
                        units = row.quantity, investedPaise = invested,
                        avgCost1e4 = Math.round(invested / 100.0 / row.quantity * PRICE_SCALE),
                        folioOrDemat = row.folio ?: existing?.folioOrDemat,
                        manualPrice1e4 = manualPrice ?: existing?.manualPrice1e4,
                        closed = false, updatedAt = System.currentTimeMillis(),
                    )
                if (existing == null) { dao.insertHolding(h); added++ } else { dao.updateHolding(h); updated++ }
                if (isMf && isin == null) notes += "Couldn't match \"${row.name}\" to an AMFI scheme; it uses the value from the file until you set its ISIN."
            }
        }
        return Summary(added, updated, 0, notes.take(5))
    }

    /** Matches a fund name from a broker export to AMFI's list, preferring Direct Growth plans. */
    private fun matchScheme(name: String, navs: List<AmfiNav.Nav>): String? {
        fun norm(s: String) = s.lowercase().replace("fund", "").replace("plan", "").replace("option", "").replace("-", " ")
            .filter { it.isLetterOrDigit() || it == ' ' }.split(' ').filter { it.isNotBlank() }.toSet()
        val target = norm(name)
        val wantDirect = "direct" in target || "regular" !in target
        return navs.filter { it.isins.isNotEmpty() }.map { it to norm(it.name) }
            .filter { (_, words) -> target.all { it in words || it == "direct" || it == "growth" } }
            .sortedByDescending { (n, words) ->
                (if (("direct" in words) == wantDirect) 2 else 0) + (if ("growth" in words) 1 else 0) - (words.size - target.size).coerceAtLeast(0) / 10.0 + (if (n.isins.size == 1) 0.01 else 0.0)
            }.firstOrNull()?.first?.isins?.first()
    }

    private fun isDebt(name: String) = Regex(
        "liquid|overnight|money market|gilt|bond|debt|duration|corporate|banking (&|and) psu|credit risk|floater|treasury|income fund|ultra short|low duration|short term|medium term|dynamic bond",
        RegexOption.IGNORE_CASE,
    ).containsMatchIn(name)

    private companion object { const val FALLBACK_USD_INR = 90.0 }

    private fun fetch(url: String): String = app.openfriday.core.Http.builder().build().newCall(Request.Builder().url(url).build()).execute().use { it.body?.string().orEmpty() }
}
