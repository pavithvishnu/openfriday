package app.openfriday.shopping

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.openfriday.BuildConfig
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.SecureStore
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.finance.ItemPrices
import app.openfriday.finance.PricePoint
import app.openfriday.finance.ShopPages
import app.openfriday.parsing.Money
import app.openfriday.ui.common.Undo
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** A bank or coupon offer the person saved with a price. [offPaise] is null when it isn't a fixed amount. */
@Serializable
data class ShopOffer(val text: String, val offPaise: Long? = null)

/** One shop's page for an item. */
@Serializable
data class ShopLink(
    val id: Long,
    val shop: String,
    val url: String? = null,
    val offers: List<ShopOffer> = emptyList(),
    val offersOn: String? = null,
    /** The last automatic read, and why it gave no price (null = it worked). */
    val checkedAt: Long? = null,
    val problem: String? = null,
) {
    /** Friday reads this page by itself. Shops that forbid it, and shops without a link, are checked by hand. */
    val auto get() = url != null && !ShopPages.mustCheckByHand(url)
}

@Serializable
data class SavedPrice(val date: String, val shopId: Long, val paise: Long)

/** An exact model whose price is followed. */
@Serializable
data class TrackedItem(
    val id: Long,
    val name: String,
    val targetPaise: Long? = null,
    val shops: List<ShopLink> = emptyList(),
    val prices: List<SavedPrice> = emptyList(),
    val createdAt: Long = 0,
    /** The price last told in a notification, so the same news isn't sent twice. */
    val toldPaise: Long? = null,
) {
    fun points(): List<PricePoint> {
        val names = shops.associate { it.id to it.shop }
        return prices.mapNotNull { p -> names[p.shopId]?.let { PricePoint(LocalDate.parse(p.date), it, p.paise) } }
    }
    fun last(shopId: Long): SavedPrice? = prices.filter { it.shopId == shopId }.maxByOrNull { it.date }

    /** The cheapest shop once a fixed offer is taken off, using prices and offers of the last week. */
    fun bestWithOffer(today: LocalDate): Triple<ShopLink, ShopOffer, Long>? = shops.mapNotNull { s ->
        val p = last(s.id)?.takeIf { fresh(it.date, today) } ?: return@mapNotNull null
        val o = s.offers.takeIf { s.offersOn != null && fresh(s.offersOn, today) }?.filter { it.offPaise != null && it.offPaise < p.paise }?.maxByOrNull { it.offPaise!! } ?: return@mapNotNull null
        Triple(s, o, p.paise - o.offPaise!!)
    }.minByOrNull { it.third }

    companion object {
        fun fresh(date: String, today: LocalDate) = ChronoUnit.DAYS.between(LocalDate.parse(date), today) <= ItemPrices.FRESH_DAYS
    }
}

/**
 * Follows the price of chosen products. Once a day it reads the pages of shops that allow it; shops whose terms
 * forbid automatic reading (Amazon, Flipkart, Samsung) are never requested, and the person adds those prices.
 */
