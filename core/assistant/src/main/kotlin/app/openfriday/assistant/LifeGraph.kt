package app.openfriday.assistant

import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class NodeKind(val plural: String) {
    TRIP("Travel"), EVENT("Calendar"), VISIT("Places"), EXPENSE("Expenses"), JOURNAL("Journal"), WORKOUT("Workouts"),
    PERSON("People"), PLACE("Saved places"), DEVICE("Devices"), DOCUMENT("Documents"), MEMORY("Remembered"),
}

/**
 * One thing in the person's life. [text] is what is searched for mentions, [title] is what is shown.
 * [from]/[to] are only set on bookings.
 */
data class LifeNode(
    val id: String,
    val kind: NodeKind,
    val title: String,
    val start: LocalDate? = null,
    val end: LocalDate? = start,
    val amountPaise: Long? = null,
    val place: String? = null,
    val text: String = title,
    val from: String? = null,
    val to: String? = null,
    /** Ties an expense to a trip the person tagged, e.g. "goa-trip". */
    val tag: String? = null,
)

enum class LinkKind { DURING, MENTIONS, SAME_PLACE }
data class LifeLink(val a: String, val b: String, val kind: LinkKind)

/** A stay away from home worked out from the evidence; [because] says from what, so the person can judge it. */
data class LifeTrip(val place: String?, val start: LocalDate, val end: LocalDate, val nodes: List<LifeNode>, val because: Set<NodeKind>)

/**
 * The personal knowledge graph: everything the app already holds, joined by date, place and name.
 * Built in memory when a question needs it and thrown away after, so there is no second copy of the data.
 */
class LifeGraph(val nodes: List<LifeNode>) {
    private val byId = nodes.associateBy { it.id }

    /** Named things that other things can mention. */
    private val named = nodes.filter { it.kind == NodeKind.PERSON || it.kind == NodeKind.PLACE || it.kind == NodeKind.DEVICE }

    val links: List<LifeLink> by lazy {
        buildList {
            for (n in named) {
                val re = mention(n.title)
                for (o in nodes) if (o.id != n.id && o.kind !in setOf(NodeKind.PERSON, NodeKind.PLACE, NodeKind.DEVICE) && (re.containsMatchIn(o.text) || o.place?.let(re::containsMatchIn) == true))
                    add(LifeLink(o.id, n.id, LinkKind.MENTIONS))
            }
            val trips = nodes.filter { it.kind == NodeKind.TRIP && it.start != null }
            for (t in trips) for (o in nodes) if (o.id != t.id && o.kind != NodeKind.TRIP && overlaps(o, t.start!!, t.end ?: t.start)) add(LifeLink(o.id, t.id, LinkKind.DURING))
            val placed = nodes.filter { it.place != null }.groupBy { city(it.place!!) }
            for (g in placed.values) g.zipWithNext { a, b -> add(LifeLink(a.id, b.id, LinkKind.SAME_PLACE)) }
        }
    }

    fun neighbours(id: String): List<LifeNode> = links.mapNotNull { l -> when (id) { l.a -> l.b; l.b -> l.a; else -> null } }.distinct().mapNotNull(byId::get)

    /** Everything dated inside [from]..[to]; nothing undated. */
    fun during(from: LocalDate, to: LocalDate): List<LifeNode> = nodes.filter { overlaps(it, from, to) }.sortedBy { it.start }

    /** Everything naming [subject], plus what is one link away from a named person, place or device. */
    fun about(subject: String): List<LifeNode> {
        val res = names(subject).map(::mention)
        val direct = nodes.filter { n -> res.any { it.containsMatchIn(n.text) || it.containsMatchIn(n.title) || n.place?.let(it::containsMatchIn) == true } }
        val near = direct.filter { it in named }.flatMap { neighbours(it.id) }
        return (direct + near).distinctBy { it.id }.sortedByDescending { it.start ?: LocalDate.MIN }
    }

