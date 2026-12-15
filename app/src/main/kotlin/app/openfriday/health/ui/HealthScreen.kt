package app.openfriday.health.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.db.HealthDailyEntity
import app.openfriday.health.DayValue
import app.openfriday.health.SleepScore
import app.openfriday.health.Trends
import app.openfriday.health.data.HealthGoals
import app.openfriday.health.data.exerciseName
import app.openfriday.health.formatMinutes
import app.openfriday.portfolio.ui.NumberField
import app.openfriday.portfolio.ui.TextFieldRow
import app.openfriday.ui.common.SectionCard
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val timeFmt = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private fun Long.local() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthScreen(nav: NavController, vm: HealthViewModel = hiltViewModel()) {
    val access by vm.access.collectAsState()
    val days by vm.days.collectAsState()
    val range by vm.rangeDays.collectAsState()
    val goals by vm.goals.collectAsState()
    val workouts by vm.workouts.collectAsState()
    val logs by vm.todayLogs.collectAsState()
    val readiness by vm.readiness.collectAsState()
    val syncing by vm.syncing.collectAsState()
    val background by vm.backgroundGranted.collectAsState()
    val message by vm.message.collectAsState()
    val snack = remember { SnackbarHostState() }
    val context = LocalContext.current
    var dialog by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        vm.refreshAccess(syncAfter = true)
    }

    LaunchedEffect(message) { message?.let { snack.showSnackbar(it); vm.message.value = null } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Health") },
                actions = {
                    IconButton(onClick = { nav.navigate("reminders") }) { Icon(Icons.Outlined.Alarm, "Reminders") }
                    IconButton(onClick = { dialog = "goals" }) { Icon(Icons.Outlined.Flag, "Goals") }
                    if (access == HealthViewModel.Access.GRANTED) IconButton(onClick = { vm.sync() }) { Icon(Icons.Outlined.Refresh, "Refresh") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (syncing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            when (access) {
                HealthViewModel.Access.CHECKING -> {}
                HealthViewModel.Access.UNAVAILABLE -> item {
                    SectionCard("Health Connect isn't available") { Text("This phone doesn't have Health Connect, so health data can't be read.") }
                }
                HealthViewModel.Access.NEEDS_UPDATE -> item {
                    SectionCard("Update Health Connect") {
                        Text("Health Connect needs an update before Openfriday can read your data.")
                        TextButton(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata")))
                        }) { Text("Open Play Store") }
                    }
                }
                HealthViewModel.Access.NOT_GRANTED -> item {
                    SectionCard("Connect your health data") {
                        Text("Openfriday reads steps, sleep, heart, body and vitals from Health Connect, where Samsung Health (your Galaxy Watch) and Google Health save them.")
                        Spacer(Modifier.height(6.dp))
                        Text("Everything stays on this phone. Turn on \"Access in background\" too, so the watch and the morning brief stay current.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { permissionLauncher.launch(vm.source.permissions) }) { Text("Connect Health Connect") }
                    }
                }
                HealthViewModel.Access.GRANTED -> {
                    val today = vm.today(days)
                    item { TodayCard(today, goals, readiness?.let { "Readiness ${it.score}: ${it.text}" }) }
                    item { QuickLog(today, goals, logs.filter { it.type == "WATER" }.sumOf { it.value }, onWater = { vm.logWater(it) }, onWeight = { dialog = "weight" }, onMood = { dialog = "mood" }) }
                    if (!background) item {
                        SectionCard("Keep the watch and brief up to date") {
                            Text("Allow background access so Openfriday can read new data every few hours without opening the app.")
                            TextButton(onClick = { permissionLauncher.launch(vm.source.permissions) }) { Text("Allow") }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(7 to "Week", 30 to "Month", 90 to "3 months").forEach { (d, l) -> FilterChip(range == d, { vm.setRange(d) }, label = { Text(l) }) }
                        }
                    }
                    item { Trend("Steps", days, range, goal = goals.steps.toDouble(), bars = true, unit = { "%,.0f".format(it) }) { it.steps?.toDouble() } }
                    item { Trend("Sleep", days, range, goal = goals.sleepMin.toDouble(), bars = true, unit = { formatMinutes(it.toInt()) }) { it.sleepMin?.toDouble() } }
                    item { Trend("Resting heart rate", days, range, bars = false, unit = { "%.0f bpm".format(it) }) { it.restingHr?.toDouble() } }
                    if (days.any { it.weightG != null }) item { Trend("Weight", days, range, bars = false, unit = { "%.1f kg".format(it) }) { it.weightG?.div(1000.0) } }
                    vitals(days)?.let { v -> item { SectionCard("Latest vitals") { v.forEach { (k, value) -> Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) { Text(k, Modifier.weight(1f)); Text(value) } } } } }
                    if (workouts.isNotEmpty()) {
                        item { Text("Workouts", style = MaterialTheme.typography.titleMedium) }
                        items(workouts, key = { it.id }) { w ->
                            val mins = (w.end - w.start) / 60_000
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(exerciseName(w.type, w.title), fontWeight = FontWeight.SemiBold)
                                Text(
                                    listOfNotNull(
                                        w.start.local().format(dayFmt) + ", " + w.start.local().format(timeFmt),
                                        "$mins min",
                                        w.distanceM?.takeIf { it > 0 }?.let { "%.2f km".format(it / 1000) },
                                        w.kcal?.takeIf { it > 0 }?.let { "%.0f kcal".format(it) },
                                        w.avgHr?.let { "avg $it bpm" },
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    val moods = logs.filter { it.type == "MOOD" || it.type == "MEDICINE" }
                    if (moods.isNotEmpty()) item {
                        SectionCard("Logged today") {
                            moods.forEach { l ->
                                Text(
                                    (if (l.type == "MOOD") "Mood ${moodFaces[l.value.toInt() - 1]}" else "Took ${l.note}") + " at " + l.at.local().format(timeFmt) +
                                        (if (l.type == "MOOD" && !l.note.isNullOrBlank()) ": ${l.note}" else ""),
                                )
                            }
                        }
                    }
                    item {
                        val last = vm.lastSync.collectAsState().value
                        Text(
                            "Data from Health Connect" + (last?.let { ", updated " + it.local().format(timeFmt) } ?: "") +
                                ". Samsung Health sends watch data when the watch syncs.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    when (dialog) {
        "weight" -> {
            var kg by rememberSaveable { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Log weight") },
                text = { NumberField("Weight (kg)", kg, { kg = it }) },
                confirmButton = { TextButton(enabled = (kg.toDoubleOrNull() ?: 0.0) in 20.0..300.0, onClick = { vm.logWeight(kg.toDouble()); dialog = null }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }
        "mood" -> {
            var mood by rememberSaveable { mutableStateOf(3) }
            var note by rememberSaveable { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("How do you feel?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            moodFaces.forEachIndexed { i, f -> FilterChip(mood == i + 1, { mood = i + 1 }, label = { Text(f) }) }
                        }
                        TextFieldRow("Note (optional)", note) { note = it }
                    }
                },
                confirmButton = { TextButton(onClick = { vm.logMood(mood, note.ifBlank { null }); dialog = null }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }
        "goals" -> {
            var steps by rememberSaveable { mutableStateOf(goals.steps.toString()) }
            var sleepH by rememberSaveable { mutableStateOf("%.1f".format(goals.sleepMin / 60.0)) }
            var water by rememberSaveable { mutableStateOf(goals.waterMl.toString()) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Daily goals") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberField("Steps", steps, { steps = it })
                        NumberField("Sleep (hours)", sleepH, { sleepH = it })
                        NumberField("Water (ml)", water, { water = it })
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        vm.setGoals(HealthGoals(
                            steps = steps.toDoubleOrNull()?.toLong() ?: goals.steps,
                            sleepMin = sleepH.toDoubleOrNull()?.let { (it * 60).toInt() } ?: goals.sleepMin,
                            waterMl = water.toDoubleOrNull()?.toInt() ?: goals.waterMl,
                        ))
                        dialog = null
                    }) { Text("Save") }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }
    }
}

val moodFaces = listOf("😣", "🙁", "😐", "🙂", "😄")

@Composable
private fun TodayCard(d: HealthDailyEntity?, goals: HealthGoals, readiness: String?) {
    SectionCard("Today") {
        val steps = d?.steps ?: 0
        Row(verticalAlignment = Alignment.Bottom) {
            Text("%,d".format(steps), style = MaterialTheme.typography.headlineMedium)
            Text("  of %,d steps".format(goals.steps), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(progress = { (steps.toFloat() / goals.steps).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth()) {
            Stat("Sleep", d?.sleepMin?.let { formatMinutes(it) } ?: "–", d?.sleepScore?.let { "$it · ${SleepScore.label(it)}" }, Modifier.weight(1f))
            Stat("Resting HR", d?.restingHr?.let { "$it bpm" } ?: "–", d?.hrvMs?.let { "HRV %.0f ms".format(it) }, Modifier.weight(1f))
            Stat("Active", d?.exerciseMin?.let { "$it min" } ?: "–", d?.activeKcal?.let { "%.0f kcal".format(it) }, Modifier.weight(1f))
        }
        if (d?.sleepStart != null && d.sleepEnd != null) {
            Text("Slept ${d.sleepStart.local().format(timeFmt)} to ${d.sleepEnd.local().format(timeFmt)}" +
                (if ((d.deepMin ?: 0) + (d.remMin ?: 0) > 0) " · deep ${formatMinutes(d.deepMin ?: 0)}, REM ${formatMinutes(d.remMin ?: 0)}" else ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
        readiness?.let { Text(it, modifier = Modifier.padding(top = 6.dp), fontWeight = FontWeight.Medium) }
    }
}

@Composable
private fun Stat(label: String, value: String, sub: String?, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
        sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun QuickLog(d: HealthDailyEntity?, goals: HealthGoals, loggedWater: Double, onWater: (Double) -> Unit, onWeight: () -> Unit, onMood: () -> Unit) {
    SectionCard("Log") {
        val water = maxOf(d?.hydrationMl ?: 0.0, loggedWater)
        Text("Water ${"%.0f".format(water)} of ${goals.waterMl} ml")
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(progress = { (water / goals.waterMl).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onWater(250.0) }) { Text("+250 ml") }
            OutlinedButton(onClick = { onWater(500.0) }) { Text("+500 ml") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onWeight) { Text("Weight") }
            OutlinedButton(onClick = onMood) { Text("Mood") }
        }
    }
}

@Composable
private fun Trend(
    title: String,
    days: List<HealthDailyEntity>,
    range: Int,
    goal: Double? = null,
    bars: Boolean,
    unit: (Double) -> String,
    pick: (HealthDailyEntity) -> Double?,
) {
    val today = LocalDate.now()
    val values = days.mapNotNull { d -> pick(d)?.let { DayValue(LocalDate.parse(d.date), it) } }
    val series = Trends.daily(values, today.minusDays(range.toLong() - 1), today).map { it.second }
    val inRange = series.filterNotNull()
    SectionCard(title) {
        if (inRange.isEmpty()) {
            Text("No data yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@SectionCard
        }
        val avg = inRange.average()
        val wow = Trends.weekOverWeekPct(values, today)
        Text("Average ${unit(avg)}" + (wow?.let { " · %+.0f%% vs last week".format(it) } ?: ""), style = MaterialTheme.typography.bodyMedium)
        if (goal != null) {
            val streak = Trends.streak(values, goal, today)
            if (streak >= 2) Text("$streak days in a row at goal", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        Spacer(Modifier.height(8.dp))
        if (bars) BarChart(series, goal) else LineChart(series)
    }
}

private fun vitals(days: List<HealthDailyEntity>): List<Pair<String, String>>? {
    fun <T> last(f: (HealthDailyEntity) -> T?): Pair<String, T>? = days.lastOrNull { f(it) != null }?.let { it.date to f(it)!! }
    fun when_(date: String) = LocalDate.parse(date).let { if (it == LocalDate.now()) "today" else it.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)) }
    val out = listOfNotNull(
        last { it.spo2Avg }?.let { (d, v) -> "Blood oxygen" to "%.0f%% (${when_(d)})".format(v) },
        last { it.systolic }?.let { (d, v) -> "Blood pressure" to "%.0f/%.0f (${when_(d)})".format(v, days.last { it.date == d }.diastolic ?: 0.0) },
        last { it.glucoseMmol }?.let { (d, v) -> "Blood glucose" to "%.0f mg/dL (${when_(d)})".format(v * 18.0) },
        last { it.bodyFatPct }?.let { (d, v) -> "Body fat" to "%.1f%% (${when_(d)})".format(v) },
    )
    return out.ifEmpty { null }
}
