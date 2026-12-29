package app.openfriday.assistant

import app.openfriday.portfolio.data.priceKey
import app.openfriday.brief.MorningBriefBuilder
import app.openfriday.core.TimeRange
import app.openfriday.core.db.BudgetDao
import app.openfriday.core.db.CategoryDao
import app.openfriday.core.db.DeviceEntity
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.expenses.data.ExpenseRepository
import app.openfriday.health.SleepScore
import app.openfriday.health.data.HealthPrefs
import app.openfriday.health.data.HealthRepository
import app.openfriday.health.formatMinutes
import app.openfriday.home.Capabilities
import app.openfriday.home.DeviceKind
import app.openfriday.home.DeviceMatcher
import app.openfriday.home.StCommand
import app.openfriday.home.data.HomeRepository
import app.openfriday.parsing.Categorizer
import app.openfriday.parsing.Direction
import app.openfriday.parsing.Money
import app.openfriday.portfolio.data.PortfolioRepository
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Answers a request: fast rules first, Gemini Nano to understand wording the rules miss and to answer open
 * questions from a summary of local data. All tools run on the phone's database and devices.
 */
@Singleton
class AssistantEngine @Inject constructor(
    private val nano: GeminiNano,
    private val transactions: TransactionDao,
    private val budgets: BudgetDao,
    private val bills: RecurringBillDao,
    private val categories: CategoryDao,
    private val expenses: ExpenseRepository,
    private val portfolio: PortfolioRepository,
    private val health: HealthRepository,
    private val healthDao: HealthDao,
    private val healthPrefs: HealthPrefs,
    private val home: HomeRepository,
    private val settings: SettingsRepository,
    private val brief: MorningBriefBuilder,
    private val world: WorldRepository,
    private val voice: Voice,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val mcp: McpRepository,
    private val brain: CloudBrain,
    private val calendar: app.openfriday.life.CalendarRepository,
    private val tasks: app.openfriday.life.TaskReminders,
    private val vault: app.openfriday.life.DocumentVault,
    private val places: app.openfriday.life.Places,
    private val renewals: app.openfriday.life.Renewals,
    private val reports: app.openfriday.report.MonthlyReports,
    private val splits: app.openfriday.life.Splits,
    private val goalTracker: app.openfriday.portfolio.data.GoalTracker,
    private val portfolioDao: app.openfriday.core.db.PortfolioDao,
    private val lifeDao: app.openfriday.core.db.LifeDao,
    private val routines: app.openfriday.life.Routines,
    private val inbox: app.openfriday.life.SmartInbox,
    private val journal: app.openfriday.life.JournalStore,
    private val phone: PhoneActions,
    private val shopping: app.openfriday.life.ShoppingStore,
    private val prices: app.openfriday.shopping.PriceTracker,
    private val habits: app.openfriday.life.HabitStore,
    private val watchSync: dagger.Lazy<app.openfriday.wear.WatchSync>,
    private val memory: FridayMemory,
    private val smarts: Smarts,
    private val hub: NotificationHub,
    private val screen: ScreenAsk,
    private val models: ModelChoice,
    private val language: Language,
    private val onDevice: OnDevice,
    private val local: LocalModels,
    private val search: LocalSearch,
    private val agentLog: AgentLog,
    private val voiceId: VoiceId,
    private val agent: PhoneAgent,
    private val personal: app.openfriday.context.ContextEngine,
    private val chats: ChatHistory,
    private val routineMaker: app.openfriday.life.RoutineMaker,
    private val lifeRecall: app.openfriday.life.LifeRecall,
    private val friday: app.openfriday.agents.FridayCoordinator,
) {
    /** [confirm] is set when an action needs a yes first (unlocking a door). [route] opens a screen. */
    /** [launch] is an intent URI to open (Google Maps); [links] are headlines the person can tap. */
    data class Reply(
        val text: String,
        val confirm: PendingAction? = null,
        val route: String? = null,
        val usedModel: Boolean = false,
        val launch: String? = null,
        val links: List<Pair<String, String>> = emptyList(),
        /** A message reply waiting for the person's yes. */
        val draft: NotificationHub.Draft? = null,
        /** A permission the sheet should ask for, then send the question again. */
        val permission: String? = null,
        /** Close the Friday sheet so the phone-control agent can see the screen. */
        val closeSheet: Boolean = false,
        /** Answered by a cloud model (only then may the turn be sent to one again later). */
        val cloud: Boolean = false,
    )
    /** Waiting for the person's yes: a device command, or tools of connected servers that change something. */
    data class PendingAction(val deviceId: String, val command: StCommand?, val question: String, val tools: List<PendingTool> = emptyList(),
        /** A routine described in a sentence, shown to the person before it is saved. */
        val routine: app.openfriday.core.db.RoutineEntity? = null)
    data class PendingTool(val ref: McpRepository.ToolRef, val args: kotlinx.serialization.json.JsonObject)

    private val dayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    /** Set at the start of each run so amount formatting needn't suspend. */
    @Volatile private var hidden = false
    private fun rs(paise: Long) = if (hidden) "₹•••" else Money.formatInr(paise, showPaise = false)

    /** The conversation so far (person, assistant), so follow-ups like "and tomorrow?" work. */
    private val history = Conversation()
    private fun keep(q: String, a: String, cloud: Boolean = false) = history.keep(q, a, cloud)
    private var lastIntent: Intent? = null
    private var lastAt = 0L

    /** Starts a fresh conversation. */
    fun reset() { history.clear(); lastIntent = null }

    private fun followUpKeyword(i: Intent?): String? = when (i) {
        is Intent.Weather -> "weather"
        is Intent.News -> "news"
        is Intent.Spend -> "spent" + (i.category?.let { " on $it" } ?: "")
        is Intent.Sleep -> "sleep"
        is Intent.Steps -> "steps"
        is Intent.Heart -> "heart rate"
        else -> null
    }

    suspend fun handle(original: String, fromWatch: Boolean = false): Reply {
        // The language is picked up from what was said or typed: no setting.
        val lang = language.detect(original)
        // Tanglish/Hinglish in English letters: answer the same way, read by an Indian English voice.
        voice.spoken = if (lang == "en" && language.romanised(original)) INDIAN_ENGLISH else lang
        language.warmUp()
        if (lang == "en") return handleEnglish(original, fromWatch).also { remember(original, it) }
        // Tamil, Hindi or Malayalam: understand in English, answer in the same language.
        val input = language.toEnglish(original, lang)
        val r = handleEnglish(input, fromWatch)
        return r.copy(text = language.fromEnglish(r.text, lang)).also { remember(original, it) }
    }

    /** Memory across sessions: keeps the turn (encrypted, on the phone) unless it was a confirmation or draft. */
    private fun remember(q: String, r: Reply) {
        if (r.confirm != null || r.draft != null || r.permission != null) return
        runCatching { chats.add(q, r.text, r.cloud) }
    }

    /**
     * "What about the second option we discussed last week?": finds that earlier chat and answers from it.
     * Turns answered on the phone are only read by the on-device model; a cloud model only sees turns it answered.
     */
    private suspend fun recall(input: String): Reply? {
        if (!ChatRecall.refersBack(input) && !Regex("""^what did (?:we|i) (?:talk|chat|speak) about\b|^what did i ask (?:you\s+)?""", RegexOption.IGNORE_CASE).containsMatchIn(input.trim())) return null
        if (!chats.enabled) return null
        val found = chats.find(input)
        if (found.turns.isEmpty()) return null
        val zone = java.time.ZoneId.systemDefault()
        fun day(at: Long): String {
            val d = java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            val today = java.time.LocalDate.now(zone)
            return when (d) { today -> "today"; today.minusDays(1) -> "yesterday"; else -> "on " + d.format(dayFmt) }
        }
        val best = found.best
        if (best == null) {
            // "What did we talk about yesterday?": the topics, newest last.
            val first = found.turns.first()
            return Reply("${day(first.at).replaceFirstChar(Char::uppercase)} you asked me, newest first: " + found.turns.takeLast(6).reversed().joinToString("; ") { "\"${it.q.take(60)}\"" } + ".")
        }
        val me = voice.prefs.first().name
        val convo = found.turns.joinToString("\n") { "Person: ${it.q}\n$me: ${it.a.take(700)}" }
        // Every turn was a cloud answer: the cloud model may carry on from it.
        if (found.turns.all { it.cloud }) {
            val saved = history.all()
            history.set(found.turns.map { Conversation.Turn(it.q, it.a.take(700), cloud = true) })
            val r = cloud(input, force = true)
            history.set(saved)
            if (r != null) { keep(input, r.text, r.cloud); return r }
        }
        val answer = onDevice.generate(
            """
            You are $me, a private assistant. The person is asking about an earlier conversation, ${day(best.at)}:
            $convo
            Using only that conversation, answer in one to three short sentences. If they mention "the second option" or similar, count the options in your earlier reply.
            Question: $input
            Answer:
            """.trimIndent(),
            temperature = 0.2f, maxTokens = 180,
        )
        val text = answer?.trim()?.takeIf { it.isNotBlank() }
            ?: "${day(best.at).replaceFirstChar(Char::uppercase)} you asked \"${best.q.take(80)}\", and I said: ${best.a.take(400)}"
        keep(input, text)
        return Reply(text, usedModel = answer != null)
    }

    private suspend fun handleEnglish(input: String, fromWatch: Boolean): Reply {
        // Forget the thread after 10 quiet minutes.
        if (System.currentTimeMillis() - lastAt > 10 * 60_000) reset()
        lastAt = System.currentTimeMillis()
        val name = voice.prefs.first().name
        phoneControl(input)?.let { return it }
        wholeLife(input, name, fromWatch)?.let { return it }
        multiStep(input, name, fromWatch)?.let { return it }
        recall(input)?.let { return it }
        if (Regex("""^(?:please )?forget my voice\b""", RegexOption.IGNORE_CASE).containsMatchIn(input.trim())) {
            voiceId.forget()
            return Reply("Done. I've deleted your voiceprint, so the wake word answers anyone again.")
        }
        if (Regex("""^(?:please )?(?:learn|remember|record) my voice\b|^set ?up voice id\b""", RegexOption.IGNORE_CASE).containsMatchIn(input.trim())) {
            return Reply("Open Voice ID under How to start, then read three short sentences.", route = "settings?section=assistant")
        }
        if (Regex("""^(?:what did you (?:just )?do|what did you tap|show (?:me )?(?:what you did|your log|the agent log))\b""", RegexOption.IGNORE_CASE).containsMatchIn(input.trim())) {
            return Reply(agentLog.lastSummary() ?: "I haven't used any apps for you yet.", route = "agent_log")
        }
        AskPhrases.camera(input)?.let { (mode, say) ->
            val i = android.content.Intent(context, app.openfriday.ui.MainActivity::class.java)
                .putExtra(app.openfriday.ui.MainActivity.EXTRA_ROUTE, "vision?mode=$mode")
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP)
            return Reply(say, launch = i.toUri(android.content.Intent.URI_INTENT_SCHEME), closeSheet = true)
        }
        AskPhrases.search(input)?.let { q ->
            val hits = search.search(q)
            val rep = if (hits.isEmpty()) Reply("I didn't find anything about \"$q\" in your journal, documents or what you've told me." +
                if (!search.smart) " Download EmbeddingGemma in Settings → Connections to search by meaning." else "")
            else Reply(hits.joinToString("\n") { h -> "• ${h.title} (${h.source}): ${h.text.replace(Regex("\\s+"), " ").take(140)}" }, route = hits.first().route.ifBlank { null })
            keep(input, rep.text)
            return rep
        }
        // Looking back found nothing saved ([wholeLife]), so it's an ordinary question after all.
        var intent = RuleParser.parse(input, name).let { if (it is Intent.Recall) Intent.Open(input) else it }
        // Follow-ups: "what about tomorrow?", "and last month?", "in Mumbai?"
        if (intent is Intent.Open) {
            val t = input.lowercase().trim().removeSuffix("?")
            val looksFollowUp = Regex("""^(and|what about|how about|also|then)\b|^(?:in|for)\s|^(tomorrow|yesterday|today|this week|last month|this month|next week)$""").containsMatchIn(t)
            followUpKeyword(lastIntent)?.takeIf { looksFollowUp }?.let { kw ->
                val stripped = t.replace(Regex("""^(and|what about|how about|also|then)\s+"""), "")
                RuleParser.parse("$kw $stripped", name).takeIf { it !is Intent.Open }?.let { intent = it }
            }
        }
        var usedModel = false
        // Something the person asked Friday to remember.
        if (intent is Intent.Open && Regex("""^(?:what|where|when|which|who|how)\b|\?$""").containsMatchIn(input.lowercase().trim())) {
            memory.recall(input)?.let { f ->
                keep(input, f.text); lastIntent = intent
                return Reply("You told me: ${f.text}.")
            }
        }
        // The small FunctionGemma command model, when downloaded: quick offline phone actions the rules missed.
        if (intent is Intent.Open && local.has(LocalModels.COMMANDS)) commandModel(input)?.let { rep ->
            keep(input, rep.text); lastIntent = intent
            return rep.copy(usedModel = true)
        }
        if (intent is Intent.Open) {
            val devices = runCatching { home.allDevices().map { it.name } }.getOrDefault(emptyList())
            val scenes = runCatching { home.allScenes().map { it.name } }.getOrDefault(emptyList())
            onDevice.generate(RuleParser.llmPrompt(input, devices, scenes), temperature = 0f, maxTokens = 96)?.let {
                intent = RuleParser.fromLlm(it, input)
                usedModel = true
                // The model sometimes files a greeting or chat ("vanakkam da") as a scene or device: only keep that
                // when the name really matches one, otherwise just talk.
                val guess = intent
                if (guess is Intent.Scene && (DeviceMatcher.best(guess.name, scenes.map { n -> DeviceMatcher.Candidate(n, n, null) })?.second ?: 0.0) < 0.5 &&
                    lifeDao.routines().none { r -> r.name.equals(guess.name.trim(), true) }) intent = Intent.Open(input)
                if (guess is Intent.Device && (DeviceMatcher.best(guess.target, devices.map { n -> DeviceMatcher.Candidate(n, n, null) })?.second ?: 0.0) < 0.5) intent = Intent.Open(input)
            }
        }
        hidden = settings.current().hideAmounts
        val reply = runCatching { run(intent, fromWatch) }.getOrElse { Reply("Sorry, that didn't work: ${it.message ?: "unknown error"}") }
        lastIntent = intent
        keep(input, reply.text, reply.cloud)
        return if (usedModel) reply.copy(usedModel = true) else reply
    }

    /**
     * Requests that are one whole even when they hold several commands or a date: routines in a sentence, looking
     * back, and questions about the whole home, body or day. Checked before the request is split into steps.
     */
    private suspend fun wholeLife(input: String, name: String, fromWatch: Boolean): Reply? {
        val i = RuleParser.parse(input, name)
        if (i !is Intent.MakeRoutine && i !is Intent.Recall && i !is Intent.HomeCheck && i !is Intent.WorkoutReady && i !is Intent.Overview) return null
        // "What do you know about black holes?" isn't about the person: carry on when nothing is saved about it.
        val r = runCatching {
            if (i is Intent.Recall) lifeRecall.answer(i.query).text?.let { Reply(it, route = "recall?q=" + android.net.Uri.encode(input.trim())) } ?: return null
            else { hidden = settings.current().hideAmounts; run(i, fromWatch) }
        }.getOrElse { Reply("Sorry, that didn't work: ${it.message ?: "unknown error"}") }
        lastIntent = i
        keep(input, r.text)
        return r
    }

    /**
     * "Log 300 lunch, split it with Ravi and remind him Friday": runs each step in turn when every step is a
     * command Friday knows. "It" becomes the last amount and "him/her/them" the people in the last split.
     */
    private suspend fun multiStep(input: String, name: String, fromWatch: Boolean): Reply? {
        val parts = MultiStep.parts(input) ?: return null
        var amount: Long? = null
        var people = emptyList<String>()
        var share: Long? = null
        val intents = mutableListOf<Intent>()
        for (raw in parts) {
            val part = MultiStep.remindPerson(MultiStep.withAmount(raw, amount), people, share)
            val i = RuleParser.parse(part, name)
            if (i is Intent.Open || i is Intent.Help) return null
            when (i) {
                is Intent.AddExpense -> amount = i.amountPaise
                is Intent.Split -> { amount = i.amountPaise; people = i.people.map { p -> p.replaceFirstChar(Char::uppercase) }; share = i.amountPaise / (i.people.size + 1) }
                else -> {}
            }
            intents += i
        }
        hidden = settings.current().hideAmounts
        val replies = intents.map { runCatching { run(it, fromWatch) }.getOrElse { e -> Reply("That step didn't work: ${e.message}") } }
        val r = Reply(replies.joinToString(" ") { it.text }, route = replies.lastOrNull { it.route != null }?.route,
            confirm = replies.firstNotNullOfOrNull { it.confirm }, draft = replies.firstNotNullOfOrNull { it.draft })
        keep(input, r.text)
        lastIntent = intents.last()
        return r
    }

    /** Explains text shared to Friday ("text:…") or a shared picture ("file:…"). */
    suspend fun explainShared(shared: String): Reply = runCatching {
        val text = when {
            shared.startsWith("file:") -> screen.textOf(java.io.File(shared.removePrefix("file:")))
            else -> shared.removePrefix("text:")
        }
        Reply(screen.explain(text), usedModel = true)
    }.getOrElse { Reply("I couldn't read that: ${it.message}") }

    /** Sends the reply the person just approved on screen. */
    fun sendDraft(d: NotificationHub.Draft): Reply {
        hub.pending = null
        return if (hub.send(d)) Reply("Sent to ${d.note.title}.") else Reply("${d.note.app} didn't accept the reply. Open the chat to send it yourself.")
    }

    /** Runs a confirmed sensitive action. */
    suspend fun confirm(a: PendingAction): Reply = runCatching {
        if (a.tools.isNotEmpty()) {
            val out = a.tools.map { t ->
                val (text, failed) = runCatching { mcp.call(t.ref, t.args) }.getOrElse { (it.message ?: "it failed") to true }
                "${t.ref.tool.name}: " + (if (failed) "didn't work. " else "done. ") + text.trim().take(300)
            }
            return Reply(out.joinToString("\n"))
        }
        a.routine?.let { r ->
            routines.save(r)
            return Reply("Saved \"${r.name}\"." + (routineMaker.stillNeeds(r)?.let { " $it" } ?: ""), route = "routines")
        }
        a.command?.let { home.command(a.deviceId, it) }
        Reply("Done.")
    }.getOrElse { Reply("Couldn't do that: ${it.message}") }

    private fun range(p: Period): Pair<Long, Long> {
        val today = LocalDate.now(TimeRange.zone)
        return when (p) {
            Period.TODAY -> TimeRange.day(today).let { it.first to it.last }
            Period.YESTERDAY -> TimeRange.day(today.minusDays(1)).let { it.first to it.last }
            Period.WEEK -> today.minusDays((today.dayOfWeek.value - 1).toLong()).atStartOfDay(TimeRange.zone).toInstant().toEpochMilli() to System.currentTimeMillis()
            Period.MONTH -> TimeRange.month().first to System.currentTimeMillis()
            Period.LAST_MONTH -> TimeRange.month(YearMonth.now(TimeRange.zone).minusMonths(1)).let { it.first to it.last }
            Period.YEAR -> LocalDate.of(today.year, 1, 1).atStartOfDay(TimeRange.zone).toInstant().toEpochMilli() to System.currentTimeMillis()
        }
    }

    private suspend fun run(intent: Intent, fromWatch: Boolean): Reply = when (intent) {
        is Intent.Help -> Reply(
            "Try: \"how much did I spend on food this month\", \"add 200 auto\", \"budget left\", \"net worth\", " +
                "\"how did I sleep\", \"turn off the bedroom light\", \"set the AC to 24\", \"run Home\", \"will it rain tomorrow\", " +
                "\"local news\", \"navigate to the airport\", \"nearest petrol pump\", \"play lofi on Spotify\", \"open WhatsApp\", " +
                "\"what's on tomorrow\", \"remind me to pay rent on the 1st at 9\", \"any renewals coming up\", \"monthly report\", \"split 1200 with Ravi and Anu\", \"who owes me\", \"alert me when nifty drops 2%\", \"how are my goals\", \"where is my package\", \"when is my flight\", \"journal: today was good\", \"turn on Do Not Disturb\", \"call Mom\", \"10 minute timer\".",
        )
        is Intent.Brief -> Reply(brief.build(settings.current()).lines.joinToString("\n"), route = "today")
        is Intent.Spend -> spend(intent)
        is Intent.BudgetLeft -> {
            val (from, to) = range(Period.MONTH)
            val spent = transactions.spent(from, to)
            val b = budgets.overall()?.limitPaise
            if (b == null) Reply("You've spent ${rs(spent)} this month. No monthly budget is set.", route = "budgets")
            else {
                val left = b - spent
                val daysLeft = YearMonth.now(TimeRange.zone).lengthOfMonth() - LocalDate.now(TimeRange.zone).dayOfMonth + 1
                Reply(
                    if (left >= 0) "${rs(left)} left of ${rs(b)} this month, about ${rs(left / daysLeft)} a day for $daysLeft days."
                    else "You're ${rs(-left)} over this month's ${rs(b)} budget.",
                )
            }
        }
        is Intent.AddExpense -> addExpense(intent)
        is Intent.LastTransactions -> {
            val rows = transactions.observeRecent(intent.count).first()
            if (rows.isEmpty()) Reply("No transactions yet.")
            else Reply(rows.joinToString("\n") { r ->
                "${rs(r.amountPaise)} ${if (r.direction == "CREDIT") "from" else "to"} ${r.merchantName ?: r.categoryName ?: "unknown"}, " +
                    java.time.Instant.ofEpochMilli(r.occurredAt).atZone(TimeRange.zone).format(dayFmt)
            }, route = "money")
        }
        is Intent.BillsDue -> {
            val now = System.currentTimeMillis()
            val today = TimeRange.day(LocalDate.now(TimeRange.zone)).first
            fun line(b: app.openfriday.core.db.RecurringBillEntity) =
                b.name + (b.amountPaise?.let { " ${rs(it)}" } ?: "") + " on " + java.time.Instant.ofEpochMilli(b.nextDue).atZone(TimeRange.zone).format(dayFmt)
            val (late, soon) = bills.dueBetween(now - 60 * 86_400_000L, now + 14 * 86_400_000L).sortedBy { it.nextDue }.partition { it.nextDue < today }
            val parts = listOfNotNull(
                late.takeIf { it.isNotEmpty() }?.let { l -> "Overdue: " + l.joinToString("; ") { line(it) } + "." },
                soon.takeIf { it.isNotEmpty() }?.let { l -> "Due soon: " + l.joinToString("; ") { line(it) } + "." },
            )
            if (parts.isEmpty()) Reply("No bills due in the next two weeks.") else Reply(parts.joinToString(" "), route = "bills")
        }
        is Intent.WebSearch -> {
            if (!brain.canSearchWeb()) Reply("To search the web, add your free Gemini API key in Settings → Connections. Only your question is sent.", route = "connections")
            else runCatching { brain.webSearch(intent.query, voice.prefs.first().brainModel, history.shareable()) }
                .map { Reply(it.text, usedModel = true, links = it.sources, cloud = true) }
                .getOrElse { Reply("Web search failed: ${it.message ?: "unknown error"}") }
        }
        is Intent.Goals -> {
            val list = goalTracker.progress()
            if (list.isEmpty()) Reply("No goals yet. Add one in Invest → Goals and link holdings to it.", route = "goals")
            else { val hide = settings.current().hideAmounts; Reply(list.joinToString(" ") { app.openfriday.portfolio.data.GoalTracker.describe(it, hide) }, route = "goals") }
        }
        is Intent.ListPriceAlerts -> {
            val list = portfolioDao.allAlerts().filter { it.enabled }
            if (list.isEmpty()) Reply("No price alerts. Try \"alert me when nifty drops 2%\".", route = "alerts")
            else Reply(list.joinToString("; ") { alertText(it.label, it.kind, it.value) } + ".", route = "alerts")
        }
        is Intent.PriceAlert -> {
            val a = intent.asset.lowercase()
            val preset = when {
                Regex("bank ?nifty|nifty bank").containsMatchIn(a) -> "^NSEBANK" to "Bank Nifty"
                "nifty" in a -> "^NSEI" to "Nifty 50"
                "sensex" in a -> "^BSESN" to "Sensex"
                "gold" in a -> app.openfriday.finance.PriceFeeds.GOLD_SYMBOL to "Gold (₹/g)"
                Regex("bitcoin|btc").containsMatchIn(a) -> "BTC-INR" to "Bitcoin"
                else -> null
            }
            val target = preset ?: portfolioDao.allHoldings().filter { !it.closed }
                .firstOrNull { it.name.lowercase().contains(a) || it.symbol?.lowercase()?.startsWith(a) == true }
                ?.let { h -> h.priceKey()?.let { it to h.name } }
            val product = if (target == null && intent.kind == "BELOW") prices.find(intent.asset).firstOrNull() else null
            if (product != null) {
                prices.rename(product.id, product.name, Math.round(intent.value * 100))
                Reply("Okay, your target for ${product.name} is ${rs(Math.round(intent.value * 100))}. I'll tell you when a saved price gets there.", route = "price_item/${product.id}")
            } else if (target == null) Reply("I couldn't find ${intent.asset}. I can watch products in your Price tracker, Nifty, Sensex, Bank Nifty, gold, bitcoin or any of your holdings.", route = "alerts")
            else {
                portfolioDao.insertAlert(app.openfriday.core.db.PriceAlertEntity(symbol = target.first, label = target.second, kind = intent.kind, value = intent.value))
                Reply("Okay, I'll tell you when " + alertText(target.second, intent.kind, intent.value) + ". I check at each price refresh.", route = "alerts")
            }
        }
        is Intent.TrackPrice -> {
            val i = prices.add(intent.item, intent.targetPaise)
            Reply("I'm tracking ${i.name}" + (i.targetPaise?.let { " with a target of ${rs(it)}" } ?: "") +
                (if (i.shops.isEmpty()) ". Now add a shop: open the exact model in a shopping app and share it to \"Track price\", or paste its link on the page." else "."), route = "price_item/${i.id}")
        }
        is Intent.ItemPrice -> {
            val all = prices.items.value
            val found = intent.item?.let(prices::find) ?: all
            when {
                all.isEmpty() -> Reply("You aren't tracking any prices yet. Say \"track the price of\" and the exact model.", route = "prices")
                found.isEmpty() -> Reply("You aren't tracking ${intent.item}. Say \"track the price of ${intent.item}\" to start.", route = "prices")
                hidden -> Reply(found.take(3).joinToString(" ") { "${it.name}: ${prices.verdict(it).title}." }, route = if (found.size == 1) "price_item/${found[0].id}" else "prices")
                found.size == 1 -> Reply(prices.describe(found[0]), route = "price_item/${found[0].id}")
                else -> Reply(found.take(5).joinToString("\n") { i ->
                    val now = app.openfriday.finance.ItemPrices.stats(i.points(), java.time.LocalDate.now())?.now
                    "${i.name}: " + (now?.let { "${rs(it.paise)} at ${it.shop}. " } ?: "") + prices.verdict(i).title + "."
                }, route = "prices")
            }
        }
        is Intent.Split -> {
            val share = splits.splitEqually(intent.amountPaise, intent.people, intent.what, null)
            val names = intent.people.joinToString(" and ") { it.replaceFirstChar(Char::uppercase) }
            Reply("Done. $names owe${if (intent.people.size == 1) "s" else ""} you ${rs(share)}" +
                (if (intent.people.size > 1) " each" else "") + ". Open Split expenses to send a UPI request.", route = "splits")
        }
        is Intent.WhoOwes -> {
            val b = splits.balances()
            if (b.isEmpty()) Reply("You're all settled up.", route = "splits")
            else Reply(b.take(5).joinToString("; ") { if (it.paise > 0) "${it.person} owes you ${rs(it.paise)}" else "you owe ${it.person} ${rs(-it.paise)}" } + ".", route = "splits")
        }
        is Intent.MonthReport -> {
            val m = java.time.YearMonth.now(TimeRange.zone).let { if (intent.lastMonth) it.minusMonths(1) else it }
            val r = reports.build(m)
            Reply(app.openfriday.report.MonthlyReports.monthName(m) + ": " + app.openfriday.report.MonthlyReports.summary(r, settings.current().hideAmounts), route = "month_report")
        }
        is Intent.Renewals -> {
            val due = renewals.dueWithin(60)
            if (due.isEmpty()) Reply("Nothing expires in the next two months.", route = "renewals")
            else Reply("Coming up: " + due.joinToString("; ") { r ->
                val d = java.time.LocalDate.parse(r.dueDate)
                r.title + (if (d.isBefore(java.time.LocalDate.now())) " expired " else " on ") + app.openfriday.life.Renewals.describe(d)
            } + ".", route = "renewals")
        }
        is Intent.NetWorth -> {
            val s = portfolio.state()
            if (s.holdings.isEmpty() && s.liabilities.isEmpty()) Reply("No investments added yet. Import a CAS or add holdings on the Invest tab.", route = "invest")
            else {
                val day = s.dayChangePaise
                val top = s.byClass.entries.sortedByDescending { it.value }.take(3).joinToString(", ") { "${it.key.label} ${rs(it.value)}" }
                Reply("Net worth ${rs(s.netWorthPaise)}" + (if (day != 0L) ", ${if (day > 0) "up" else "down"} ${rs(abs(day))} today" else "") + ". Largest: $top.", route = "invest")
            }
        }
        is Intent.Holding -> {
            val s = portfolio.state()
            val q = intent.name.lowercase()
            val h = s.holdings.firstOrNull { it.holding.name.lowercase().contains(q) || q.contains(it.holding.name.lowercase().take(8)) }
            if (h == null) Reply("I couldn't find \"${intent.name}\" in your holdings.")
            else Reply("${h.holding.name}: ${rs(h.value.valuePaise)}, gain ${rs(h.value.gainPaise)}" +
                (h.value.dayChangePaise?.let { ", ${if (it >= 0) "up" else "down"} ${rs(abs(it))} today" } ?: "") + ".", route = "holding/${h.holding.id}")
        }
        is Intent.Sleep -> {
            val d = health.today()
            if (d?.sleepMin == null) Reply("No sleep data for last night yet. Samsung Health sends it when the watch syncs.", route = "health_detail/sleep")
            else Reply("You slept ${formatMinutes(d.sleepMin)}" + (d.sleepScore?.let { ", score $it (${SleepScore.label(it)})" } ?: "") +
                ((d.deepMin ?: 0) + (d.remMin ?: 0)).takeIf { it > 0 }?.let { ", with ${formatMinutes(d.deepMin ?: 0)} deep and ${formatMinutes(d.remMin ?: 0)} REM" }.orEmpty() +
                (health.readiness(d)?.let { ". Readiness ${it.score}: ${it.text}" } ?: "") + ".", route = "health_detail/sleep")
        }
        is Intent.Steps -> {
            val d = health.today()
            val goal = healthPrefs.goalsNow().steps
            Reply(d?.steps?.let { "%,d steps so far, %d%% of your %,d goal.".format(it, (it * 100 / goal).toInt(), goal) } ?: "No step data today yet.", route = "health_detail/steps")
        }
        is Intent.Heart -> {
            val d = health.today()
            val base = health.baselineRestingHr()
            Reply(listOfNotNull(
                d?.restingHr?.let { "Resting heart rate $it bpm" + (base?.let { b -> " (your usual is ${b.toInt()})" } ?: "") },
                d?.hrvMs?.let { "HRV %.0f ms".format(it) },
                d?.avgHr?.let { "average today $it bpm" },
            ).joinToString(", ").ifEmpty { "No heart data today yet." } + ".", route = "health_detail/heart")
        }
        is Intent.HealthSummary -> {
            val d = health.today()
            val r = health.readiness(d)
            Reply(listOfNotNull(
                d?.sleepMin?.let { "Slept ${formatMinutes(it)}" },
                d?.steps?.let { "%,d steps".format(it) },
                d?.restingHr?.let { "resting HR $it" },
                r?.let { "readiness ${it.score}, ${it.text}" },
            ).joinToString(", ").ifEmpty { "No health data yet. Connect Health Connect on the Health tab." } + ".", route = "health")
        }
        is Intent.Device -> device(intent, fromWatch)
        is Intent.Scene -> lifeDao.routines().firstOrNull { it.name.equals(intent.name.trim(), true) || it.name.lowercase().removeSuffix(" routine") == intent.name.lowercase().removeSuffix(" routine") }
            ?.let { r -> routines.runNow(r.id); Reply("Running your ${r.name} routine.", route = "routines") }
            ?: if (!home.hasToken()) Reply("SmartThings isn't connected. Add your token on the Home tab.", route = "home")
            else {
                val scenes = home.allScenes()
                val m = DeviceMatcher.best(intent.name, scenes.map { DeviceMatcher.Candidate(it.id, it.name, null) })
                if (m == null || m.second < 0.5) Reply("I couldn't find a scene called \"${intent.name}\". You have: ${scenes.joinToString { it.name }.ifEmpty { "none" }}.")
                else { home.runScene(m.first.id); Reply("Ran ${m.first.name}.") }
            }
        is Intent.Weather -> {
            val w = world.weather(intent.place)
            when {
                w != null -> Reply(OpenMeteo.answer(w.forecast, w.place ?: intent.place, intent.days) { d ->
                    LocalDate.parse(d).let { if (it == LocalDate.now()) "Today" else it.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ENGLISH) }
                })
                intent.place == null && !world.hasLocationPermission() && voice.prefs.first().homeCity == null ->
                    Reply("I need your location for the weather. Allow location, or set your city, in Settings > Assistant.", route = "settings")
                else -> Reply("I couldn't get the weather right now. Check the internet connection.")
            }
        }
        is Intent.News -> {
            val (label, items) = world.news(intent.scope, intent.topic)
            Reply(GoogleNews.answer(items, label), links = items.take(8).map { it.title to it.link })
        }
        is Intent.Directions -> Reply(
            "Opening directions to ${intent.destination} in Google Maps.",
            launch = "google.navigation:q=" + android.net.Uri.encode(intent.destination),
        )
        is Intent.Play -> play(intent)
        is Intent.OpenApp -> openApp(intent.name)
        is Intent.Nearby -> Reply(
            "Showing ${intent.what} near you in Google Maps.",
            launch = "geo:0,0?q=" + android.net.Uri.encode(intent.what),
        )
        is Intent.Agenda -> agenda(intent)
        is Intent.Remind -> remind(intent)
        is Intent.DocLookup -> {
            // Answered only from documents saved on this phone; never sent to a cloud model.
            val a = vault.answer(intent.question)
            when {
                vault.all().isEmpty() -> Reply("No documents saved yet. Add photos of your PAN, RC, licence or insurance in Documents and I can read them out.", route = "documents")
                a.value != null -> Reply("Your ${a.field?.label ?: "detail"}: ${a.value}" + (a.doc?.let { " (from \"${it.title}\")" } ?: "") + ".", route = "documents")
                a.doc != null && a.field == null -> Reply("Here's \"${a.doc!!.title}\": " + a.doc!!.text.lines().filter { it.isNotBlank() }.take(4).joinToString(" · "), route = "documents")
                else -> Reply("I couldn't find your ${a.field?.label ?: "that"} in your saved documents. A clearer photo may help.", route = "documents")
            }
        }
        is Intent.SavePlace -> {
            val p = places.saveCurrent(intent.name)
            if (p == null) Reply("I need location access to save places. Open Places to allow it.", route = "places")
            else Reply("Saved this spot as ${p.name}.", route = "places")
        }
        is Intent.PlaceRemind -> {
            val p = places.find(intent.place)
            when {
                p == null -> Reply("I don't know where \"${intent.place}\" is yet. Go there and say \"save this place as ${intent.place}\", or add it in Places.", route = "places")
                !places.hasBackground() -> {
                    places.addReminder(intent.what, p, intent.leaving)
                    Reply("Saved, but I need location \"Allow all the time\" to remind you at ${p.name}. Open Places to allow it.", route = "places")
                }
                else -> {
                    places.addReminder(intent.what, p, intent.leaving)
                    Reply("OK, I'll remind you to ${intent.what} when you ${if (intent.leaving) "leave" else "get to"} ${p.name}.", route = "places")
                }
            }
        }
        is Intent.ListReminders -> {
            val open = lifeDao.openReminders()
            if (open.isEmpty()) Reply("You have no reminders set.", route = "my_reminders")
            else Reply(open.take(8).joinToString("\n") { "${whenLabel(it.at)}: ${it.text}" }, route = "my_reminders")
        }
        is Intent.ShoppingAdd -> {
            val added = shopping.add(intent.items)
            Reply(if (added.isEmpty()) "That's already on your shopping list." else "Added ${added.joinToString(", ") { it.lowercase() }} to your shopping list.", route = "shopping")
        }
        is Intent.ShoppingShow -> {
            val open = shopping.items.value.filter { !it.done }
            Reply(if (open.isEmpty()) "Your shopping list is empty." else "On your list: ${open.joinToString(", ") { it.text.lowercase() }}.", route = "shopping")
        }
        is Intent.HabitDone -> {
            val h = habits.markDone(intent.name)
            if (h != null) runCatching { watchSync.get().push() }
            Reply(h?.let { "Nice. ${it.name} done" + (it.streak().takeIf { s -> s > 1 }?.let { s -> ", $s days in a row" } ?: "") + "." }
                ?: "I don't have a habit called ${intent.name}. Add it on the Habits page.", route = "habits")
        }
        is Intent.CheckIn -> {
            intent.mood?.let { healthDao.insertLog(app.openfriday.core.db.HealthLogEntity(type = "MOOD", value = it.toDouble())) }
            intent.energy?.let { healthDao.insertLog(app.openfriday.core.db.HealthLogEntity(type = "ENERGY", value = it.toDouble())) }
            Reply("Checked in: " + listOfNotNull(intent.mood?.let { "mood $it" }, intent.energy?.let { "energy $it" }).joinToString(", ") + ".", route = "mood")
        }
        is Intent.JournalAdd -> { journal.add(intent.text); Reply("Saved to your journal.", route = "journal") }
        is Intent.JournalSummary -> Reply(journal.thisWeek()?.let { app.openfriday.assistant.Journal.spoken(it) } ?: "No journal notes this week yet. Say \"journal\" and then how your day went.", route = "journal")
        is Intent.Parcels -> Reply(inbox.parcelAnswer(), route = "inbox?tab=parcels")
        is Intent.Trips -> Reply(inbox.tripAnswer(), route = "inbox?tab=trips")
        is Intent.Phone -> phone.run(intent).let { Reply(it.text, launch = it.launch) }
        is Intent.RememberFact -> { val f = memory.remember(intent.text); Reply("Got it. I'll remember: ${f.text}.") }
        is Intent.ForgetFact -> memory.forget(intent.text)?.let { Reply("Forgotten: ${it.text}.") } ?: Reply("I don't have anything saved about that.")
        is Intent.ListFacts -> memory.all().let { l ->
            Reply(if (l.isEmpty()) "Nothing yet. Say \"remember that\" and then what to keep." else "I remember: " + l.take(8).joinToString("; ") { it.text } + ".", route = "settings?section=assistant")
        }
        is Intent.Notifications -> Reply(if (app.openfriday.core.Edition.FULL) hub.summary(intent.importantOnly) else needsFull("Reading your notifications"))
        is Intent.ReplyTo -> replyTo(intent)
        is Intent.SendDraft -> hub.pending?.let { sendDraft(it) } ?: Reply("There's no reply waiting to send.")
        is Intent.CancelDraft -> { hub.pending = null; Reply("Okay, not sent.") }
        is Intent.ScreenWhat -> when {
            !screen.canReadScreenshots() -> Reply("To read your screen, take a screenshot and allow me to see your photos. Or share anything to Friday from the Share menu.", permission = ScreenAsk.PERMISSION)
            else -> screen.latestScreenshot()?.let { uri -> Reply(screen.explain(screen.textOf(uri)), usedModel = true) }
                ?: Reply("Take a screenshot first (power and volume down), then ask me again. You can also share anything to Friday from the Share menu.")
        }
        is Intent.Driving -> {
            hub.driving.value = intent.on
            Reply(if (intent.on && !app.openfriday.core.Edition.FULL) "Driving mode on. I'll keep answers short. " + needsFull("Reading new messages aloud")
                else if (intent.on) "Driving mode on. I'll read new messages aloud and keep answers short. Say \"reply to\" and a name to answer, and I'll check with you before sending."
                else "Driving mode off.")
        }
        is Intent.LifeReview -> smarts.weekReview().let { l -> Reply(l.take(5).joinToString(". ") { "${it.label}: ${it.value}" } + ".", route = "life_review") }
        is Intent.SwitchModel -> models.chooseByName(intent.name)?.let { Reply("Switched. ${it.label} will answer from now on.") }
            ?: Reply("I couldn't find that model. Add its key in Settings → Connections, or pick one from the model button at the top.", route = "connections")
        is Intent.WhichModel -> if (voice.prefs.first().brain == OnDevice.AUTO)
            Reply("I'm on Auto: built-in commands and easy questions run on the phone, and harder ones go to " +
                (brain.autoOrder().firstOrNull()?.label ?: "the phone, since no cloud model is free right now") + ", switching if one runs out.")
            else Reply("Built-in commands run on the phone. Everything else goes to ${models.current()}.")
        is Intent.Language -> Reply("Just talk to me in English, Tamil, Hindi or Malayalam. I answer in the language you use.")
        is Intent.Agent -> when {
            !agent.serviceOn() -> if (agent.enable()) {
                kotlinx.coroutines.delay(1500)
                if (agent.serviceOn()) { agent.start(intent.goal); Reply("Phone control switched on. On it: watch the bar at the top; tap Stop any time.", closeSheet = true) }
                else Reply("I switched phone control on; give it a second and ask again.")
            } else agentSetupReply()
            else -> { agent.start(intent.goal); Reply("On it. Watch the bar at the top; tap Stop any time.", closeSheet = true) }
        }
        is Intent.Across -> smarts.across(intent.kind).let { (t, r) -> Reply(t, route = r) }
        is Intent.Afford -> afford(intent)
        is Intent.MakeRoutine -> if (fromWatch) Reply("Tell me that on the phone, so you can check the routine before it's saved.")
            else routineMaker.make(intent.draft).let { m -> Reply(m.text, confirm = m.entity?.let { PendingAction("", null, m.text, routine = it) }, route = "routines".takeIf { m.entity == null }) }
        is Intent.ListRoutines -> {
            val list = lifeDao.routines()
            Reply(if (list.isEmpty()) "You have no routines yet. Describe one, like \"when I leave home, turn off the AC and remind me to carry my laptop\"."
                else "You have " + list.joinToString("; ") { r -> r.name + (if (r.enabled) "" else " (off)") + ": " + routines.actions(r).joinToString(", ") { it.label } } + ".", route = "routines")
        }
        is Intent.Recall -> lifeRecall.answer(intent.query).text?.let { Reply(it, route = "recall") } ?: Reply("I couldn't find anything about that.", route = "recall")
        is Intent.HomeCheck -> homeCheck()
        is Intent.WorkoutReady -> workoutReady()
        is Intent.Overview -> Reply(friday.overview(), route = "agents")
        is Intent.Open -> open(intent.text)
    }

    /** "Is everything off at home?", read from the devices now. */
    private suspend fun homeCheck(): Reply {
        val asked = System.currentTimeMillis()
        val h = personal.home(fresh = true)
        if (!h.connected) return Reply("SmartThings isn't connected. Add your token on the Home tab.", route = "home")
        if (h.devices.isEmpty()) return Reply("I don't see any devices yet. Refresh the Home tab.", route = "home")
        val old = (h.asOf ?: 0L) < asked
        return Reply(listOfNotNull(
            if (old) "I couldn't reach SmartThings, so this may be out of date." else null,
            if (h.on.isEmpty()) "Nothing is switched on." else "Still on: ${h.on.joinToString()}.",
            if (h.openOrUnlocked.isEmpty()) null else "Open or unlocked: ${h.openOrUnlocked.joinToString()}.",
            if (h.offline.isEmpty()) null else "Offline, so I can't tell: ${h.offline.joinToString()}.",
        ).joinToString(" "), route = "home")
    }

    /** "Should I work out today?" from sleep, heart rate and recent training, plus how full the day is. */
    private suspend fun workoutReady(): Reply {
        val h = personal.health()
        val a = app.openfriday.health.WorkoutAdvice.decide(h.sleepMin, h.sleepGoalMin, h.restingHr, h.baselineHr, h.workoutsInARow, h.daysSinceWorkout)
        val why = a.reasons.joinToString(", ").replace(Regex(", ([^,]+)$"), " and $1")
        val text = when (a.level) {
            app.openfriday.health.WorkoutAdvice.Level.GO -> "Yes, go for it: $why."
            app.openfriday.health.WorkoutAdvice.Level.EASY -> "Keep it light today: $why. A walk or an easy session is a good choice."
            app.openfriday.health.WorkoutAdvice.Level.REST -> "I'd rest today: $why."
            app.openfriday.health.WorkoutAdvice.Level.UNKNOWN -> "I can't tell yet, because there's no sleep, heart or workout data. Connect Health Connect on the Health tab."
        }
        val also = if (a.level == app.openfriday.health.WorkoutAdvice.Level.UNKNOWN) emptyList() else friday.sharedWith(AgentDomain.HEALTH)
        return Reply(text + (if (also.isEmpty()) "" else " Also, ${also.joinToString(" and ")}."), route = "health")
    }

    /** "Can I afford a laptop this month?": balances, what's still due, usual spending, goals and a cushion, together. */
    private suspend fun afford(i: Intent.Afford): Reply {
        val m = personal.money()
        val v = app.openfriday.finance.Affordability.check(i.amountPaise, m.picture)
        val what = i.item?.let { "the $it" } ?: "it"
        val price = i.amountPaise ?: 0L
        val p = m.picture
        val parts = buildList {
            if (p.dueRestOfMonthPaise > 0) add("${rs(p.dueRestOfMonthPaise)} still due for bills, SIPs and EMIs")
            if (v.usualRestPaise > 0) add("about ${rs(v.usualRestPaise)} of usual spending to month end")
            if (p.goalsMonthlyPaise > 0) add("${rs(p.goalsMonthlyPaise)} for your goals")
            add("a ${rs(v.cushionPaise)} cushion")
        }
        val keeps = "That keeps " + parts.joinToString(", ").replace(Regex(", ([^,]+)$"), " and $1") + "."
        // The monthly budget is a separate limit from what the bank balance allows: say which is which.
        val budgetNote = p.budgetPaise?.let { b ->
            val left = b - p.spentThisMonthPaise
            if (left >= 0) " Your monthly budget has ${rs(left)} left." else " You're already ${rs(-left)} over your monthly budget."
        }.orEmpty()
        val overBudget = v.budgetAfterPaise?.takeIf { it < 0 }
        val What = what.replaceFirstChar(Char::uppercase)
        val text = when {
            v.level == app.openfriday.finance.Affordability.Level.UNKNOWN ->
                "I can't tell yet, because I don't know your bank balance. It's read from your bank's balance messages; you can also set it under Money → Accounts."
            i.amountPaise == null && i.item != null ->
                "How much is $what? Going by your bank balance, about ${rs(v.safePaise)} is safe to spend on extras this month.$budgetNote"
            i.amountPaise == null ->
                "Going by your bank balance, about ${rs(v.safePaise)} is safe to spend on extras for the rest of this month. $keeps$budgetNote"
            v.level == app.openfriday.finance.Affordability.Level.YES ->
                "Yes. $What at ${rs(price)} fits: about ${rs(v.safePaise)} is safe to spend this month, so you'd still have ${rs(v.safePaise - price)} spare.$budgetNote"
            v.level == app.openfriday.finance.Affordability.Level.TIGHT && overBudget != null && price <= v.safePaise ->
                "It's tight. Your balance can cover $what at ${rs(price)}, but it would take you ${rs(-overBudget)} over this month's budget."
            v.level == app.openfriday.finance.Affordability.Level.TIGHT ->
                "It's tight. $What at ${rs(price)} would eat into your safety cushion: about ${rs(v.safePaise)} is safe to spend this month after bills, SIPs, EMIs and usual spending." +
                    (overBudget?.let { " It would also take you ${rs(-it)} over budget." } ?: "")
            else ->
                "Not comfortably this month. $What at ${rs(price)} is ${rs(price - v.safePaise)} more than the ${rs(v.safePaise)} that's safe to spend after bills, SIPs, EMIs and usual spending." +
                    (overBudget?.let { " It would also take you ${rs(-it)} over budget." } ?: "")
        }
        return Reply(text, route = if (v.level == app.openfriday.finance.Affordability.Level.UNKNOWN) "accounts" else "due_month")
    }

    /** Drafts a reply to the latest message from someone. Nothing is sent until the person says yes. */
    private suspend fun replyTo(i: Intent.ReplyTo): Reply {
        if (!app.openfriday.core.Edition.FULL) return Reply(needsFull("Replying to messages"))
        val note = hub.replyTarget(i.who)
            ?: return Reply("I don't see a recent message from ${i.who.replaceFirstChar(Char::uppercase)} that I can reply to. Notification access must be on, and the message still in your notifications.")
        val text = i.message?.replaceFirstChar(Char::uppercase) ?: onDevice.generate(
            "Write a short, friendly reply (one sentence, no quotes) to this message from ${note.title}: \"${note.text.take(400)}\"", temperature = 0.4f, maxTokens = 60,
        )?.trim()?.trim('"') ?: return Reply("What should I say to ${note.title}? Say \"reply to ${i.who} saying\" and the message.")
        val d = NotificationHub.Draft(note, text)
        hub.pending = d
        return Reply("Reply to ${note.title} on ${note.app}: \"$text\". Send it?", draft = d)
    }

    private fun whenLabel(ms: Long): String {
        val dt = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        val today = java.time.LocalDate.now()
        val day = when (dt.toLocalDate()) {
            today -> "today"
            today.plusDays(1) -> "tomorrow"
            else -> dt.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.ENGLISH))
        }
        return "$day at ${app.openfriday.life.CalendarRepository.time(ms)}"
    }

    private suspend fun remind(i: Intent.Remind): Reply {
        val zone = java.time.ZoneId.systemDefault()
        val at = (i.at ?: java.time.LocalDateTime.now().plusHours(1).withSecond(0).withNano(0)).atZone(zone).toInstant().toEpochMilli()
        val r = tasks.add(i.what, at)
        val note = if (i.at == null) " You didn't say when, so I picked an hour from now. Say \"remind me … at 6 pm\" to choose." else ""
        return Reply("OK, I'll remind you to ${i.what} ${whenLabel(r.at)}.$note", route = "my_reminders")
    }

    private suspend fun agenda(i: Intent.Agenda): Reply {
        if (!calendar.hasPermission()) return Reply("I need access to your calendar. Allow it in Settings → Sources → Calendar.", route = "settings")
        val now = System.currentTimeMillis()
        if (i.next) {
            val e = calendar.events(now, now + 14 * 86_400_000L).firstOrNull { !it.allDay && it.begin >= now }
                ?: return Reply("Nothing coming up in the next two weeks.")
            return Reply("Next: ${e.title}, ${whenLabel(e.begin)}" + (e.location?.let { " at $it" } ?: "") + ".")
        }
        val date = java.time.LocalDate.now().plusDays(i.dayOffset.toLong())
        val day = when (i.dayOffset) { 0 -> "today"; 1 -> "tomorrow"; else -> date.format(java.time.format.DateTimeFormatter.ofPattern("EEEE", java.util.Locale.ENGLISH)) }
        val events = calendar.eventsOn(date).filter { i.dayOffset != 0 || it.allDay || it.end > now }
        val rem = lifeDao.openReminders().filter {
            java.time.Instant.ofEpochMilli(it.at).atZone(java.time.ZoneId.systemDefault()).toLocalDate() == date
        }
        if (events.isEmpty() && rem.isEmpty()) return Reply("Your calendar is free $day.")
        val lines = events.map { app.openfriday.life.CalendarRepository.describe(it) } +
            rem.map { "${app.openfriday.life.CalendarRepository.time(it.at)} reminder: ${it.text}" }
        return Reply("${lines.size} on $day:\n" + lines.joinToString("\n"))
    }

    private fun installed(pkg: String) = runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    /** Spotify and YouTube Music start playing from a search; YouTube opens its search results. */
    private fun play(i: Intent.Play): Reply {
        val q = i.query
        val app = i.app ?: when {
            installed(YT_MUSIC) -> "youtube music"
            installed(SPOTIFY) -> "spotify"
            else -> "youtube"
        }
        fun playFromSearch(pkg: String) = android.content.Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .setPackage(pkg).putExtra(android.app.SearchManager.QUERY, q).putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .toUri(android.content.Intent.URI_INTENT_SCHEME)
        return when (app) {
            "spotify" -> if (installed(SPOTIFY)) Reply("Playing $q on Spotify.", launch = playFromSearch(SPOTIFY))
                else Reply("Spotify isn't installed. Opening it on the web.", launch = "https://open.spotify.com/search/" + android.net.Uri.encode(q))
            "youtube music" -> if (installed(YT_MUSIC)) Reply("Playing $q on YouTube Music.", launch = playFromSearch(YT_MUSIC))
                else Reply("Searching YouTube for $q.", launch = youtubeSearch(q))
            else -> Reply("Here's $q on YouTube. Tap a video to play it.", launch = youtubeSearch(q))
        }
    }

    private fun youtubeSearch(q: String): String =
        if (installed(YOUTUBE)) android.content.Intent(android.content.Intent.ACTION_SEARCH).setPackage(YOUTUBE).putExtra("query", q)
            .toUri(android.content.Intent.URI_INTENT_SCHEME)
        else "https://www.youtube.com/results?search_query=" + android.net.Uri.encode(q)

    /** Finds a launchable app whose name best matches what was said. */
    private fun openApp(name: String): Reply {
        val pm = context.packageManager
        val main = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(main, 0).map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        val want = name.lowercase().replace(Regex("[^a-z0-9 ]"), "").trim()
        fun norm(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), "").trim()
        val hit = apps.firstOrNull { norm(it.first) == want }
            ?: apps.firstOrNull { norm(it.first).replace(" ", "") == want.replace(" ", "") }
            ?: apps.filter { norm(it.first).startsWith(want) }.minByOrNull { it.first.length }
            ?: apps.filter { want.length >= 3 && norm(it.first).contains(want) }.minByOrNull { it.first.length }
        val launch = hit?.let { pm.getLaunchIntentForPackage(it.second) }
            ?: return Reply("I couldn't find an app called \"$name\" on this phone.")
        return Reply("Opening ${hit.first}.", launch = launch.toUri(android.content.Intent.URI_INTENT_SCHEME))
    }

    private suspend fun spend(i: Intent.Spend): Reply {
        val (from, to) = range(i.period)
        val wanted = i.category
        if (wanted != null) {
            val cats = categories.all()
            val c = cats.firstOrNull { it.name.equals(wanted, true) }
                ?: cats.firstOrNull { it.name.lowercase().contains(wanted.lowercase()) || wanted.lowercase().contains(it.name.lowercase()) }
            if (c != null) {
                val spent = transactions.spentInCategory(c.id, from, to)
                return Reply("You spent ${rs(spent)} on ${c.name} ${i.period.label}.", route = "money")
            }
        }
        val total = transactions.spent(from, to)
        val top = transactions.byCategory(from, to).filter { it.totalPaise > 0 }.take(3)
        return Reply(
            "You spent ${rs(total)} ${i.period.label}" + (if (top.isNotEmpty()) ". Most on " + top.joinToString(", ") { "${it.name ?: "Other"} ${rs(it.totalPaise)}" } else "") + ".",
            route = "money",
        )
    }

    private suspend fun addExpense(i: Intent.AddExpense): Reply {
        val what = i.what
        val cats = categories.all()
        val direct = what?.let { w -> cats.firstOrNull { it.isSpending && (it.name.equals(w, true) || w.lowercase().contains(it.name.lowercase())) } }
        val decided = direct ?: what?.let { w ->
            val name = Categorizer(expenses.learnedRules()).categorize(w, null, Direction.DEBIT, false).categoryName
            cats.firstOrNull { it.name == name && name != "Other" }
        } ?: what?.let { w -> keywordCategory(w)?.let { n -> cats.firstOrNull { it.name.equals(n, true) } } }
        expenses.addManual(i.amountPaise, "DEBIT", what?.takeIf { decided == null || decided.name.lowercase() != it.lowercase() }, decided?.id,
            System.currentTimeMillis(), what ?: "Added by voice", null, null)
        return Reply("Added ${rs(i.amountPaise)}" + (decided?.let { " under ${it.name}" } ?: "") + (what?.let { " for $it" } ?: "") + ".", route = "money")
    }

    /** Everyday words the bank-SMS categoriser doesn't know. */
    private fun keywordCategory(w: String): String? {
        val t = w.lowercase()
        return when {
            Regex("petrol|diesel|fuel|cng").containsMatchIn(t) -> "Fuel"
            Regex("auto|cab|uber|ola|rapido|metro|bus|train|taxi|parking|toll").containsMatchIn(t) -> "Transport"
            Regex("lunch|dinner|breakfast|coffee|tea|chai|snack|food|meal").containsMatchIn(t) -> "Food"
            Regex("grocer|vegetable|fruit|milk|kirana").containsMatchIn(t) -> "Groceries"
            Regex("medicine|doctor|pharmacy|hospital|clinic").containsMatchIn(t) -> "Health"
            Regex("movie|netflix|game|concert").containsMatchIn(t) -> "Entertainment"
            else -> null
        }
    }

    private suspend fun device(i: Intent.Device, fromWatch: Boolean): Reply {
        if (!home.hasToken()) return Reply("SmartThings isn't connected. Add your token on the Home tab.", route = "home")
        val all = home.allDevices()
        val cands = all.map { DeviceMatcher.Candidate(it.id, it.name, it.room) to home.kind(it) }
        val targets: List<DeviceEntity> = if (i.all || i.target.endsWith("s") && DeviceMatcher.group(i.target, cands).size > 1) {
            DeviceMatcher.group(i.target, cands).mapNotNull { c -> all.firstOrNull { it.id == c.id } }
        } else {
            val m = DeviceMatcher.best(i.target, cands.map { it.first })
            listOfNotNull(m?.takeIf { it.second >= 0.34 }?.first?.let { c -> all.firstOrNull { it.id == c.id } })
        }
        if (targets.isEmpty()) return Reply("I couldn't find \"${i.target}\". Your devices: ${all.joinToString { it.name }.take(200)}.")

        if (i.action == DeviceAction.STATUS) {
            home.refreshStatus(targets.map { it.id })
            val fresh = home.allDevices().filter { d -> targets.any { it.id == d.id } }
            return Reply(fresh.joinToString("; ") { "${it.name}: ${Capabilities.summary(home.kind(it), home.status(it))}" } + ".")
        }
        val cmd: StCommand = when (i.action) {
            DeviceAction.ON -> Capabilities.on()
            DeviceAction.OFF -> Capabilities.off()
            DeviceAction.TOGGLE -> if (Capabilities.isOn(home.status(targets[0])) == true) Capabilities.off() else Capabilities.on()
            DeviceAction.LEVEL -> Capabilities.level((i.value ?: 50.0).toInt())
            DeviceAction.TEMPERATURE -> Capabilities.coolingSetpoint((i.value ?: 24.0).coerceIn(16.0, 30.0))
            DeviceAction.LOCK -> Capabilities.lock()
            DeviceAction.UNLOCK -> Capabilities.unlock()
            DeviceAction.OPEN -> Capabilities.shade(true)
            DeviceAction.CLOSE -> Capabilities.shade(false)
            DeviceAction.STATUS -> error("handled")
        }
        if (Capabilities.isSensitive(cmd)) {
            if (fromWatch) return Reply("For safety, unlock ${targets[0].name} from the phone.")
            return Reply("Unlock ${targets[0].name}?", confirm = PendingAction(targets[0].id, cmd, "Unlock ${targets[0].name}?"))
        }
        val ok = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var why: String? = null
        for (d in targets) {
            if (cmd.capability !in home.capabilities(d)) { failed += d.name; why = why ?: "it can't do that"; continue }
            runCatching { home.command(d.id, cmd) }.onSuccess { ok += d.name }.onFailure { e ->
                android.util.Log.w("Friday", "Device command failed: ${e.javaClass.simpleName} ${(e as? app.openfriday.home.data.SmartThingsException)?.code ?: ""}")
                // SmartThings sometimes rejects a repeat command; if the device is already as asked, that's a success.
                val want = when (i.action) { DeviceAction.ON -> true; DeviceAction.OFF -> false; else -> null }
                if (want != null) {
                    val now = runCatching { home.refreshStatus(listOf(d.id)); home.allDevices().firstOrNull { it.id == d.id }?.let { Capabilities.isOn(home.status(it)) } }.getOrNull()
                    if (now == want) { ok += d.name; return@onFailure }
                }
                failed += d.name
                why = why ?: when {
                    e is app.openfriday.home.data.SmartThingsAuthException -> "the SmartThings token has expired. Paste a new one on the Home tab"
                    e is app.openfriday.home.data.SmartThingsException && e.code == 429 -> "SmartThings is limiting requests. Try again in a minute"
                    e is app.openfriday.home.data.SmartThingsException && e.code in listOf(409, 422, 424) -> "the device seems offline"
                    e is java.io.IOException -> "SmartThings couldn't be reached"
                    e is app.openfriday.home.data.SmartThingsException -> "SmartThings said no (error ${e.code})"
                    else -> e.message?.take(80) ?: "something went wrong (${e.javaClass.simpleName})"
                }
            }
        }
        val verb = when (i.action) {
            DeviceAction.ON -> "on"; DeviceAction.OFF -> "off"
            DeviceAction.LEVEL -> "set to ${(i.value ?: 50.0).toInt()}%"
            DeviceAction.TEMPERATURE -> "set to ${(i.value ?: 24.0).toInt()}°"
            DeviceAction.LOCK -> "locked"; DeviceAction.OPEN -> "opening"; DeviceAction.CLOSE -> "closing"
            else -> "done"
        }
        return Reply(buildString {
            if (ok.isNotEmpty()) append(ok.joinToString(", ") + " " + verb + ".")
            if (failed.isNotEmpty()) append((if (ok.isNotEmpty()) " " else "") + "Couldn't do that for " + failed.joinToString(", ") + (why?.let { ": $it" } ?: "") + ".")
        })
    }

    /** Open questions: the model answers from a short summary of local data, or the rules explain what they can do. */
    /**
     * The cloud AI (if the person set one up) with every connected MCP server's tools. Only the question and the
     * recent conversation are sent: no money, health or home data. Null when it's off or fails.
     */
    private suspend fun cloud(text: String, force: Boolean = false): Reply? {
        val p = voice.prefs.first()
        val auto = p.brain == OnDevice.AUTO
        // Auto: easy requests stay on the phone when Gemini Nano is ready; hard ones go to the first cloud model free right now.
        if (auto && !force && onDevice.nanoReady() && TaskRouter.level(text) == TaskRouter.Level.EASY) return null
        val provider = (if (auto) brain.autoOrder().firstOrNull() else CloudBrain.Provider.of(p.brain)?.takeIf { brain.hasKey(it) }) ?: return null
        val model = if (auto) null else p.brainModel
        android.util.Log.i("AssistantEngine", "answering with ${provider.id}${if (auto) " (auto, ${TaskRouter.level(text)})" else ""}")
        val me = p.name
        val owner = settings.current().userName.ifBlank { "the owner" }
        val tools = runCatching { mcp.allTools() }.getOrDefault(emptyList())
        val system = "You are $me, a voice assistant on $owner's Android phone in India. Reply in one to three short sentences " +
            "that read well aloud, without markdown. Use the tools when they help, and search the web for anything current; if a tool fails, say what went wrong in plain words. " +
            "Today is ${java.time.LocalDate.now()}."
        // Tools that change something don't run here: they wait for the person's yes ([confirm]).
        val waiting = mutableListOf<PendingTool>()
        cloudError = null
        return runCatching {
            waiting.clear()
            val (r, _) = brain.runWithFallback(provider, model, system, history.shareable(), text, tools) { ref, args ->
                if (ref.tool.needsOk) {
                    PendingTool(ref, args).let { if (it !in waiting) waiting += it }
                    "Not done yet: the person has to approve this on screen first. Don't call it again; say in one sentence what you'd like to do."
                } else FridayStatus.busy {
                    runCatching { mcp.call(ref, args).let { (out, err) -> if (err) "Error: $out" else out } }
                        .getOrElse { "Error: ${it.message ?: "the tool failed"}" }
                }
            }
            if (waiting.isEmpty()) Reply(r.text.ifBlank { "Done." }, usedModel = true, links = r.sources, cloud = true)
            else {
                val what = waiting.joinToString("\n") { t -> "• ${t.ref.tool.name} (${t.ref.server.name})" + describeArgs(t.args) }
                Reply(r.text.trim() + "\n\nNeeds your OK:\n" + what, usedModel = true, links = r.sources, cloud = true,
                    confirm = PendingAction("", null, "Run this?", waiting.toList()))
            }
        }.getOrElse {
            if (it is kotlinx.coroutines.CancellationException) throw it
            cloudError = "${provider.label} couldn't answer: ${it.message ?: "unknown error"}"
            null
        }
    }

    /** Why the last [cloud] call failed, told to the person only when nothing on the phone can answer either. */
    @Volatile private var cloudError: String? = null

    private fun describeArgs(args: kotlinx.serialization.json.JsonObject): String =
        if (args.isEmpty()) "" else ": " + args.entries.take(6).joinToString(", ") { (k, v) ->
            "$k ${((v as? kotlinx.serialization.json.JsonPrimitive)?.content ?: v.toString()).take(80)}"
        }

    /** FunctionGemma "Mobile Actions": the functions it was tuned on, turned into Friday's own actions. Anything that sends or saves opens a screen for the person to finish. */
    private suspend fun commandModel(input: String): Reply? {
        val tools = listOf(
            LocalModels.ToolSpec("turn_on_flashlight", "Turns the flashlight on."),
            LocalModels.ToolSpec("turn_off_flashlight", "Turns the flashlight off."),
            LocalModels.ToolSpec("open_wifi_settings", "Opens the Wi-Fi settings."),
            LocalModels.ToolSpec("show_map", "Shows a location on the map.", mapOf("query" to "The place to show"), listOf("query")),
            LocalModels.ToolSpec("create_contact", "Creates a contact.", mapOf("first_name" to "First name", "last_name" to "Last name", "phone_number" to "Phone number", "email" to "Email address"), listOf("first_name")),
            LocalModels.ToolSpec("send_email", "Writes an email.", mapOf("to" to "Recipient email address", "subject" to "Subject", "body" to "Body"), listOf("to")),
            LocalModels.ToolSpec("create_calendar_event", "Creates a calendar event.", mapOf("title" to "Event title", "datetime" to "Date and time, YYYY-MM-DDTHH:MM:SS"), listOf("title")),
        )
        val (name, args) = local.callTool(input, tools) ?: return null
        fun a(k: String) = args[k]?.toString()?.trim().orEmpty()
        fun uri(i: android.content.Intent) = i.toUri(android.content.Intent.URI_INTENT_SCHEME)
        return when (name) {
            "turn_on_flashlight" -> run(Intent.Phone(PhoneKind.TORCH_ON), false)
            "turn_off_flashlight" -> run(Intent.Phone(PhoneKind.TORCH_OFF), false)
            "open_wifi_settings" -> run(Intent.Phone(PhoneKind.WIFI), false)
            "show_map" -> a("query").takeIf { it.isNotBlank() }?.let { q ->
                Reply("Showing $q on the map.", launch = uri(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(q)))))
            }
            "create_contact" -> Reply("Here's a new contact for ${listOf(a("first_name"), a("last_name")).filter { it.isNotBlank() }.joinToString(" ")}. Check it and tap Save.",
                launch = uri(android.content.Intent(android.content.Intent.ACTION_INSERT, android.provider.ContactsContract.Contacts.CONTENT_URI).apply {
                    putExtra(android.provider.ContactsContract.Intents.Insert.NAME, listOf(a("first_name"), a("last_name")).filter { it.isNotBlank() }.joinToString(" "))
                    if (a("phone_number").isNotBlank()) putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, a("phone_number"))
                    if (a("email").isNotBlank()) putExtra(android.provider.ContactsContract.Intents.Insert.EMAIL, a("email"))
                }))
            "send_email" -> Reply("Here's the email, ready for you to check and send.",
                launch = uri(android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:" + a("to"))).apply {
                    putExtra(android.content.Intent.EXTRA_SUBJECT, a("subject")); putExtra(android.content.Intent.EXTRA_TEXT, a("body"))
                }))
            "create_calendar_event" -> {
                val start = runCatching { java.time.LocalDateTime.parse(a("datetime").take(19)).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull()
                Reply("Here's the event. Check it and tap Save.", launch = uri(android.content.Intent(android.content.Intent.ACTION_INSERT, android.provider.CalendarContract.Events.CONTENT_URI).apply {
                    putExtra(android.provider.CalendarContract.Events.TITLE, a("title"))
                    start?.let { putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, it); putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, it + 3_600_000) }
                }))
            }
            else -> null
        }
    }

    private suspend fun open(text: String): Reply {
        // Questions about the person go to Friday's agents, which stay on the phone. If they can't help, only the
        // question itself goes on to a cloud model, as for anything else.
        if (asksAboutMe(text)) friday.answer(text, history.all().takeLast(3).joinToString("\n") { "Person: ${it.question}\nFriday: ${it.answer.take(200)}" })?.let {
            return Reply(it.text, usedModel = it.usedModel, route = "agents".takeIf { _ -> it.by.size > 1 })
        }
        cloud(text)?.let { return it }
        // A general question and a Gemini key: answer it from a Google search (only the question is sent).
        val q = text.lowercase()
        val general = Regex("^(?:who|what|when|where|which|how|why|is|are|was|were|did|does|do|will|can|latest|current|today'?s)\\b").containsMatchIn(q) &&
            !Regex("\\b(?:my|mine|me|i|i'm|spent|spend|budget|portfolio|net worth|sleep|steps|heart|bill|salary)\\b").containsMatchIn(q)
        val auto = voice.prefs.first().brain == OnDevice.AUTO
        if (general && brain.canSearchWeb() && (!auto || TaskRouter.needsWeb(text) || !onDevice.nanoReady())) {
            runCatching { brain.webSearch(text, voice.prefs.first().brainModel, history.shareable()) }.getOrNull()?.let {
                return Reply(it.text, usedModel = true, links = it.sources, cloud = true)
            }
        }
        val failed = cloudError
        cloudError = null
        // Personal questions were the agents' job, so a general one gets no money, health or home data at all.
        val context = memory.all().take(12).joinToString("; ") { it.text }
        val owner = settings.current().userName.ifBlank { "the owner" }
        val me = voice.prefs.first().name
        val convo = history.all().joinToString("\n") { t -> "Person: ${t.question}\n$me: ${t.answer.take(300)}" }
        val answer = onDevice.generate(
            """
            You are $me, a private assistant on $owner's phone.
            ${if (convo.isNotBlank()) "Conversation so far:\n$convo\n" else ""} Answer in one to three short sentences.
            Reply in the same language and style the person used: if they write Tamil, Hindi or Malayalam in English letters (like "vanakkam, epdi irukka?"), answer the same way, in English letters.
            Answer from your own knowledge, and say so if unsure. You can't see the person's money, health or home here: never guess about them.
            ${if (context.isBlank()) "" else "Things the person asked you to remember: $context"}
            Question: $text
            Answer:
            """.trimIndent(),
            temperature = 0.3f, maxTokens = 160,
        )
        // Auto: Gemini Nano couldn't answer, so try a cloud model after all.
        if (answer == null && auto) cloud(text, force = true)?.let { return it }
        return if (answer != null) Reply(if (settings.current().hideAmounts) Redactor.hideAmounts(answer) else answer, usedModel = true)
        else (cloudError ?: failed)?.let { Reply(it) } ?: Reply("I can't answer that offline yet: the on-device model isn't ready. " + (run(Intent.Help, false).text))
    }

    /** A question, not a command, about the person's own life, and not meant for a connected server ("in my Todoist"). */
    private suspend fun asksAboutMe(text: String): Boolean {
        val q = text.lowercase().trim()
        if (!q.endsWith("?") && !Regex("""^(?:who|what|what's|when|where|which|how|how's|why|is|are|am|was|were|did|does|do|will|would|can|could|should|have|has|any|tell me|plan)\b""").containsMatchIn(q)) return false
        val servers = mcp.servers.first().filter { it.enabled }.map { it.name.lowercase() }
        return AgentRouter.aboutMe(q) && servers.none { s -> s.length > 2 && s in q }
    }

    /** "Turn on phone control" and, while phone control mode is on, every request: straight to the agent. */
    private suspend fun phoneControl(input: String): Reply? {
        val t = input.trim().lowercase().removeSuffix(".")
        val names = """(?:phone control|skydive|agent mode|use apps(?: for me)?|control mode)"""
        if (Regex("""^(?:turn on|switch on|start|enable|open)\s+$names$|^$names\s+on$""").matches(t)) {
            if (!agent.serviceOn() && !agent.enable()) return agentSetupReply()
            agent.mode.value = true
            return Reply("Phone control is on. Tell me what to do, like \"open YouTube and search lofi\". Say \"phone control off\" when you're done.")
        }
        if (Regex("""^(?:turn off|switch off|stop|disable|exit|close)\s+$names$|^$names\s+off$""").matches(t)) {
            agent.mode.value = false
            return Reply("Phone control is off. I'll answer normally again.")
        }
        if (t.isBlank()) return null
        if (agent.mode.value) return run(Intent.Agent(input.trim()), false)
        // "Scroll down", "go back", "tap the first result": act on the app on screen even outside phone control mode.
        val cmds = PhoneCommand.parseAll(input)
        if (cmds != null && agent.serviceOn() && cmds.all { PhoneCommand.onScreen(it) }) return run(Intent.Agent(input.trim()), false)
        return null
    }

    private fun needsFull(what: String) = "$what needs the full edition of Openfriday, which is installed from a computer. Your data stays when you switch. The steps are on Openfriday's GitHub page."

    private fun agentSetupReply() = Reply(
        if (!app.openfriday.core.Edition.FULL) needsFull("Controlling other apps")
        else if (agent.restricted()) "Android still blocks Accessibility for Openfriday. On the App info page I'm opening, tap ⋮ at the top right, then Allow restricted settings, and ask me again."
        else "Turn on the switch on the page I'm opening, then come back and ask again. I only read the screen while a task runs, and I stop for your OK before paying or sending anything.",
    )

    companion object {
        const val SPOTIFY = "com.spotify.music"
        const val YOUTUBE = "com.google.android.youtube"
        const val YT_MUSIC = "com.google.android.apps.youtube.music"

        /** Starts a reply's [Reply.launch]: an "intent:" URI or a plain link. Returns false if nothing could open it. */
        fun startLaunch(context: android.content.Context, uri: String): Boolean = runCatching {
            val i = if (uri.startsWith("intent:")) android.content.Intent.parseUri(uri, android.content.Intent.URI_INTENT_SCHEME)
            else android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri))
            context.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }
}

private fun alertText(label: String, kind: String, value: Double): String {
    val v = if (value % 1.0 == 0.0) "%,.0f".format(value) else "%,.2f".format(value)
    return when (kind) {
        "DROP_PCT_DAY" -> "$label drops $v% in a day"
        "RISE_PCT_DAY" -> "$label rises $v% in a day"
        "ABOVE" -> "$label goes above $v"
        else -> "$label goes below $v"
    }
}
