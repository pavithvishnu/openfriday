package app.openfriday.finance

import app.openfriday.finance.ItemPrices.Advice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ItemPricesTest {
    private val today = LocalDate.of(2027, 3, 20) // no sale within a month
    private fun p(daysAgo: Long, rupees: Long, shop: String = "Croma", from: LocalDate = today) = PricePoint(from.minusDays(daysAgo), shop, rupees * 100)
    private fun advice(vararg pts: PricePoint, target: Long? = null, on: LocalDate = today) = ItemPrices.verdict(pts.toList(), target, on) { "₹${it / 100}" }.advice

    @Test fun findsWhenThePriceWentUpAndDown() {
        val m = ItemPrices.moves(listOf(p(30, 60000), p(20, 60000), p(10, 66000), p(2, 57000), p(5, 61000, "Amazon")))
        assertEquals(listOf(PriceMove(today.minusDays(2), "Croma", 6600000, 5700000), PriceMove(today.minusDays(10), "Croma", 6000000, 6600000)), m)
        assertTrue(m[1].up); assertEquals(10.0, m[1].percent, 0.001)
    }

    @Test fun lastPriceOfADayWins() = assertEquals(5900000L, ItemPrices.stats(listOf(p(0, 60000), p(0, 59000)), today)!!.now!!.paise)

    @Test fun dailyTakesTheCheapestShopAndDropsOldPrices() {
        val d = ItemPrices.daily(listOf(p(40, 50000), p(3, 60000, "A"), p(1, 58000, "B")), today)
        assertEquals(15 + 4, d.size)
        assertEquals(listOf(6000000L, 6000000L, 5800000L, 5800000L), d.takeLast(4).map { it.second })
    }

    @Test fun advises() {
        assertEquals(Advice.NO_PRICE, advice())
        assertEquals(Advice.STALE, advice(p(20, 60000)))
        assertEquals(Advice.WATCHING, advice(p(3, 60000), p(0, 55000)))
        assertEquals(Advice.BUY, advice(p(30, 60000), p(20, 62000), p(0, 55000)))
        assertEquals(Advice.WAIT, advice(p(30, 60000), p(20, 60000), p(8, 60000), p(0, 66000)))
        assertEquals(Advice.FAIR, advice(p(30, 60000), p(15, 60000), p(0, 60000)))
        assertEquals(Advice.BUY, advice(p(0, 55000), target = 5500000))
        assertEquals(Advice.STALE, advice(p(10, 50000), target = 5500000))
    }

    @Test fun saysWaitBeforeASale() {
        val day = LocalDate.of(2026, 12, 29)
        assertEquals(Advice.WAIT, advice(p(0, 60000, from = day), on = day))
        assertEquals("Republic Day sales", SaleCalendar.next(day).name)
        assertEquals(2027, SaleCalendar.next(day).start.year)
        // The lowest price on record still beats a sale that may come.
        assertEquals(Advice.BUY, advice(p(30, 60000, from = day), p(15, 62000, from = day), p(0, 55000, from = day), on = day))
    }
}

class ShopPagesTest {
    private fun ld(s: String) = """<html><script type="application/ld+json">$s</script></html>"""
    private val url = "https://www.croma.com/dell-xps/p/315069"
    private fun found(html: String, u: String = url) = (ShopPages.readPage(html, u) as ShopPages.PageResult.Found).offer

    @Test fun shopsThatForbidItAreByHand() {
        listOf("https://www.amazon.in/dp/B0X", "https://amzn.in/d/abc", "https://amzn.to/x", "https://dl.flipkart.com/s/x", "https://fkrt.it/x", "https://www.samsung.com/in/x", "https://m.shopsy.in/x")
            .forEach { assertTrue(it, ShopPages.mustCheckByHand(it)) }
        listOf(url, "https://notamazon.com/x", "https://www.vijaysales.com/p").forEach { assertTrue(it, !ShopPages.mustCheckByHand(it)) }
        assertEquals("Croma", ShopPages.shopName(url)); assertEquals("Amazon", ShopPages.shopName("https://amzn.in/d/abc"))
        assertEquals("Example", ShopPages.shopName("https://shop.example.co.in/x")); assertEquals("Poorvika", ShopPages.shopName("https://www.poorvika.com/x"))
    }