@Singleton
class PriceTracker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: SecureStore,
    private val notifier: Notifier,
    private val settings: SettingsRepository,
) {
    private val _items = MutableStateFlow(store.list(KEY, TrackedItem.serializer()))
    val items: StateFlow<List<TrackedItem>> = _items
    private val checking = Mutex()

    private fun change(f: (List<TrackedItem>) -> List<TrackedItem>) { _items.value = store.update(KEY, TrackedItem.serializer(), f) }
    private fun edit(id: Long, f: (TrackedItem) -> TrackedItem) = change { l -> l.map { if (it.id == id) f(it) else it } }
    private fun newId() = System.currentTimeMillis().let { now -> maxOf(now, _items.value.flatMap { i -> i.shops.map { it.id } + i.id }.maxOrNull()?.plus(1) ?: 0) }

    fun item(id: Long) = _items.value.firstOrNull { it.id == id }

    /** Starts following [name]. With the same name already there, that one is kept. */
    fun add(name: String, targetPaise: Long? = null): TrackedItem {
        val clean = name.trim().replace(Regex("\\s+"), " ").take(120)
        _items.value.firstOrNull { it.name.equals(clean, true) }?.let { old ->
            if (targetPaise != null) edit(old.id) { it.copy(targetPaise = targetPaise) }
            return item(old.id) ?: old
        }
        val i = TrackedItem(newId(), clean, targetPaise, createdAt = System.currentTimeMillis())
        change { it + i }
        return i
    }

    fun rename(id: Long, name: String, targetPaise: Long?) = edit(id) { it.copy(name = name.trim().take(120), targetPaise = targetPaise, toldPaise = null) }

    fun delete(id: Long) {
        val old = item(id) ?: return
        change { l -> l.filter { it.id != id } }
        Undo.offer("Stopped tracking ${old.name.take(30)}") { change { it + old } }
    }

    /** Adds a shop, or gives back the one with this link or name. */
    fun addShop(itemId: Long, shop: String, url: String?): Long {
        val i = item(itemId) ?: return 0
        val link = url?.trim()?.takeIf { it.startsWith("https://", true) }
        i.shops.firstOrNull { (link != null && it.url == link) || (link == null && it.shop.equals(shop, true)) }?.let { return it.id }
        val base = shop.trim().ifBlank { link?.let(ShopPages::shopName) ?: "Shop" }.take(40)
        // Two pages of one shop need different names, or their histories would mix.
        val name = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { n -> i.shops.none { it.shop.equals(n, true) } }
        val id = newId()
        edit(itemId) { it.copy(shops = it.shops + ShopLink(id, name, link)) }
        return id
    }

    fun deleteShop(itemId: Long, shopId: Long) {
        val old = item(itemId) ?: return
        edit(itemId) { i -> i.copy(shops = i.shops.filter { it.id != shopId }, prices = i.prices.filter { it.shopId != shopId }) }
        Undo.offer("Shop and its prices removed") { edit(itemId) { i -> i.copy(shops = old.shops, prices = old.prices) } }
    }

    fun deletePrice(itemId: Long, date: LocalDate, shop: String) {
        val old = item(itemId) ?: return
        val s = old.shops.firstOrNull { it.shop == shop } ?: return
        edit(itemId) { i -> i.copy(prices = i.prices.filterNot { it.shopId == s.id && it.date == date.toString() }) }
        Undo.offer("Price removed") { edit(itemId) { it.copy(prices = old.prices) } }
    }

    /** Saves a price for a day; one price per shop and day. [offers] null leaves the saved offers alone. */
    fun setPrice(itemId: Long, shopId: Long, date: LocalDate, paise: Long, offers: List<ShopOffer>? = null) = edit(itemId) { i ->
        val d = date.toString()
        i.copy(
            prices = (i.prices.filterNot { it.shopId == shopId && it.date == d } + SavedPrice(d, shopId, paise)).sortedBy { it.date }.takeLast(3000),
            shops = i.shops.map { if (it.id == shopId && offers != null) it.copy(offers = offers, offersOn = d) else it },
        )
    }

    fun money(paise: Long) = Money.formatInr(paise, showPaise = false)
    fun verdict(i: TrackedItem, today: LocalDate = LocalDate.now()) = ItemPrices.verdict(i.points(), i.targetPaise, today, ::money)

    /** One spoken answer about an item: price, advice, and the last time it moved. */
    fun describe(i: TrackedItem, today: LocalDate = LocalDate.now()): String {
        val s = ItemPrices.stats(i.points(), today)
        val v = verdict(i, today)
        val now = s?.now?.let { "${i.name} is ${money(it.paise)} at ${it.shop}. " } ?: "${i.name}: "
        val moved = s?.moves?.firstOrNull()?.let { m ->
            " At ${m.shop} it last ${if (m.up) "went up" else "came down"} on ${m.date.dayOfMonth} ${m.date.month.name.lowercase().replaceFirstChar(Char::uppercase)}, from ${money(m.from)} to ${money(m.to)}."
        }.orEmpty()
        val offer = i.bestWithOffer(today)?.let { (shop, o, p) -> " With \"${o.text}\" at ${shop.shop} it comes to ${money(p)}." }.orEmpty()
        return now + v.title + ". " + v.why + offer + moved
    }

    /** Tracked items matching what the person called one, best match first. */
    fun find(words: String): List<TrackedItem> {
        val w = words.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 1 || it.all(Char::isDigit) }.filter { it !in setOf("the", "my", "new", "of", "a") }
        if (w.isEmpty()) return emptyList()
        return _items.value.filter { i -> val n = i.name.lowercase(); w.all { it in n } }.sortedBy { it.name.length }
    }

    // ---- Automatic check ----

    data class Report(val read: Int, val failed: Int)

    /** Reads every page Friday is allowed to read, once a day per page unless [force]. */
    suspend fun check(itemId: Long? = null, force: Boolean = false): Report = checking.withLock {
        withContext(Dispatchers.IO) {
            var read = 0; var failed = 0
            val robots = mutableMapOf<String, String?>()
            val now = System.currentTimeMillis()
            for (i in _items.value.filter { itemId == null || it.id == itemId }) {
                for (s in i.shops.filter { it.auto && (force || now - (it.checkedAt ?: 0) > 20 * 3_600_000L) }) {
                    if (read + failed > 0) delay(2_000) // one gentle request at a time
                    val last = item(i.id)?.last(s.id)?.paise
                    val problem = try {
                        val price = readPrice(s.url!!, robots)
                        if (last != null && (price < last * 4 / 10 || price > last * 5 / 2)) "The page showed ${money(price)}, far from the last price. Check it and add the price if it's right."
                        else { setPrice(i.id, s.id, LocalDate.now(), price); null }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: CannotRead) { e.message }
                    catch (e: IOException) { "Couldn't reach the shop." }
                    if (problem == null) read++ else failed++
                    edit(i.id) { x -> x.copy(shops = x.shops.map { if (it.id == s.id) it.copy(checkedAt = System.currentTimeMillis(), problem = problem) else it }) }
                }
            }
            Report(read, failed)
        }
    }

    private class CannotRead(message: String) : Exception(message)

    private val http = app.openfriday.core.Http.builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    private fun readPrice(start: String, robots: MutableMap<String, String?>): Long {
        var url = start.toHttpUrlOrNull() ?: throw CannotRead("This link doesn't work.")
        repeat(5) {
            // Checked at every step, because a short link can lead to a shop that must not be read.
            if (ShopPages.mustCheckByHand(url.toString())) throw CannotRead("This link leads to a shop that doesn't allow automatic checks. Add its price by hand.")
            if (!url.isHttps || !publicHost(url)) throw CannotRead("This link isn't a shop's web page.")
            val rules = robots.getOrPut(url.host) { robotsOf(url) } ?: throw IOException("robots.txt not reachable")
            val path = url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
            if (!ShopPages.robotsAllow(rules, AGENT, path)) throw CannotRead("This shop doesn't allow automatic checks. Add its price by hand.")
            http.newCall(request(url)).execute().use { r ->
                if (r.isRedirect) { url = r.header("Location")?.let(url::resolve) ?: throw CannotRead("This link doesn't work."); return@repeat }
                if (r.code == 404 || r.code == 410) throw CannotRead("The shop no longer has this page.")
                if (r.code in 500..599 && r.code != 503) throw IOException("HTTP ${r.code}")
                if (!r.isSuccessful) throw CannotRead("The shop refused the automatic check. Add its price by hand.")
                val html = r.peekBody(MAX_PAGE).string()
                return when (val p = ShopPages.readPage(html, url.toString())) {
                    is ShopPages.PageResult.Found -> if (p.offer.inStock) p.offer.paise else throw CannotRead("Out of stock.")
                    ShopPages.PageResult.Several -> throw CannotRead("The page has several models with different prices. Open the exact model and use that link.")
                    ShopPages.PageResult.None -> throw CannotRead("This page doesn't give its price in a way Friday can read. Add it by hand.")
                }
            }
        }
        throw CannotRead("This link doesn't work.")
    }

    /** The shop's robots.txt; empty when it has none, null when it can't be reached (then the page isn't read either). */
    private fun robotsOf(page: HttpUrl): String? {
        var url = page.newBuilder().encodedPath("/robots.txt").query(null).fragment(null).build()
        repeat(4) {
            if (!url.isHttps || !publicHost(url) || ShopPages.mustCheckByHand(url.toString())) return null
            http.newCall(request(url)).execute().use { r ->
                when {
                    r.isRedirect -> url = r.header("Location")?.let(url::resolve) ?: return ""
                    r.isSuccessful -> return r.peekBody(500_000).string()
                    r.code == 401 || r.code == 403 || r.code == 429 || r.code >= 500 -> return null
                    else -> return ""
                }
            }
        }
        return ""
    }

    private fun request(url: HttpUrl) = Request.Builder().url(url).header("User-Agent", "$AGENT/${BuildConfig.VERSION_NAME} (personal price check, once a day)")
        .header("Accept-Language", "en-IN").build()

    /** Links come from other apps, so they may not point into the home network. */
    private fun publicHost(url: HttpUrl) = '.' in url.host && java.net.InetAddress.getAllByName(url.host).none {
        it.isLoopbackAddress || it.isSiteLocalAddress || it.isLinkLocalAddress || it.isAnyLocalAddress || it.isMulticastAddress || (it.address.size == 16 && (it.address[0].toInt() and 0xfe) == 0xfc)
    }

    // ---- Notifications ----

    /** Tells about targets reached and new lowest prices, and once a week about prices only the person can check. */
    suspend fun notifyNews(today: LocalDate = LocalDate.now()) {
        val hide = settings.current().hideAmounts
        fun rs(p: Long) = if (hide) "₹•••" else money(p)
        _items.value.forEach { i ->
            val s = ItemPrices.stats(i.points(), today) ?: return@forEach
            val now = s.now ?: return@forEach
            if (i.toldPaise != null && now.paise > i.toldPaise) { edit(i.id) { it.copy(toldPaise = null) }; return@forEach }
            if (i.toldPaise == now.paise) return@forEach
            val before = s.moves.firstOrNull { it.shop == now.shop && it.date == now.date && !it.up }?.from
            val target = i.targetPaise?.let { now.paise <= it } == true
            val lowest = before != null && now.paise <= s.lowest.paise && now.paise < s.highest.paise
            if (!target && !lowest) return@forEach
            val text = "${rs(now.paise)} at ${now.shop}" + (before?.let { ", down from ${rs(it)}" } ?: "") + "." +
                if (target) " That's at or below your target." else " The lowest since you started tracking."
            notifier.post(Notifier.Channel.PRICES, notificationId(i.id), i.name, text, route = "price_item/${i.id}")
            edit(i.id) { it.copy(toldPaise = now.paise) }
        }
        remindToCheck(today)
    }

    var weeklyReminder: Boolean
        get() = prefs().getBoolean("weekly", true)
        set(v) = prefs().edit().putBoolean("weekly", v).apply()

    private fun remindToCheck(today: LocalDate) {
        if (!weeklyReminder) return
        val told = prefs().getString("reminded_on", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        if (told != null && ChronoUnit.DAYS.between(told, today) < 7) return
        val old = _items.value.filter { i -> i.shops.any { s -> (!s.auto || s.problem != null) && i.last(s.id)?.let { !TrackedItem.fresh(it.date, today) } == true } }
        if (old.isEmpty()) return
        val names = old.take(3).joinToString(", ") { it.name.take(30) } + if (old.size > 3) " and ${old.size - 3} more" else ""
        notifier.post(Notifier.Channel.PRICES, WEEKLY_ID, "Prices to check", "$names: a price is more than a week old. Open the shop and add today's price.",
            route = if (old.size == 1) "price_item/${old.first().id}" else "prices")
        prefs().edit().putString("reminded_on", today.toString()).apply()
    }

    private fun prefs() = context.getSharedPreferences("price_tracker", Context.MODE_PRIVATE)
    private fun notificationId(id: Long) = 8_500_000 + (id % 400_000).toInt()

    companion object {
        const val KEY = "tracked_prices"
        private const val AGENT = "Openfriday"
        private const val MAX_PAGE = 4_000_000L
        private const val WEEKLY_ID = 8_990_001
        /** A product shared from a shopping app, waiting for the Price tracker page. */
        val shared = MutableStateFlow<String?>(null)
    }
}

/** The daily price check. */
@HiltWorker
class PriceCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val tracker: PriceTracker,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        tracker.check()
        tracker.notifyNews()
        return Result.success()
    }
}

/** "Share → Track price" from a shopping app or browser. It only opens the form; nothing is saved until Track is tapped. */
class TrackPriceActivity : androidx.activity.ComponentActivity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val subject = intent.getStringExtra(android.content.Intent.EXTRA_SUBJECT)?.take(200)
        val text = intent.getStringExtra(android.content.Intent.EXTRA_TEXT)?.take(2000)
        if (!text.isNullOrBlank()) {
            // Some apps share only the link as text and the product's name as the subject.
            PriceTracker.shared.value = if (ShopPages.shared(text).second == null && subject != null) "$subject $text" else text
            startActivity(android.content.Intent(this, app.openfriday.ui.MainActivity::class.java)
                .putExtra(app.openfriday.ui.MainActivity.EXTRA_ROUTE, "prices")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
        finish()
    }
}
