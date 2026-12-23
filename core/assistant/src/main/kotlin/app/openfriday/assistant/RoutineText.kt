package app.openfriday.assistant

import java.time.DayOfWeek
import java.time.LocalTime

/** What a described routine waits for. Same names as the app's triggers. */
enum class RoutineWhen(val label: String) { TIME("At a time"), SLEEP_ON("Bedtime"), SLEEP_OFF("Waking up"), ARRIVE("Arriving home"), LEAVE("Leaving home") }

/** The state a device should be in, or must be in for a step to run. */
enum class DeviceState(val word: String) {
    ON("on"), OFF("off"), OPEN("open"), CLOSED("closed"), LOCKED("locked"), UNLOCKED("unlocked");
    val opposite: DeviceState get() = when (this) { ON -> OFF; OFF -> ON; OPEN -> CLOSED; CLOSED -> OPEN; LOCKED -> UNLOCKED; UNLOCKED -> LOCKED }

    companion object {
        fun of(w: String): DeviceState? = when (w) { "on", "running" -> ON; "off" -> OFF; "open" -> OPEN; "closed", "shut" -> CLOSED; "locked" -> LOCKED; "unlocked" -> UNLOCKED; else -> null }
    }
}

sealed interface RoutineStep {
    /** Device words ("the lights") and the state they must be in for this step to run; null = always. */
    val onlyIf: Pair<String, DeviceState>?

    data class Control(val device: Intent.Device, override val onlyIf: Pair<String, DeviceState>? = null) : RoutineStep
    data class Scene(val name: String, override val onlyIf: Pair<String, DeviceState>? = null) : RoutineStep
    /** Looks at the devices and says so when one is not [want]. */
    data class Check(val target: String, val want: DeviceState, override val onlyIf: Pair<String, DeviceState>? = null) : RoutineStep
    data class Remind(val text: String, override val onlyIf: Pair<String, DeviceState>? = null) : RoutineStep
}

/** A routine as described; [unclear] holds the parts that couldn't be read, so nothing is dropped silently. */
data class RoutineDraft(
    val trigger: RoutineWhen,
    val time: LocalTime?,
    /** Bit 0 = Monday … bit 6 = Sunday. */
    val daysMask: Int,
    val steps: List<RoutineStep>,
    val unclear: List<String>,
    val name: String,
)

/**
 * Turns one sentence into a routine: "When I leave home, turn off the AC, check whether the lights are off and
 * remind me to carry my laptop." Rules only, so the same words always give the same routine. The app then
 * matches each step to a real device and asks before saving.
 */
object RoutineText {
    private const val VERBS = """turn|switch|put|check|see|verify|make sure|ensure|confirm|remind|tell|notify|alert|warn|let me know|set|dim|brighten|run|start|activate|lock|unlock|open|close|if"""
    private const val HOME = """(?:\s+(?:from\s+|at\s+|to\s+)?(?:my\s+|the\s+)?(?:home|house|flat|apartment))"""
    private const val WHEN = """(when|whenever|every time|everytime|each time|once|as soon as|if|after)\s+"""
    /** The trigger must stand on its own: "when I leave the office" isn't about home. */
    private const val EDGE = """(?=\s*,|\s+and\s|\s+(?:then\s+|please\s+)?(?:$VERBS)\b|\s*$)"""
    /** "On Mondays" repeats; "on Monday" is a single day, so it belongs to reminders. */
    private const val DAY = """(?:mon|tues|wednes|thurs|fri|satur|sun)day"""

