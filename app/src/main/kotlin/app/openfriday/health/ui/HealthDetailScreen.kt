package app.openfriday.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.db.HealthDailyEntity
import app.openfriday.health.SleepScore
import app.openfriday.health.data.HealthConnectSource
import app.openfriday.health.data.HealthGoals
import app.openfriday.health.data.HealthPrefs
import app.openfriday.health.data.HealthRepository
import app.openfriday.health.formatMinutes
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileBar
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.TileValue
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

enum class HealthMetric(val route: String, val title: String) {
    STEPS("steps", "Steps"), SLEEP("sleep", "Sleep"), WATER("water", "Water"), HEART("heart", "Heart");

    companion object { fun of(s: String?) = entries.firstOrNull { it.route == s } ?: STEPS }
}

@HiltViewModel
class HealthDetailViewModel @Inject constructor(
    private val source: HealthConnectSource,
    repo: HealthRepository,
    prefs: HealthPrefs,
) : ViewModel() {
    val date = MutableStateFlow(LocalDate.now())
    val range = MutableStateFlow(7)
    val intraday = MutableStateFlow<HealthConnectSource.Intraday?>(null)
    val days = repo.observeDays(90).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val goals = prefs.goals.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HealthGoals())

    init { load() }

    fun shift(by: Long) {
        val d = date.value.plusDays(by)
        if (d.isAfter(LocalDate.now()) || d.isBefore(LocalDate.now().minusDays(89))) return
        date.value = d
        load()
    }

    private fun load() = viewModelScope.launch {
        intraday.value = null
        intraday.value = runCatching { source.intraday(date.value) }.getOrNull()
    }
}

