package app.openfriday.portfolio.prices

import app.openfriday.core.db.PRICE_SCALE
import app.openfriday.core.db.PortfolioDao
import app.openfriday.core.db.PriceEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.finance.AmfiNav
import app.openfriday.finance.AssetClass
import app.openfriday.finance.PriceFeeds
import app.openfriday.portfolio.data.PortfolioRepository
import app.openfriday.portfolio.data.cls
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Fetches prices for every holding and price alert, saves them, snapshots net worth and fires alerts. */
@Singleton
class PriceRefresher @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val dao: PortfolioDao,
    private val repo: PortfolioRepository,
    private val notifier: Notifier,
) {
    private val http = app.openfriday.core.Http.builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val mutex = Mutex()

    data class Report(val updated: Int, val failed: List<String>)

    suspend fun refresh(): Report = mutex.withLock {
        withContext(Dispatchers.IO) {
            val holdings = dao.allHoldings().filter { !it.closed }
            var updated = 0
            val failed = mutableListOf<String>()

            // Mutual funds: one AMFI file covers all of them.
            val mfIsins = holdings.filter { it.cls() == AssetClass.MUTUAL_FUND || it.cls() == AssetClass.DEBT_FUND }.mapNotNull { it.isin }.toSet()
            if (mfIsins.isNotEmpty()) {
                runCatching { AmfiNav.byIsin(AmfiNav.parse(get(AmfiNav.URL))) }
                    .onSuccess { navs ->
                        mfIsins.forEach { isin ->
                            val n = navs[isin]
                            if (n == null) failed += isin else { save(isin, n.date, n.nav); updated++ }
                        }
                    }
                    .onFailure { failed += "AMFI NAV" }
            }

            // US stocks: fix symbols saved before 0.3.1 (e.g. "APPLE.NS") and look up missing ones by ISIN or name.
            val usBySymbol = mutableMapOf<String, app.openfriday.core.db.HoldingEntity>()
            holdings.filter { it.cls() == AssetClass.US_STOCK }.forEach { h ->
                val clean = h.symbol?.removeSuffix(".NS")?.removeSuffix(".BO")?.let(PriceFeeds::usSymbol)
                val fixed = if (clean != null && clean != h.symbol) h.copy(symbol = clean).also { repo.saveHolding(it) } else h
                fixed.symbol?.let { usBySymbol[it] = fixed }
                    ?: resolveUs(fixed)?.let { sym -> usBySymbol[sym] = fixed.copy(symbol = sym).also { repo.saveHolding(it) } }
            }

            // Stocks, ETFs and alert symbols: Yahoo Finance.
            val yahoo = holdings.filter { it.cls() in setOf(AssetClass.STOCK, AssetClass.ETF, AssetClass.SGB) }
                .mapNotNull { h -> h.symbol ?: h.isin?.let { isin -> resolveSymbol(isin)?.also { repo.saveHolding(h.copy(symbol = it)) } } }
                .toMutableSet()
            yahoo += usBySymbol.keys
            dao.enabledAlerts().map { it.symbol }.filter { it != PriceFeeds.GOLD_SYMBOL && !it.startsWith("INF") }.forEach { yahoo += it }
            // Foreign prices (US stocks in USD) are turned into rupees with Yahoo's exchange rate.
            val fx = mutableMapOf<String, Double?>()
            fun rate(cur: String): Double? = fx.getOrPut(cur) {
                runCatching { PriceFeeds.parseYahooChart(get(PriceFeeds.yahooChartUrl(PriceFeeds.fxSymbol(cur))))?.price }.getOrNull()
            }
            yahoo.forEach { first ->
                var sym = first
                var raw = runCatching { PriceFeeds.parseYahooChart(get(PriceFeeds.yahooChartUrl(sym))) }.getOrNull()
                // A US holding whose symbol doesn't price: search again by ISIN or name and keep the working symbol.
                val us = usBySymbol[sym]
                if (raw == null && us != null) {
                    resolveUs(us.copy(symbol = null))?.takeIf { it != sym }?.let { alt ->
                        runCatching { PriceFeeds.parseYahooChart(get(PriceFeeds.yahooChartUrl(alt))) }.getOrNull()?.let { q ->
                            repo.saveHolding(us.copy(symbol = alt)); sym = alt; raw = q
                        }
                    }
                }
                val r = raw
                val q = when {
                    r == null -> null
                    r.currency == "INR" -> r
                    else -> rate(r.currency)?.let { r.times(it) }
                }
                if (q == null) failed += sym else {
                    // Keep yesterday's close too, so day change works on the first refresh.
                    q.previousClose?.let { if (dao.latestTwo(sym).none { p -> p.date < q.date.toString() }) save(sym, q.date.minusDays(1), it) }
                    save(sym, q.date, q.price); updated++
                }
            }

            // Crypto: CoinGecko, one call.
            val coins = holdings.filter { it.cls() == AssetClass.CRYPTO }.mapNotNull { it.symbol }.toSet()
            if (coins.isNotEmpty()) {
                runCatching { PriceFeeds.parseCoinGecko(get(PriceFeeds.coinGeckoUrl(coins))) }
                    .onSuccess { m ->
                        coins.forEach { id ->
                            val q = m[id]
                            if (q == null) failed += id else {
                                val today = LocalDate.now()
                                q.change24hPct?.let { ch -> if (dao.latestTwo(id).none { it.date < today.toString() }) save(id, today.minusDays(1), q.inr / (1 + ch / 100)) }
                                save(id, today, q.inr); updated++
                            }
                        }
                    }
                    .onFailure { failed += "CoinGecko" }
            }

            // Gold per gram in INR.
            if (holdings.any { it.cls() in setOf(AssetClass.GOLD, AssetClass.DIGITAL_GOLD) && it.symbol == PriceFeeds.GOLD_SYMBOL }) {
                runCatching {
                    val spot = PriceFeeds.parseYahooChart(get(PriceFeeds.yahooChartUrl("GC=F")))!!
                    val fx = PriceFeeds.parseYahooChart(get(PriceFeeds.yahooChartUrl("INR=X")))!!
                    val g = PriceFeeds.goldPerGramInr(spot.price, fx.price)
                    val prev = if (spot.previousClose != null && fx.previousClose != null) PriceFeeds.goldPerGramInr(spot.previousClose!!, fx.previousClose!!) else null
                    prev?.let { if (dao.latestTwo(PriceFeeds.GOLD_SYMBOL).none { p -> p.date < spot.date.toString() }) save(PriceFeeds.GOLD_SYMBOL, spot.date.minusDays(1), it) }
                    save(PriceFeeds.GOLD_SYMBOL, spot.date, g)
                }.onSuccess { updated++ }.onFailure { failed += "Gold price" }
            }

            dao.prunePrices(LocalDate.now().minusDays(400).toString())
            repo.snapshotNetWorth()
            checkAlerts()
            // Kept for the Connection health page.
            context.getSharedPreferences("prices", android.content.Context.MODE_PRIVATE).edit()
                .putLong("last_at", System.currentTimeMillis()).putInt("last_updated", updated).putInt("last_failed", failed.size).apply()
            Report(updated, failed)
        }
    }

    private suspend fun save(key: String, date: LocalDate, price: Double) =
        dao.upsertPrice(PriceEntity(key, date.toString(), Math.round(price * PRICE_SCALE)))

    private fun resolveUs(h: app.openfriday.core.db.HoldingEntity): String? =
        listOfNotNull(h.isin, h.name.substringBefore(" Inc").substringBefore(" Corp").trim().takeIf { it.isNotBlank() }).firstNotNullOfOrNull { q ->
            runCatching { PriceFeeds.parseYahooSearchUs(get(PriceFeeds.yahooSearchUrl(q))) }.getOrNull()
        }

    private fun resolveSymbol(isin: String): String? = runCatching { PriceFeeds.parseYahooSearch(get(PriceFeeds.yahooSearchUrl(isin))) }.getOrNull()

    private fun get(url: String): String {
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Linux; Android 16) Openfriday/0.2").build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body?.string() ?: ""
        }
    }

    private suspend fun checkAlerts() {
        val today = LocalDate.now().toString()
        dao.enabledAlerts().filter { it.lastFiredDate != today }.forEach { a ->
            val two = dao.latestTwo(a.symbol)
            val last = two.getOrNull(0)?.close1e4?.div(PRICE_SCALE) ?: return@forEach
            val prev = two.getOrNull(1)?.close1e4?.div(PRICE_SCALE)
            val change = prev?.let { (last - it) / it * 100 }
            val fire = when (a.kind) {
                "DROP_PCT_DAY" -> change != null && change <= -a.value
                "RISE_PCT_DAY" -> change != null && change >= a.value
                "ABOVE" -> last >= a.value
                "BELOW" -> last <= a.value
                else -> false
            }
            if (fire) {
                val text = when (a.kind) {
                    "DROP_PCT_DAY", "RISE_PCT_DAY" -> "${a.label} moved ${"%+.1f".format(change)}% today, now ${"%,.2f".format(last)}."
                    else -> "${a.label} is at ${"%,.2f".format(last)}."
                }
                notifier.post(Notifier.Channel.UNUSUAL, (8_000_000 + a.id).toInt(), "Price alert: ${a.label}", text, route = "alerts")
                dao.updateAlert(a.copy(lastFiredDate = today))
            }
        }
    }
}
