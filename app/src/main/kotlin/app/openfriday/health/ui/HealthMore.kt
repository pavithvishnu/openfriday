package app.openfriday.health.ui

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.HealthDailyEntity
import app.openfriday.core.db.HealthLogEntity
import app.openfriday.core.security.SecureStore
import app.openfriday.health.CycleMath
import app.openfriday.health.MoodInsights
import app.openfriday.health.ScreenSleep
import app.openfriday.health.data.HealthGoals
import app.openfriday.health.data.HealthPrefs
import app.openfriday.health.data.HealthRepository
import app.openfriday.health.formatMinutes
import app.openfriday.portfolio.ui.DateField
import app.openfriday.portfolio.ui.TextFieldRow
import app.openfriday.ui.common.Hints
import app.openfriday.ui.common.KeyValue
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.TileValue
import app.openfriday.ui.common.GlossyButton as Button
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import app.openfriday.ui.common.GlossySwitch as Switch
import app.openfriday.ui.common.PillTextButton as TextButton
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

private val zone: ZoneId get() = ZoneId.systemDefault()
private fun Long.day(): LocalDate = Instant.ofEpochMilli(this).atZone(zone).toLocalDate()

// ---------------------------------------------------------------- Screen time (from Android's usage events, on the phone)

@Singleton
class ScreenTime @Inject constructor(@ApplicationContext private val context: Context) {
    data class Day(val date: LocalDate, val screenMin: Int, val lateMin: Int)

    fun hasAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }

    fun settingsIntent() = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Screen-on time per day for the last [days] days, from screen on/off events. [sleepStarts] maps a night (the date
     * you woke up) to when you fell asleep, so "late" use is between 11 PM and then.
     */
    suspend fun days(days: Int, sleepStarts: Map<LocalDate, Long>): List<Day> = withContext(Dispatchers.IO) {
        if (!hasAccess()) return@withContext emptyList()
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val today = LocalDate.now(zone)
        val from = today.minusDays(days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        val events = usm.queryEvents(from, System.currentTimeMillis())
        val e = UsageEvents.Event()
        val spans = mutableListOf<Pair<Long, Long>>()
        var on: Long? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> if (on == null) on = e.timeStamp
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> { on?.let { spans += it to e.timeStamp }; on = null }
            }
        }
        on?.let { spans += it to System.currentTimeMillis() }
        fun overlap(a: Long, b: Long) = spans.sumOf { (s, t) -> (minOf(t, b) - maxOf(s, a)).coerceAtLeast(0) } / 60_000
        (0 until days).map { i ->
            val d = today.minusDays(i.toLong())
            val start = d.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = d.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            // Late use belongs to the night before [d]: 11 PM on d-1 until you fell asleep (or 3 AM).
            val lateFrom = d.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
            val lateTo = sleepStarts[d]?.takeIf { it > lateFrom } ?: d.atTime(3, 0).atZone(zone).toInstant().toEpochMilli()
            Day(d, overlap(start, end).toInt(), overlap(lateFrom, lateTo).toInt())
        }.reversed()
    }
}

// ---------------------------------------------------------------- Mood and energy

@HiltViewModel
class MoodViewModel @Inject constructor(
    private val dao: HealthDao,
    private val repo: HealthRepository,
    private val prefs: HealthPrefs,
    private val screen: ScreenTime,
) : ViewModel() {
    data class Ui(val days: List<MoodInsights.Day>, val lines: List<String>, val today: Pair<Int?, Int?>)
    val ui = MutableStateFlow<Ui?>(null)
    val message = MutableStateFlow<String?>(null)

    init { load() }

    fun load() = viewModelScope.launch {
        val since = LocalDate.now(zone).minusDays(60).atStartOfDay(zone).toInstant().toEpochMilli()
        val moods = dao.logsSince("MOOD", since).groupBy { it.at.day() }.mapValues { (_, l) -> l.map { it.value }.average() }
        val energy = dao.logsSince("ENERGY", since).groupBy { it.at.day() }.mapValues { (_, l) -> l.map { it.value }.average() }
        val health = repo.observeDays(60).first().associateBy { LocalDate.parse(it.date) }
        val screenDays = runCatching { screen.days(30, emptyMap()) }.getOrDefault(emptyList()).associateBy { it.date }
        val dates = (moods.keys + energy.keys).sorted()
        val days = dates.map { d -> MoodInsights.Day(d, moods[d], energy[d], health[d]?.sleepMin, health[d]?.steps, screenDays[d]?.screenMin) }
        val g = prefs.goals.first()
        val today = LocalDate.now(zone)
        ui.value = Ui(days, MoodInsights.lines(days, g.sleepMin, g.steps.toLong()), moods[today]?.toInt() to energy[today]?.toInt())
    }

    fun checkIn(mood: Int?, energy: Int?, note: String?) = viewModelScope.launch {
        mood?.let { dao.insertLog(HealthLogEntity(type = "MOOD", value = it.toDouble(), note = note?.ifBlank { null })) }
        energy?.let { dao.insertLog(HealthLogEntity(type = "ENERGY", value = it.toDouble())) }
        message.value = "Saved."
        load()
    }
}

