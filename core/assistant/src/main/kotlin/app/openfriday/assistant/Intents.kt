package app.openfriday.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

enum class Period(val label: String) { TODAY("today"), YESTERDAY("yesterday"), WEEK("this week"), MONTH("this month"), LAST_MONTH("last month"), YEAR("this year") }

enum class NewsScope { TOP, LOCAL, NATIONAL, WORLD, TOPIC }

enum class PhoneKind { DND_ON, DND_OFF, CALL, ALARM, TIMER, TORCH_ON, TORCH_OFF, SILENT, VIBRATE, RING, WIFI, BLUETOOTH }

enum class AcrossKind { FUEL_SINCE_SERVICE, SLEEP_WORKOUT, MOOD_SLEEP, WEEKEND_SPEND }

enum class DeviceAction { ON, OFF, TOGGLE, LEVEL, TEMPERATURE, LOCK, UNLOCK, OPEN, CLOSE, STATUS }

/** What the person asked for. Every intent maps to one tool the phone runs on local data. */
sealed interface Intent {
    data class Spend(val period: Period, val category: String? = null) : Intent
    data object BudgetLeft : Intent
    data class AddExpense(val amountPaise: Long, val what: String? = null) : Intent
    data class LastTransactions(val count: Int = 5) : Intent
    data object NetWorth : Intent
    data class Holding(val name: String) : Intent
    data object BillsDue : Intent
    data object Renewals : Intent
    data object WhoOwes : Intent
    data class WebSearch(val query: String) : Intent
    /** "What's my PAN?", "my car insurance policy number": answered from saved document photos, never sent anywhere. */
    data class DocLookup(val question: String) : Intent
    /** "Remind me to buy milk when I'm near the store". */
    data class PlaceRemind(val what: String, val place: String, val leaving: Boolean = false) : Intent
    /** "Save this place as office". */
    data class SavePlace(val name: String) : Intent
    data object Goals : Intent
    data object ListPriceAlerts : Intent
    /** "Track the price of a Dell XPS 13", with an optional price to wait for. */
    data class TrackPrice(val item: String, val targetPaise: Long? = null) : Intent
    /** "Should I buy the Dell XPS now?", "price history of the Dell XPS"; null = every tracked item. */
    data class ItemPrice(val item: String?) : Intent
    /** [kind] is DROP_PCT_DAY, RISE_PCT_DAY, ABOVE or BELOW. */
    data class PriceAlert(val asset: String, val kind: String, val value: Double) : Intent
    data class Split(val amountPaise: Long, val people: List<String>, val what: String?) : Intent
    data class MonthReport(val lastMonth: Boolean) : Intent
    data object Sleep : Intent
    data object Steps : Intent
    data object Heart : Intent
    data object HealthSummary : Intent
    /** [target] is a device name, room or kind ("lights"); [all] means every match, not just the best one. */
    data class Device(val target: String, val action: DeviceAction, val value: Double? = null, val all: Boolean = false) : Intent
    data class Scene(val name: String) : Intent
    data object Brief : Intent
    /** [days] 0 = now and today, 1 = tomorrow, 7 = the week ahead. [place] null means where the phone is. */
    data class Weather(val days: Int = 0, val place: String? = null) : Intent
    data class News(val scope: NewsScope, val topic: String? = null) : Intent
    data class Directions(val destination: String) : Intent
    data class Nearby(val what: String) : Intent
    /** Play music or video: [app] is "youtube", "spotify", "youtube music" or null for the default player. */
    data class Play(val query: String, val app: String?) : Intent
    /** Open an installed app by its name. */
    data class OpenApp(val name: String) : Intent
    data object Help : Intent

    /** Calendar: [dayOffset] 0 = today, 1 = tomorrow; [next] = just the next event. */
    data class Agenda(val dayOffset: Int = 0, val next: Boolean = false) : Intent
    /** "Remind me to pay rent on the 1st at 9". [at] is null when no time was said. */
    data class Remind(val what: String, val at: java.time.LocalDateTime?) : Intent
    data object ListReminders : Intent
    /** Anything else: answered by the on-device model with a summary of local data. */
    data class Open(val text: String) : Intent

    // Journal, inbox and phone
    data class JournalAdd(val text: String) : Intent
    data object JournalSummary : Intent
    data object Parcels : Intent
    data object Trips : Intent
    data class Phone(val kind: PhoneKind, val who: String? = null, val seconds: Int? = null, val time: java.time.LocalTime? = null) : Intent

    // Lists, habits and check-ins
    /** Personal memory: "remember that my locker code is 4512", "what's my locker code", "forget my locker code". */
    data class RememberFact(val text: String) : Intent
    data class ForgetFact(val text: String) : Intent
    data object ListFacts : Intent
    /** "What did I miss", "summarise my notifications", "anything important". */
    data class Notifications(val importantOnly: Boolean) : Intent
    /** "Reply to Ravi saying I'll be there in 10"; [message] null asks Friday to draft one. Nothing is sent without a yes. */
    data class ReplyTo(val who: String, val message: String?) : Intent
    data object SendDraft : Intent
    data object CancelDraft : Intent
    /** "What's this?", "explain my screen": reads the latest screenshot on the phone. */
    data object ScreenWhat : Intent
    data class Driving(val on: Boolean) : Intent
    data object LifeReview : Intent
    /** "Switch to Claude Sonnet", "use the on-device model". */
    data class SwitchModel(val name: String) : Intent
    data object WhichModel : Intent
    /** "Talk to me in Tamil", "reply in English". */
    data class Language(val code: String) : Intent
    /** Friday operates apps on screen to reach [goal], asking before anything is paid or sent. */
    data class Agent(val goal: String) : Intent
    /** Questions that join data from several places: fuel since the last service, sleep on workout days. */
    data class Across(val kind: AcrossKind) : Intent
    /** "Can I afford a ₹80k laptop this month?"; both null: "how much can I safely spend?" */
    data class Afford(val amountPaise: Long?, val item: String?) : Intent
    data class ShoppingAdd(val items: List<String>) : Intent
    data object ShoppingShow : Intent
    /** "When I leave home, turn off the AC and remind me to carry my laptop". Saved only after a yes. */
    data class MakeRoutine(val draft: RoutineDraft) : Intent
    data object ListRoutines : Intent
    /** "What happened during my last trip to Bangalore?": joins expenses, calendar, places and journal. */
    data class Recall(val query: RecallQuery) : Intent
    /** "Is everything off at home?", "which devices are offline?" */
    data object HomeCheck : Intent
    /** "Should I work out today?": sleep, heart rate, recent workouts and how busy the day is. */
    data object WorkoutReady : Intent
    /** "How is everything?": one line from each of Friday's agents. */
    data object Overview : Intent
    data class HabitDone(val name: String) : Intent
    data class CheckIn(val mood: Int?, val energy: Int?) : Intent
}

