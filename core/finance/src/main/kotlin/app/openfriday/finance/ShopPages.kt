package app.openfriday.finance

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URI

/** Which shops Friday may read by itself, and what it can read from a page or a screenshot. */
object ShopPages {
    /**
     * Shops whose terms of use forbid automatic price reading (checked December 2026). Friday never requests
     * these; the person opens the page and adds the price.
     */
    private val byHand = mapOf(
        "amazon." to "Amazon", "amzn." to "Amazon", "a.co" to "Amazon",
        "flipkart.com" to "Flipkart", "fkrt." to "Flipkart", "shopsy.in" to "Shopsy", "samsung.com" to "Samsung",
    )
    private val names = mapOf(
        "croma.com" to "Croma", "reliancedigital.in" to "Reliance Digital", "vijaysales.com" to "Vijay Sales", "tatacliq.com" to "Tata CLiQ",
        "myntra.com" to "Myntra", "ajio.com" to "AJIO", "jiomart.com" to "JioMart", "apple.com" to "Apple", "dell.com" to "Dell", "hp.com" to "HP",
        "lenovo.com" to "Lenovo", "asus.com" to "ASUS", "acer.com" to "Acer", "mi.com" to "Xiaomi", "oneplus.in" to "OnePlus",
    )

    fun host(url: String): String? = runCatching { URI(url.trim()).host?.lowercase()?.removePrefix("www.") }.getOrNull()

    private fun Map<String, String>.forHost(h: String) = entries.firstOrNull { (k, _) ->
        if (k.endsWith(".")) h.startsWith(k) || ".$k" in h else h == k || h.endsWith(".$k")
    }?.value

    fun mustCheckByHand(url: String): Boolean = host(url)?.let { byHand.forHost(it) } != null

    fun shopName(url: String): String? = host(url)?.let { h ->
        byHand.forHost(h) ?: names.forHost(h) ?: h.split('.').let { p -> if (p.size >= 3 && p[p.size - 2].length <= 3) p[p.size - 3] else p.getOrElse(p.size - 2) { h } }.replaceFirstChar(Char::uppercase)
    }

    /** "Look at this… https://…" as shared by shopping apps: the link and what's left as a name. */
    fun shared(text: String): Pair<String?, String?> {
        val url = Regex("""https?://\S+""").find(text)?.value?.trimEnd('.', ',', ')', '"')
        val name = text.replace(Regex("""https?://\S+"""), " ")
            .replace(Regex("""(?i)\b(?:check (?:this )?out|take a look at|have a look at|look at)(?: this)?(?: (?:product|item))?(?: on (?:amazon|flipkart|croma)\S*)?\b[:!]?"""), " ")
            .replace(Regex("""\s+"""), " ").trim(' ', '-', ':', '|', '.', '!', '"', '\n')
        return url to name.replace(Regex("""(?i)\s+(?:on|from|at) (?:amazon|flipkart|croma)(?:\.\w+)?$"""), "").takeIf { it.length >= 3 }?.take(120)
    }

    // ---- robots.txt ----

    /** Whether a shop's robots.txt lets [agent] read [path]. The longest matching rule wins; Allow wins a tie. */
    fun robotsAllow(robots: String, agent: String, path: String): Boolean {
        class Group(val agents: MutableList<String> = mutableListOf(), val rules: MutableList<Pair<Boolean, String>> = mutableListOf())
        val groups = mutableListOf<Group>()
        var inRules = true
        robots.lineSequence().forEach { raw ->
            val line = raw.substringBefore('#').trim()
            val key = line.substringBefore(':', "").trim().lowercase()
            val value = line.substringAfter(':', "").trim()
            when (key) {
                "user-agent" -> { if (inRules) groups += Group(); inRules = false; groups.last().agents += value.lowercase() }
                "allow", "disallow" -> { inRules = true; if (value.isNotEmpty()) groups.lastOrNull()?.rules?.add((key == "allow") to value) }
            }
        }
        val me = agent.lowercase()
        val mine = groups.filter { g -> g.agents.any { it != "*" && it.isNotEmpty() && me.startsWith(it) } }.ifEmpty { groups.filter { "*" in it.agents } }
        fun matches(rule: String): Boolean {
            val end = rule.endsWith("$")
            val re = rule.removeSuffix("$").split('*').joinToString(".*") { Regex.escape(it) }
            return Regex("^$re" + if (end) "$" else "").containsMatchIn(path)
        }
        return mine.flatMap { it.rules }.filter { matches(it.second) }
            .maxWithOrNull(compareBy({ it.second.length }, { it.first }))?.first ?: true
    }