private val hm = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
private val dayLabel = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private fun Long.time() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(hm)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthDetailScreen(nav: NavController, metricRoute: String?, vm: HealthDetailViewModel = hiltViewModel()) {
    val metric = HealthMetric.of(metricRoute)
    val date by vm.date.collectAsState()
    val days by vm.days.collectAsState()
    val goals by vm.goals.collectAsState()
    val intra by vm.intraday.collectAsState()
    val range by vm.range.collectAsState()
    val d = days.lastOrNull { it.date == date.toString() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(metric.title) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.shift(-1) }) { Icon(Icons.Filled.ChevronLeft, "Previous day") }
                    Text(if (date == LocalDate.now()) "Today" else date.format(dayLabel), Modifier.weight(1f), textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { vm.shift(1) }, enabled = date.isBefore(LocalDate.now())) { Icon(Icons.Filled.ChevronRight, "Next day") }
                }
            }
            item { Hero(metric, d, goals, intra) }
            when (metric) {
                HealthMetric.STEPS -> {
                    intra?.hourlySteps?.takeIf { it.any { s -> s > 0 } }?.let { h ->
                        item { SectionCard("By hour") { HourBars(h.map { it.toDouble() }) { "%,.0f steps".format(it) }; PeakLine(h) } }
                    }
                    item { Facts(stepFacts(d, goals)) }
                }
                HealthMetric.SLEEP -> {
                    intra?.stages?.takeIf { it.isNotEmpty() }?.let { st -> item { SectionCard("Stages") { Hypnogram(st) } } }
                    item { Facts(sleepFacts(d)) }
                }
                HealthMetric.WATER -> {
                    intra?.water?.takeIf { it.isNotEmpty() }?.let { w ->
                        item {
                            SectionCard("Logged") {
                                w.forEach { (t, ml) ->
                                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                        Text(t.time(), Modifier.weight(1f)); Text("%.0f ml".format(ml), fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }
                    item { Facts(waterFacts(d, intra, goals)) }
                }
                HealthMetric.HEART -> {
                    intra?.heart?.takeIf { it.size >= 2 }?.let { hr -> item { SectionCard("Through the day") { HeartLine(hr) } } }
                    item { Facts(heartFacts(d, intra)) }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(7 to "Week", 30 to "Month", 90 to "3 months").forEach { (n, l) -> FilterChip(range == n, { vm.range.value = n }, label = { Text(l) }) }
                }
            }
            when (metric) {
                HealthMetric.STEPS -> {
                    item { Trend("Steps", days, range, goal = goals.steps.toDouble(), bars = true, unit = { "%,.0f".format(it) }) { it.steps?.toDouble() } }
                    item { Trend("Distance", days, range, bars = true, unit = { "%.1f km".format(it) }) { it.distanceM?.div(1000) } }
                    item { Trend("Active calories", days, range, bars = true, unit = { "%.0f kcal".format(it) }) { it.activeKcal } }
                }
                HealthMetric.SLEEP -> {
                    item { Trend("Sleep", days, range, goal = goals.sleepMin.toDouble(), bars = true, unit = { formatMinutes(it.toInt()) }) { it.sleepMin?.toDouble() } }
                    item { Trend("Sleep score", days, range, bars = false, unit = { "%.0f".format(it) }) { it.sleepScore?.toDouble() } }
                    item { Trend("Deep sleep", days, range, bars = true, unit = { formatMinutes(it.toInt()) }) { it.deepMin?.takeIf { m -> m > 0 }?.toDouble() } }
                    item { Trend("REM sleep", days, range, bars = true, unit = { formatMinutes(it.toInt()) }) { it.remMin?.takeIf { m -> m > 0 }?.toDouble() } }
                }
                HealthMetric.WATER -> item {
                    Trend("Water", days, range, goal = goals.waterMl.toDouble(), bars = true, unit = { "%.1f L".format(it / 1000) }) { it.hydrationMl }
                }
                HealthMetric.HEART -> {
                    item { Trend("Resting heart rate", days, range, bars = false, unit = { "%.0f bpm".format(it) }) { it.restingHr?.toDouble() } }
                    item { Trend("Heart rate variability", days, range, bars = false, unit = { "%.0f ms".format(it) }) { it.hrvMs } }
                    item { Trend("Average heart rate", days, range, bars = false, unit = { "%.0f bpm".format(it) }) { it.avgHr?.toDouble() } }
                    item { Trend("Blood oxygen", days, range, bars = false, unit = { "%.0f%%".format(it) }) { it.spo2Avg } }
                }
            }
            item {
                Text("Read from Health Connect on this phone. Nothing here leaves the device.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Hero(metric: HealthMetric, d: HealthDailyEntity?, goals: HealthGoals, intra: HealthConnectSource.Intraday?) {
    when (metric) {
        HealthMetric.STEPS -> Tile(Modifier.fillMaxWidth(), title = "Steps", color = TileColors.Green, art = Icons.AutoMirrored.Outlined.DirectionsWalk) {
            val s = d?.steps ?: 0
            TileValue("%,d".format(s), "of %,d · %d%%".format(goals.steps, (s * 100 / goals.steps.coerceAtLeast(1)).toInt()))
            Spacer(Modifier.height(10.dp)); TileBar(s.toFloat() / goals.steps, Color.White)
        }
        HealthMetric.SLEEP -> Tile(Modifier.fillMaxWidth(), title = "Sleep", color = TileColors.Indigo, art = Icons.Outlined.Bedtime) {
            TileValue(d?.sleepMin?.let { formatMinutes(it) } ?: "–", d?.sleepScore?.let { "${SleepScore.label(it)} · score $it" } ?: "no sleep recorded")
            if (d?.sleepStart != null && d.sleepEnd != null) Text("${d.sleepStart.time()} – ${d.sleepEnd.time()}", Modifier.padding(top = 4.dp))
        }
        HealthMetric.WATER -> Tile(Modifier.fillMaxWidth(), title = "Water", color = TileColors.Sky, art = Icons.Outlined.WaterDrop) {
            val ml = maxOf(d?.hydrationMl ?: 0.0, intra?.water?.sumOf { it.second } ?: 0.0)
            TileValue("%.2f L".format(ml / 1000), "of %.1f L".format(goals.waterMl / 1000.0))
            Spacer(Modifier.height(10.dp)); TileBar((ml / goals.waterMl).toFloat(), Color.White)
        }
        HealthMetric.HEART -> Tile(Modifier.fillMaxWidth(), title = "Heart", color = TileColors.Pink, art = Icons.Outlined.FavoriteBorder) {
            TileValue(d?.restingHr?.let { "$it bpm" } ?: "–", if (intra?.hasRestingRecord == false && d?.restingHr != null) "resting (while asleep)" else "resting")
        }
    }
}

@Composable
private fun Facts(rows: List<Pair<String, String>>) {
    if (rows.isEmpty()) return
    SectionCard("Details") {
        rows.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(k, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(v, fontWeight = FontWeight.Medium)
            }
        }
    }
}

private fun stepFacts(d: HealthDailyEntity?, g: HealthGoals) = listOfNotNull(
    d?.distanceM?.let { "Distance" to "%.2f km".format(it / 1000) },
    d?.floors?.takeIf { it > 0 }?.let { "Floors climbed" to "%.0f".format(it) },
    d?.activeKcal?.let { "Active calories" to "%.0f kcal".format(it) },
    d?.exerciseMin?.takeIf { it > 0 }?.let { "Workout time" to formatMinutes(it) },
    d?.steps?.let { s -> (g.steps - s).takeIf { it > 0 }?.let { "Left to goal" to "%,d steps".format(it) } },
)

private fun sleepFacts(d: HealthDailyEntity?): List<Pair<String, String>> {
    if (d?.sleepMin == null) return emptyList()
    val total = d.sleepMin.coerceAtLeast(1)
    fun pct(m: Int?) = m?.takeIf { it > 0 }?.let { "${formatMinutes(it)} · ${it * 100 / total}%" }
    return listOfNotNull(
        "Asleep" to formatMinutes(d.sleepMin),
        pct(d.deepMin)?.let { "Deep" to it },
        pct(d.remMin)?.let { "REM" to it },
        pct(d.lightMin)?.let { "Light" to it },
        d.awakeMin?.takeIf { it > 0 }?.let { "Awake" to formatMinutes(it) },
        d.sleepScore?.let { "Score" to "$it (${SleepScore.label(it)})" },
    )
}

private fun waterFacts(d: HealthDailyEntity?, i: HealthConnectSource.Intraday?, g: HealthGoals): List<Pair<String, String>> {
    val ml = maxOf(d?.hydrationMl ?: 0.0, i?.water?.sumOf { it.second } ?: 0.0)
    return listOfNotNull(
        "Glasses (250 ml)" to "%.0f".format(ml / 250),
        (g.waterMl - ml).takeIf { it > 0 }?.let { "Left to goal" to "%.0f ml".format(it) },
        i?.water?.lastOrNull()?.let { "Last drink" to it.first.time() },
    )
}

private fun heartFacts(d: HealthDailyEntity?, i: HealthConnectSource.Intraday?): List<Pair<String, String>> = listOfNotNull(
    d?.avgHr?.let { "Average" to "$it bpm" },
    d?.minHr?.let { "Lowest" to "$it bpm" },
    d?.maxHr?.let { "Highest" to "$it bpm" },
    d?.hrvMs?.let { "HRV" to "%.0f ms".format(it) },
    d?.spo2Avg?.let { "Blood oxygen" to "%.0f%%".format(it) },
    d?.systolic?.let { "Blood pressure" to "%.0f/%.0f".format(it, d.diastolic ?: 0.0) },
    if (i != null && i.heart.isEmpty()) "Heart rate data" to "none in Health Connect for this day" else null,
)

@Composable
private fun PeakLine(h: List<Long>) {
    val peak = h.indices.maxByOrNull { h[it] } ?: return
    val active = h.count { it >= 250 }
    Text("Busiest hour: ${hourName(peak)} (%,d steps) · $active active hours".format(h[peak]),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
}

private fun hourName(h: Int) = when { h == 0 -> "12 AM"; h < 12 -> "$h AM"; h == 12 -> "12 PM"; else -> "${h - 12} PM" }

/** 24 hourly bars; tap one to read it. */
@Composable
private fun HourBars(values: List<Double>, format: (Double) -> String) {
    val bar = MaterialTheme.colorScheme.primary
    var sel by remember(values) { mutableStateOf(values.indices.maxByOrNull { values[it] } ?: 0) }
    Text("${hourName(sel)}: ${format(values.getOrElse(sel) { 0.0 })}", style = MaterialTheme.typography.labelLarge, color = bar)
    Canvas(
        Modifier.fillMaxWidth().height(110.dp).padding(top = 6.dp).pointerInput(values) {
            detectTapGestures { o -> sel = (o.x / (size.width / 24f)).toInt().coerceIn(0, 23) }
        },
    ) {
        val max = values.maxOrNull()?.takeIf { it > 0 } ?: return@Canvas
        val slot = size.width / 24f
        val w = slot * 0.6f
        values.forEachIndexed { i, v ->
            if (v <= 0) return@forEachIndexed
            val h = (v / max * size.height).toFloat().coerceAtLeast(4f)
            drawRoundRect(bar.copy(alpha = if (i == sel) 1f else 0.6f), Offset(i * slot + (slot - w) / 2, size.height - h), Size(w, h), CornerRadius(w / 2.5f))
        }
    }
    HourAxis()
}

@Composable
private fun HourAxis() {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        listOf("12 AM", "6 AM", "12 PM", "6 PM", "").forEach {
            Text(it, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HeartLine(points: List<Pair<Long, Int>>) {
    val line = TileColors.Pink
    val zone = ZoneId.systemDefault()
    val dayStart = Instant.ofEpochMilli(points.first().first).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()
    var sel by remember(points) { mutableStateOf(points.size - 1) }
    val p = points[sel.coerceIn(0, points.size - 1)]
    Text("${p.first.time()}: ${p.second} bpm", style = MaterialTheme.typography.labelLarge, color = line)
    Text("Range ${points.minOf { it.second }}–${points.maxOf { it.second }} bpm", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Canvas(
        Modifier.fillMaxWidth().height(120.dp).padding(top = 6.dp).pointerInput(points) {
            detectTapGestures { o ->
                val t = dayStart + (o.x / size.width * 86_400_000L).toLong()
                sel = points.indices.minByOrNull { kotlin.math.abs(points[it].first - t) } ?: 0
            }
        },
    ) {
        val min = points.minOf { it.second } - 5
        val max = points.maxOf { it.second } + 5
        fun x(t: Long) = ((t - dayStart) / 86_400_000f) * size.width
        fun y(v: Int) = size.height - (v - min).toFloat() / (max - min) * size.height
        val path = Path()
        var prev: Long? = null
        points.forEach { (t, v) ->
            // Gaps longer than 30 minutes (watch off) break the line.
            if (prev == null || t - prev!! > 1_800_000L) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v))
            prev = t
        }
        drawPath(path, line, style = Stroke(width = 4f, cap = StrokeCap.Round))
        drawCircle(line, 8f, Offset(x(p.first), y(p.second)))
    }
    HourAxis()
}

private fun stageInfo(stage: Int): Pair<String, Color>? = when (stage) {
    SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> "Awake" to Color(0xFFF2A65A)
    SleepSessionRecord.STAGE_TYPE_REM -> "REM" to Color(0xFF6FC3F7)
    SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_SLEEPING -> "Light" to Color(0xFF8C9EFF)
    SleepSessionRecord.STAGE_TYPE_DEEP -> "Deep" to Color(0xFF5E35B1)
    else -> null
}

/** Stages as rows (Awake on top, Deep at the bottom) across the night. */
@Composable
private fun Hypnogram(stages: List<Triple<Long, Long, Int>>) {
    val start = stages.minOf { it.first }
    val end = stages.maxOf { it.second }.coerceAtLeast(start + 1)
    val rows = listOf("Awake", "REM", "Light", "Deep")
    Row {
        Column(Modifier.height(132.dp).padding(end = 8.dp), verticalArrangement = Arrangement.SpaceAround) {
            rows.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Canvas(Modifier.weight(1f).height(132.dp)) {
            val rh = size.height / rows.size
            stages.forEach { (s, e, st) ->
                val (name, c) = stageInfo(st) ?: return@forEach
                val r = rows.indexOf(name)
                val x0 = (s - start).toFloat() / (end - start) * size.width
                val x1 = (e - start).toFloat() / (end - start) * size.width
                drawRoundRect(c, Offset(x0, r * rh + rh * 0.15f), Size((x1 - x0).coerceAtLeast(2f), rh * 0.7f), CornerRadius(6f))
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(start.time(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Text(end.time(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.height(8.dp))
    val totals = stages.groupBy { stageInfo(it.third)?.first }.mapValues { (_, l) -> l.sumOf { (it.second - it.first) / 60_000 }.toInt() }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        rows.forEach { n ->
            val m = totals[n] ?: return@forEach
            val c = stageInfo(when (n) { "Awake" -> SleepSessionRecord.STAGE_TYPE_AWAKE; "REM" -> SleepSessionRecord.STAGE_TYPE_REM; "Deep" -> SleepSessionRecord.STAGE_TYPE_DEEP; else -> SleepSessionRecord.STAGE_TYPE_LIGHT })!!.second
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(c))
                Spacer(Modifier.width(4.dp))
                Text("$n ${formatMinutes(m)}", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