    /**
     * The latest trip to [place], or anywhere when null, that started by [today].
     * Bookings set the dates. Without one, days whose calendar, journal, visits or tagged expenses name the
     * place are joined when no more than three days apart. A shop with a city in its name never makes a trip alone.
     */
    fun lastTrip(place: String?, today: LocalDate, home: String? = null): LifeTrip? {
        if (place == null) {
            val places = nodes.filter { it.kind == NodeKind.TRIP || it.kind == NodeKind.VISIT }.flatMap { listOfNotNull(it.to, it.place) }
                .plus(nodes.mapNotNull { n -> n.tag?.let(::tagPlace) })
                .map(::city).distinct().filter { home == null || it != city(home) }
            return places.mapNotNull { lastTrip(it, today, home) }.maxByOrNull { it.start }
        }
        val res = names(place).map(::mention)
        fun hit(s: String?) = s != null && res.any { it.containsMatchIn(s) }

        val stays = mutableListOf<Pair<LocalDate, LocalDate>>()
        val travel = nodes.filter { it.kind == NodeKind.TRIP && it.start != null && it.start <= today }.sortedBy { it.start }
        for (t in travel) {
            when {
                hit(t.to) && !hit(t.from) -> {
                    // The way back closes the stay; without one, a booked hotel or the days that mention the place do.
                    val back = travel.firstOrNull { hit(it.from) && it.start!! >= t.start!! && ChronoUnit.DAYS.between(t.start, it.start) <= 45 }
                    stays += t.start!! to (back?.start ?: t.end ?: t.start)
                }
                t.to == null && (hit(t.place) || hit(t.title)) -> stays += t.start!! to (t.end ?: t.start)
            }
        }
        val strong = nodes.filter { n ->
            n.start != null && n.start <= today && when (n.kind) {
                NodeKind.EVENT, NodeKind.JOURNAL -> hit(n.text) || hit(n.place)
                NodeKind.VISIT -> hit(n.place)
                NodeKind.EXPENSE -> hit(n.tag?.replace('-', ' '))
                else -> false
            }
        }
        val spans = (stays + strong.map { it.start!! to (it.end ?: it.start) }).sortedBy { it.first }
        if (spans.isEmpty()) return null
        val groups = mutableListOf(spans.first())
        for (s in spans.drop(1)) {
            val g = groups.last()
            if (ChronoUnit.DAYS.between(g.second, s.first) <= 3) groups[groups.lastIndex] = g.first to maxOf(g.second, s.second) else groups += s
        }
        // A real booking or visit beats a later note that only talks about the place.
        fun solid(g: Pair<LocalDate, LocalDate>) = stays.any { it.first in g.first..g.second } || strong.any { (it.kind == NodeKind.VISIT || it.kind == NodeKind.EXPENSE || it.kind == NodeKind.EVENT) && it.start!! in g.first..g.second }
        val best = groups.lastOrNull(::solid) ?: groups.last()
        val end = minOf(best.second, today)
        val evidence = strong.filter { it.start!! in best.first..best.second }.map { it.kind } +
            travel.filter { it.start!! in best.first..best.second && (hit(it.to) || hit(it.from) || hit(it.place) || hit(it.title)) }.map { it.kind }
        // Tagged expenses belong to the trip even when they were paid before it.
        val tagged = nodes.filter { n -> hit(n.tag?.replace('-', ' ')) && n.start != null && ChronoUnit.DAYS.between(n.start, best.first) in 0..90 }
        val name = city(place).split(' ').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
        return LifeTrip(name, best.first, end, (during(best.first, end) + tagged).distinctBy { it.id }.sortedBy { it.start }, evidence.toSet())
    }

    private fun overlaps(n: LifeNode, from: LocalDate, to: LocalDate) = n.start != null && n.start <= to && (n.end ?: n.start) >= from

    companion object {
        /** Old and new names, and the airport codes bookings use. */
        private val cities = listOf(
            listOf("bengaluru", "bangalore", "blr"), listOf("mumbai", "bombay", "bom"), listOf("chennai", "madras", "maa"), listOf("kolkata", "calcutta", "ccu"),
            listOf("kochi", "cochin", "ernakulam", "cok"), listOf("thiruvananthapuram", "trivandrum", "trv"), listOf("delhi", "new delhi", "del"),
            listOf("hyderabad", "hyd"), listOf("pune", "pnq"), listOf("goa", "panaji", "panjim", "madgaon", "goi", "gox"), listOf("mysuru", "mysore"),
            listOf("puducherry", "pondicherry", "pondy"), listOf("coimbatore", "kovai", "cjb"), listOf("madurai", "ixm"), listOf("gurugram", "gurgaon"),
            listOf("varanasi", "banaras", "benares", "vns"), listOf("kozhikode", "calicut", "ccj"), listOf("visakhapatnam", "vizag", "vtz"), listOf("tiruchirappalli", "trichy", "trz"),
            listOf("mangaluru", "mangalore", "ixe"), listOf("prayagraj", "allahabad"), listOf("udhagamandalam", "ooty"), listOf("ahmedabad", "amdavad", "amd"), listOf("jaipur", "jai"),
        )

        /** One spelling per city, so Bangalore and Bengaluru meet. */
        fun city(s: String): String = s.lowercase().trim().let { l -> cities.firstOrNull { l in it }?.first() ?: l }
        fun names(s: String): List<String> = s.lowercase().trim().let { l -> cities.firstOrNull { l in it } ?: listOf(l) }
        fun mention(name: String) = Regex("""(?i)(?<![\p{L}\p{N}])${Regex.escape(name.trim())}(?![\p{L}\p{N}])""")
        /** "goa-trip" → "goa"; a tag that isn't about travel → null. */
        fun tagPlace(tag: String): String? = Regex("""(?i)^#?(.+?)[-_ ]?(?:trip|visit|vacation|holiday|travel)\d*$""").find(tag)?.groupValues?.get(1)?.replace('-', ' ')?.replace('_', ' ')?.trim()?.lowercase()?.ifEmpty { null }
    }
}
