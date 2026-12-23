package app.openfriday.assistant

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/** A question about the past that needs several kinds of data joined up. */
sealed interface RecallQuery {
    /** [place] null = the latest trip anywhere. [moneyOnly] for "how much did I spend on my Goa trip". */
    data class Trip(val place: String?, val moneyOnly: Boolean = false) : RecallQuery
    data class Period(val from: LocalDate, val to: LocalDate, val label: String) : RecallQuery
    /** A person, place, device or anything else by name. [lastOnly] for "when did I last meet Arun". */
    data class Subject(val name: String, val lastOnly: Boolean = false) : RecallQuery

    companion object {
        private const val LAST = """(?:last|latest|recent|most recent|previous)"""
        private const val OPEN = """(?:what (?:all )?happened|what (?:all )?did i do|what was i doing|tell me (?:everything )?about|recap|summari[sz]e|remind me about|how was|how did .{0,3}go)"""
        private const val PLACE = """([a-z][a-z .'-]{1,30}?)"""

        /** [t] is lower-case with the assistant's name removed. */
        fun parse(t: String, today: LocalDate): RecallQuery? {
            val s = t.trimEnd('?', '.', '!')
            // Trips
            Regex("""^(?:how much (?:money )?(?:did i spend|have i spent|was spent)|what did i spend|(?:what was )?(?:the )?(?:total )?(?:cost|spending|expenses?))\s+(?:on|during|in|for|of)\s+(?:my\s+|the\s+)?(?:$LAST\s+)?(?:trip|visit|vacation|holiday)\s+to\s+$PLACE$""").find(s)?.let { return Trip(it.groupValues[1].trim(), true) }
            Regex("""^(?:how much (?:money )?(?:did i spend|have i spent)|what did i spend)\s+(?:on|during|in|for)\s+(?:my\s+|the\s+)?(?:$LAST\s+)?$PLACE\s+(?:trip|visit|vacation|holiday)$""").find(s)?.let { return Trip(place(it.groupValues[1]), true) }
            Regex("""^$OPEN\s*(?:on|during|in|at|about)?\s*(?:my\s+|the\s+|our\s+)?(?:$LAST\s+)?(?:trip|visit|vacation|holiday|time)\s+(?:to|in|at)\s+$PLACE$""").find(s)?.let { return Trip(it.groupValues[1].trim()) }
            Regex("""^$OPEN\s*(?:on|during|in|at|about)?\s*(?:my\s+|the\s+|our\s+)?(?:$LAST\s+)?(?:$PLACE\s+)?(?:trip|vacation|holiday)$""").find(s)?.let { return Trip(place(it.groupValues[1])) }
            Regex("""^what (?:all )?(?:happened|did i do)\s+(?:the )?last time i (?:was in|went to|visited)\s+$PLACE$""").find(s)?.let { return Trip(it.groupValues[1].trim()) }
            Regex("""^(?:when was|when did i go on)\s+my\s+$LAST\s+(?:trip|visit)\s+to\s+$PLACE$""").find(s)?.let { return Trip(it.groupValues[1].trim()) }
            Regex("""^when (?:did i last (?:go to|visit)|was i last in)\s+$PLACE$""").find(s)?.let { return Trip(it.groupValues[1].trim()) }

            // A day or a stretch of days
            Regex("""^(?:what (?:all )?happened|what (?:all )?did i do|what was i doing|recap|summari[sz]e|how was)\s*(?:on|during|in|over)?\s*(?:my\s+|the\s+)?(.+)$""").find(s)?.let { m ->
                period(m.groupValues[1].trim(), today)?.let { return it }
            }

            // A person, place or thing
            Regex("""^(?:what do you know about|what do i have (?:on|about)|everything (?:about|on)|what's connected to|what is connected to|what's linked to)\s+(?:my\s+|the\s+)?(.{2,40})$""").find(s)?.let { m ->
                val n = m.groupValues[1].trim()
                if (n !in setOf("me", "myself", "us", "yourself", "you", "today", "this")) return Subject(n)
            }
            Regex("""^when did i last (?:meet|see|talk to|speak (?:to|with)|pay|meet with|catch up with|visit)\s+(?:my\s+|the\s+)?(.{2,40})$""").find(s)?.let { return Subject(it.groupValues[1].trim(), lastOnly = true) }
            return null
        }

        private fun place(p: String): String? = p.trim().takeIf { it.isNotEmpty() && it !in setOf("last", "latest", "recent", "previous", "my", "the", "this", "that") }

        private val months = Month.entries.joinToString("|") { it.name.lowercase() + "|" + it.name.take(3).lowercase() }

        fun period(p: String, today: LocalDate): Period? {
            val lastMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            fun day(d: LocalDate, l: String) = Period(d, d, l)
            when (p) {
                "today" -> return day(today, "today")
                "yesterday" -> return day(today.minusDays(1), "yesterday")
                "day before yesterday" -> return day(today.minusDays(2), "the day before yesterday")
                "last weekend", "weekend", "past weekend" -> {
                    // On a Sunday "last weekend" is the one before, not today.
                    val sat = lastMonday.minusDays(2)
                    return Period(sat, sat.plusDays(1), "last weekend")
                }
                "this weekend" -> return Period(lastMonday.plusDays(5), lastMonday.plusDays(6), "this weekend").takeIf { it.from <= today }
                "this week" -> return Period(lastMonday, today, "this week")
                "last week", "past week" -> return Period(lastMonday.minusWeeks(1), lastMonday.minusDays(1), "last week")
                "this month" -> return Period(today.withDayOfMonth(1), today, "this month")
                "last month" -> YearMonth.from(today).minusMonths(1).let { return Period(it.atDay(1), it.atEndOfMonth(), "last month") }
            }
            DayOfWeek.entries.firstOrNull { p == it.name.lowercase() || p == "last " + it.name.lowercase() }?.let { d ->
                return day(today.with(TemporalAdjusters.previous(d)), "on " + d.name.lowercase().replaceFirstChar(Char::uppercase))
            }
            // "12 december", "december 12th 2025", "in december"
            val m = Regex("""^(?:(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?($months)|($months)\s+(\d{1,2})(?:st|nd|rd|th)?|($months))(?:,?\s+(\d{4}))?$""").find(p) ?: return null
            val g = m.groupValues
            val name = g[2].ifEmpty { g[3] }.ifEmpty { g[5] }
            val month = Month.entries.first { it.name.lowercase().startsWith(name.take(3)) }
            val dom = g[1].ifEmpty { g[4] }.toIntOrNull()
            val year = g[6].toIntOrNull()
            val title = month.name.lowercase().replaceFirstChar(Char::uppercase)
            if (dom == null) {
                val ym = YearMonth.of(year ?: if (month > today.month) today.year - 1 else today.year, month)
                return Period(ym.atDay(1), minOf(ym.atEndOfMonth(), today), "in $title ${ym.year}").takeIf { it.from <= today }
            }
            val d = runCatching { LocalDate.of(year ?: today.year, month, dom) }.getOrNull() ?: return null
            val past = if (year == null && d > today) runCatching { d.minusYears(1) }.getOrNull() ?: return null else d
            return day(past, "on $dom $title ${past.year}").takeIf { past <= today }
        }
    }
}
