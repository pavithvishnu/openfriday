package app.openfriday.assistant

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Finds a time in spoken requests: "at 6 pm", "tomorrow at 9:30", "in 20 minutes", "tonight", "on friday morning",
 * "on the 1st", "on 25 december". Returns the moment and the request with the time words removed.
 */
object WhenParser {
    data class Found(val at: LocalDateTime, val rest: String)

    private val weekdays = DayOfWeek.entries.associateBy { it.name.lowercase() }
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun find(text: String, now: LocalDateTime): Found? {
        var t = " ${text.lowercase().trim()} "
        var date: LocalDate? = null
        var time: LocalTime? = null

        // Relative: in 20 minutes / in 2 hours / in an hour / in half an hour
        Regex("""\s(?:in|after)\s+(an?|half an|[0-9]+(?:\.5)?)\s*(minutes?|mins?|hours?|hrs?)\b""").find(t)?.let { m ->
            val n = when (m.groupValues[1]) { "a", "an" -> 1.0; "half an" -> 0.5; else -> m.groupValues[1].toDouble() }
            val minutes = if (m.groupValues[2].startsWith("h")) (n * 60).toLong() else n.toLong()
            return Found(now.plusMinutes(minutes).withSecond(0).withNano(0), squash(t.replace(m.value, " ")))
        }

        // Day words
        Regex("""\s(today|tonight|tomorrow|day after tomorrow)\b""").find(t)?.let { m ->
            date = when (m.groupValues[1]) {
                "tomorrow" -> now.toLocalDate().plusDays(1)
                "day after tomorrow" -> now.toLocalDate().plusDays(2)
                else -> now.toLocalDate()
            }
            if (m.groupValues[1] == "tonight") time = LocalTime.of(20, 0)
            t = t.replace(m.value, " ")
        }
        Regex("""\s(?:on\s+|this\s+|next\s+)?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b""").find(t)?.let { m ->
            val dow = weekdays.getValue(m.groupValues[1])
            date = now.toLocalDate().with(TemporalAdjusters.next(dow))
            t = t.replace(m.value, " ")
        }
        // on the 1st / on 25th / on 25 december / on dec 25
        Regex("""\s(?:on\s+)?(?:the\s+)?([0-9]{1,2})(?:st|nd|rd|th)?(?:\s+(?:of\s+)?(${months.joinToString("|")})[a-z]*)?\b""").find(t)
            ?.takeIf { m -> m.value.trim().startsWith("on") || m.groupValues[2].isNotEmpty() || Regex("(st|nd|rd|th)\\b").containsMatchIn(m.value) }
            ?.let { m ->
                val day = m.groupValues[1].toInt()
                if (day in 1..31) {
                    val month = m.groupValues[2].takeIf { it.isNotEmpty() }?.let { months.indexOf(it.take(3)) + 1 }
                    var d = runCatching { LocalDate.of(now.year, month ?: now.monthValue, day) }.getOrNull()
                    if (d != null && d.isBefore(now.toLocalDate())) d = if (month != null) d.plusYears(1) else runCatching { d!!.plusMonths(1) }.getOrNull()
                    if (d != null) { date = d; t = t.replace(m.value, " ") }
                }
            }

        // Clock: at 6, at 6 pm, at 6:30, 18:00, 7am
        Regex("""\s(?:at\s+|by\s+)?([0-9]{1,2})(?:[:.]([0-9]{2}))?\s*(am|pm|a\.m\.|p\.m\.)?(?=\s)""").findAll(t)
            .firstOrNull { m -> m.groupValues[3].isNotEmpty() || m.groupValues[2].isNotEmpty() || m.value.trim().startsWith("at") || m.value.trim().startsWith("by") }
            ?.let { m ->
                var h = m.groupValues[1].toInt()
                val min = m.groupValues[2].toIntOrNull() ?: 0
                val ap = m.groupValues[3].replace(".", "")
                if (h in 0..23 && min in 0..59) {
                    if (ap == "pm" && h < 12) h += 12
                    if (ap == "am" && h == 12) h = 0
                    // "at 6" with no am/pm: the next 6 o'clock to come, morning or evening.
                    if (ap.isEmpty() && h in 1..11) {
                        val base = date ?: now.toLocalDate()
                        val morning = LocalDateTime.of(base, LocalTime.of(h, min))
                        if (date == null && !morning.isAfter(now) || Regex("evening|night|tonight").containsMatchIn(t)) h += 12
                    }
                    time = LocalTime.of(h, min)
                    t = t.replace(m.value, " ")
                }
            }
        Regex("""\s(?:in the\s+)?(morning|afternoon|evening|night)\b""").find(t)?.let { m ->
            if (time == null) time = when (m.groupValues[1]) { "morning" -> LocalTime.of(9, 0); "afternoon" -> LocalTime.of(14, 0); "evening" -> LocalTime.of(18, 0); else -> LocalTime.of(21, 0) }
            t = t.replace(m.value, " ")
        }

        if (date == null && time == null) return null
        val d = date ?: now.toLocalDate()
        var at = LocalDateTime.of(d, time ?: LocalTime.of(9, 0))
        if (date == null && !at.isAfter(now)) at = at.plusDays(1)
        return Found(at, squash(t))
    }

    private fun squash(s: String) = s.replace(Regex("\\s+"), " ").trim()
}
