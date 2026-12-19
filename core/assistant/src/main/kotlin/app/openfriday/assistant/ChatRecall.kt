package app.openfriday.assistant

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Memory across sessions: spots questions that point back at an earlier chat ("what about the second option we
 * discussed last week?"), works out when that chat was, and scores past turns against the question.
 */
object ChatRecall {
    private val back = Regex(
        """\b(?:we (?:discussed|talked about|spoke about|were talking about|chatted about|looked at|went over)|(?:you|u) (?:said|told me|suggested|recommended|mentioned|gave me|listed|showed me)|""" +
            """i (?:asked you|told you|mentioned)|last time|the other day|earlier (?:today|you)|our (?:last |earlier |previous )?(?:chat|conversation|talk)|""" +
            """(?:the )?(?:first|second|third|fourth|fifth|last) (?:option|idea|one|choice|suggestion|plan) (?:you|we)|remember (?:when|what) (?:we|you))\b""",
    )

    /** True when the question refers to an earlier conversation rather than asking something new. */
    fun refersBack(text: String): Boolean = back.containsMatchIn(text.lowercase())

    /** The days the earlier chat could be on ("yesterday", "last week", "on Monday"), or null for any time. */
    fun window(text: String, today: LocalDate): ClosedRange<LocalDate>? {
        val t = text.lowercase()
        return when {
            Regex("""\btoday\b|\bthis morning\b|\bearlier today\b""").containsMatchIn(t) -> today..today
            Regex("""\byesterday\b|\blast night\b""").containsMatchIn(t) -> today.minusDays(1)..today.minusDays(1)
            Regex("""\blast week\b""").containsMatchIn(t) -> today.minusDays(13)..today.minusDays(3)
            Regex("""\bthis week\b""").containsMatchIn(t) -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))..today
            Regex("""\bthe other day\b|\bfew days ago\b|\brecently\b""").containsMatchIn(t) -> today.minusDays(7)..today
            Regex("""\blast month\b""").containsMatchIn(t) -> today.minusMonths(1).withDayOfMonth(1)..today.withDayOfMonth(1).minusDays(1)
            else -> DayOfWeek.entries.firstOrNull { d -> Regex("""\b(?:on |last )?${d.name.lowercase()}\b""").containsMatchIn(t) }?.let { d ->
                val day = today.with(TemporalAdjusters.previous(d)); day..day
            }
        }
    }

    private val stop = setOf(
        "what", "about", "the", "and", "you", "your", "said", "told", "discussed", "talked", "spoke", "we", "our", "last", "week", "time",
        "option", "options", "one", "that", "this", "with", "for", "from", "first", "second", "third", "fourth", "fifth", "earlier", "other",
        "day", "yesterday", "today", "suggested", "recommended", "mentioned", "remember", "again", "was", "were", "which", "how", "did", "does",
        "can", "could", "would", "should", "tell", "more", "idea", "talk", "chat", "speak", "ask", "asked", "earlier", "choice", "plan", "chat", "conversation", "there", "then", "when", "where",
    )

    fun keywords(text: String): Set<String> =
        text.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length > 2 && it !in stop }.toSet()

    /** 0..1: how much of the question's own words appear in a past turn. */
    fun score(question: String, past: String): Double {
        val q = keywords(question)
        if (q.isEmpty()) return 0.0
        val p = keywords(past)
        return q.count { w -> w in p || p.any { it.startsWith(w) || w.startsWith(it) && it.length > 3 } }.toDouble() / q.size
    }
}
