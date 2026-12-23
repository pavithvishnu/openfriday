package app.openfriday.life

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Hotel
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material.icons.outlined.DirectionsBus
import androidx.compose.material.icons.outlined.TaskAlt
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.BackgroundJobs
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.SecureStore
import app.openfriday.expenses.capture.GmailAlertReader
import app.openfriday.expenses.capture.GmailAuth
import app.openfriday.parsing.InboxSorter
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.money
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Parcels, trips, bills and to-dos found in Gmail. Read-only, on the phone; only the sorted fields are kept
 * (encrypted), never the mail text, and nothing is sent to any AI.
 */
@Singleton
class SmartInbox @Inject constructor(
    @ApplicationContext context: Context,
    private val reader: GmailAlertReader,
    private val store: SecureStore,
    private val notifier: Notifier,
) {
    @Serializable
    data class Entry(
        val id: Long, val kind: String, val title: String, val source: String, val receivedAt: Long,
        val ref: String? = null, val status: String? = null, val tripType: String? = null,
        val date: String? = null, val time: String? = null, val from: String? = null, val to: String? = null,
        val amountPaise: Long? = null, val done: Boolean = false,
    ) {
        val day: LocalDate? get() = date?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val parcelStatus get() = status?.let { runCatching { InboxSorter.ParcelStatus.valueOf(it) }.getOrNull() }
    }

    private val prefs = context.getSharedPreferences("smart_inbox", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Entry>> = _items

    fun enabled() = prefs.getBoolean("on", false)
    fun setEnabled(on: Boolean) = prefs.edit().putBoolean("on", on).apply()
    fun lastSync(): Long? = prefs.getLong("last", 0L).takeIf { it > 0 }

    private fun load() = store.list(KEY, Entry.serializer())

    fun parcels() = _items.value.filter { it.kind == "PARCEL" }
    fun upcomingTrips(today: LocalDate = LocalDate.now()) = _items.value.filter { it.kind == "TRIP" && (it.day ?: today) >= today.minusDays(1) }.sortedBy { it.day }

    /** Past trips too, for "what happened on my last trip". */
    fun allTrips(): List<Entry> = (store.list(HISTORY, Entry.serializer()) + _items.value.filter { it.kind == "TRIP" }).distinctBy { Triple(it.tripType, it.ref ?: it.title, it.date) }

    /** Bookings leave the inbox two days after the trip, so they are kept here first. */
    private fun archiveTrips(gone: List<Entry>) {
        val trips = gone.filter { it.kind == "TRIP" && it.day != null }
        if (trips.isNotEmpty()) store.update(HISTORY, Entry.serializer()) { l -> (l + trips).distinctBy { Triple(it.tripType, it.ref ?: it.title, it.date) }.takeLast(300) }
    }

    suspend fun sync(token: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val seen = prefs.getStringSet("seen", emptySet())!!.toMutableSet()
            val first = lastSync() == null
            val ids = reader.searchIds(token, "${InboxSorter.GMAIL_QUERY} newer_than:${if (first) 45 else 4}d").filterNot { it in seen }
            val entries = load().toMutableList()
            val alerts = mutableListOf<String>()
            ids.forEachIndexed { i, id ->
                ensureActive()
                val m = reader.fetch(token, id)
                InboxSorter.classify(m.from, m.subject, m.body, m.receivedAt)?.let { item ->
                    val before = entries.map { it.toItem() }
                    val after = InboxSorter.merge(before, item)
                    if (after.size > before.size) {
                        entries += item.toEntry(System.currentTimeMillis() * 1000 + i, false)
                        if (!first) alertFor(item)?.let(alerts::add)
                    } else {
                        val idx = after.indices.firstOrNull { after[it] != before[it] }
                        if (idx != null) {
                            val old = entries[idx]
                            entries[idx] = after[idx].toEntry(old.id, old.done && old.status == after[idx].status?.name)
                            if (!first && old.status != after[idx].status?.name) alertFor(after[idx])?.let(alerts::add)
                        }
                    }
                }
                seen += id
                if (i % 20 == 19) prefs.edit().putStringSet("seen", seen.toSet()).apply()
            }
            val today = LocalDate.now()
            val kept = entries
                .filterNot { e ->
                    when (e.kind) {
                        "PARCEL" -> e.parcelStatus in setOf(InboxSorter.ParcelStatus.DELIVERED, InboxSorter.ParcelStatus.CANCELLED) && e.receivedAt < System.currentTimeMillis() - 10 * DAY
                        "TRIP" -> (e.to?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: e.day)?.isBefore(today.minusDays(2)) ?: (e.receivedAt < System.currentTimeMillis() - 60 * DAY)
                        "BILL" -> (e.day?.isBefore(today.minusDays(7)) ?: false) || e.receivedAt < System.currentTimeMillis() - 45 * DAY
                        else -> e.receivedAt < System.currentTimeMillis() - 30 * DAY
                    }
                }
            archiveTrips(entries - kept.toSet())
            store.save(KEY, Entry.serializer(), kept)
            _items.value = kept
            val keepSeen = if (seen.size > 3000) seen.toList().takeLast(2000).toSet() else seen
            prefs.edit().putStringSet("seen", keepSeen).putLong("last", System.currentTimeMillis()).apply()
            alerts.take(3).forEachIndexed { i, a -> notifier.post(Notifier.Channel.REMINDERS, 7_100 + i, "Friday", a, route = "inbox") }
        }
    }

    fun markDone(e: Entry, done: Boolean = true) {
        _items.value = store.update(KEY, Entry.serializer()) { l -> l.map { if (it.id == e.id) it.copy(done = done) else it } }
    }

    private fun alertFor(i: InboxSorter.Item): String? = when {
        i.kind == InboxSorter.Kind.PARCEL && i.status == InboxSorter.ParcelStatus.OUT_FOR_DELIVERY -> "Out for delivery today: ${i.title}"
        i.kind == InboxSorter.Kind.PARCEL && i.status == InboxSorter.ParcelStatus.DELIVERED -> "Delivered: ${i.title}"
        i.kind == InboxSorter.Kind.TRIP -> "Added to your trips: ${i.title}" + (i.date?.let { " on ${it.format(dayFmt)}" } ?: "")
        else -> null
    }

    private fun Entry.toItem() = InboxSorter.Item(
        InboxSorter.Kind.valueOf(kind), title, source, receivedAt, ref, parcelStatus,
        tripType?.let { runCatching { InboxSorter.TripType.valueOf(it) }.getOrNull() }, day,
        time?.let { runCatching { LocalTime.parse(it) }.getOrNull() }, from, to, amountPaise,
    )

    private fun InboxSorter.Item.toEntry(id: Long, done: Boolean) = Entry(
        id, kind.name, title, source, receivedAt, ref, status?.name, tripType?.name, date?.toString(), time?.toString(), from, to, amountPaise, done,
    )

    /** One line each for the assistant. */
    fun parcelAnswer(): String {
        val open = parcels().filter { it.parcelStatus !in setOf(InboxSorter.ParcelStatus.DELIVERED, InboxSorter.ParcelStatus.CANCELLED) }
        if (open.isEmpty()) return if (enabled()) "No parcels on the way right now." else "Turn on the smart inbox (Today → Inbox) so I can track parcels from your order emails."
        return open.sortedBy { it.day ?: LocalDate.MAX }.take(4).joinToString(" ") { p ->
            "${p.title} from ${p.source}: ${p.parcelStatus?.label?.lowercase() ?: "ordered"}" + (p.day?.let { ", arriving ${friendly(it)}" } ?: "") + "."
        }
    }

    fun tripAnswer(): String {
        val t = upcomingTrips()
        if (t.isEmpty()) return if (enabled()) "No upcoming trips found in your email." else "Turn on the smart inbox so I can pick up bookings from your email."
        return t.take(3).joinToString(" ") { e ->
            e.title + (if (e.from != null && e.kind == "TRIP" && e.tripType != "HOTEL") " ${e.from} to ${e.to}" else "") +
                (e.day?.let { " on ${friendly(it)}" } ?: "") + (e.time?.let { " at ${LocalTime.parse(it).format(timeFmt)}" } ?: "") +
                (e.ref?.let { ", PNR/booking $it" } ?: "") + "."
        }
    }

    companion object {
        private const val KEY = "smart_inbox"
        private const val HISTORY = "trip_history"
        private const val DAY = 86_400_000L
        val dayFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM")
        val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
        fun friendly(d: LocalDate, today: LocalDate = LocalDate.now()) = when (ChronoUnit.DAYS.between(today, d)) {
            0L -> "today"; 1L -> "tomorrow"; -1L -> "yesterday"; else -> d.format(dayFmt)
        }
    }
}