    // ---- Product page ----

    data class PageOffer(val name: String?, val paise: Long, val inStock: Boolean)

    sealed interface PageResult {
        data class Found(val offer: PageOffer) : PageResult
        /** Several models or sizes with different prices, and no way to tell which one is meant. */
        data object Several : PageResult
        data object None : PageResult
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Reads the price a page publishes for search engines (schema.org or product tags), in rupees only. */
    fun readPage(html: String, url: String): PageResult {
        val products = Regex("""(?is)<script[^>]*type\s*=\s*["']?application/ld\+json[^>]*>(.*?)</script>""").findAll(html)
            .mapNotNull { runCatching { json.parseToJsonElement(it.groupValues[1].trim()) }.getOrNull() }
            .flatMap { mainProducts(it) }.toList()
        val offers = products.flatMap { p ->
            val name = p.text("name")
            offersOf(p).mapNotNull { o -> price(o)?.let { Triple(o.text("url") ?: p.text("url"), p.text("sku"), PageOffer(name, it, inStock(o))) } }
        }
        if (offers.isNotEmpty()) {
            if (offers.map { it.third.paise }.distinct().size == 1) return PageResult.Found((offers.firstOrNull { it.third.inStock } ?: offers.first()).third)
            // Several variants: only the one this very link points at will do.
            val exact = offers.filter { (u, sku, _) -> (u != null && samePage(u, url)) || (sku != null && sku.length >= 5 && sku in url) }
            return if (exact.map { it.third.paise }.distinct().size == 1) PageResult.Found(exact.first().third) else PageResult.Several
        }
        val meta = Regex("""(?is)<meta\s[^>]*>""").findAll(html).mapNotNull { m ->
            val key = attr(m.value, "property") ?: attr(m.value, "name") ?: attr(m.value, "itemprop")
            val v = attr(m.value, "content")
            if (key != null && v != null) key.lowercase() to v else null
        }.toList().asReversed().toMap()
        val currency = meta["product:price:currency"] ?: meta["og:price:currency"] ?: meta["pricecurrency"]
        val paise = (meta["product:sale_price:amount"] ?: meta["product:price:amount"] ?: meta["og:price:amount"] ?: meta["price"])?.let(::paise)
        if (paise == null || !currency.equals("INR", true)) return PageResult.None
        val stock = (meta["product:availability"] ?: meta["og:availability"] ?: "").lowercase().replace(" ", "")
        return PageResult.Found(PageOffer(meta["og:title"], paise, "outofstock" !in stock && "oos" != stock))
    }

    /** Products the page is about. Lists of other products ("you may also like") are left out. */
    private fun mainProducts(e: JsonElement): List<JsonObject> = when (e) {
        is JsonArray -> e.flatMap { mainProducts(it) }
        is JsonObject -> when {
            e.isType("Product") || e.isType("ProductModel") || e.isType("IndividualProduct") -> listOf(e)
            e.isType("ProductGroup") -> e["hasVariant"]?.let { mainProducts(it) }.orEmpty().ifEmpty { listOf(e) }
            else -> listOfNotNull(e["@graph"], e["mainEntity"]).flatMap { mainProducts(it) }
        }
        else -> emptyList()
    }

    private fun offersOf(p: JsonObject): List<JsonObject> = when (val o = p["offers"]) {
        is JsonArray -> o.filterIsInstance<JsonObject>()
        is JsonObject -> (o["offers"] as? JsonArray)?.filterIsInstance<JsonObject>()?.takeIf { it.isNotEmpty() } ?: listOf(o)
        else -> emptyList()
    }