    private val events = listOf(
        RoutineWhen.LEAVE to Regex("""\b${WHEN}i(?:'m| am)?\s+(?:leave|leaving|exit|go out|head out|step out)(?:\s+of)?$HOME?$EDGE"""),
        RoutineWhen.ARRIVE to Regex("""\b${WHEN}i(?:'m| am)?\s+(?:(?:get|reach|arrive|come|return|am|got|enter)(?:\s+back)?$HOME|back$HOME?)$EDGE"""),
        RoutineWhen.SLEEP_ON to Regex("""\b(?:${WHEN}i(?:'m| am)?\s+(?:go(?:ing)? to (?:bed|sleep)|sleep|fall asleep)|(at)\s+(?:my\s+)?bedtime)$EDGE"""),
        RoutineWhen.SLEEP_OFF to Regex("""\b${WHEN}i\s+(?:wake|get)\s+up$EDGE"""),
    )
    private val create = Regex("""^(?:create|make|add|set up|setup|build|new)\s+(?:me\s+)?(?:a\s+|an\s+)?(?:new\s+|home\s+)*(?:routine|automation)(?:\s+(?:called|named)\s+([a-z0-9' ]+?)(?=\s*[:,]|\s+(?:that|to|when|which)\b))?\s*(?:that|to|which|where|so that|for)?\s*[:,]?\s*""")

    private val everyDays = Regex("""\b(?:on\s+)?(every\s*day|daily|each day|every (?:night|morning|evening|afternoon)|(?:every\s+)?weekdays?|(?:every\s+)?weekends?|every\s+${DAY}s?(?:\s*(?:,|and|,\s*and)\s*${DAY}s?)*|on\s+${DAY}s(?:\s*(?:,|and|,\s*and)\s*${DAY}s)*)\b""")
    private val clock = Regex("""\b(?:at|by)\s+(?:(noon|midnight)|(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm|a\.m\.|p\.m\.)?(?:\s+(?:in the\s+)?(morning|evening|night|afternoon))?)(?=\s|,|$)""")

    /** [text] is lower-case with the assistant's name removed. Null when it isn't describing a routine. */
    fun parse(text: String): RoutineDraft? {
        var t = text.lowercase().trim().trimEnd('.', '!', '?')
        val made = create.find(t)
        val called = made?.groupValues?.get(1)?.trim().orEmpty()
        if (made != null) t = t.removeRange(made.range).trim()

        var trigger: RoutineWhen? = null
        var time: LocalTime? = null
        var mask = 127
        var repeats = made != null
        for ((w, re) in events) {
            val m = re.find(t) ?: continue
            trigger = w
            repeats = repeats || m.groupValues[1] in setOf("whenever", "every time", "everytime", "each time")
            // "Remind me to buy milk when I leave home" is a one-off place reminder, unless it says every time.
            if (!repeats && Regex("""^(?:remind me|reminder|set a reminder)\b""").containsMatchIn(t)) return null
            t = t.removeRange(m.range).trim()
            // "When I leave home and the AC is on, …": the second half is a condition.
            t = t.replace(Regex("""^and\s+(?=[^,]+?\s(?:is|are)\s+(?:still\s+)?$STATE\b)"""), "if ")
            // "… on weekdays" narrows any trigger.
            everyDays.find(t)?.let { d -> mask = days(d.groupValues[1]); t = t.removeRange(d.range) }
            break
        }
        if (trigger == null) {
            val d = everyDays.find(t) ?: return null
            val c = clock.find(t)
            time = c?.let { readClock(it, d.groupValues[1]) } ?: partOfDay(d.groupValues[1]) ?: LocalTime.of(9, 0)
            mask = days(d.groupValues[1])
            t = listOfNotNull(c?.range, d.range).sortedByDescending { it.first }.fold(t) { s, r -> s.removeRange(r) }
            trigger = RoutineWhen.TIME
        }
        t = t.replace(Regex("""\s+"""), " ").trim(' ', ',', ':')
        val (steps, unclear) = steps(t)
        // No step at all: a question such as "when I wake up what's the weather", unless a routine was asked for by name.
        if (steps.isEmpty() && made == null) return null
        val name = called.ifBlank { trigger.label.takeIf { trigger != RoutineWhen.TIME } ?: "%s at %02d:%02d".format(dayWord(mask), time!!.hour, time.minute) }
        return RoutineDraft(trigger, time, mask, steps, unclear, name.replaceFirstChar(Char::uppercase).take(30))
    }

