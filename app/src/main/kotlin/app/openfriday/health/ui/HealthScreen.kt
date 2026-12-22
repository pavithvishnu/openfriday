package app.openfriday.health.ui

import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.LocalFireDepartment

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
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassButton as OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.Pool
import androidx.compose.material.icons.outlined.SelfImprovement
import androidx.compose.material.icons.outlined.WaterDrop
import app.openfriday.ui.common.GlassButton as FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
                },
            )
        },
        snackbarHost = { app.openfriday.ui.common.FridaySnackbarHost(snack) },
    ) { pad ->
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing = syncing, onRefresh = { if (access == HealthViewModel.Access.GRANTED) vm.sync() }, modifier = Modifier.fillMaxSize().padding(pad)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + app.openfriday.ui.common.LocalBarInset.current), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                        val water = maxOf(today?.hydrationMl ?: 0.0, logs.filter { it.type == "WATER" }.sumOf { it.value })
                        item { TodayCard(today, goals, readiness?.score, readiness?.text?.replaceFirstChar { it.uppercase() }, water) { nav.navigate("health_detail/$it") } }
                        item { QuickLog(onWater = { vm.logWater(it) }, onWeight = { dialog = "weight" }, onMood = { dialog = "mood" }) }
                        item { WeeklyTile(vm) }
                        item { SleepCoachTile(days, goals.sleepMin) }
                        item {
                            app.openfriday.ui.common.TileRow {
                                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxSize(), title = "Workouts and meals", color = app.openfriday.ui.common.TileColors.Orange,
                                    art = Icons.Outlined.FitnessCenter, onClick = { nav.navigate("fitness") }) { Text("Streaks and meal photos") }
                                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxSize(), title = "Lab reports", color = app.openfriday.ui.common.TileColors.Red,
                                    art = Icons.Outlined.Science, onClick = { nav.navigate("lab_reports") }) { Text("Sugar, cholesterol and more") }
                            }
                        }
                        item {
                            app.openfriday.ui.common.TileRow {
                                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxSize(), title = "Mood", color = app.openfriday.ui.common.TileColors.Purple,
                                    art = Icons.Outlined.Mood, onClick = { nav.navigate("mood") }) { Text("Check in and see what helps") }
                                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxSize(), title = "Screen time", color = app.openfriday.ui.common.TileColors.Indigo,
                                    art = Icons.Outlined.PhoneAndroid, onClick = { nav.navigate("screen_sleep") }) { Text("Phone use vs sleep") }
                            }
                        }
                        item {
                            app.openfriday.ui.common.TileRow {
                                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxSize(), title = "Symptoms", color = app.openfriday.ui.common.TileColors.Pink,
                                    art = Icons.Outlined.Healing, onClick = { nav.navigate("symptoms") }) { Text("Symptoms and cycle") }
                                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxSize(), title = "Habits", color = app.openfriday.ui.common.TileColors.Orange,
                                    art = Icons.Outlined.LocalFireDepartment, onClick = { nav.navigate("habits") }) { Text("Streaks, also on the watch") }
                            }
                        }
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
                        if (workouts.isNotEmpty()) item {
                            var all by rememberSaveable { mutableStateOf(false) }
                            val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
                            val week = workouts.filter { it.start >= weekAgo }
                            SectionCard {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text("Workouts", style = MaterialTheme.typography.titleMedium)
                                        Text("This week: ${week.size} · ${week.sumOf { (it.end - it.start) / 60_000 }} min",
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                (if (all) workouts else workouts.take(5)).forEachIndexed { i, w ->
                                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                    val mins = (w.end - w.start) / 60_000
                                    val name = exerciseName(w.type, w.title)
                                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
                                            Icon(workoutIcon(name), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(name, fontWeight = FontWeight.Medium)
                                            Text(w.start.local().format(dayFmt) + ", " + w.start.local().format(timeFmt), style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text("$mins min", fontWeight = FontWeight.Medium)
                                            Text(listOfNotNull(
                                                w.kcal?.takeIf { it >= 1 }?.let { "%.0f kcal".format(it) },
                                                w.avgHr?.let { "♥ $it" },
                                            ).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                if (workouts.size > 5) TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Show all ${workouts.size}") }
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
                                modifier = Modifier.padding(bottom = 80.dp),
                            )
                        }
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

private fun workoutIcon(name: String) = name.lowercase().let { n ->
    when {
        "walk" in n || "hik" in n -> Icons.AutoMirrored.Outlined.DirectionsWalk
        "run" in n -> Icons.AutoMirrored.Outlined.DirectionsRun
        "cycl" in n || "bik" in n -> Icons.AutoMirrored.Outlined.DirectionsBike
        "swim" in n -> Icons.Outlined.Pool
        "yoga" in n || "stretch" in n || "pilates" in n -> Icons.Outlined.SelfImprovement
        "clean" in n || "house" in n -> Icons.Outlined.CleaningServices
        else -> Icons.Outlined.FitnessCenter
    }
}

val moodFaces = listOf("😣", "🙁", "😐", "🙂", "😄")

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TodayCard(d: HealthDailyEntity?, goals: HealthGoals, readinessScore: Int?, readiness: String?, water: Double, open: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val sc = readinessScore
    // Hero colours follow readiness: green when rested, amber when so-so, coral when run down.
    val (c1, c2) = when {
        sc == null -> Color(0xFF455A64) to Color(0xFF263238)
        sc >= 70 -> Color(0xFF00897B) to Color(0xFF1B5E20)
        sc >= 50 -> Color(0xFFF9A825) to Color(0xFFEF6C00)
        else -> Color(0xFFE53935) to Color(0xFF8E24AA)
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(scheme.surfaceContainerLow),
    ) {
        // Readiness hero
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(c1, c2)))
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    val stroke = size.minDimension * 0.1f
                    val inset = stroke / 2
                    val arc = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
                    val o = androidx.compose.ui.geometry.Offset(inset, inset)
                    val st = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    drawArc(Color.White.copy(alpha = 0.25f), 135f, 270f, false, o, arc, style = st)
                    drawArc(Color.White, 135f, 270f * ((sc ?: 0) / 100f).coerceIn(0f, 1f), false, o, arc, style = st)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(sc?.toString() ?: "–", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Color.White)
                    Text("ready", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f))
                }
            }
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text("TODAY", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.75f), letterSpacing = androidx.compose.ui.unit.TextUnit(1.5f, androidx.compose.ui.unit.TextUnitType.Sp))
                Text(readiness ?: "Sync your watch to see readiness", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = Color.White)
                if (d?.sleepStart != null && d.sleepEnd != null) {
                    Text("Slept ${d.sleepStart.local().format(timeFmt)} – ${d.sleepEnd.local().format(timeFmt)}",
                        style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.padding(top = 4.dp))
                }
            }
        }

        // Goal tiles
        val steps = d?.steps ?: 0
        val T = app.openfriday.ui.common.TileColors
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            app.openfriday.ui.common.TileRow {
                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxHeight(), title = "Steps", color = T.Green, art = Icons.AutoMirrored.Outlined.DirectionsWalk, onClick = { open("steps") }) {
                    Spacer(Modifier.height(14.dp))
                    app.openfriday.ui.common.TileValue("%,d".format(steps), "of %,d".format(goals.steps), big = false)
                    Spacer(Modifier.height(10.dp))
                    app.openfriday.ui.common.TileBar(steps.toFloat() / goals.steps, Color.White)
                }
                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxHeight(), title = "Sleep", color = T.Indigo, art = Icons.Outlined.Bedtime, onClick = { open("sleep") }) {
                    Spacer(Modifier.height(14.dp))
                    app.openfriday.ui.common.TileValue(d?.sleepMin?.let { formatMinutes(it) } ?: "–", d?.sleepScore?.let { "${SleepScore.label(it)} · $it" } ?: "last night", big = false)
                    Spacer(Modifier.height(10.dp))
                    app.openfriday.ui.common.TileBar((d?.sleepMin ?: 0).toFloat() / goals.sleepMin, Color.White)
                }
            }
            app.openfriday.ui.common.TileRow {
                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxHeight(), title = "Water", color = T.Sky, art = Icons.Outlined.WaterDrop, onClick = { open("water") }) {
                    Spacer(Modifier.height(14.dp))
                    app.openfriday.ui.common.TileValue("${"%.1f".format(water / 1000)} L", "of ${"%.1f".format(goals.waterMl / 1000.0)} L", big = false)
                    Spacer(Modifier.height(10.dp))
                    app.openfriday.ui.common.TileBar((water / goals.waterMl).toFloat(), Color.White)
                }
                app.openfriday.ui.common.Tile(Modifier.weight(1f).fillMaxHeight(), title = "Heart", color = T.Pink, art = Icons.Outlined.FavoriteBorder, onClick = { open("heart") }) {
                    Spacer(Modifier.height(14.dp))
                    app.openfriday.ui.common.TileValue(d?.restingHr?.let { "$it bpm" } ?: d?.avgHr?.let { "$it bpm" } ?: "–", if (d?.restingHr == null && d?.avgHr != null) "average" else "resting", big = false)
                    d?.hrvMs?.let { Text("HRV %.0f ms".format(it), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
                }
            }
        }

        // Vitals: only what we actually have.
        val chips = buildList {
            d?.restingHr?.let { add("♥ $it bpm resting") }
            d?.hrvMs?.let { add("HRV %.0f ms".format(it)) }
            d?.activeKcal?.let { add("🔥 %.0f kcal".format(it)) }
            d?.exerciseMin?.takeIf { it > 0 }?.let { add("⏱ $it min active") }
            if ((d?.deepMin ?: 0) > 0) add("Deep ${formatMinutes(d?.deepMin ?: 0)}")
            if ((d?.remMin ?: 0) > 0) add("REM ${formatMinutes(d?.remMin ?: 0)}")
        }
        if (chips.isNotEmpty()) {
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                chips.forEach { c ->
                    Text(c, style = MaterialTheme.typography.labelLarge, color = scheme.onSurface,
                        modifier = Modifier.clip(RoundedCornerShape(50)).background(scheme.surfaceContainerHighest).padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun GoalTile(progress: Float, colour: Color, icon: androidx.compose.ui.graphics.vector.ImageVector, value: String, label: String, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(colour.copy(alpha = 0.10f)).padding(vertical = 14.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
            Ring(progress, colour, Modifier.fillMaxSize())
            Icon(icon, null, tint = colour, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Text("${(progress.coerceAtLeast(0f) * 100).toInt().coerceAtMost(999)}%", style = MaterialTheme.typography.labelSmall, color = colour, fontWeight = FontWeight.Bold)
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
private fun QuickLog(onWater: (Double) -> Unit, onWeight: () -> Unit, onMood: () -> Unit) {
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { FilledTonalButton(onClick = { onWater(250.0) }) { Icon(Icons.Outlined.WaterDrop, null, Modifier.size(18.dp)); Text("  +250 ml") } }
        item { FilledTonalButton(onClick = { onWater(500.0) }) { Icon(Icons.Outlined.WaterDrop, null, Modifier.size(18.dp)); Text("  +500 ml") } }
        item { OutlinedButton(onClick = onWeight) { Icon(Icons.Outlined.MonitorWeight, null, Modifier.size(18.dp)); Text("  Weight") } }
        item { OutlinedButton(onClick = onMood) { Icon(Icons.Outlined.Mood, null, Modifier.size(18.dp)); Text("  Mood") } }
    }
}

@Composable
internal fun Trend(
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
    val daily = Trends.daily(values, today.minusDays(range.toLong() - 1), today)
    val series = daily.map { it.second }
    val dates = daily.map { it.first }
    val inRange = series.filterNotNull()
    if (inRange.isEmpty()) return
    SectionCard(title) {
        val avg = inRange.average()
        val wow = Trends.weekOverWeekPct(values, today)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(unit(avg), style = MaterialTheme.typography.headlineSmall)
            Text("  daily average", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            wow?.let { Text("%+.0f%% vs last week".format(it), style = MaterialTheme.typography.labelLarge,
                color = if (it >= 0) androidx.compose.ui.graphics.Color(0xFF2E7D32) else MaterialTheme.colorScheme.error) }
        }
        if (goal != null) {
            val streak = Trends.streak(values, goal, today)
            if (streak >= 2) Text("$streak days in a row at goal", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        Spacer(Modifier.height(8.dp))
        if (bars) BarChart(series, dates, goal, unit) else LineChart(series, dates, unit)
        if (bars && goal != null) Text("Dashed line: your goal (${unit(goal)}). Paler bars are below it.", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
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

@Composable
private fun WeeklyTile(vm: HealthViewModel) {
    val lines by vm.weekly.collectAsState()
    val days by vm.days.collectAsState()
    androidx.compose.runtime.LaunchedEffect(days.size) { vm.loadWeekly() }
    if (lines.isEmpty()) return
    app.openfriday.ui.common.Tile(Modifier.fillMaxWidth(), title = "Last 7 days", color = app.openfriday.ui.common.TileColors.Purple,
        art = Icons.Outlined.Insights) {
        lines.forEach { l ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(l.label, style = MaterialTheme.typography.labelMedium)
                Text(l.value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                l.change?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