    private fun price(o: JsonObject): Long? {
        val specs = when (val s = o["priceSpecification"]) { is JsonArray -> s.filterIsInstance<JsonObject>(); is JsonObject -> listOf(s); else -> emptyList() }
        // The struck-out list price (MRP) is not what it sells for.
        val spec = specs.firstOrNull { s -> s.text("priceType")?.let { "ListPrice" in it || "MSRP" in it } != true }
        val currency = o.text("priceCurrency") ?: spec?.text("priceCurrency")
        if (!currency.equals("INR", true)) return null
        // An AggregateOffer with a range of prices is not one price.
        val low = o.text("lowPrice"); val high = o.text("highPrice")
        val raw = o.text("price") ?: spec?.text("price") ?: low?.takeIf { high == null || paise(high) == paise(low) }
        return raw?.let(::paise)
    }

    private fun inStock(o: JsonObject) = o.text("availability")?.let { a -> listOf("OutOfStock", "SoldOut", "Discontinued").none { it in a } } ?: true
    private fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.isType(t: String): Boolean = when (val v = this["@type"]) {
        is JsonPrimitive -> v.contentOrNull?.substringAfterLast('/') == t
        is JsonArray -> v.any { (it as? JsonPrimitive)?.contentOrNull?.substringAfterLast('/') == t }
        else -> false
    }
    private fun samePage(a: String, b: String): Boolean {
        fun norm(u: String) = u.substringBefore('#').substringAfter("://").substringAfter('/', "").trimEnd('/').lowercase()
        return norm(a).isNotEmpty() && norm(a) == norm(b)
    }
    private fun attr(tag: String, name: String) = Regex("""(?is)\s$name\s*=\s*(?:"([^"]*)"|'([^']*)')""").find(tag)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }?.replace("&amp;", "&")?.replace("&quot;", "\"")
    private fun paise(raw: String): Long? = raw.replace(Regex("""[₹,\s]|(?i)rs\.?|inr"""), "").toBigDecimalOrNull()
        ?.takeIf { it.signum() > 0 && it < java.math.BigDecimal(100_000_000) }?.movePointRight(2)?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()

    // ---- Screenshot ----

    data class ScreenPrice(val paise: Long?, val offers: List<ScreenOffer>)
    data class ScreenOffer(val text: String, val offPaise: Long?)

    /** Not the selling price when these are on the same line. */
    private val notPrice = Regex("""(?i)m\.?\s?r\.?\s?p|list price|emi\b|/\s?m(?:onth|o)?\b|per month|save\b|saving|\boff\b|cashback|exchange|coupon|deliver|shipping|starting|protection|warranty|fee\b|lowest price|upto|up to|bank|with .*card""")
    private val offerLine = Regex("""(?i)(?:cashback|instant discount|bank offer|coupon|no.?cost emi|\d+%? ?off on|discount (?:on|with|of)|exchange bonus)""")
    private val amount = Regex("""(₹|rs\.?|inr)?\s?(\d{1,3}(?:,\d{2,3})+|\d{3,7})(?:\.(\d{2})\b)?""", RegexOption.IGNORE_CASE)

    /** The likely selling price and the offer lines in text read from a shopping screenshot. The person confirms it. */
    fun readScreen(text: String): ScreenPrice {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        class C(val paise: Long, val marked: Boolean)
        val found = lines.filterNot { notPrice.containsMatchIn(it) || Regex("""\d{1,2}:\d{2}""").containsMatchIn(it) }.flatMap { l ->
            amount.findAll(l).mapNotNull { m ->
                var d = m.groupValues[2]
                val grouped = ',' in d
                // Rupees are written 54,990 or 1,54,990. "754,990" is ₹54,990 with the ₹ read as a digit.
                val misread = Regex("""\d{3},\d{3}""").matches(d)
                if (misread) d = d.drop(1)
                val rupees = d.replace(",", "").toLongOrNull() ?: return@mapNotNull null
                if (rupees < 10) null else C(rupees * 100 + (m.groupValues[3].toLongOrNull() ?: 0), m.groupValues[1].isNotEmpty() || grouped)
            }.toList()
        }
        val offers = lines.filter { offerLine.containsMatchIn(it) }.map { l ->
            val off = Regex("""(?:₹|(?i:rs\.?|inr))\s?(\d[\d,]*)""").findAll(l).toList().singleOrNull()
                ?.takeIf { !Regex("""(?i)up ?to|min|above|over|emi""").containsMatchIn(l) }?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()
            ScreenOffer(l.take(100), off?.times(100))
        }.distinct().take(5)
        return ScreenPrice(found.firstOrNull { it.marked }?.paise, offers)
    }
}
