package app.openfriday.assistant

/** Friday's four specialists. Each one reads only its own part of the person's life. */
enum class AgentDomain(val label: String, val does: String) {
    FINANCE("Finance", "Spending, bills, goals and investments"),
    HEALTH("Health", "Sleep, activity, heart, workouts and mood"),
    HOME("Home", "Devices, routines and what was left on"),
    LIFE("Life admin", "Calendar, trips, parcels, renewals, to-dos and journal"),
}

/**
 * Something an agent knows. [text] is for the agent that owns it. [shared] is a coarser wording, without amounts
 * or readings, that another agent may be given when [ContextPolicy] lists the key; null = never leaves its agent.
 */
data class AgentFact(val key: String, val text: String, val shared: String? = null)

/** What may cross from one agent to another. Anything not listed here stays where it is. */
object ContextPolicy {
    private val allowed: Map<AgentDomain, Map<AgentDomain, Set<String>>> = mapOf(
        AgentDomain.FINANCE to mapOf(AgentDomain.LIFE to setOf("trip_soon", "renewals_due"), AgentDomain.HOME to setOf("ac_on")),
        AgentDomain.HEALTH to mapOf(AgentDomain.LIFE to setOf("busy_day", "trip_soon")),
        AgentDomain.HOME to mapOf(AgentDomain.LIFE to setOf("trip_soon"), AgentDomain.HEALTH to setOf("short_sleep")),
        AgentDomain.LIFE to mapOf(AgentDomain.FINANCE to setOf("bills_soon", "goal_behind"), AgentDomain.HEALTH to setOf("short_sleep"), AgentDomain.HOME to setOf("offline", "open_or_unlocked")),
    )

    /** The keys [reader] may be given from [owner]. */
    fun keys(reader: AgentDomain, owner: AgentDomain): Set<String> = allowed[reader]?.get(owner).orEmpty()
    fun sources(reader: AgentDomain): Set<AgentDomain> = allowed[reader]?.keys.orEmpty()

    /** The coarse lines [reader] gets from [facts] of the others. [sharing] = agents the person lets share at all. */
    fun shared(reader: AgentDomain, facts: Map<AgentDomain, List<AgentFact>>, sharing: Set<AgentDomain>): List<String> =
        facts.filterKeys { it != reader && it in sharing }.flatMap { (owner, fs) -> fs.filter { it.key in keys(reader, owner) }.mapNotNull { it.shared } }
}

/** Decides which agents a question belongs to. */
object AgentRouter {
    private val words = mapOf(
        AgentDomain.FINANCE to Regex("""\b(?:money|spend(?:ing)?|spent|expenses?|budget|bills?|due|emi|sip|loan|salary|income|invest(?:ed|ing|ments?)?|portfolio|stocks?|funds?|gold|fd|savings?|save|goals?|net worth|tax|afford|cost|costs|rent|debt|owe[sd]?|subscriptions?|credit card|bank|balance)\b"""),
        AgentDomain.HEALTH to Regex("""\b(?:health(?:y|ier)?|sleep(?:ing)?|slept|tired|rest(?:ed)?|energy|steps?|walk(?:ed|ing)?|heart|pulse|work ?outs?|exercise|gym|run|running|weight|calories|water|mood|stress(?:ed)?|fit(?:ness)?|recover(?:y|ed)|medicines?|symptoms?)\b"""),
        AgentDomain.HOME to Regex("""\b(?:lights?|lamp|ac|air con(?:ditioner)?|fan|tv|devices?|plug|lock(?:ed)?|door|curtains?|routines?|automations?|smart ?things|at home|the house|my house|left on)\b"""),
        AgentDomain.LIFE to Regex("""\b(?:calendar|meetings?|appointments?|schedule|free|busy|trips?|travel|flight|train|hotel|parcels?|packages?|deliver(?:y|ies)|renewals?|renew|expir(?:e|es|y|ing)|insurance|passport|to-?dos?|tasks?|reminders?|journal|diary|shopping|warranty|documents?|week|day|today|tomorrow|weekend|plans?|habits?)\b"""),
    )
    private val mine = Regex("""\b(?:i|i'm|i've|i'll|me|my|mine|we|our|us|am i)\b""")
    private val general = Regex("""^(?:how (?:do|can|should) (?:i|we|you)|how to|what (?:is|are) (?:a|an|the)\b|explain|define|tips|give me tips|write|translate|teach me|who (?:is|was)|why (?:is|do|does|are))\b""")
    private val broad = Regex("""\b(?:how am i doing|how's my life|how is my life|should i worry|what should i (?:do|focus on)|anything (?:i|to) (?:need|should|worry|know)|plan my (?:day|week|weekend)|priorit)""")

    /** Whether answering needs the person's own data. "How do I sleep better" is general; "how did I sleep" isn't. */
    fun aboutMe(question: String): Boolean {
        val q = question.lowercase().trim()
        if (broad.containsMatchIn(q)) return true
        val body = general.find(q)?.let { q.removeRange(it.range) } ?: q
        return mine.containsMatchIn(body) && words.values.any { it.containsMatchIn(body) }
    }

    /** The agents to ask, best match first, at most [max]. Empty when the question isn't about the person. */
    fun route(question: String, max: Int = 3): List<AgentDomain> {
        if (!aboutMe(question)) return emptyList()
        val q = question.lowercase()
        val scores = AgentDomain.entries.associateWith { d -> words.getValue(d).findAll(q).count() }.toMutableMap()
        // "This week" on its own makes no question about life admin when another agent clearly owns it.
        val onlyTime = Regex("""\b(?:week|day|today|tomorrow|weekend|plans?|free|busy)\b""").findAll(q).count()
        if (scores.getValue(AgentDomain.LIFE) <= onlyTime && scores.any { it.key != AgentDomain.LIFE && it.value > 0 } && !Regex("""\b(?:busy|plan|schedule)\b""").containsMatchIn(q)) scores[AgentDomain.LIFE] = 0
        val hit = scores.filterValues { it > 0 }.entries.sortedByDescending { it.value }.map { it.key }.take(max)
        return when {
            broad.containsMatchIn(q) -> (hit + listOf(AgentDomain.LIFE, AgentDomain.FINANCE, AgentDomain.HEALTH)).distinct().take(max)
            else -> hit
        }
    }
}
