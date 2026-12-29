package app.openfriday.finance

import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit

/** One price of a tracked item in one shop on one day. */
data class PricePoint(val date: LocalDate, val shop: String, val paise: Long)

/** A price that moved: what it was, what it became, and the day it was seen. */
data class PriceMove(val date: LocalDate, val shop: String, val from: Long, val to: Long) {
    val up get() = to > from
    val percent get() = (to - from) * 100.0 / from
}

/** The big online sales. Shops announce exact dates only days before, so these are the usual dates, not promises. */
object SaleCalendar {
    data class Sale(val name: String, val usual: String, val start: LocalDate, val end: LocalDate) {
        fun running(on: LocalDate) = on in start..end
    }

    private class Rule(val name: String, val usual: String, val from: MonthDay, val to: MonthDay)

    private val rules = listOf(
        Rule("Republic Day sales", "mid to late January", MonthDay.of(1, 14), MonthDay.of(1, 26)),
        Rule("Summer sales", "early May", MonthDay.of(5, 1), MonthDay.of(5, 10)),
        Rule("Prime Day", "July", MonthDay.of(7, 8), MonthDay.of(7, 25)),
        Rule("Independence Day sales", "early to mid August", MonthDay.of(8, 5), MonthDay.of(8, 16)),
        Rule("Festive season sales", "late September to Diwali", MonthDay.of(9, 22), MonthDay.of(11, 5)),
        Rule("Black Friday sales", "late November", MonthDay.of(11, 24), MonthDay.of(11, 30)),
    )

    /** The sale period [today] falls in, or the next one. */
    fun next(today: LocalDate): Sale = (0L..1L).flatMap { y ->
        rules.map { Sale(it.name, it.usual, it.from.atYear(today.year + y.toInt()), it.to.atYear(today.year + y.toInt())) }
    }.first { it.end >= today }
}

/** What the saved prices of one item say: where the price stands, when it moved, and whether to buy now or wait. */
object ItemPrices {
    enum class Advice { NO_PRICE, STALE, BUY, FAIR, WAIT, WATCHING }

    data class Stats(
        /** Lowest price that is recent enough to still be true, and where. */
        val now: PricePoint?,
        val lowest: PricePoint,
        val highest: PricePoint,
        /** The middle of the daily best prices: what it usually costs. */
        val usual: Long,
        val days: Int,
        val moves: List<PriceMove>,
    )

    data class Verdict(val advice: Advice, val title: String, val why: String)

    /** A price is trusted for a week; after that it has to be checked again before Friday advises on it. */
    const val FRESH_DAYS = 7L
    /** Without a newer price, a shop's last one counts in the chart for this long. */
    private const val CARRY_DAYS = 14L
    /** Less history than this can't say what is cheap. */
    const val MIN_DAYS = 14

    /** The last price of the day per shop, oldest first. */
    private fun tidy(points: List<PricePoint>) =
        points.withIndex().filter { it.value.paise > 0 }.groupBy { it.value.date to it.value.shop }.values
            .map { it.last().value }.sortedWith(compareBy({ it.date }, { it.shop }))

    /** The best price across shops for each day that has one. */
    fun daily(points: List<PricePoint>, today: LocalDate): List<Pair<LocalDate, Long>> {
        val all = tidy(points).filter { it.date <= today }
        if (all.isEmpty()) return emptyList()
        val shops = all.groupBy { it.shop }.values.toList()
        val at = IntArray(shops.size) { -1 }
        return generateSequence(all.first().date) { it.plusDays(1) }.takeWhile { it <= today }.mapNotNull { day ->
            shops.indices.mapNotNull { s ->
                while (at[s] + 1 < shops[s].size && shops[s][at[s] + 1].date <= day) at[s]++
                shops[s].getOrNull(at[s])?.takeIf { ChronoUnit.DAYS.between(it.date, day) <= CARRY_DAYS }?.paise
            }.minOrNull()?.let { day to it }
        }.toList()
    }

    /** Every rise and fall, shop by shop, newest first. */
    fun moves(points: List<PricePoint>): List<PriceMove> = tidy(points).groupBy { it.shop }.values.flatMap { l ->
        l.zipWithNext().filter { (a, b) -> a.paise != b.paise }.map { (a, b) -> PriceMove(b.date, b.shop, a.paise, b.paise) }
    }.sortedByDescending { it.date }

    fun stats(points: List<PricePoint>, today: LocalDate): Stats? {
        val all = tidy(points).filter { it.date <= today }
        if (all.isEmpty()) return null
        val best = daily(all, today).map { it.second }.sorted()
        return Stats(
            now = all.groupBy { it.shop }.values.map { it.last() }.filter { ChronoUnit.DAYS.between(it.date, today) <= FRESH_DAYS }.minByOrNull { it.paise },
            lowest = all.reversed().minBy { it.paise },
            highest = all.reversed().maxBy { it.paise },
            usual = best[best.size / 2],
            days = (ChronoUnit.DAYS.between(all.first().date, all.last().date) + 1).toInt(),
            moves = moves(all),
        )
    }

    /** Buy now or wait. Rules only, so the reason given is always the real one. [money] writes an amount. */
    fun verdict(points: List<PricePoint>, target: Long?, today: LocalDate, money: (Long) -> String): Verdict {
        val s = stats(points, today) ?: return Verdict(Advice.NO_PRICE, "No price yet", "Add today's price from a shop to start its history.")
        val now = s.now ?: return Verdict(Advice.STALE, "Check the price again", "The last price is more than a week old, so it may have changed.")
        val p = now.paise
        if (target != null && p <= target) return Verdict(Advice.BUY, "Good time to buy", "${money(p)} at ${now.shop} is at or below your target of ${money(target)}.")

        val sale = SaleCalendar.next(today)
        val until = ChronoUnit.DAYS.between(today, sale.start)
        val saleSoon = until in 1..30
        val saleNote = if (saleSoon) " ${sale.name} usually come in ${sale.usual}." else ""
        val enough = s.days >= MIN_DAYS
        val varied = s.highest.paise > s.lowest.paise * 103 / 100

        return when {
            enough && varied && p <= s.lowest.paise * 102 / 100 ->
                Verdict(Advice.BUY, "Good time to buy", "${money(p)} at ${now.shop} is " + (if (p <= s.lowest.paise) "the lowest" else "close to the lowest") + " of the ${s.days} days on record.")
            enough && varied && p >= s.usual * 105 / 100 ->
                Verdict(Advice.WAIT, "Better to wait", "It usually costs about ${money(s.usual)}, and has been ${money(s.lowest.paise)}.$saleNote")
            saleSoon -> Verdict(Advice.WAIT, "Wait if you can", "${sale.name} usually come in ${sale.usual}. Dates aren't promised, and not every item gets cheaper.")
            !enough -> Verdict(Advice.WATCHING, "Too early to say", "${s.days} ${if (s.days == 1) "day" else "days"} of prices so far. Friday needs about two weeks, or past prices you add.")
            sale.running(today) -> Verdict(Advice.FAIR, "Fair price", "${sale.name} are usually on around now, so compare shops and card offers before you buy.")
            !varied -> Verdict(Advice.FAIR, "Fair price", "The price has hardly moved in ${s.days} days, so waiting may not help.")
            else -> Verdict(Advice.FAIR, "Fair price", "It is close to the usual ${money(s.usual)}. The lowest was ${money(s.lowest.paise)}.")
        }
    }
}