object RuleParser {
    private val amountRe = Regex("""(?:₹|rs\.?|inr)\s*([0-9][0-9,]*(?:\.[0-9]+)?)|([0-9][0-9,]*(?:\.[0-9]+)?)\s*(?:₹|rs\.?|rupees?|bucks|inr|k\b)?""")

    private fun period(t: String): Period? = when {
        "yesterday" in t -> Period.YESTERDAY
        "today" in t || "so far today" in t -> Period.TODAY
        "last month" in t || "previous month" in t -> Period.LAST_MONTH
        "this week" in t || "week" in t -> Period.WEEK
        "this year" in t || "year" in t -> Period.YEAR
        "month" in t -> Period.MONTH
        else -> null
    }

    private fun amountPaise(t: String): Long? {
        val m = Regex("""(?:₹|rs\.?\s*|inr\s*)?([0-9][0-9,]*(?:\.[0-9]{1,2})?)\s*(k|thousand|lakhs?)?\b""").find(t) ?: return null
        var v = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        when (m.groupValues[2]) { "k", "thousand" -> v *= 1_000; "lakh", "lakhs" -> v *= 1_00_000 }
        return Math.round(v * 100)
    }

    private fun clean(s: String, name: String): String {
        var t = s.lowercase().replace("₹", " ₹").replace(Regex("[?!.]+$"), "").replace(Regex("\\s+"), " ").trim()
        listOf("hey $name ", "ok $name ", "$name, ", "$name ", "hey friday ", "friday ", "openfriday ", "please ", "can you ", "could you ", "tell me ")
            .forEach { t = t.removePrefix(it) }
        return t.trim()
    }

    /** [assistantName] is the wake word, stripped from the start of the request. */
    /** Journal, parcels, trips and phone actions. Before the home rules, so "turn on the torch" isn't a SmartThings device. */
    private fun phoneOrJournal(t: String, now: java.time.LocalDateTime): Intent? {
        assistantExtras(t)?.let { return it }
        agent(t)?.let { return it }
        lists(t)?.let { return it }
        Regex("""^(?:dear diary|journal(?: entry)?|diary|add to (?:my )?(?:journal|diary)|note (?:in|to) (?:my )?(?:journal|diary)|log (?:in|to) (?:my )?(?:journal|diary)|(?:write|put) (?:in|to) (?:my )?(?:journal|diary))(?: that)?[:,]?\s+(.{3,})$""").find(t)?.let { return Intent.JournalAdd(it.groupValues[1].trim()) }
        if (Regex("""^(?:read|show|summari[sz]e|open)\s+(?:me\s+)?(?:my\s+)?(?:journal|diary)|^(?:my\s+)?(?:journal|diary)(?:\s+summary)?$|^how was my week in my journal|^weekly journal""").containsMatchIn(t)) return Intent.JournalSummary
        if (Regex("""\b(?:where(?:'s| is| are)|track|status of|when (?:will|does|is)|any)\b.*\b(?:package|parcel|order|delivery|deliveries|shipment|courier)s?\b|^(?:my\s+)?(?:packages|parcels|deliveries|orders)$""").containsMatchIn(t) &&
            !Regex("""\b(?:food|swiggy|zomato|spend|spent)\b""").containsMatchIn(t)) return Intent.Parcels
        if (Regex("""\b(?:my|next|upcoming)\s+(?:trips?|flights?|trains?|travel(?: plans)?|journey|hotel(?: booking)?|bookings?|itinerary)\b|\bwhen(?:'s| is) my (?:flight|train|bus|trip|check-?in)\b|\bpnr\b|^trips?$""").containsMatchIn(t)) return Intent.Trips

        val onOff = """(?:turn|switch|put|set)\s+(on|off)|(enable|disable|start|stop|activate|deactivate)"""
        fun on(m: MatchResult, g1: Int, g2: Int) = m.groupValues[g1] == "on" || m.groupValues[g2] in setOf("enable", "start", "activate")
        Regex("""^(?:$onOff)\s+(?:the\s+|my\s+)?(?:do not disturb|dnd|don't disturb)(?: mode)?$""").find(t)?.let { return Intent.Phone(if (on(it, 1, 2)) PhoneKind.DND_ON else PhoneKind.DND_OFF) }
        Regex("""^(?:do not disturb|dnd)(?: mode)?\s+(on|off)$""").find(t)?.let { return Intent.Phone(if (it.groupValues[1] == "on") PhoneKind.DND_ON else PhoneKind.DND_OFF) }
        if (Regex("""^(?:don'?t|do not) disturb me\b""").containsMatchIn(t)) return Intent.Phone(PhoneKind.DND_ON)
        Regex("""^(?:$onOff)\s+(?:the\s+|my\s+)?(?:torch|flashlight|flash light|flash)$""").find(t)?.let { return Intent.Phone(if (on(it, 1, 2)) PhoneKind.TORCH_ON else PhoneKind.TORCH_OFF) }
        Regex("""^(?:torch|flashlight)\s+(on|off)$""").find(t)?.let { return Intent.Phone(if (it.groupValues[1] == "on") PhoneKind.TORCH_ON else PhoneKind.TORCH_OFF) }
        Regex("""^(?:$onOff)\s+(?:the\s+|my\s+)?(wi-?fi|wifi|bluetooth)$""").find(t)?.let { return Intent.Phone(if (it.groupValues[3].startsWith("b")) PhoneKind.BLUETOOTH else PhoneKind.WIFI) }
        Regex("""^(?:put|set|switch|turn|make)\s+(?:my\s+|the\s+)?phone\s+(?:on|to|in)\s+(silent|vibrate|ring|normal|sound)(?: mode)?$|^(silent|vibrate|ring) mode(?: on)?$|^(mute|silence) (?:my |the )?phone$""").find(t)?.let { m ->
            val w = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: return@let
            return Intent.Phone(when (w) { "silent", "mute", "silence" -> PhoneKind.SILENT; "vibrate" -> PhoneKind.VIBRATE; else -> PhoneKind.RING })
        }
        Regex("""^(?:set |start )?(?:a |an )?(\d+)[ -]?(sec(?:ond)?s?|min(?:ute)?s?|hours?|hrs?) timer$|^(?:set |start )(?:a |an )?timer (?:for )?(\d+) ?(sec(?:ond)?s?|min(?:ute)?s?|hours?|hrs?)$|^timer (?:for )?(\d+) ?(sec(?:ond)?s?|min(?:ute)?s?|hours?|hrs?)$""").find(t)?.let { m ->
            val parts = m.groupValues.drop(1).filter { it.isNotEmpty() }
            val n = parts.getOrNull(0)?.toIntOrNull() ?: return@let
            val unit = parts.getOrNull(1).orEmpty()
            return Intent.Phone(PhoneKind.TIMER, seconds = n * when { unit.startsWith("s") -> 1; unit.startsWith("h") -> 3600; else -> 60 })
        }
        Regex("""^(?:set (?:an |a |my )?alarm|alarm|wake me(?: up)?)\s+(?:for |at )?(.+)$""").find(t)?.let { m ->
            val at = WhenParser.find(m.groupValues[1], now)?.at ?: WhenParser.find("at " + m.groupValues[1], now)?.at
            return Intent.Phone(PhoneKind.ALARM, time = at?.toLocalTime())
        }
        Regex("""^(?:call|phone|dial|ring|video call)\s+(.+?)(?:\s+(?:now|please|on speaker|on mobile|on whatsapp))?$""").find(t)?.let { m ->
            val who = m.groupValues[1].removePrefix("my ").trim()
            if (who.isNotEmpty() && who !in setOf("it a day", "me", "back")) return Intent.Phone(PhoneKind.CALL, who = who)
        }
        return null
    }