    private fun days(w: String): Int {
        val named = DayOfWeek.entries.filter { Regex("""\b${it.name.lowercase()}s?\b""").containsMatchIn(w) }
        return when {
            named.isNotEmpty() -> named.sumOf { 1 shl (it.value - 1) }
            "weekday" in w -> 31
            "weekend" in w -> 96
            else -> 127
        }
    }

    private fun dayWord(mask: Int) = when (mask) {
        127 -> "Daily"; 31 -> "Weekdays"; 96 -> "Weekends"
        else -> DayOfWeek.entries.singleOrNull { mask == 1 shl (it.value - 1) }?.let { it.name.lowercase().replaceFirstChar(Char::uppercase) + "s" } ?: "Some days"
    }

    private fun partOfDay(w: String): LocalTime? = when {
        "morning" in w -> LocalTime.of(7, 0)
        "afternoon" in w -> LocalTime.of(14, 0)
        "evening" in w -> LocalTime.of(18, 0)
        "night" in w -> LocalTime.of(22, 0)
        else -> null
    }

    /** "At 10" with no am or pm: the time of day said nearby decides, otherwise 6–11 is morning and 1–5 afternoon. */
    private fun readClock(m: MatchResult, days: String): LocalTime? {
        val (word, hh, mm, ampm, part) = m.destructured
        if (word == "noon") return LocalTime.NOON
        if (word == "midnight") return LocalTime.MIDNIGHT
        val h = hh.toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val min = (mm.toIntOrNull() ?: 0).takeIf { it in 0..59 } ?: return null
        val near = "$days $part"
        val late = Regex("evening|afternoon|night").containsMatchIn(near)
        val hour = when {
            ampm.startsWith("p") -> if (h < 12) h + 12 else h
            ampm.startsWith("a") -> if (h == 12) 0 else h
            "night" in near && h == 12 -> 0
            late && h in 1..11 && !("night" in near && h < 5) -> h + 12
            "morning" in near -> h
            h in 1..5 -> h + 12
            else -> h
        }
        return LocalTime.of(hour, min)
    }

    private val joiner = Regex("""\s*(?:,\s*(?:and\s+)?(?:then\s+)?|;\s*|\.\s+|\s+and\s+then\s+|\s+then\s+|\s+and\s+(?=(?:also\s+)?(?:$VERBS)\b))""")
    private const val STATE = """(on|off|running|open|closed|shut|locked|unlocked)"""
    private val check = Regex("""^(check|see|verify|make sure|ensure|confirm|tell me|let me know|warn me|alert me|notify me)\s*(whether|if|that|when)?\s*(?:or not\s+)?(any\s+|all\s+)?(?:of\s+)?(?:the\s+|my\s+)?(.+?)\s+(?:is|are)\s+(?:still\s+|all\s+|left\s+)?$STATE(?:\s+or not)?$""")
    private val condition = Regex("""^(?:only\s+)?if\s+(?:any\s+(?:of\s+)?|all\s+(?:of\s+)?)?(?:the\s+|my\s+)?(.+?)\s+(?:is|are)\s+(?:still\s+)?$STATE\b(?:\s*,)?(?:\s+then)?\s*(.*)$""")
    private val conditionAfter = Regex("""^(.+?)\s+(?:but\s+)?(?:only\s+)?if\s+(?:any\s+(?:of\s+)?)?(?:the\s+|my\s+)?(.+?)\s+(?:is|are)\s+(?:still\s+)?$STATE$""")
    private val pronoun = setOf("it", "them", "that", "those", "they", "these")

