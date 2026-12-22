package app.openfriday.health.ui

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlassButton as FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.R
import app.openfriday.core.db.HealthDailyEntity
import app.openfriday.core.db.HealthDao
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.core.security.SecureStore
import app.openfriday.health.LabReport
import app.openfriday.health.SleepCoach
import app.openfriday.health.Streaks
import app.openfriday.health.formatMinutes
import app.openfriday.health.data.exerciseName
import app.openfriday.ui.MainActivity
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.TileRow
import app.openfriday.ui.common.TileValue
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

private val zone get() = ZoneId.systemDefault()
private val dayFmt = DateTimeFormatter.ofPattern("d MMM")
private val timeFmt = DateTimeFormatter.ofPattern("h:mm a")

// ---------------------------------------------------------------- Sleep coach

fun nightsOf(days: List<HealthDailyEntity>): List<SleepCoach.Night> = days.map { d ->
    fun clock(ms: Long?) = ms?.let { SleepCoach.clockMin(Instant.ofEpochMilli(it).atZone(zone).toLocalTime()) }
    SleepCoach.Night(LocalDate.parse(d.date), clock(d.sleepStart), clock(d.sleepEnd), d.sleepMin, d.deepMin, d.remMin, d.awakeMin)
}

/** Bedtime nudge: a notification 30 minutes before the suggested bedtime, every night. */
object BedtimeNudge {
    private fun prefs(c: Context) = c.getSharedPreferences("sleep_coach", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("nudge", false)
    fun bedtime(c: Context): LocalTime? = prefs(c).getInt("bed", -1).takeIf { it >= 0 }?.let { LocalTime.of(it / 60, it % 60) }

    fun set(c: Context, on: Boolean) { prefs(c).edit().putBoolean("nudge", on).apply(); schedule(c) }
    fun remember(c: Context, bed: LocalTime) {
        if (bedtime(c) == bed) return
        prefs(c).edit().putInt("bed", bed.hour * 60 + bed.minute).apply(); schedule(c)
    }

    private fun pending(c: Context) = PendingIntent.getBroadcast(c, 64_000, Intent(c, BedtimeReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        am.cancel(pending(c))
        val bed = bedtime(c) ?: return
        if (!enabled(c)) return
        val now = LocalDateTime.now()
        var at = now.toLocalDate().atTime(bed).minusMinutes(30)
        if (!at.isAfter(now)) at = at.plusDays(1)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(zone).toInstant().toEpochMilli(), pending(c))
    }
}

class BedtimeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        BedtimeNudge.schedule(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val bed = BedtimeNudge.bedtime(context) ?: return
        val open = PendingIntent.getActivity(context, 64_001,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "health").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, Notifier.channelId(context, Notifier.Channel.REMINDERS))
            .setSmallIcon(R.drawable.ic_stat_friday)
            .setContentTitle("Wind down for bed")
            .setContentText("Lights out at ${bed.format(timeFmt)} keeps your sleep on track. Screens off soon.")
            .setContentIntent(open).setAutoCancel(true).build()
        NotificationManagerCompat.from(context).notify(64_002, n)
    }
}

@Composable
fun SleepCoachTile(days: List<HealthDailyEntity>, goalMin: Int) {
    val context = LocalContext.current
    val recent = remember(days) { days.takeLast(14) }
    val advice = remember(recent, goalMin) { SleepCoach.advise(nightsOf(recent), goalMin) }
    var nudge by remember { mutableStateOf(BedtimeNudge.enabled(context)) }
    LaunchedEffect(advice.suggestedBedtime) { advice.suggestedBedtime?.let { BedtimeNudge.remember(context, it) } }
    if (advice.avgSleepMin == null && advice.tips.isEmpty()) return
    Tile(Modifier.fillMaxWidth(), title = "Sleep coach", color = TileColors.Indigo, art = Icons.Outlined.Bedtime) {
        advice.suggestedBedtime?.let { TileValue(it.format(timeFmt), "suggested bedtime", big = false) }
        advice.avgSleepMin?.let { Text("Average ${formatMinutes(it)} a night over 2 weeks" + (advice.consistencyMin?.let { c -> ", bedtime varies by about ${formatMinutes(c)}" } ?: ""), style = MaterialTheme.typography.bodyMedium) }
        advice.tips.take(3).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp)) }
        if (advice.suggestedBedtime != null) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Text("Remind me 30 min before", Modifier.weight(1f))
            Switch(nudge, { nudge = it; BedtimeNudge.set(context, it) })
        }
    }
}

// ---------------------------------------------------------------- Workouts and meals

@Serializable data class Meal(val id: Long, val at: Long, val label: String, val kcal: Int? = null, val photo: Boolean = false)