@HiltViewModel
class InboxViewModel @Inject constructor(
    private val inbox: SmartInbox,
    private val auth: GmailAuth,
    private val jobs: BackgroundJobs,
) : ViewModel() {
    val items = inbox.items
    val enabled = MutableStateFlow(inbox.enabled())
    val consent = MutableStateFlow<PendingIntent?>(null)
    val message = MutableStateFlow<String?>(null)
    fun lastSync() = inbox.lastSync()

    fun connect() = viewModelScope.launch {
        when (val r = runCatching { auth.authorize() }.getOrElse { message.value = "Google sign-in failed: ${it.message}"; return@launch }) {
            is GmailAuth.Result.Token -> start()
            is GmailAuth.Result.NeedsConsent -> consent.value = r.pendingIntent
        }
    }

    fun onConsent(data: Intent?) {
        consent.value = null
        if (auth.resultFromIntent(data) == null) message.value = "Gmail access was not granted." else start()
    }

    private fun start() {
        inbox.setEnabled(true); enabled.value = true
        jobs.checkGmailNow()
        message.value = "Checking your email in the background. Parcels, trips and bills show up here."
    }

    fun refresh() { if (enabled.value) { jobs.checkGmailNow(); message.value = "Checking for new mail…" } }
    fun turnOff() { inbox.setEnabled(false); enabled.value = false }
    fun done(e: SmartInbox.Entry) = inbox.markDone(e, !e.done)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(nav: NavController, startTab: String = "todo", vm: InboxViewModel = hiltViewModel()) {
    val items by vm.items.collectAsState()
    val enabled by vm.enabled.collectAsState()
    val consent by vm.consent.collectAsState()
    val message by vm.message.collectAsState()
    var tab by remember { mutableStateOf(startTab) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { vm.onConsent(it.data) }
    LaunchedEffect(consent) { consent?.let { launcher.launch(IntentSenderRequest.Builder(it.intentSender).build()) } }
    val today = LocalDate.now()

    Scaffold(topBar = {
        TopAppBar(title = { Text("Smart inbox") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing = false, onRefresh = vm::refresh, modifier = Modifier.fillMaxSize().padding(pad)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!enabled) {
                    item {
                        Tile(Modifier.fillMaxWidth(), title = "Your inbox, sorted", color = TileColors.Blue, art = Icons.Outlined.Inbox) {
                            Text("Friday reads Gmail on this phone and pulls out parcels (Amazon, Flipkart and more), flights, trains, hotels, bills and to-dos. Only those details are kept, encrypted. No mail is sent to any AI.")
                        }
                    }
                    item { Button(onClick = vm::connect, modifier = Modifier.fillMaxWidth()) { Text("Connect Gmail") } }
                    message?.let { item { Text(it, color = MaterialTheme.colorScheme.primary) } }
                    return@LazyColumn
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("todo" to "Bills and to-dos", "parcels" to "Parcels", "trips" to "Trips").forEach { (k, l) -> FilterChip(tab == k, { tab = k }, label = { Text(l) }) }
                    }
                }
                message?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) } }
                val shown = when (tab) {
                    "parcels" -> items.filter { it.kind == "PARCEL" }.sortedWith(compareBy<SmartInbox.Entry> { it.parcelStatus == InboxSorter.ParcelStatus.DELIVERED || it.parcelStatus == InboxSorter.ParcelStatus.CANCELLED }.thenByDescending { it.receivedAt })
                    "trips" -> items.filter { it.kind == "TRIP" }.sortedBy { it.day ?: LocalDate.MAX }
                    else -> items.filter { it.kind == "BILL" || it.kind == "TODO" }.sortedWith(compareBy<SmartInbox.Entry> { it.done }.thenBy { it.day ?: LocalDate.MAX }.thenByDescending { it.receivedAt })
                }
                if (shown.isEmpty()) item { Text(if (vm.lastSync() == null) "Checking your email…" else "Nothing here right now.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(shown, key = { it.id }) { e -> InboxRow(e, today, onDone = { vm.done(e) }) }
                item { TextButton(onClick = vm::turnOff) { Text("Turn off smart inbox") } }
            }
        }
    }
}