private val faces = listOf("😞", "🙁", "😐", "🙂", "😄")
private val energyLabels = listOf("Drained", "Low", "OK", "Good", "Charged")

@Composable
fun MoodScreen(nav: NavController, vm: MoodViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    var mood by rememberSaveable { mutableIntStateOf(0) }
    var energy by rememberSaveable { mutableIntStateOf(0) }
    var note by rememberSaveable { mutableStateOf("") }
    val msg by vm.message.collectAsState()
    Page("Mood and energy", nav) {
        item {
            Tile(Modifier.fillMaxWidth(), title = "Check in", color = TileColors.Purple, art = Icons.Outlined.Mood) {
                Text("How do you feel?", style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    faces.forEachIndexed { i, f -> FilterChip(mood == i + 1, { mood = i + 1 }, label = { Text(f, style = MaterialTheme.typography.titleLarge) }) }
                }
                Text("Energy", style = MaterialTheme.typography.bodyMedium)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    energyLabels.forEachIndexed { i, l -> FilterChip(energy == i + 1, { energy = i + 1 }, label = { Text(l) }) }
                }
                TextFieldRow("Note (optional)", note) { note = it }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { vm.checkIn(mood.takeIf { it > 0 }, energy.takeIf { it > 0 }, note); mood = 0; energy = 0; note = "" },
                    enabled = mood > 0 || energy > 0) { Text("Save check-in") }
                msg?.let { Text(it, Modifier.padding(top = 4.dp)) }
            }
        }
        val u = ui ?: return@Page
        if (u.lines.isNotEmpty()) item { SectionCard("What goes with a good day") { Hints(u.lines) } }
        else item { Note("Check in for a week or two and Friday will compare your mood and energy with your sleep, steps and screen time.") }
        val recent = u.days.takeLast(30)
        if (recent.size >= 2) item {
            val today = LocalDate.now()
            val dates = (29 downTo 0).map { today.minusDays(it.toLong()) }
            val byDate = recent.associateBy { it.date }
            SectionCard("Last 30 days") {
                Text("Mood", fontWeight = FontWeight.SemiBold)
                LineChart(dates.map { byDate[it]?.mood }, dates, { "%.1f / 5".format(it) })
                Spacer(Modifier.height(8.dp))
                Text("Energy", fontWeight = FontWeight.SemiBold)
                LineChart(dates.map { byDate[it]?.energy }, dates, { "%.1f / 5".format(it) })
            }
        }
        item { Note("Say \"mood 4 energy 3\" to Friday to check in by voice. Stays on this phone.") }
    }
}

// ---------------------------------------------------------------- Screen time vs sleep

@HiltViewModel
class ScreenSleepViewModel @Inject constructor(val screen: ScreenTime, private val repo: HealthRepository) : ViewModel() {
    data class Ui(val days: List<ScreenTime.Day>, val nights: List<ScreenSleep.Night>, val lines: List<String>)
    val ui = MutableStateFlow<Ui?>(null)
    val access = MutableStateFlow(screen.hasAccess())

