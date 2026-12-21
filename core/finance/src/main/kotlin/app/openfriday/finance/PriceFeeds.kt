package app.openfriday.finance

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Free public price sources (chosen to keep the app free). They are unofficial and can change, so every holding can
 * also take a manual price.
 *  - Stocks and ETFs: Yahoo Finance chart API, NSE symbols end in ".NS", BSE in ".BO".
 *  - Crypto: CoinGecko simple price in INR.
 *  - Gold: international spot (Yahoo "GC=F", USD per troy ounce) × USD/INR ("INR=X") per gram, plus Indian import duty.
 *  - Mutual funds: AMFI's official NAV file (see [AmfiNav]).
 */
object PriceFeeds {
    private val json = Json { ignoreUnknownKeys = true }
    private val ist = ZoneId.of("Asia/Kolkata")
    const val GRAMS_PER_TROY_OUNCE = 31.1034768
    const val DEFAULT_GOLD_DUTY_PCT = 6.0
    const val GOLD_SYMBOL = "GOLD-INR-G"

    fun yahooChartUrl(symbol: String) =
        "https://query1.finance.yahoo.com/v8/finance/chart/${URLEncoder.encode(symbol, "UTF-8")}?range=5d&interval=1d"

    fun yahooSearchUrl(query: String) =
        "https://query2.finance.yahoo.com/v1/finance/search?quotesCount=5&newsCount=0&q=${URLEncoder.encode(query, "UTF-8")}"

    fun coinGeckoUrl(ids: Collection<String>) =
        "https://api.coingecko.com/api/v3/simple/price?vs_currencies=inr&include_24hr_change=true&ids=" +
            URLEncoder.encode(ids.joinToString(","), "UTF-8")

    /** [currency] is what Yahoo reports, e.g. "INR" or "USD"; prices are in that currency. */
    data class Quote(val price: Double, val previousClose: Double?, val date: LocalDate, val currency: String = "INR") {
        fun times(rate: Double) = copy(price = price * rate, previousClose = previousClose?.times(rate), currency = "INR")
    }

    /** Yahoo symbol for the rate that turns [currency] into rupees: USD -> "USDINR=X". */
    fun fxSymbol(currency: String) = "${currency.uppercase()}INR=X"

    fun parseYahooChart(body: String): Quote? = runCatching {
        val result = json.parseToJsonElement(body).jsonObject["chart"]!!.jsonObject["result"]!!.jsonArray[0].jsonObject
        val meta = result["meta"]!!.jsonObject
        val price = meta["regularMarketPrice"]?.jsonPrimitive?.doubleOrNull
        val time = meta["regularMarketTime"]?.jsonPrimitive?.content?.toLongOrNull()
        val closes = result["indicators"]?.jsonObject?.get("quote")?.jsonArray?.getOrNull(0)?.jsonObject?.get("close") as? JsonArray
        val closeValues = closes?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }.orEmpty()
        val p = price ?: closeValues.lastOrNull() ?: return null
        val prev = if (closeValues.size >= 2) closeValues[closeValues.size - 2] else meta["chartPreviousClose"]?.jsonPrimitive?.doubleOrNull
        val date = time?.let { Instant.ofEpochSecond(it).atZone(ist).toLocalDate() } ?: LocalDate.now(ist)
        var currency = meta["currency"]?.jsonPrimitive?.content?.uppercase() ?: "INR"
        var scale = 1.0
        // London prices come in pence ("GBp"), South African in cents ("ZAc").
        if (currency == "GBP" && meta["currency"]?.jsonPrimitive?.content == "GBp") { scale = 0.01 }
        if (currency == "ZAC") { currency = "ZAR"; scale = 0.01 }
        Quote(p * scale, prev?.times(scale), date, currency)
    }.getOrNull()

    /** Picks the best NSE (then BSE) symbol from a Yahoo search, e.g. for an ISIN. */
    fun parseYahooSearch(body: String): String? = runCatching {
        val quotes = json.parseToJsonElement(body).jsonObject["quotes"]!!.jsonArray.map { it.jsonObject["symbol"]!!.jsonPrimitive.content }
        quotes.firstOrNull { it.endsWith(".NS") } ?: quotes.firstOrNull { it.endsWith(".BO") } ?: quotes.firstOrNull()
    }.getOrNull()

    /** A US listing from a Yahoo search: the first symbol with no exchange suffix (AAPL, BRK-B), skipping foreign copies like APC.F. */
    fun parseYahooSearchUs(body: String): String? = runCatching {
        json.parseToJsonElement(body).jsonObject["quotes"]!!.jsonArray.map { it.jsonObject }
            .filter { q -> q["quoteType"]?.jsonPrimitive?.content.let { it == null || it == "EQUITY" || it == "ETF" } }
            .map { it["symbol"]!!.jsonPrimitive.content }
            .firstOrNull { !it.contains('.') && !it.contains('=') && !it.startsWith("^") }
    }.getOrNull()

    data class CryptoQuote(val inr: Double, val change24hPct: Double?)

    fun parseCoinGecko(body: String): Map<String, CryptoQuote> = runCatching {
        (json.parseToJsonElement(body) as JsonObject).mapNotNull { (id, v) ->
            val o = v.jsonObject
            val inr = o["inr"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            id to CryptoQuote(inr, o["inr_24h_change"]?.jsonPrimitive?.doubleOrNull)
        }.toMap()
    }.getOrDefault(emptyMap())

    fun goldPerGramInr(spotUsdPerOunce: Double, usdInr: Double, dutyPct: Double = DEFAULT_GOLD_DUTY_PCT): Double =
        spotUsdPerOunce * usdInr / GRAMS_PER_TROY_OUNCE * (1 + dutyPct / 100)

    /** Common coin tickers to CoinGecko ids; anything else is used as an id directly. */
    fun coinGeckoId(symbol: String): String = when (symbol.trim().uppercase()) {
        "BTC" -> "bitcoin"
        "ETH" -> "ethereum"
        "USDT" -> "tether"
        "USDC" -> "usd-coin"
        "BNB" -> "binancecoin"
        "SOL" -> "solana"
        "XRP" -> "ripple"
        "DOGE" -> "dogecoin"
        "ADA" -> "cardano"
        "TRX" -> "tron"
        "DOT" -> "polkadot"
        "MATIC", "POL" -> "polygon-ecosystem-token"
        "SHIB" -> "shiba-inu"
        "LTC" -> "litecoin"
        "AVAX" -> "avalanche-2"
        "LINK" -> "chainlink"
        else -> symbol.trim().lowercase()
    }

    /** Yahoo symbol for a US ticker typed by hand: "aapl" -> "AAPL", "brk.b" -> "BRK-B". */
    fun usSymbol(ticker: String): String = ticker.trim().uppercase().replace('.', '-')

    /** Yahoo symbol for an NSE ticker typed by hand: "reliance" -> "RELIANCE.NS". */
    fun nseSymbol(ticker: String): String {
        val t = ticker.trim().uppercase()
        return if (t.contains('.') || t.startsWith("^")) t else "$t.NS"
    }
}