    /** Memory, notifications, replies, screen, driving, review, models and language. */
    private val agentApps = """uber|ola|rapido|namma yatri|swiggy|zomato|blinkit|zepto|instamart|bigbasket|amazon|flipkart|myntra|meesho|nykaa|gpay|google pay|phonepe|paytm|cred|bhim|whatsapp|telegram|instagram|facebook|twitter|x|linkedin|gmail|outlook|irctc|makemytrip|redbus|goibibo|cleartrip|bookmyshow|district|google maps|maps|settings|chrome|calendar|keep|messages|contacts|clock|camera|gallery|photos|files|play store|tata neu|jiomart|airtel thanks|my jio|myjio|practo|1mg|pharmeasy|apollo 247|urban company|dunzo|porter|groww|indmoney|zerodha|kite"""

    /** "Book an Uber home", "pay the electricity bill in GPay", "use my phone to order milk on Blinkit". */
    private fun agent(t: String): Intent? {
        Regex("""^(?:(?:can you |please )?(?:use my phone to|take over and|take control and|do this on my phone:?|on my phone,?|go ahead and do it:?|do it for me:?)\s+)(.{4,})$""").find(t)?.let { return Intent.Agent(it.groupValues[1].trim()) }
        // "Open Chrome and search for Google", "launch WhatsApp then message Ravi hi".
        if (Regex("""^(?:open|launch|go to|start)\s+\S.*?\s*(?:\s(?:and|then)\s|,\s*)\S.{2,}$""").containsMatchIn(t) &&
            !Regex("""\b(?:blinds?|curtains?|shades?|garage|windows?|doors?|lights?|fan|ac)\b""").containsMatchIn(t)) return Intent.Agent(t)
        val verbs = """book|order|pay|recharge|buy|send|message|text|post|share|cancel|check|search|find|add|reorder|track|schedule|transfer|top up|renew|download|install|turn|change|set|reply|like|follow|call"""
        if (Regex("""^(?:$verbs)\b.*\b(?:on|in|using|with|via|through|from) (?:the )?(?:$agentApps)(?: app)?\b""").containsMatchIn(t) ||
            Regex("""^(?:book|order|get) (?:an? |me an? )?(?:uber|ola|rapido|cab|auto|taxi)\b""").containsMatchIn(t)) return Intent.Agent(t)
        return null
    }