@HiltViewModel
class FitnessViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: HealthDao,
    private val store: SecureStore,
    private val keys: DatabaseKeyStore,
) : ViewModel() {
    data class Workout(val name: String, val start: Long, val minutes: Long, val kcal: Double?)
    val streak = MutableStateFlow(Streaks.Streak(0, 0, 0))
    val workouts = MutableStateFlow<List<Workout>>(emptyList())
    val meals = MutableStateFlow<List<Meal>>(emptyList())
    private val dir get() = File(context.noBackupFilesDir, "meals").apply { mkdirs() }

    init { load() }

    fun load() = viewModelScope.launch(Dispatchers.IO) {
        val from = LocalDate.now().minusDays(365)
        val sessions = dao.allWorkouts().filter { it.start >= from.atStartOfDay(zone).toInstant().toEpochMilli() }
        val manual = dao.logsSince("WORKOUT", from.atStartOfDay(zone).toInstant().toEpochMilli())
        val active = sessions.map { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }.toMutableSet()
        active += manual.map { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
        dao.dailySince(from.toString()).filter { (it.exerciseMin ?: 0) >= 20 }.forEach { active += LocalDate.parse(it.date) }
        streak.value = Streaks.compute(active, LocalDate.now())
        workouts.value = (sessions.map { Workout(exerciseName(it.type, it.title), it.start, (it.end - it.start) / 60_000, it.kcal) } +
            manual.map { Workout(it.note ?: "Workout", it.at, it.value.toLong(), null) }).sortedByDescending { it.start }.take(40)
        meals.value = store.list(MEALS, Meal.serializer()).sortedByDescending { it.at }
    }

    fun logWorkout(name: String, minutes: Int) = viewModelScope.launch {
        dao.insertLog(app.openfriday.core.db.HealthLogEntity(type = "WORKOUT", value = minutes.toDouble(), note = name.ifBlank { "Workout" }))
        load()
    }

    fun addMeal(label: String, kcal: Int?, photo: Uri?) = viewModelScope.launch(Dispatchers.IO) {
        val m = Meal(System.currentTimeMillis(), System.currentTimeMillis(), label.ifBlank { "Meal" }, kcal, photo != null)
        photo?.let { uri -> decodeScaled(context, uri, 1280)?.let { bmp ->
            val bytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
            DatabaseKeyStore.writeSafely(File(dir, "${m.id}.bin"), keys.encrypt(bytes))
        } }
        store.update(MEALS, Meal.serializer()) { it + m }
        load()
    }

    fun deleteMeal(m: Meal) = viewModelScope.launch(Dispatchers.IO) {
        File(dir, "${m.id}.bin").delete()
        store.update(MEALS, Meal.serializer()) { l -> l.filter { it.id != m.id } }
        load()
    }

    fun photo(m: Meal): Bitmap? = if (!m.photo) null else runCatching {
        val b = keys.decrypt(File(dir, "${m.id}.bin").readBytes()); BitmapFactory.decodeByteArray(b, 0, b.size)
    }.getOrNull()

    private companion object { const val MEALS = "meal_log" }
}

internal fun decodeScaled(context: Context, uri: Uri, max: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > max) sample *= 2
    return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FitnessScreen(nav: NavController, vm: FitnessViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val streak by vm.streak.collectAsState()
    val workouts by vm.workouts.collectAsState()
    val meals by vm.meals.collectAsState()
    var dialog by remember { mutableStateOf<String?>(null) }
    var mealPhoto by remember { mutableStateOf<Uri?>(null) }
    val photoFile = remember { File(File(context.cacheDir, "meals").apply { mkdirs() }, "meal.jpg") }
    val photoUri = remember { FileProvider.getUriForFile(context, "app.openfriday.files", photoFile) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) { mealPhoto = photoUri; dialog = "meal" } }
    val today = LocalDate.now()
    val kcalToday = meals.filter { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == today }.mapNotNull { it.kcal }.sum()

    Scaffold(topBar = {
        TopAppBar(title = { Text("Workouts and meals") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                TileRow {
                    Tile(Modifier.weight(1f).fillMaxSize(), title = "Streak", color = TileColors.Orange, art = Icons.Outlined.LocalFireDepartment) {
                        TileValue("${streak.current} day" + if (streak.current == 1) "" else "s", "best ${streak.best}")
                    }
                    Tile(Modifier.weight(1f).fillMaxSize(), title = "This week", color = TileColors.Green, art = Icons.Outlined.FitnessCenter) {
                        TileValue("${streak.thisWeek}", "active days")
                    }
                }
            }
            item {
                Text("A day counts when the watch logs a workout, you exercise 20+ minutes, or you log one here.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item { Button(onClick = { dialog = "workout" }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Outlined.FitnessCenter, null); Text("  Log a workout") } }
            if (workouts.isNotEmpty()) item {
                Tile(Modifier.fillMaxWidth(), title = "Recent workouts") {
                    workouts.take(10).forEach { w ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(w.name, fontWeight = FontWeight.Medium)
                                Text(Instant.ofEpochMilli(w.start).atZone(zone).format(dayFmt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("${w.minutes} min" + (w.kcal?.let { " · %.0f kcal".format(it) } ?: ""))
                        }
                    }
                }
            }
            item {
                Tile(Modifier.fillMaxWidth(), title = "Meals today", color = TileColors.Teal, art = Icons.Outlined.Restaurant) {
                    TileValue(if (kcalToday > 0) "%,d kcal".format(kcalToday) else "${meals.count { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == today }} meals",
                        "photos stay encrypted on this phone")
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { camera.launch(photoUri) }, modifier = Modifier.weight(1f)) { Icon(Icons.Outlined.CameraAlt, null); Text("  Snap meal") }
                    FilledTonalButton(onClick = { mealPhoto = null; dialog = "meal" }, modifier = Modifier.weight(1f)) { Text("Log without photo") }
                }
            }
            items(meals.take(30), key = { it.id }) { m -> MealRow(m, vm) }
        }
    }

    when (dialog) {
        "workout" -> {
            var name by remember { mutableStateOf("") }
            var mins by remember { mutableStateOf("30") }
            AlertDialog(onDismissRequest = { dialog = null }, title = { Text("Log a workout") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("What (e.g. Gym, Yoga, Walk)") }, singleLine = true)
                    OutlinedTextField(mins, { mins = it.filter(Char::isDigit) }, label = { Text("Minutes") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                } },
                confirmButton = { TextButton(onClick = { mins.toIntOrNull()?.let { vm.logWorkout(name, it) }; dialog = null }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } })
        }
        "meal" -> {
            var label by remember { mutableStateOf("") }
            var kcal by remember { mutableStateOf("") }
            AlertDialog(onDismissRequest = { dialog = null }, title = { Text(if (mealPhoto != null) "Meal photo saved" else "Log a meal") },
                text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(label, { label = it }, label = { Text("What was it?") }, singleLine = true)
                    OutlinedTextField(kcal, { kcal = it.filter(Char::isDigit) }, label = { Text("Calories (optional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                } },
                confirmButton = { TextButton(onClick = { vm.addMeal(label, kcal.toIntOrNull(), mealPhoto); dialog = null }) { Text("Save") } },
                dismissButton = { TextButton(onClick = { photoFile.delete(); dialog = null }) { Text("Cancel") } })
        }
    }
}

@Composable
private fun MealRow(m: Meal, vm: FitnessViewModel) {
    var bmp by remember(m.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(m.id) { bmp = withContext(Dispatchers.IO) { vm.photo(m) } }
    Tile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            bmp?.let { Image(it.asImageBitmap(), null, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Text(m.label, fontWeight = FontWeight.Medium)
                Text(Instant.ofEpochMilli(m.at).atZone(zone).let { it.format(dayFmt) + ", " + it.format(timeFmt) } + (m.kcal?.let { " · $it kcal" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { vm.deleteMeal(m) }) { Icon(Icons.Outlined.Delete, "Delete") }
        }
    }
}

// ---------------------------------------------------------------- Lab reports

@Serializable data class LabResult(val test: String, val value: Double, val date: String)

@HiltViewModel
class LabViewModel @Inject constructor(@ApplicationContext private val context: Context, private val store: SecureStore) : ViewModel() {
    val results = MutableStateFlow(store.list(KEY, LabResult.serializer()))
    val found = MutableStateFlow<Map<LabReport.Test, Double>?>(null)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    fun read(uri: Uri) = viewModelScope.launch {
        busy.value = true; error.value = null; found.value = null
        val r = runCatching {
            val bmp = withContext(Dispatchers.IO) { decodeScaled(context, uri, 2400) } ?: error("no image")
            val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try { LabReport.parse(rec.process(InputImage.fromBitmap(bmp, 0)).await().text) } finally { rec.close() }
        }
        busy.value = false
        r.onSuccess { if (it.isEmpty()) error.value = "No known tests found. Try a sharper photo of the results page." else found.value = it }
            .onFailure { error.value = "Couldn't read this photo." }
    }

    fun save(values: Map<LabReport.Test, Double>, date: LocalDate) {
        results.value = store.update(KEY, LabResult.serializer()) { old ->
            old.filterNot { o -> o.date == date.toString() && values.keys.any { it.name == o.test } } + values.map { (t, v) -> LabResult(t.name, v, date.toString()) }
        }
        found.value = null
    }

    fun delete(r: LabResult) { results.value = store.update(KEY, LabResult.serializer()) { l -> l.filter { it != r } } }

    private companion object { const val KEY = "lab_results" }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabReportsScreen(nav: NavController, vm: LabViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val results by vm.results.collectAsState()
    val found by vm.found.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val photoFile = remember { File(File(context.cacheDir, "labs").apply { mkdirs() }, "report.jpg") }
    val photoUri = remember { FileProvider.getUriForFile(context, "app.openfriday.files", photoFile) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) vm.read(photoUri) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(vm::read) }
    val byTest = remember(results) {
        results.mapNotNull { r -> runCatching { LabReport.Test.valueOf(r.test) }.getOrNull()?.let { it to r } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, l) -> l.sortedBy { it.date } }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Lab reports") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Tile(Modifier.fillMaxWidth(), title = "Track your blood tests", color = TileColors.Red, art = Icons.Outlined.Science) {
                    Text("Snap the results page. Friday reads sugar, HbA1c, cholesterol, thyroid, vitamins and more on your phone. Values stay encrypted here and are never sent to any AI.")
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { camera.launch(photoUri) }, enabled = !busy, modifier = Modifier.weight(1f)) { Icon(Icons.Outlined.CameraAlt, null); Text("  Photo") }
                    FilledTonalButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.PhotoLibrary, null); Text("  Gallery")
                    }
                }
            }
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            found?.let { f -> item { ReviewFound(f, onSave = { v, d -> photoFile.delete(); vm.save(v, d) }, onCancel = { vm.found.value = null }) } }
            if (byTest.isEmpty() && found == null) item {
                Text("No reports yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            byTest.forEach { (t, list) -> item(key = t.name) { TestTrend(t, list, onDelete = vm::delete) } }
            item {
                Text("Ranges are general adult guides, not a diagnosis. Ask your doctor about your own targets.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ReviewFound(found: Map<LabReport.Test, Double>, onSave: (Map<LabReport.Test, Double>, LocalDate) -> Unit, onCancel: () -> Unit) {
    val edits = remember(found) { found.mapValues { mutableStateOf("%s".format(it.value.toString().removeSuffix(".0"))) } }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    Tile(Modifier.fillMaxWidth(), title = "Check what was read") {
        edits.forEach { (t, s) ->
            OutlinedTextField(s.value, { s.value = it }, label = { Text("${t.label} (${t.unit})") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
        }
        OutlinedTextField(date, { date = it }, label = { Text("Report date (yyyy-mm-dd)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onCancel) { Text("Discard") }
            TextButton(onClick = {
                val d = runCatching { LocalDate.parse(date.trim()) }.getOrDefault(LocalDate.now())
                onSave(edits.mapNotNull { (t, s) -> s.value.trim().toDoubleOrNull()?.let { t to it } }.toMap(), d)
            }) { Text("Save") }
        }
    }
}

@Composable
private fun TestTrend(t: LabReport.Test, list: List<LabResult>, onDelete: (LabResult) -> Unit) {
    val last = list.last()
    val flag = LabReport.flag(t, last.value)
    val prev = list.getOrNull(list.size - 2)
    Tile(Modifier.fillMaxWidth(), title = t.label, color = if (flag != null) TileColors.Orange else TileColors.Green) {
        TileValue("${fmt(last.value)} ${t.unit}", buildString {
            append(LocalDate.parse(last.date).format(dayFmt) + " " + LocalDate.parse(last.date).year)
            flag?.let { append(" · $it") }
            prev?.let { p -> val diff = last.value - p.value; if (diff != 0.0) append(" · ${if (diff > 0) "up" else "down"} ${fmt(kotlin.math.abs(diff))} since ${LocalDate.parse(p.date).format(dayFmt)}") }
        }, big = false)
        val range = listOfNotNull(t.low?.let { "above ${fmt(it)}" }, t.high?.let { "below ${fmt(it)}" }).joinToString(" and ")
        if (range.isNotEmpty()) Text("Typical: $range", style = MaterialTheme.typography.bodySmall)
        if (list.size >= 2) {
            Spacer(Modifier.height(8.dp))
            LineChart(list.map { it.value }, list.map { LocalDate.parse(it.date) }, format = ::fmt, modifier = Modifier.fillMaxWidth().height(110.dp))
        }
        if (list.size > 1) list.reversed().drop(1).take(4).forEach { r ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${LocalDate.parse(r.date).format(dayFmt)} ${LocalDate.parse(r.date).year}: ${fmt(r.value)}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { onDelete(r) }) { Text("Remove") }
            }
        }
    }
}

private fun fmt(v: Double) = if (v % 1.0 == 0.0) "%.0f".format(v) else "%.1f".format(v)