    fun load() = viewModelScope.launch {
        access.value = screen.hasAccess()
        if (!access.value) return@launch
        val health = repo.observeDays(30).first().associateBy { LocalDate.parse(it.date) }
        val days = screen.days(21, health.mapNotNull { (d, h) -> h.sleepStart?.let { d to it } }.toMap())
        val nights = days.map { ScreenSleep.Night(it.date, it.screenMin, it.lateMin, health[it.date]?.sleepScore, health[it.date]?.sleepMin) }
        ui.value = Ui(days, nights, ScreenSleep.lines(nights))
    }
}

@Composable
fun ScreenSleepScreen(nav: NavController, vm: ScreenSleepViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val access by vm.access.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { vm.load() }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { vm.load(); onPauseOrDispose { } }
    Page("Screen time and sleep", nav) {
        if (!access) {
            item {
                SectionCard("Allow usage access") {
                    Text("Friday needs Android's usage access to count screen-on time. It's read on the phone only.")
                    TextButton(onClick = { context.startActivity(vm.screen.settingsIntent()) }) { Text("Open settings") }
                }
            }
            return@Page
        }
        val u = ui ?: return@Page
        u.days.lastOrNull()?.let { t ->
            item {
                Tile(Modifier.fillMaxWidth(), title = "Today", color = TileColors.Indigo, art = Icons.Outlined.PhoneAndroid) {
                    TileValue(formatMinutes(t.screenMin), "screen on · ${formatMinutes(t.lateMin)} after 11 PM last night")
                }
            }
        }
        if (u.lines.isNotEmpty()) item { SectionCard("What it does to your sleep") { Hints(u.lines) } }
        item {
            val dates = u.days.map { it.date }
            SectionCard("Screen time") { BarChart(u.days.map { it.screenMin.toDouble() }, dates, null, { formatMinutes(it.toInt()) }) }
        }
        item {
            val dates = u.nights.map { it.date }
            SectionCard("Phone after 11 PM") { BarChart(u.nights.map { it.lateMin.toDouble() }, dates, 30.0, { formatMinutes(it.toInt()) }) }
        }
        if (u.nights.any { it.sleepScore != null }) item {
            val dates = u.nights.map { it.date }
            SectionCard("Sleep score") { LineChart(u.nights.map { it.sleepScore?.toDouble() }, dates, { "%.0f".format(it) }) }
        }
        item { Note("Screen time counts when the screen is on. Dashed line: 30 minutes after 11 PM.") }
    }
}

// ---------------------------------------------------------------- Symptoms and cycle

@Singleton
class SymptomStore @Inject constructor(@ApplicationContext context: Context, private val store: SecureStore) {
    @Serializable data class Symptom(val id: Long, val date: String, val name: String, val severity: Int, val note: String? = null)

    private val prefs = context.getSharedPreferences("symptoms", Context.MODE_PRIVATE)
    var trackCycle: Boolean get() = prefs.getBoolean("cycle", false); set(v) = prefs.edit().putBoolean("cycle", v).apply()

    fun symptoms() = store.list(S, Symptom.serializer()).sortedByDescending { it.date }
    fun add(s: Symptom) { store.update(S, Symptom.serializer()) { it + s } }
    fun delete(id: Long) { store.update(S, Symptom.serializer()) { l -> l.filter { it.id != id } } }

    fun cycleStarts(): List<LocalDate> = store.list(C, String.serializer()).mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.sorted()
    fun addStart(d: LocalDate) { store.update(C, String.serializer()) { (it + d.toString()).distinct() } }
    fun deleteStart(d: LocalDate) { store.update(C, String.serializer()) { l -> l.filter { it != d.toString() } } }

    private companion object { const val S = "symptom_log"; const val C = "cycle_starts" }
}

