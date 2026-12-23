package app.openfriday.life

import android.content.Context
import app.openfriday.assistant.FridayMemory
import app.openfriday.assistant.LifeGraph
import app.openfriday.assistant.LifeNode
import app.openfriday.assistant.NodeKind
import app.openfriday.assistant.RecallQuery
import app.openfriday.assistant.RecallText
import app.openfriday.assistant.Voice
import app.openfriday.assistant.WorldRepository
import app.openfriday.core.TimeRange
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.HomeDao
import app.openfriday.core.db.LifeDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.security.SecureStore
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.parsing.Money
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** The cities the phone has been in, by day. Off until the person turns it on; encrypted, on this phone only. */
@Singleton
class PlaceLog @Inject constructor(
    @ApplicationContext context: Context,
    private val store: SecureStore,
    private val world: WorldRepository,
) {
    @Serializable data class Stay(val city: String, val from: String, val to: String)
    private val prefs = context.getSharedPreferences("recall", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("place_log", false)
        set(on) = prefs.edit().putBoolean("place_log", on).apply()

    fun all(): List<Stay> = store.list(KEY, Stay.serializer())
    fun clear() = store.save(KEY, Stay.serializer(), emptyList())

    /** Called every few hours by the health sync. Notes the city, never the exact spot. */
    suspend fun note(today: LocalDate = LocalDate.now()) {
        if (!enabled) return
        val city = world.cityNow() ?: return
        store.update(KEY, Stay.serializer()) { l ->
            val last = l.lastOrNull()
            when {
                last == null || !last.city.equals(city, true) || LocalDate.parse(last.to) < today.minusDays(2) -> l + Stay(city, today.toString(), today.toString())
                last.to == today.toString() -> l
                else -> l.dropLast(1) + last.copy(to = today.toString())
            }.takeLast(1000)
        }
    }

    /** Where most days were spent, so "my last trip" doesn't mean home. */
    fun home(): String? = all().groupBy { it.city }.maxByOrNull { (_, s) -> s.sumOf { LocalDate.parse(it.to).toEpochDay() - LocalDate.parse(it.from).toEpochDay() + 1 } }?.key

    private companion object { const val KEY = "place_log" }
}

/** Answers questions about the past by joining what the app already holds into a [LifeGraph], built for one question at a time. */
@Singleton
class LifeRecall @Inject constructor(
    private val db: AppDatabase,
    private val transactions: TransactionDao,
    private val health: HealthDao,
    private val homeDao: HomeDao,
    private val life: LifeDao,
    private val calendar: CalendarRepository,
    private val inbox: SmartInbox,
    private val journal: JournalStore,
    private val vault: DocumentVault,
    private val places: Places,
    private val memory: FridayMemory,
    private val placeLog: PlaceLog,
    private val voice: Voice,
    private val settings: SettingsRepository,
) {
    /** [nodes] are shown on the Look back page, newest kinds of evidence grouped. Null text = nothing was found. */
    data class Answer(val text: String?, val nodes: List<LifeNode>)

    suspend fun answer(q: RecallQuery): Answer = withContext(Dispatchers.Default) {
        val today = LocalDate.now(TimeRange.zone)
        val hide = settings.current().hideAmounts
        val rs = { p: Long -> if (hide) "₹•••" else Money.formatInr(p, false) }
        val graph = graph(if (q is RecallQuery.Period) q.from else today.minusYears(3), if (q is RecallQuery.Period) q.to else today)
        when (q) {
            is RecallQuery.Trip -> {
                val home = voice.prefs.first().homeCity ?: placeLog.home()
                val t = graph.lastTrip(q.place, today, home)
                if (t == null) Answer(notFound(q.place), emptyList()) else Answer(RecallText.trip(t, q.moneyOnly, rs), t.nodes)
            }
            is RecallQuery.Period -> graph.during(q.from, q.to).let { Answer(RecallText.period(q.label, it, rs), it) }
            is RecallQuery.Subject -> graph.about(q.name).let { n -> Answer(RecallText.subject(q.name, n, q.lastOnly, today, rs), n) }
        }
    }

    private fun notFound(place: String?): String {
        val tips = listOfNotNull(
            "allow the calendar in Settings → Sources".takeIf { !calendar.hasPermission() },
            "turn on the smart inbox so I can see bookings".takeIf { !inbox.enabled() },
            "turn on the city log on the Look back page".takeIf { !placeLog.enabled },
        )
        return "I couldn't find a trip" + (place?.let { " to ${it.replaceFirstChar(Char::uppercase)}" } ?: "") + " in your bookings, calendar, journal or tagged expenses." +
            (if (tips.isEmpty()) "" else " For next time, ${tips.joinToString(", or ")}.") + " You can also tag a trip's expenses, like #goa-trip."
    }

    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(TimeRange.zone).toLocalDate()

    private suspend fun graph(from: LocalDate, to: LocalDate): LifeGraph {
        val a = from.atStartOfDay(TimeRange.zone).toInstant().toEpochMilli()
        val b = to.plusDays(1).atStartOfDay(TimeRange.zone).toInstant().toEpochMilli() - 1
        val out = mutableListOf<LifeNode>()
        // One source that can't be read (no permission, for example) doesn't stop the others.
        suspend fun part(f: suspend () -> List<LifeNode>) { runCatching { f() }.getOrNull()?.let(out::addAll) }
        part {
            transactions.rows(a, b).filter { it.direction == "DEBIT" && !it.isTransfer }.map { t ->
                val title = t.merchantName?.let { app.openfriday.parsing.MerchantNormalizer.tidy(it) }?.ifBlank { null } ?: t.note ?: t.categoryName ?: "Payment"
                val tags = t.tags.orEmpty().split(' ', ',').map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() }
                LifeNode("tx${t.id}", NodeKind.EXPENSE, title, day(t.occurredAt), amountPaise = t.amountPaise,
                    text = listOfNotNull(t.merchantName, t.note, t.categoryName).joinToString(" "), tag = tags.firstOrNull { LifeGraph.tagPlace(it) != null } ?: tags.firstOrNull())
            }
        }
        part {
            calendar.events(a, b).mapIndexed { i, e ->
                // All-day events are stored in UTC, ending at the next midnight.
                val zone = if (e.allDay) java.time.ZoneOffset.UTC else TimeRange.zone
                val s = Instant.ofEpochMilli(e.begin).atZone(zone).toLocalDate()
                val end = Instant.ofEpochMilli(maxOf(e.begin, e.end - 1)).atZone(zone).toLocalDate()
                LifeNode("ev$i", NodeKind.EVENT, e.title, s, end, place = e.location, text = listOfNotNull(e.title, e.location).joinToString(" "))
            }
        }
        part {
            inbox.allTrips().mapNotNull { t ->
                val d = t.day ?: return@mapNotNull null
                val hotel = t.tripType == "HOTEL"
                val end = if (hotel) t.to?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: d else d
                val route = if (!hotel && t.from != null && t.to != null) " ${t.from} to ${t.to}" else ""
                LifeNode("trip${t.id}", NodeKind.TRIP, t.title + route, d, end, from = t.from.takeIf { !hotel }, to = t.to.takeIf { !hotel }, text = t.title + route + " " + t.source)
            }.filter { it.start!! <= to && (it.end ?: it.start!!) >= from }
        }
        part { journal.entries.value.filter { it.at in a..b }.map { LifeNode("j${it.id}", NodeKind.JOURNAL, it.text.take(40), day(it.at), text = it.text) } }
        part { placeLog.all().map { LifeNode("v${it.from}${it.city}", NodeKind.VISIT, it.city, LocalDate.parse(it.from), LocalDate.parse(it.to), place = it.city) }.filter { it.start!! <= to && it.end!! >= from } }
        part { health.allWorkouts().filter { it.start in a..b }.map { LifeNode("w${it.id}", NodeKind.WORKOUT, it.title ?: "Workout", day(it.start)) } }
        part { life.splits().map { it.person }.distinctBy { it.lowercase() }.map { p -> LifeNode("p$p", NodeKind.PERSON, p, text = p) } }
        part { places.places().map { LifeNode("pl${it.name}", NodeKind.PLACE, it.name, text = "${it.name} is one of your saved places") } }
        part { homeDao.devices().map { LifeNode("d${it.id}", NodeKind.DEVICE, it.name, text = it.name + (it.room?.let { r -> " in $r" } ?: "") + (if (it.online == false) ", offline" else "")) } }
        part { vault.all().map { LifeNode("doc${it.id}", NodeKind.DOCUMENT, it.title, day(it.added)) } }
        part { memory.all().map { LifeNode("m${it.id}", NodeKind.MEMORY, it.text, day(it.at)) } }
        return LifeGraph(out)
    }
}