    private fun assistantExtras(t: String): Intent? {
        if (Regex("""^(?:yes,? |ok,? |okay,? )?(?:send it|send that|send the reply|send now|yes send(?: it)?|go ahead and send(?: it)?)$""").containsMatchIn(t)) return Intent.SendDraft
        if (Regex("""^(?:don'?t send(?: it)?|cancel (?:the )?(?:reply|message|draft)|no,? don'?t send)$""").containsMatchIn(t)) return Intent.CancelDraft
        Regex("""^(?:remember|note|keep in mind|don'?t forget)(?: that)?[:,]?\s+(.{4,})$""").find(t)?.let { m ->
            val body = m.groupValues[1]
            if (!Regex("""^(?:to |(?:this|my current|current|the current) (?:place|location|spot))""").containsMatchIn(body)) return Intent.RememberFact(body.trim())
        }
        Regex("""^forget (?:that |about )?(?:my |the )?(.{3,})$""").find(t)?.let { return Intent.ForgetFact(it.groupValues[1].trim()) }
        if (Regex("""^what (?:do you|did i ask you to) remember|^what have you remembered|^(?:show|list) (?:my )?(?:memories|what you remember)""").containsMatchIn(t)) return Intent.ListFacts
        if (Regex("""^(?:what did i miss|any(?:thing)? (?:important|new) (?:in )?(?:my )?notifications?|(?:summari[sz]e|read|show|check)(?: me)? (?:my )?notifications|my notifications|(?:any|important) notifications|anything important)""").containsMatchIn(t))
            return Intent.Notifications(importantOnly = "important" in t)
        Regex("""^(?:reply|respond|answer|text back|message back|write back)(?: to)? ([a-z][a-z .'-]*?)(?:\s+on\s+(?:whatsapp|telegram|signal|messages|sms|gmail|email))?(?:\s*(?:saying|that|with|:|,)\s*(.+))?$""").find(t)?.let { m ->
            val who = m.groupValues[1].trim()
            if (who.isNotEmpty() && who !in setOf("it", "this", "that", "them")) return Intent.ReplyTo(who, m.groupValues[2].trim().ifBlank { null })
        }
        if (Regex("""^(?:what(?:'s| is) (?:this|on (?:my|the) screen)|explain (?:this|my screen|the screen|this screenshot|my screenshot)|read (?:my|the) screen|what am i looking at|summari[sz]e (?:this|my) (?:screen|screenshot))$""").containsMatchIn(t)) return Intent.ScreenWhat
        Regex("""^(?:(?:turn|switch) (on|off) driving mode|driving mode (on|off)|(start|stop|end|exit) driving mode|(i'?m driving|i am driving|i'?m done driving|i'?ve parked|i have parked))$""").find(t)?.let { m ->
            val w = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty()
            return Intent.Driving(w == "on" || w == "start" || (w.contains("driving") && !w.contains("done")))
        }
        if (Regex("""^(?:my |show (?:me )?(?:my )?|weekly |do (?:my |a )?)?(?:weekly )?(?:life )?review$|^how was my week$|^(?:my )?week in review$""").containsMatchIn(t)) return Intent.LifeReview
        if (Regex("""^(?:which|what) (?:ai )?(?:model|ai|llm)\b.*\b(?:using|running|on|answering|are you)\b|^which model$""").containsMatchIn(t)) return Intent.WhichModel
        Regex("""^(?:switch|change|swap)(?: the)?(?: ai| model| ai model)?(?: to)? (.+?)(?: model)?$|^use (.+?)(?: model| ai)(?: for answers)?$|^use (claude.*|gemini.*|on-?device.*|nano)$""").find(t)?.let { m ->
            val name = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }.orEmpty().trim()
            if (Regex("""\b(?:claude|gemini|opus|sonnet|haiku|fable|flash|pro|nano|on-?device|offline|local)\b""").containsMatchIn(name)) return Intent.SwitchModel(name)
        }
        Regex("""^(?:talk|speak|reply|answer|respond)(?: to me)? in (english|hindi|tamil|malayalam)$|^(?:switch|change)(?: the)? language to (english|hindi|tamil|malayalam)$|^(english|hindi|tamil|malayalam) (?:please|mode)$""").find(t)?.let { m ->
            val l = m.groupValues.drop(1).first { it.isNotEmpty() }
            return Intent.Language(when (l) { "hindi" -> "hi"; "tamil" -> "ta"; "malayalam" -> "ml"; else -> "en" })
        }
        if (Regex("""\b(?:fuel|petrol|diesel)\b.*\bsince (?:my |the )?last service\b|\bsince (?:my |the )?last service\b.*\b(?:fuel|petrol|diesel|spent)""").containsMatchIn(t)) return Intent.Across(AcrossKind.FUEL_SINCE_SERVICE)
        if (Regex("""\bsleep\b.*\b(?:on|after) (?:workout|gym|exercise|training|run) days\b|\b(?:workout|gym|exercise) days?\b.*\bsleep\b|does (?:working out|exercise|the gym) help (?:my )?sleep""").containsMatchIn(t)) return Intent.Across(AcrossKind.SLEEP_WORKOUT)
        if (Regex("""\b(?:mood|energy)\b.*\b(?:sleep|slept)\b|\bsleep\b.*\b(?:mood|energy)\b""").containsMatchIn(t)) return Intent.Across(AcrossKind.MOOD_SLEEP)
        if (Regex("""\bspend(?:ing)?\b.*\b(?:weekends?|weekdays?)\b|\b(?:weekends?|weekdays?)\b.*\bspend""").containsMatchIn(t)) return Intent.Across(AcrossKind.WEEKEND_SPEND)
        return null
    }

    /** Prices of products being tracked. Stock, fund and gold prices are answered elsewhere. */
    private fun itemPrice(t: String): Intent? {
        Regex("""^(?:track|watch|follow|monitor|keep an eye on)\s+(?:the\s+)?(?:online\s+)?prices? (?:of|for|on)\s+(?:a |an |the )?(.+?)(?:\s+(?:until|till|and (?:tell|alert|notify) me (?:when|if)) (?:it(?:'s| is| goes| drops| falls)?\s*)?(?:to |at |under |below |less than )*((?:₹|rs\.? ?)?[0-9].*))?$""").find(t)?.let { m ->
            return Intent.TrackPrice(m.groupValues[1].trim(), m.groupValues[2].ifBlank { null }?.let(::amountPaise))
        }
        if (Regex("""^(?:(?:what|which) (?:prices|items|products) (?:am i|are you|are we) (?:tracking|watching)|(?:my |show |list |show my )?(?:tracked (?:prices|items)|price tracker))$""").matches(t)) return Intent.ItemPrice(null)
        listOf(
            """^(?:is (?:it|this|now) (?:a )?(?:good|right|best) time|when(?:'s| is| should be)? (?:the )?(?:best|right|good) time|(?:what(?:'s| is) )?(?:the )?best time) to (?:buy|get) (.+?)(?: now)?$""",
            """^(?:should i (?:buy|get)) (.+?) (?:now or (?:wait|later)|or wait|now)$""",
            """^(?:when should i (?:buy|get)) (.+)$""",
            """^(?:show |what(?:'s| is) )?(?:me )?(?:the )?price (?:history|changes) (?:of|for) (.+)$""",
            """^(?:when did|did|has|have) (?:the )?price of (.+?) (?:go up|go down|gone up|gone down|increased?|dropped|drop|change|changed|come down)(?: today| recently| this week| this month)?$""",
            """^(?:any |what are the |show (?:me )?|best )?(?:best )?(?:offers|deals) (?:on|for) (.+)$""",
        ).forEach { re ->
            Regex(re).find(t)?.let { m ->
                val item = m.groupValues[1].removePrefix("the ").removePrefix("a ").removePrefix("an ").removePrefix("my ").trim()
                if (item.isNotEmpty() && !Regex("""\b(?:stocks?|shares?|funds?|gold|silver|bitcoin|btc|nifty|sensex|etf)\b""").containsMatchIn(item)) return Intent.ItemPrice(item)
            }
        }
        return null
    }

    /** "Can I afford a new laptop this month?", "can I buy a 45k phone", "how much can I spend this month". */
    private fun afford(t: String): Intent? {
        if (Regex("""^(?:how much (?:more )?(?:can|could) i (?:safely |still )?(?:spend|splurge|afford)|what(?:'s| is) (?:my )?safe to spend|safe to spend)(?: this month| now| today| till (?:the )?month end)?$""").matches(t))
            return Intent.Afford(null, null)
        val m = Regex("""^(?:can|could|should) i (?:afford|really afford|buy|get|spend on|splurge on)(?: to buy| to get)?\s+(.+?)(?:\s+(?:this month|now|right now|today|this week|yet))?$""").find(t)
            ?: Regex("""^(?:is it|is it ok|is it okay|is it safe|would it be ok|would it be okay)\s+(?:to )?(?:buy|spend|get)\s+(.+?)(?:\s+(?:this month|now|right now|today))?$""").find(t)
            ?: Regex("""^(?:do i have|have i got) (?:enough )?(?:money|cash|budget) (?:for|to buy|to get)\s+(.+?)(?:\s+(?:this month|now|right now|today))?$""").find(t)
            ?: return null
        var what = m.groupValues[1].trim()
        val saidAfford = "afford" in t || "enough" in t || "money" in t || "budget" in t
        // "buy groceries"/"get a cab" style chores aren't affordability questions unless money is mentioned.
        val amount = amountPaise(what)?.takeIf { Regex("""[0-9]""").containsMatchIn(what) }
        what = what.replace(Regex("""(?:\s+(?:for|costing|worth|at|of|that costs|which costs)\s+)?(?:₹|rs\.?\s*|inr\s*)?[0-9][0-9,]*(?:\.[0-9]+)?\s*(?:k|thousand|lakh|lakhs)?\s*(?:rupees?|rs|bucks|inr|₹)?"""), " ")
            .replace(Regex("""^(?:(?:a|an|the|this|that|my)\s+)?(?:new\s+)?"""), "").replace(Regex("""\s+"""), " ").trim()
        if (amount == null && !saidAfford) return null
        return Intent.Afford(amount, what.ifBlank { null })
    }

    /** "Add milk, eggs and bread to my shopping list", "what's on my shopping list", "I did yoga", "mood 4 energy 3". */
    private fun lists(t: String): Intent? {
        val list = """(?:shopping|grocery|groceries|grocery shopping)(?: list)?"""
        Regex("""^(?:add|put)\s+(.+?)\s+(?:to|on|in)\s+(?:my\s+|the\s+)?$list$""").find(t)?.let { return Intent.ShoppingAdd(ShoppingText.split(it.groupValues[1])) }
        Regex("""^(?:$list)[:,]?\s+(?:add\s+)?(.+)$""").find(t)?.takeIf { !it.groupValues[1].startsWith("list") }?.let { m ->
            if (!Regex("""^(?:show|what|read)""").containsMatchIn(m.groupValues[1])) return Intent.ShoppingAdd(ShoppingText.split(m.groupValues[1]))
        }
        Regex("""^(?:we|i)(?:'re| are)? (?:need to buy|need|out of|ran out of|running out of)\s+(?!to\b|a break|help|some rest|sleep|money)(.+)$""").find(t)?.let { return Intent.ShoppingAdd(ShoppingText.split(it.groupValues[1])) }
        if (Regex("""^(?:what(?:'s| is) on|show|read|open)\s+(?:me\s+)?(?:my\s+|the\s+)?$list|^(?:my\s+)?$list$""").containsMatchIn(t)) return Intent.ShoppingShow
        Regex("""^(?:mark|tick|check off|log)\s+(?:my\s+)?(.+?)\s+(?:as\s+)?(?:done|complete|completed)(?: today)?$|^i\s+(?:did|finished|completed)\s+(?:my\s+)?(.+?)(?: today)?$""").find(t)?.let { m ->
            val name = m.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.trim() ?: return@let
            return Intent.HabitDone(name)
        }
        Regex("""^(?:check[ -]?in[:,]?\s+)?mood\s+(\d)(?:\s*(?:/\s*5|out of 5))?(?:,?\s*(?:and\s+)?energy\s+(\d))?""").find(t)?.let { m ->
            return Intent.CheckIn(m.groupValues[1].toIntOrNull()?.coerceIn(1, 5), m.groupValues[2].toIntOrNull()?.coerceIn(1, 5))
        }
        Regex("""^energy\s+(\d)(?:,?\s*(?:and\s+)?mood\s+(\d))?""").find(t)?.let { m ->
            return Intent.CheckIn(m.groupValues[2].toIntOrNull()?.coerceIn(1, 5), m.groupValues[1].toIntOrNull()?.coerceIn(1, 5))
        }
        return null
    }

    /** Routines in a sentence, recall across everything, and questions about the whole home, body or day. */
    private fun wholeLife(t: String, now: java.time.LocalDateTime): Intent? {
        RoutineText.parse(t)?.let { return Intent.MakeRoutine(it) }
        if (Regex("""^(?:what|which|show|list)\b.*\b(?:routines|automations)\b|^(?:my )?(?:routines|automations)$""").containsMatchIn(t)) return Intent.ListRoutines
        RecallQuery.parse(t, now.toLocalDate())?.let { return Intent.Recall(it) }
        if (Regex("""^is (?:everything|all|it all) (?:off|locked|closed|okay|ok|fine|alright|all right|secure)(?: (?:at|in) (?:home|the house))?$|^is (?:my |the )?(?:home|house) (?:okay|ok|fine|alright|all right|secure|locked)$""").matches(t) ||
            Regex("""^(?:did i leave|have i left|is there|is) (?:anything|something) (?:still )?(?:on|open|unlocked|offline)(?: (?:at|in) (?:home|the house))?$|^what(?:'s| is) (?:still |left )?on at home$""").matches(t) ||
            Regex("""^how(?:'s| is) (?:everything |it |things )?(?:at )?(?:my |the )?(?:home|house)$""").matches(t) ||
            Regex("""^(?:which|what|any|are any)\b.*\bdevices?\b.*\b(?:offline|online|on|left on|not (?:working|responding))$|^(?:is )?any(?:thing| devices?) offline$""").matches(t)) return Intent.HomeCheck
        if (Regex("""^(?:should|can|could) i (?:work ?out|exercise|train|go to the gym|hit the gym|go for a run|run)(?: hard)?(?: today| tonight| now| this evening)?$|^am i (?:ready|fit|rested enough|recovered enough|rested|recovered) (?:for|to) (?:a |my )?(?:hard )?(?:work ?out|exercise|train|run|gym)(?: today| tonight)?$""").matches(t)) return Intent.WorkoutReady
        if (Regex("""^how(?:'s| is| are) (?:everything|things|life|my life)(?: going| looking| doing)?$|^(?:give me |show me )?(?:the |a )?(?:full|big|whole|complete) picture$|^(?:catch me up|full status|status report)(?: on everything)?$""").matches(t)) return Intent.Overview
        return null
    }

    fun parse(input: String, assistantName: String = "friday", now: java.time.LocalDateTime = java.time.LocalDateTime.now()): Intent {
        val t = clean(input, assistantName.lowercase())
        if (t.isBlank()) return Intent.Help
        wholeLife(t, now)?.let { return it }
        phoneOrJournal(t, now)?.let { i ->
            // Keep the person's own capitals in journal notes.
            if (i is Intent.JournalAdd) input.lowercase().lastIndexOf(i.text).takeIf { it >= 0 }?.let { at -> return Intent.JournalAdd(input.substring(at, at + i.text.length)) }
            return i
        }

        itemPrice(t)?.let { i ->
            // Keep the person's own capitals in the model's name.
            if (i is Intent.TrackPrice) input.lowercase().indexOf(i.item).takeIf { it >= 0 }?.let { at -> return i.copy(item = input.substring(at, at + i.item.length)) }
            return i
        }
        afford(t)?.let { return it }

        // Reminders: "remind me to call mom at 7", "set a reminder for 6 pm to take medicine", "remind me in 20 minutes"
        // Location reminders and places, before the time-based "remind me".
        Regex("""^(?:remind me|reminder)(?: to)? (.+?) (?:when|once|as soon as) (?:i'?m |i am |i get |i reach |i arrive |i )?(?:(near|at|to|reach|in|get to)|(leav(?:e|ing)))(?: the| my)? ([a-z0-9' ]+?)$""").find(t)?.let { m ->
            return Intent.PlaceRemind(m.groupValues[1].trim(), m.groupValues[4].trim(), leaving = m.groupValues[3].isNotEmpty())
        }
        Regex("""^(?:save|remember|mark) (?:this|my current|current|the current) (?:place|location|spot)(?: as| is)? (?:my |the )?([a-z0-9' ]+)$""").find(t)?.let { return Intent.SavePlace(it.groupValues[1].trim()) }
        // Saved documents: "what's my pan", "show my rc", "my car insurance policy number".
        if (Regex("""^(?:what(?:'s| is| are)|tell me|show(?: me)?|give me|read|find)?\s*(?:my|the)\b.*\b(?:pan|aadhaa?r|adhar|policy|insurance|rc|registration|licen[cs]e|dl|passport|vehicle number|car number|bike number)\b""").containsMatchIn(t) &&
            !Regex("""\b(?:renewal|renewals|premium paid|spent|spend)\b""").containsMatchIn(t)) return Intent.DocLookup(t)
        if (Regex("""^(?:what are|show|list)\s+(?:my\s+)?reminders$|^my reminders$|^any reminders""").containsMatchIn(t)) return Intent.ListReminders
        Regex("""^(?:remind me|set (?:a |an )?reminder|add (?:a )?reminder|create (?:a )?reminder|reminder)\b\s*(.*)$""").find(t)?.let { m ->
            val body = m.groupValues[1]
            val found = WhenParser.find(body, now)
            val what = (found?.rest ?: body).replace(Regex("""^(?:to|that|about|for)\s+"""), "").replace(Regex("""\s+(?:to|for)$"""), "")
                .replace(Regex("""^(?:to|that|about)\s+"""), "").trim()
            return Intent.Remind(what.ifBlank { "Reminder" }, found?.at)
        }

        // Web search: "search the web for …", "google …", "look up …", "… on the internet"
        if (!Regex("^(?:search|find) (?:my |for my )?(?:transactions?|payments?|expenses?|spending)").containsMatchIn(t)) {
            Regex("""^(?:search|google|look up|lookup|browse)(?: (?:the )?(?:web|internet|online|google))?(?: for| about)? (.+)$""").find(t)?.let { return Intent.WebSearch(it.groupValues[1].trim()) }
            Regex("""^(.+?) (?:on|from) (?:the )?(?:internet|web|google)$""").find(t)?.let { return Intent.WebSearch(it.groupValues[1].removePrefix("find ").removePrefix("check ").trim()) }
        }
        // Price alerts: "alert me when nifty drops 2%"
        Regex("""^(?:(?:alert|notify|warn|ping) me )?(?:when|if) (.+?) (drops?|falls?|goes down|rises?|goes up|jumps?|goes above|crosses|goes over|goes below|falls below|drops below|dips below|is above|is below)(?: by| to| below| above)? (?:rs\.? ?|₹ ?)?([0-9][0-9,]*(?:\.[0-9]+)?) ?(%|percent)?""").find(t)?.let { m ->
            val verb = m.groupValues[2]
            val v = m.groupValues[3].replace(",", "").toDoubleOrNull() ?: return@let
            val pct = m.groupValues[4].isNotEmpty()
            val down = Regex("drop|fall|down|below|dip").containsMatchIn(verb)
            val kind = when {
                pct && down -> "DROP_PCT_DAY"
                pct -> "RISE_PCT_DAY"
                down -> "BELOW"
                else -> "ABOVE"
            }
            return Intent.PriceAlert(m.groupValues[1].removePrefix("the ").trim(), kind, v)
        }

        // Calendar: "what's on tomorrow", "my schedule", "any meetings today", "next meeting", "am i free tomorrow"
        if (Regex("""\b(calendar|schedule|agenda|meetings?|appointments?|events?)\b|^what'?s on\b|^am i free|^do i have anything""").containsMatchIn(t) &&
            !Regex("scene|news").containsMatchIn(t)
        ) {
            val next = Regex("""\bnext\b""").containsMatchIn(t)
            val offset = when {
                "day after tomorrow" in t -> 2
                "tomorrow" in t -> 1
                else -> 0
            }
            return Intent.Agenda(offset, next && offset == 0)
        }
        if (t in setOf("help", "what can you do", "commands")) return Intent.Help
        if ("brief" in t || t == "good morning" || "what's my day" in t || "how's my day" in t) return Intent.Brief

        // Weather: "weather", "will it rain tomorrow", "weather in mumbai this week", "do i need an umbrella"
        if (Regex("""\b(weather|forecast|rain|raining|umbrella|humid|humidity|sunny|hot outside|cold outside|temperature outside|aqi|air quality)\b""").containsMatchIn(t)) {
            val days = when {
                Regex("week|weekend|next few days|coming days|7 days").containsMatchIn(t) -> 7
                "tomorrow" in t -> 1
                else -> 0
            }
            val place = Regex("""\b(?:in|at|for)\s+([a-z][a-z .'-]+?)(?:\s+(?:today|tomorrow|this week|now|next week|this weekend))?$""").find(t)?.groupValues?.get(1)
                ?.takeIf { it !in setOf("the week", "the weekend", "today", "tomorrow") }
            return Intent.Weather(days, place)
        }

        // News: "news", "local news", "world headlines", "news about cricket", "tech news"
        if (Regex("""\b(news|headlines?)\b""").containsMatchIn(t)) {
            Regex("""(?:news|headlines?)\s+(?:about|on|regarding)\s+(.+)$""").find(t)?.let { return Intent.News(NewsScope.TOPIC, it.groupValues[1]) }
            return when {
                Regex("local|city|around me|nearby|my area").containsMatchIn(t) -> Intent.News(NewsScope.LOCAL)
                Regex("world|international|global").containsMatchIn(t) -> Intent.News(NewsScope.WORLD)
                Regex("national|india|indian|country").containsMatchIn(t) -> Intent.News(NewsScope.NATIONAL)
                else -> Regex("""^(?:latest\s+|today's\s+|the\s+)?([a-z]+(?:\s[a-z]+)?)\s+(?:news|headlines)$""").find(t)?.groupValues?.get(1)
                    ?.takeIf { it !in setOf("latest", "today's", "top", "the", "any", "some", "me the", "me") }
                    ?.let { Intent.News(NewsScope.TOPIC, it) } ?: Intent.News(NewsScope.TOP)
            }
        }

        // Media: "play arijit singh on spotify", "play lofi on youtube", "youtube cricket highlights", "play some music"
        val apps = "youtube music|yt music|youtube|spotify"
        Regex("""^(?:play|put on|stream)\s+(.+?)\s+(?:on|in|using|from)\s+($apps)$""").find(t)?.let { m ->
            return Intent.Play(cleanQuery(m.groupValues[1]), mediaApp(m.groupValues[2]))
        }
        Regex("""^(?:search\s+)?($apps)\s+(?:for\s+|and play\s+|play\s+)?(.+)$""").find(t)?.let { m ->
            return Intent.Play(cleanQuery(m.groupValues[2]), mediaApp(m.groupValues[1]))
        }
        Regex("""^(?:search|find)\s+(.+?)\s+on\s+($apps)$""").find(t)?.let { m ->
            return Intent.Play(cleanQuery(m.groupValues[1]), mediaApp(m.groupValues[2]))
        }
        Regex("""^(?:play|put on)\s+(.+)$""").find(t)?.let { m ->
            return Intent.Play(cleanQuery(m.groupValues[1]), null)
        }

        // Maps: "navigate to the airport", "directions to office", "how far is marina beach", "nearest petrol pump"
        Regex("""^(?:navigate|directions?|route|take me|drive|get me|how do i get|how to get|how far is|how long (?:does it take )?to (?:get|reach|go)?)\s*(?:to\s+)?(?:the\s+)?(.+)$""").find(t)?.let { m ->
            val dest = m.groupValues[1].removePrefix("to ").removePrefix("the ").trim()
            if (dest.isNotBlank()) return Intent.Directions(dest)
        }
        Regex("""(?:nearest|nearby|closest)\s+(.+)$""").find(t)?.let { return Intent.Nearby(it.groupValues[1].trim()) }
        Regex("""^(?:find\s+|show\s+|any\s+)?(?:a\s+|an\s+)?(.+?)\s+(?:near me|nearby|around here|close by)$""").find(t)?.let { return Intent.Nearby(it.groupValues[1].trim()) }

        // Scenes: "run good night", "good night scene", "start leaving home"
        Regex("""^(?:run|start|activate|execute)\s+(?:the\s+)?(.+?)(?:\s+scene)?$""").find(t)?.let { return Intent.Scene(it.groupValues[1]) }
        Regex("""^(.+?)\s+scene$""").find(t)?.let { return Intent.Scene(it.groupValues[1]) }

        // Device control
        device(t)?.let { return it }
        // Apps: "open spotify", "launch whatsapp", "open the camera app"
        Regex("""^(?:open|launch)\s+(?:the\s+|my\s+)?(.+?)(?:\s+app)?$""").find(t)?.let { m ->
            val n = m.groupValues[1].trim()
            if (n.isNotBlank() && !Regex("blind|curtain|shade|garage|window|door|\\sand\\s|\\sthen\\s|,").containsMatchIn(n)) return Intent.OpenApp(n)
        }
        Regex("""^(?:is|are)\s+(?:the\s+)?(.+?)\s+(on|off|open|closed|locked|unlocked|running)$""").find(t)?.let { m ->
            return Intent.Device(m.groupValues[1], DeviceAction.STATUS)
        }
        Regex("""^(?:status of|how is|what's the)\s+(?:the\s+)?(.+?)(?:\s+status)?$""").find(t)?.let { m ->
            if (!Regex("sleep|step|heart|spend|spent|net worth|portfolio|budget").containsMatchIn(m.groupValues[1])) return Intent.Device(m.groupValues[1], DeviceAction.STATUS)
        }

        // Add expense: "add 200 auto", "200 rupees auto", "spent 450 on lunch", "paid 1200 for groceries"
        val addLike = Regex("""^(?:add|log|record)\b|^(?:spent|paid)\s+(?:₹|rs\.?\s*)?[0-9]|^(?:₹|rs\.?\s*)?[0-9][0-9,.]*\s*(?:rupees?|rs|bucks|₹)?\s+(?:for\s+|on\s+)?[a-z]""")
        if (addLike.containsMatchIn(t) && !t.startsWith("how")) {
            val amt = amountPaise(t)
            if (amt != null && amt > 0) {
                val what = t.replace(Regex("""^(?:add|log|record|spent|paid)\s+(?:an?\s+)?(?:expense\s+(?:of\s+)?)?"""), "")
                    .replace(Regex("""(?:₹|rs\.?\s*|inr\s*)?[0-9][0-9,]*(?:\.[0-9]+)?\s*(?:k|thousand|lakh)?\s*(?:rupees?|rs|bucks|inr|₹)?"""), "")
                    .replace(Regex("""^\s*(?:for|on|at|to)\s+"""), "").replace(Regex("""\s+(?:expense|today)$"""), "").trim()
                return Intent.AddExpense(amt, what.ifBlank { null })
            }
        }

        // Money questions
        if (Regex("budget|left to spend|can i spend|how much (?:is )?left").containsMatchIn(t)) return Intent.BudgetLeft
        if (Regex("""\b(spend|spent|spending|expenses?)\b""").containsMatchIn(t)) {
            val p = period(t) ?: Period.MONTH
            val cat = Regex("""\bon\s+([a-z &]+?)(?:\s+(?:today|yesterday|this|last|in)\b|$)""").find(t)?.groupValues?.get(1)?.trim()
            return Intent.Spend(p, cat?.takeIf { it.isNotBlank() && it !in setOf("it", "this", "that") })
        }
        if (Regex("last (?:few |[0-9]+ )?(?:transactions|payments)|recent (?:transactions|payments)").containsMatchIn(t)) {
            return Intent.LastTransactions(Regex("[0-9]+").find(t)?.value?.toIntOrNull()?.coerceIn(1, 10) ?: 5)
        }
        Regex("""^split (?:rs\.? ?|₹ ?)?([0-9][0-9,]*(?:\.[0-9]+)?)(?: rupees| rs)? (?:with|between) (.+?)(?: for (.+))?$""").find(t)?.let { m ->
            val people = m.groupValues[2].split(Regex(",| and | & ")).map { it.trim().removePrefix("me ").trim() }.filter { it.isNotEmpty() && it != "me" }
            val paise = (m.groupValues[1].replace(",", "").toDoubleOrNull() ?: 0.0) * 100
            if (people.isNotEmpty() && paise > 0) return Intent.Split(Math.round(paise), people, m.groupValues[3].ifBlank { null })
        }
        if (Regex("^(?:my |show |list )?(?:my )?price alerts$|what alerts do i have").containsMatchIn(t)) return Intent.ListPriceAlerts
        if (Regex("\\bgoals?\\b").containsMatchIn(t) && !Regex("^(?:set|add|create)").containsMatchIn(t)) return Intent.Goals
        if (Regex("who owes me|owes me|whom? do i owe|do i owe anyone|my splits|split balance|settle up").containsMatchIn(t)) return Intent.WhoOwes
        if (Regex("(?:monthly|month'?s?) (?:money )?(?:report|summary|review)|how did i do (?:this|last) month|month in review").containsMatchIn(t)) {
            return Intent.MonthReport(lastMonth = "last month" in t || "previous month" in t)
        }
        if (Regex("renewals?|expir|\\bpuc\\b|insurance (?:due|renewal)|when (?:does|is) my .{0,30}insurance").containsMatchIn(t)) return Intent.Renewals
        if (Regex("bills?|dues?|emi|subscriptions? due").containsMatchIn(t)) return Intent.BillsDue
        if (Regex("net ?worth|portfolio|investments?|how (?:are|is) my (?:stocks|funds|investments)").containsMatchIn(t)) return Intent.NetWorth
        Regex("""^(?:how is|how's|price of|what's)\s+(.+?)\s+(?:doing|today|price|now)?$""").find(t)?.let { m ->
            if (Regex("fund|stock|share|gold|bitcoin|btc|nifty|etf").containsMatchIn(m.groupValues[1])) return Intent.Holding(m.groupValues[1])
        }

        // Health
        if (Regex("\\bslept|\\bsleep").containsMatchIn(t)) return Intent.Sleep
        if (Regex("\\bsteps?\\b|walked|walk today").containsMatchIn(t)) return Intent.Steps
        if (Regex("heart|pulse|\\bhrv\\b|resting").containsMatchIn(t)) return Intent.Heart
        if (Regex("health|readiness|how am i doing").containsMatchIn(t)) return Intent.HealthSummary

        return Intent.Open(input.trim())
    }

    /** "Turn off the bedroom light", "set the AC to 24", "lock the front door"; null when it isn't a device command. */
    fun device(t: String): Intent.Device? {
        Regex("""^(?:turn|switch|put)\s+(on|off)\s+(?:the\s+)?(all\s+)?(.+)$""").find(t)?.let { m ->
            return Intent.Device(m.groupValues[3].removeSuffix(" please").removePrefix("the "), if (m.groupValues[1] == "on") DeviceAction.ON else DeviceAction.OFF, all = m.groupValues[2].isNotEmpty() || m.groupValues[3].endsWith("lights"))
        }
        Regex("""^(?:turn|switch)\s+(?:the\s+)?(all\s+)?(.+?)\s+(on|off)$""").find(t)?.let { m ->
            return Intent.Device(m.groupValues[2], if (m.groupValues[3] == "on") DeviceAction.ON else DeviceAction.OFF, all = m.groupValues[1].isNotEmpty() || m.groupValues[2].endsWith("lights"))
        }
        Regex("""^(?:set|dim|brighten)\s+(?:the\s+)?(.+?)\s+(?:to\s+)?([0-9]{1,3})\s*(%|percent|degrees?|°c?|c)?$""").find(t)?.let { m ->
            val v = m.groupValues[2].toDouble()
            val unit = m.groupValues[3]
            val isTemp = unit.startsWith("deg") || unit.startsWith("°") || unit == "c" || (unit.isEmpty() && v in 16.0..30.0 && Regex("\\b(ac|air|thermostat|temperature)\\b").containsMatchIn(m.groupValues[1]))
            return Intent.Device(m.groupValues[1].removeSuffix(" temperature"), if (isTemp) DeviceAction.TEMPERATURE else DeviceAction.LEVEL, v)
        }
        Regex("""^(lock|unlock)\s+(?:the\s+)?(.+)$""").find(t)?.let { m ->
            return Intent.Device(m.groupValues[2], if (m.groupValues[1] == "lock") DeviceAction.LOCK else DeviceAction.UNLOCK)
        }
        Regex("""^(open|close)\s+(?:the\s+)?(.+?)(?:\s+(?:blinds?|curtains?|shades?))?$""").find(t)?.let { m ->
            if (Regex("blind|curtain|shade|garage|window").containsMatchIn(t)) return Intent.Device(m.groupValues[2], if (m.groupValues[1] == "open") DeviceAction.OPEN else DeviceAction.CLOSE)
        }
        return null
    }

    /** Prompt asking the on-device model to map a request to one intent as JSON, for wording the rules missed. */
    fun llmPrompt(input: String, deviceNames: List<String>, sceneNames: List<String>): String = """
        You turn a request into JSON for a personal assistant app. Reply with one JSON object and nothing else.
        Intents and fields:
        {"intent":"spend","period":"today|yesterday|week|month|last_month|year","category":"food or null"}
        {"intent":"budget"} {"intent":"add_expense","amount":200,"what":"auto"} {"intent":"net_worth"} {"intent":"bills"}
        {"intent":"sleep"} {"intent":"steps"} {"intent":"heart"}
        {"intent":"device","target":"device or room name","action":"on|off|level|temperature|lock|unlock|open|close|status","value":24}
        {"intent":"scene","name":"scene name"}
        {"intent":"weather","days":0,"place":"city or null"} {"intent":"news","scope":"top|local|national|world|topic","topic":"cricket or null"}
        {"intent":"directions","destination":"place"} {"intent":"nearby","what":"petrol pump"}
        {"intent":"play","query":"song, artist or video","app":"youtube|spotify|youtube music|null"} {"intent":"open_app","name":"app name"}
        {"intent":"chat"} for anything else, including greetings and small talk.
        The request may be Tamil, Hindi or Malayalam written in English letters ("naalaiku vaanilai" = tomorrow's weather).
        Use "scene" or "device" only when the request names one from the lists below.
        Devices: ${deviceNames.take(40).joinToString(", ").ifEmpty { "none" }}
        Scenes: ${sceneNames.take(20).joinToString(", ").ifEmpty { "none" }}
        Request: "${input.replace("\"", "'")}"
        JSON:
    """.trimIndent()

    private fun mediaApp(a: String): String? = when {
        a.contains("music") -> "youtube music"
        a.contains("you") -> "youtube"
        a.contains("spotify") -> "spotify"
        else -> null
    }

    private fun cleanQuery(q: String) = q.trim().removePrefix("me ").removePrefix("some ").removePrefix("the song ").removePrefix("song ").trim()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Largest expense a model's reading may add without the person saying "add …" themselves. */
    const val MODEL_EXPENSE_MAX_RUPEES = 50_000.0

    /** True when the words themselves say money went out: "add", "spent", "paid", "bought", "expense". */
    fun saysSpent(input: String) = Regex("""(?i)\b(?:add|log|record|spent|spend|paid|pay|bought|buy|expense|cost)\b""").containsMatchIn(input)

    /** Reads the model's JSON (it may wrap it in text or code fences); falls back to [Intent.Open]. */
    fun fromLlm(output: String, input: String): Intent = runCatching {
        val start = output.indexOf('{')
        val end = output.lastIndexOf('}')
        val o = json.parseToJsonElement(output.substring(start, end + 1)).jsonObject
        fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
        fun d(k: String) = o[k]?.jsonPrimitive?.doubleOrNull
        when (s("intent")) {
            "spend" -> Intent.Spend(
                when (s("period")) { "today" -> Period.TODAY; "yesterday" -> Period.YESTERDAY; "week" -> Period.WEEK; "last_month" -> Period.LAST_MONTH; "year" -> Period.YEAR; else -> Period.MONTH },
                s("category"),
            )
            "budget" -> Intent.BudgetLeft
            // A model's guess only adds spending when the person clearly said they spent or paid something, and
            // never a huge sum (a promo or a question once became a ₹19.8 lakh "expense").
            "add_expense" -> d("amount")?.takeIf { it > 0 && it <= MODEL_EXPENSE_MAX_RUPEES && saysSpent(input) }
                ?.let { Intent.AddExpense(Math.round(it * 100), s("what")) } ?: Intent.Open(input)
            "net_worth" -> Intent.NetWorth
            "bills" -> Intent.BillsDue
            "sleep" -> Intent.Sleep
            "steps" -> Intent.Steps
            "heart" -> Intent.Heart
            "device" -> s("target")?.let { target ->
                val action = runCatching { DeviceAction.valueOf(s("action")!!.uppercase()) }.getOrDefault(DeviceAction.STATUS)
                Intent.Device(target, action, d("value"))
            } ?: Intent.Open(input)
            "scene" -> s("name")?.let { Intent.Scene(it) } ?: Intent.Open(input)
            "weather" -> Intent.Weather(d("days")?.toInt()?.coerceIn(0, 7) ?: 0, s("place"))
            "news" -> Intent.News(runCatching { NewsScope.valueOf(s("scope")!!.uppercase()) }.getOrDefault(NewsScope.TOP), s("topic"))
            "directions" -> s("destination")?.let { Intent.Directions(it) } ?: Intent.Open(input)
            "nearby" -> s("what")?.let { Intent.Nearby(it) } ?: Intent.Open(input)
            "play" -> s("query")?.let { Intent.Play(it, s("app")?.let(::mediaApp)) } ?: Intent.Open(input)
            "open_app" -> s("name")?.let { Intent.OpenApp(it) } ?: Intent.Open(input)
            else -> Intent.Open(input)
        }
    }.getOrDefault(Intent.Open(input))
}
