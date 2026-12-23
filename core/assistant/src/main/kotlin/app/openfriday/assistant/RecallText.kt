package app.openfriday.assistant

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Puts what [LifeGraph] found into a few sentences. Worked out on the phone, with no model involved. */
object RecallText {
    private val full = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val short = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    fun dates(a: LocalDate, b: LocalDate): String = when {
        a == b -> a.format(full)
        a.year == b.year && a.month == b.month -> "${a.dayOfMonth} to ${b.format(full)}"
        a.year == b.year -> "${a.format(short)} to ${b.format(full)}"
        else -> "${a.format(full)} to ${b.format(full)}"
    }

    /** [rs] turns paise into text, or dots when amounts are hidden. */
    fun trip(t: LifeTrip, moneyOnly: Boolean, rs: (Long) -> String): String {
        val name = t.place ?: "your last trip"
        val spent = spending(t.nodes, rs)
        val how = t.because.map {
            when (it) {
                NodeKind.TRIP -> "your bookings"; NodeKind.EVENT -> "your calendar"; NodeKind.JOURNAL -> "your journal"
                NodeKind.VISIT -> "where the phone was"; NodeKind.EXPENSE -> "expenses you tagged"; else -> "your data"
            }
        }.distinct()
        val source = if (how.isEmpty()) "" else " I took the dates from ${join(how)}."
        if (moneyOnly) return "On your last trip to $name (${dates(t.start, t.end)}) " + (spent?.let { "you spent $it." } ?: "I found no spending.") + source
        return "Your last trip to $name was ${dates(t.start, t.end)}." + (spent?.let { " You spent $it." } ?: "") + rest(t.nodes) + source
    }

    fun period(label: String, nodes: List<LifeNode>, rs: (Long) -> String): String {
        val spent = spending(nodes, rs)
        val rest = rest(nodes)
        if (spent == null && rest.isEmpty()) return "I have nothing saved for ${label.removePrefix("on ").removePrefix("in ")}."
        return label.replaceFirstChar(Char::uppercase) + ": " + ((spent?.let { "you spent $it." } ?: "") + rest).trim()
    }

    fun subject(name: String, nodes: List<LifeNode>, lastOnly: Boolean, today: LocalDate, rs: (Long) -> String): String? {
        val title = name.split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
        if (lastOnly) {
            val n = nodes.firstOrNull { it.start != null && it.start <= today } ?: return null
            return "The last thing I have with $title is ${what(n)} on ${n.start!!.format(full)}."
        }
        if (nodes.isEmpty()) return null
        val spent = spending(nodes, rs)
        val known = nodes.filter { it.kind == NodeKind.MEMORY || it.kind == NodeKind.DEVICE || it.kind == NodeKind.PERSON || it.kind == NodeKind.PLACE }.map { it.text }.distinct().take(3)
        return "$title:" + (if (known.isEmpty()) "" else " ${known.joinToString("; ")}.") + (spent?.let { " Spent $it." } ?: "") + rest(nodes)
    }

    private fun spending(nodes: List<LifeNode>, rs: (Long) -> String): String? {
        val e = nodes.filter { it.kind == NodeKind.EXPENSE && it.amountPaise != null }
        if (e.isEmpty()) return null
        val top = e.groupBy { it.title }.mapValues { (_, v) -> v.sumOf { it.amountPaise!! } }.entries.sortedByDescending { it.value }.take(3)
        return rs(e.sumOf { it.amountPaise!! }) + (if (top.size > 1) ", most at " + join(top.map { "${it.key} (${rs(it.value)})" }) else " at ${top[0].key}")
    }

    /** One short sentence per kind, at most three things each. */
    private fun rest(nodes: List<LifeNode>): String = buildString {
        fun say(kind: NodeKind, label: String, f: (LifeNode) -> String) {
            val l = nodes.filter { it.kind == kind }.distinctBy { it.title to it.start }
            if (l.isNotEmpty()) append(" $label: " + l.take(3).joinToString("; ", transform = f) + (if (l.size > 3) " and ${l.size - 3} more" else "") + ".")
        }
        fun LifeNode.day() = start?.let { " (${it.format(short)})" }.orEmpty()
        say(NodeKind.TRIP, "Travel") { it.title + it.day() }
        say(NodeKind.EVENT, "Calendar") { it.title + it.day() }
        say(NodeKind.VISIT, "Places") { it.title + it.day() }
        say(NodeKind.WORKOUT, "Workouts") { it.title + it.day() }
        say(NodeKind.JOURNAL, "Journal") { "\"${it.text.take(90).trim()}${if (it.text.length > 90) "…" else ""}\"" + it.day() }
        say(NodeKind.DOCUMENT, "Documents") { it.title }
    }

    private fun what(n: LifeNode) = when (n.kind) {
        NodeKind.JOURNAL -> "a journal entry, \"${n.text.take(80)}\","; NodeKind.EXPENSE -> "a payment, ${n.title},"
        else -> n.title
    }

    private fun join(l: List<String>) = if (l.size < 2) l.joinToString() else l.dropLast(1).joinToString(", ") + " and " + l.last()
}
