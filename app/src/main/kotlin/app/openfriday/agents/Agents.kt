package app.openfriday.agents

import android.content.Context
import app.openfriday.assistant.AgentDomain
import app.openfriday.assistant.AgentFact
import app.openfriday.assistant.AgentRouter
import app.openfriday.assistant.ContextPolicy
import app.openfriday.assistant.OnDevice
import app.openfriday.assistant.Redactor
import app.openfriday.context.HealthSource
import app.openfriday.context.HomeSource
import app.openfriday.context.LifeSource
import app.openfriday.context.MoneySource
import app.openfriday.core.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A specialist that knows one area. It is built with its own source and nothing else, so it can't read another
 * area's data; anything from outside comes through [FridayCoordinator] as a few coarse words.
 */
abstract class FridayAgent(val domain: AgentDomain, private val role: String) {
    abstract suspend fun facts(): List<AgentFact>

    /** One line for "how is everything?", from facts alone. */
    abstract fun headline(facts: List<AgentFact>): String?

    protected fun pick(facts: List<AgentFact>, vararg keys: String) = keys.mapNotNull { k -> facts.firstOrNull { it.key == k }?.text }.takeIf { it.isNotEmpty() }?.joinToString(". ")

    fun prompt(question: String, facts: List<AgentFact>, shared: List<String>, conversation: String): String = """
        You are $role, one of four specialists behind a private assistant. Answer only the part of the question about ${domain.does.lowercase()}.
        Use only the facts below. Never invent a number. Amounts are in Indian rupees. If the facts don't help with the question, reply with exactly UNKNOWN.
        Reply in one or two short sentences, in the language and style the person used.
        Facts:
        ${facts.joinToString("\n        ") { "- " + it.text }}
        ${if (shared.isEmpty()) "" else "From the other specialists: " + shared.joinToString("; ") + "."}
        ${if (conversation.isBlank()) "" else "Conversation so far:\n$conversation"}
        Question: $question
        Answer:
    """.trimIndent()
}

@Singleton
class FinanceAgent @Inject constructor(private val source: MoneySource) : FridayAgent(AgentDomain.FINANCE, "a careful personal finance specialist") {
    override suspend fun facts() = source.facts()
    override fun headline(facts: List<AgentFact>) = pick(facts, "spent", "due", "goal_behind")
}

@Singleton
class HealthAgent @Inject constructor(private val source: HealthSource) : FridayAgent(AgentDomain.HEALTH, "a sensible health and fitness specialist who never diagnoses") {
    override suspend fun facts() = source.facts()
    override fun headline(facts: List<AgentFact>) = pick(facts, "sleep", "readiness", "steps")
}

@Singleton
class HomeAgent @Inject constructor(private val source: HomeSource) : FridayAgent(AgentDomain.HOME, "a smart home specialist") {
    override suspend fun facts() = source.facts()
    override fun headline(facts: List<AgentFact>) = pick(facts, "on", "offline", "open_or_unlocked", "none")
}

@Singleton
class LifeAgent @Inject constructor(private val source: LifeSource) : FridayAgent(AgentDomain.LIFE, "a life admin specialist for plans, travel and paperwork") {
    override suspend fun facts() = source.facts()
    override fun headline(facts: List<AgentFact>) = pick(facts, "today", "trip_soon", "renewals_due", "parcels")
}

/** Which agents may pass anything on. Off means an agent still answers, but the others hear nothing from it. */
@Singleton
class AgentPrefs @Inject constructor(@ApplicationContext context: Context) {
    private val sp = context.getSharedPreferences("agents", Context.MODE_PRIVATE)
    fun shares(d: AgentDomain) = sp.getBoolean("share_${d.name}", true)
    fun setShares(d: AgentDomain, on: Boolean) = sp.edit().putBoolean("share_${d.name}", on).apply()
    fun sharing(): Set<AgentDomain> = AgentDomain.entries.filter(::shares).toSet()
}

/**
 * Friday, in front of the four agents: decides who a question belongs to, hands each one only the coarse facts
 * [ContextPolicy] lets it have, and joins their answers. Runs on the phone's own model; nothing here reaches the cloud.
 */
@Singleton
class FridayCoordinator @Inject constructor(
    finance: FinanceAgent,
    health: HealthAgent,
    home: HomeAgent,
    life: LifeAgent,
    private val prefs: AgentPrefs,
    private val onDevice: OnDevice,
    private val settings: SettingsRepository,
) {
    val agents: List<FridayAgent> = listOf(finance, health, home, life)
    data class Answer(val text: String, val by: List<AgentDomain>, val usedModel: Boolean)

    suspend fun facts(d: AgentDomain): List<AgentFact> = runCatching { agents.first { it.domain == d }.facts() }.getOrDefault(emptyList())

    /** What [reader] would be told by the others right now. Reads only the agents it is allowed to hear from. */
    suspend fun sharedWith(reader: AgentDomain): List<String> {
        val sharing = prefs.sharing()
        val from = ContextPolicy.sources(reader).filter { it in sharing }
        return ContextPolicy.shared(reader, from.associateWith { facts(it) }, sharing)
    }

    /** Null when the question isn't about the person, or none of the agents could help with it. */
    suspend fun answer(question: String, conversation: String = ""): Answer? {
        val team = AgentRouter.route(question).ifEmpty { return null }.map { d -> agents.first { it.domain == d } }
        val hide = settings.current().hideAmounts
        fun clean(s: String) = if (hide) Redactor.hideAmounts(s) else s
        val known = team.associate { it.domain to facts(it.domain) }
        val sharing = prefs.sharing()
        var asked = false
        val said = mutableListOf<Pair<AgentDomain, String>>()
        for (a in team) {
            val own = known.getValue(a.domain).ifEmpty { continue }
            val need = ContextPolicy.sources(a.domain).filter { it in sharing }
            val shared = ContextPolicy.shared(a.domain, need.associateWith { known[it] ?: facts(it) }, sharing)
            val out = onDevice.generate(a.prompt(question, own, shared, conversation), temperature = 0.2f, maxTokens = 130)?.trim() ?: continue
            asked = true
            if (out.isNotEmpty() && !out.contains("UNKNOWN")) said += a.domain to clean(out)
        }
        if (said.isNotEmpty()) {
            val text = if (said.size == 1) said[0].second else said.joinToString("\n") { (d, t) -> "${d.label}: $t" }
            return Answer(text, said.map { it.first }, usedModel = true)
        }
        // The model looked and had nothing: let the rest of Friday try. No model at all: the plain facts still help.
        if (asked) return null
        val lines = team.mapNotNull { a -> a.headline(known.getValue(a.domain))?.let { a.domain to clean(it) } }.ifEmpty { return null }
        return Answer("Here's what I have. " + lines.joinToString(" ") { (d, t) -> "${d.label}: $t." }, lines.map { it.first }, usedModel = false)
    }

    /** "How is everything?": a line from each agent, without a model. */
    suspend fun overview(): String {
        val hide = settings.current().hideAmounts
        return agents.mapNotNull { a -> a.headline(facts(a.domain))?.let { "${a.domain.label}: ${if (hide) Redactor.hideAmounts(it) else it}." } }
            .joinToString("\n").ifEmpty { "I don't have anything to report yet. Connect your health, home and bank messages in Settings." }
    }
}
