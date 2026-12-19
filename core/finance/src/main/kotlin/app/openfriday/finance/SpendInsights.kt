package app.openfriday.finance

import kotlin.math.abs
import kotlin.math.roundToInt

/** Compares this month so far with the same days of last month and says what changed. */
object SpendInsights {
    data class Insight(val text: String, val up: Boolean, val category: String?)

    /**
     * [now] and [before] are spend per category in paise for the same number of days.
     * Only changes of at least 25% and ₹500 are mentioned, biggest first.
     */
    fun compare(now: Map<String, Long>, before: Map<String, Long>, maxItems: Int = 4): List<Insight> {
        val out = mutableListOf<Pair<Long, Insight>>()
        val totalNow = now.values.sum()
        val totalBefore = before.values.sum()
        if (totalBefore > 0 && abs(totalNow - totalBefore) >= 100_000) {
            val pct = ((totalNow - totalBefore) * 100.0 / totalBefore).roundToInt()
            if (abs(pct) >= 10) out += Long.MAX_VALUE to Insight(
                "Overall spending is ${if (pct > 0) "up" else "down"} ${abs(pct)}% compared with this time last month.", pct > 0, null,
            )
        }
        (now.keys + before.keys).forEach { cat ->
            val a = now[cat] ?: 0L
            val b = before[cat] ?: 0L
            val diff = a - b
            if (abs(diff) < 50_000) return@forEach
            when {
                b == 0L -> out += diff to Insight("New this month: ${rupees(a)} on $cat.", true, cat)
                a == 0L -> out += abs(diff) to Insight("Nothing on $cat yet, versus ${rupees(b)} by now last month.", false, cat)
                else -> {
                    val pct = (diff * 100.0 / b).roundToInt()
                    if (abs(pct) >= 25) out += abs(diff) to Insight(
                        "$cat is ${if (pct > 0) "up" else "down"} ${abs(pct)}% (${rupees(a)} vs ${rupees(b)}).", pct > 0, cat,
                    )
                }
            }
        }
        return out.sortedByDescending { it.first }.take(maxItems).map { it.second }
    }

    fun rupees(paise: Long) = "₹" + "%,d".format(paise / 100)
}