@Composable
private fun InboxRow(e: SmartInbox.Entry, today: LocalDate, onDone: () -> Unit) {
    val (icon: ImageVector, color) = when (e.kind) {
        "PARCEL" -> Icons.Outlined.LocalShipping to if (e.parcelStatus == InboxSorter.ParcelStatus.OUT_FOR_DELIVERY) TileColors.Orange else TileColors.Sky
        "TRIP" -> when (e.tripType) { "TRAIN" -> Icons.Outlined.Train; "HOTEL" -> Icons.Outlined.Hotel; "BUS" -> Icons.Outlined.DirectionsBus; else -> Icons.Outlined.Flight } to TileColors.Indigo
        "BILL" -> Icons.Outlined.Receipt to TileColors.Gold
        else -> Icons.Outlined.TaskAlt to TileColors.Teal
    }
    val faded = e.done || e.parcelStatus == InboxSorter.ParcelStatus.DELIVERED || e.parcelStatus == InboxSorter.ParcelStatus.CANCELLED
    // Bills and to-dos carry their own tick button, so no big corner art (it looked like a second tick).
    Tile(Modifier.fillMaxWidth(), title = null, color = if (faded) null else color, art = if (faded || e.kind == "BILL" || e.kind == "TODO") null else icon) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = if (faded) 0.dp else 56.dp)) {
                Text(e.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2)
                val line = when (e.kind) {
                    "PARCEL" -> listOfNotNull(e.source, e.parcelStatus?.label, e.day?.let { (if (e.parcelStatus == InboxSorter.ParcelStatus.DELIVERED) "" else "arriving ") + SmartInbox.friendly(it, today) }).joinToString(" · ")
                    "TRIP" -> listOfNotNull(
                        if (e.tripType == "HOTEL") e.day?.let { "Check-in ${SmartInbox.friendly(it, today)}" + (e.to?.let { o -> runCatching { ", out ${SmartInbox.friendly(LocalDate.parse(o), today)}" }.getOrDefault("") } ?: "") }
                        else listOfNotNull(e.from, e.to).takeIf { it.size == 2 }?.joinToString(" → "),
                        if (e.tripType != "HOTEL") e.day?.let { SmartInbox.friendly(it, today) + (e.time?.let { t -> ", " + LocalTime.parse(t).format(SmartInbox.timeFmt) } ?: "") } else null,
                        e.ref?.let { "Ref $it" },
                    ).joinToString(" · ")
                    "BILL" -> listOfNotNull(e.source, e.amountPaise?.let { money(it) }, e.day?.let { "due ${SmartInbox.friendly(it, today)}" }).joinToString(" · ")
                    else -> e.source + " · " + Instant.ofEpochMilli(e.receivedAt).atZone(ZoneId.systemDefault()).toLocalDate().let { SmartInbox.friendly(it, today) }
                }
                Text(line, style = MaterialTheme.typography.bodyMedium)
            }
            if (e.kind == "BILL" || e.kind == "TODO") IconButton(onClick = onDone) { Icon(Icons.Outlined.CheckCircle, if (e.done) "Mark not done" else "Mark done") }
        }
    }
}