    private fun steps(body: String): Pair<List<RoutineStep>, List<String>> {
        val steps = mutableListOf<RoutineStep>()
        val unclear = mutableListOf<String>()
        var waiting: Pair<String, DeviceState>? = null
        var last: Intent.Device? = null
        val cuts = joiner.findAll(body).toList()
        for ((i, raw) in body.split(joiner).withIndex()) {
            // "Turn off the AC, fan and lights" goes on naming devices; after "then" something new starts.
            val listed = i > 0 && cuts[i - 1].value.let { ',' in it && "then" !in it }
            var part = raw.trim().removePrefix("and ").removePrefix("also ").removePrefix("please ").trim()
            if (part.isEmpty()) continue
            // Checks first: "check if the lights are off" holds an "if" of its own.
            check.find(part)?.let { m ->
                val said = DeviceState.of(m.groupValues[5])!!
                val warns = m.groupValues[1].endsWith("me") || m.groupValues[1].endsWith("know")
                val worry = m.groupValues[1] in setOf("check", "see") && said in setOf(DeviceState.ON, DeviceState.OPEN, DeviceState.UNLOCKED)
                // "Warn me if the lights are on" and "check if any lights are on" both want them off.
                val want = if (warns || worry) said.opposite else said
                val target = m.groupValues[4].let { if (it in pronoun) waiting?.first ?: last?.target ?: it else it }
                steps += RoutineStep.Check(target, want, waiting); waiting = null
                return@let true
            }?.let { continue }
            condition.find(part)?.let { m ->
                waiting = m.groupValues[1] to DeviceState.of(m.groupValues[2])!!
                part = m.groupValues[3].trim()
            }
            if (part.isEmpty()) continue
            var cond = waiting
            if (cond == null) conditionAfter.find(part)?.let { m -> cond = m.groupValues[2] to DeviceState.of(m.groupValues[3])!!; part = m.groupValues[1] }
            val made = step(part, cond, last.takeIf { listed }, last)
            if (made.isEmpty()) unclear += raw.trim() else {
                steps += made
                (made.last() as? RoutineStep.Control)?.let { last = it.device }
            }
            waiting = null
        }
        // An "if" with nothing after it would quietly be lost.
        waiting?.let { unclear += "if ${it.first} is ${it.second.word}" }
        return steps to unclear
    }

    private fun step(part: String, cond: Pair<String, DeviceState>?, repeat: Intent.Device?, last: Intent.Device?): List<RoutineStep> {
        // "Tell me my spending" asks for an answer, which a reminder can't give.
        Regex("""^(?:(?:remind|notify|alert|warn)\s+me\s+(?:to\s+|that\s+|about\s+)?|tell\s+me\s+(?:to|that)\s+)(.{2,})$""").find(part)?.let {
            return listOf(RoutineStep.Remind(it.groupValues[1].trim().replaceFirstChar(Char::uppercase), cond))
        }
        // "Turn on the AC at 24" is two things: on, then the temperature.
        Regex("""^(?:turn|switch)\s+on\s+(.+?)\s+(?:at|to)\s+(\d{2}(?:\s*(?:degrees?|°c?|c|%|percent))?)$""").find(part)?.let { m ->
            return step("turn on ${m.groupValues[1]}", cond, null, last) + step("set ${m.groupValues[1]} to ${m.groupValues[2]}", cond, null, last)
        }
        // "Lights off when I leave home"
        val i = RuleParser.device(part) ?: Regex("""^(?:the\s+|my\s+|all\s+)*((?:[a-z0-9]+\s+){1,3})(on|off)$""").find(part)?.let { RuleParser.device("turn ${it.groupValues[2]} ${it.groupValues[1].trim()}") }
        if (i != null) {
            val target = if (i.target in pronoun) cond?.first ?: last?.target ?: return emptyList() else i.target
            return targets(target).map { RoutineStep.Control(i.copy(target = it, all = i.all || it.endsWith("lights")), cond) }
        }
        Regex("""^(?:run|start|activate)\s+(?:the\s+|my\s+)?(.+?)(?:\s+scene)?$""").find(part)?.let { return listOf(RoutineStep.Scene(it.groupValues[1], cond)) }
        if (repeat != null && !Regex("""^(?:$VERBS)\b""").containsMatchIn(part) && part.split(' ').size <= 6)
            return targets(part).map { RoutineStep.Control(repeat.copy(target = it, all = it.endsWith("lights")), cond) }
        return emptyList()
    }

    private fun targets(s: String): List<String> =
        s.split(Regex("""\s+and\s+|\s*,\s*|\s*&\s*""")).map { it.trim().removePrefix("the ").removePrefix("my ").removePrefix("all ").removePrefix("the ").trim() }.filter { it.isNotEmpty() }
}