    @Test fun sharedText() {
        assertEquals("https://amzn.in/d/abc" to "Dell XPS 13 Laptop", ShopPages.shared("Dell XPS 13 Laptop https://amzn.in/d/abc"))
        assertEquals("https://dl.flipkart.com/s/x" to "HP Victus 15", ShopPages.shared("Take a look at this HP Victus 15 on Flipkart\nhttps://dl.flipkart.com/s/x"))
        assertEquals("https://croma.com/p/1" to null, ShopPages.shared("https://croma.com/p/1"))
    }

    @Test fun robots() {
        val r = "User-agent: *\nDisallow: /cart\nDisallow: /*?sort=\nAllow: /cart/help\n\nUser-agent: BadBot\nUser-agent: Openfriday\nDisallow: /secret$\n"
        assertTrue(ShopPages.robotsAllow(r, "SomeOne", "/dell/p/1")); assertTrue(!ShopPages.robotsAllow(r, "SomeOne", "/cart/1"))
        assertTrue(ShopPages.robotsAllow(r, "SomeOne", "/cart/help")); assertTrue(!ShopPages.robotsAllow(r, "SomeOne", "/l?sort=a"))
        assertTrue(ShopPages.robotsAllow(r, "Openfriday", "/cart")); assertTrue(!ShopPages.robotsAllow(r, "Openfriday", "/secret")); assertTrue(ShopPages.robotsAllow(r, "Openfriday", "/secret2"))
        assertTrue(!ShopPages.robotsAllow("User-agent: *\nDisallow: /", "Openfriday", "/")); assertTrue(ShopPages.robotsAllow("", "Openfriday", "/"))
    }

    @Test fun readsProductPrice() {
        val o = found(ld("""{"@context":"https://schema.org","@graph":[{"@type":"BreadcrumbList"},{"@type":"Product","name":"Dell XPS","offers":{"@type":"Offer","price":"1,24,990.00","priceCurrency":"INR","availability":"https://schema.org/InStock"}}]}"""))
        assertEquals(ShopPages.PageOffer("Dell XPS", 12499000, true), o)
        assertTrue(!found(ld("""{"@type":"Product","offers":{"price":100,"priceCurrency":"INR","availability":"http://schema.org/OutOfStock"}}""")).inStock)
        assertEquals(9900L, found(ld("""{"@type":"Product","offers":{"priceCurrency":"INR","priceSpecification":[{"priceType":"https://schema.org/ListPrice","price":150},{"price":99}]}}""")).paise)
        assertEquals(5499000L, found("""<meta property="product:price:amount" content="54990"><meta content="INR" property="product:price:currency">""").paise)
    }

    @Test fun neverGuessesBetweenModels() {
        val v = ld("""{"@type":"ProductGroup","hasVariant":[{"@type":"Product","sku":"315069","offers":{"price":90000,"priceCurrency":"INR"}},{"@type":"Product","sku":"315070","offers":{"price":99000,"priceCurrency":"INR"}}]}""")
        assertEquals(9000000L, found(v).paise)
        assertEquals(ShopPages.PageResult.Several, ShopPages.readPage(v, "https://www.croma.com/dell-xps/p/1"))
        assertEquals(ShopPages.PageResult.None, ShopPages.readPage(ld("""{"@type":"Product","offers":{"price":900,"priceCurrency":"USD"}}"""), url))
        assertEquals(ShopPages.PageResult.None, ShopPages.readPage(ld("""{"@type":"Product","offers":{"@type":"AggregateOffer","lowPrice":900,"highPrice":1200,"priceCurrency":"INR"}}"""), url))
        assertEquals(ShopPages.PageResult.None, ShopPages.readPage(ld("""{"@type":"ItemList","itemListElement":[{"@type":"Product","offers":{"price":9,"priceCurrency":"INR"}}]}"""), url))
        assertEquals(ShopPages.PageResult.None, ShopPages.readPage("<html>Are you a robot?</html>", url))
    }

    @Test fun readsScreenshots() {
        val s = ShopPages.readScreen("10:42\nDell XPS 13 9345 16GB\n-12% ₹1,24,990\nM.R.P.: ₹1,42,000\nEMI from ₹6,060/month\nFlat ₹5,000 Instant Discount on HDFC Bank Credit Card\nUp to ₹3,749 cashback as Amazon Pay balance")
        assertEquals(12499000L, s.paise)
        assertEquals(listOf<Long?>(500000L, null), s.offers.map { it.offPaise })
        assertEquals(5499000L, ShopPages.readScreen("HP Victus\n754,990").paise)
        assertNull(ShopPages.readScreen("hello 2026").paise)
    }
}