@HiltViewModel
class SymptomsViewModel @Inject constructor(val store: SymptomStore) : ViewModel() {
    val symptoms = MutableStateFlow(store.symptoms())
    val starts = MutableStateFlow(store.cycleStarts())
    val track = MutableStateFlow(store.trackCycle)
    fun add(name: String, severity: Int, note: String, date: LocalDate) {
        store.add(SymptomStore.Symptom(System.currentTimeMillis(), date.toString(), name.trim().replaceFirstChar(Char::uppercase), severity, note.ifBlank { null }))
        symptoms.value = store.symptoms()
    }
    fun delete(id: Long) {
        val old = store.symptoms().firstOrNull { it.id == id }
        store.delete(id); symptoms.value = store.symptoms()
        if (old != null) app.openfriday.ui.common.Undo.offer("Deleted ${old.name}") { store.add(old); symptoms.value = store.symptoms() }
    }
    fun setTrack(on: Boolean) { store.trackCycle = on; track.value = on }
    fun addStart(d: LocalDate) { store.addStart(d); starts.value = store.cycleStarts() }
    fun deleteStart(d: LocalDate) {
        store.deleteStart(d); starts.value = store.cycleStarts()
        app.openfriday.ui.common.Undo.offer("Date removed") { addStart(d) }
    }
}

private val commonSymptoms = listOf("Headache", "Cold", "Cough", "Fever", "Acidity", "Back pain", "Allergy", "Cramps", "Fatigue", "Stomach upset")

@Composable
fun SymptomsScreen(nav: NavController, vm: SymptomsViewModel = hiltViewModel()) {
    val symptoms by vm.symptoms.collectAsState()
    val starts by vm.starts.collectAsState()
    val track by vm.track.collectAsState()
    var name by rememberSaveable { mutableStateOf("") }
    var severity by rememberSaveable { mutableIntStateOf(2) }
    var note by rememberSaveable { mutableStateOf("") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    Page("Symptoms and cycle", nav) {
        item {
            Tile(Modifier.fillMaxWidth(), title = "Log a symptom", color = TileColors.Red, art = Icons.Outlined.Healing) {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    commonSymptoms.forEach { s -> FilterChip(name == s, { name = s }, label = { Text(s) }) }
                }
                TextFieldRow("Or type one", name) { name = it }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    listOf(1 to "Mild", 2 to "Moderate", 3 to "Bad").forEach { (v, l) -> FilterChip(severity == v, { severity = v }, label = { Text(l) }) }
                }
                DateField("Date", LocalDate.parse(date), { date = it.toString() }, Modifier.fillMaxWidth().padding(top = 6.dp))
                TextFieldRow("Note (optional)", note) { note = it }
                Button(onClick = { vm.add(name, severity, note, LocalDate.parse(date)); name = ""; note = "" }, enabled = name.isNotBlank(),
                    modifier = Modifier.padding(top = 8.dp)) { Text("Save") }
            }
        }
        val counts = symptoms.filter { LocalDate.parse(it.date) >= LocalDate.now().minusDays(90) }.groupingBy { it.name }.eachCount().entries.sortedByDescending { it.value }
        if (counts.isNotEmpty()) item {
            SectionCard("Last 90 days") { counts.take(6).forEach { (n, c) -> KeyValue(n, "$c ${if (c == 1) "day" else "days"}") } }
        }
        if (symptoms.isNotEmpty()) item {
            SectionCard("History") {
                symptoms.take(30).forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${s.name} · ${listOf("", "mild", "moderate", "bad")[s.severity.coerceIn(1, 3)]}", fontWeight = FontWeight.Medium)
                            Note(s.date + (s.note?.let { " · $it" } ?: ""))
                        }
                        IconButton(onClick = { vm.delete(s.id) }) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                }
            }
        }
        item {
            SectionCard("Period tracking") {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Track periods", Modifier.weight(1f)); Switch(track, { vm.setTrack(it) }) }
                if (track) {
                    CycleMath.predict(starts, LocalDate.now())?.let { p ->
                        KeyValue("Next expected", "${p.next} (in ${p.daysAway} days)", bold = true)
                        KeyValue("Average cycle", "${p.averageLength} days")
                    }
                    var start by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DateField("Started", LocalDate.parse(start), { start = it.toString() }, Modifier.weight(1f))
                        TextButton(onClick = { vm.addStart(LocalDate.parse(start)) }) { Text("Add") }
                    }
                    starts.reversed().take(8).forEach { d ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(d.toString(), Modifier.weight(1f))
                            IconButton(onClick = { vm.deleteStart(d) }) { Icon(Icons.Outlined.Delete, "Delete") }
                        }
                    }
                } else Note("Off. Turn it on to log start dates and see the next expected date.")
            }
        }
        item { Note("Encrypted on this phone and never sent to any AI or the cloud.") }
    }
}
