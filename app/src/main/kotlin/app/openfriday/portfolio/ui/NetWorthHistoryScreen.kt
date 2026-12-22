package app.openfriday.portfolio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.db.NetWorthSnapshotEntity
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.money
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Net worth over months: a big chart with ranges and a month-by-month table of changes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetWorthHistoryScreen(nav: NavController, vm: InvestViewModel = hiltViewModel()) {
    val all by vm.history.collectAsState()
    var months by rememberSaveable { mutableIntStateOf(12) }
    val from = if (months == 0) "" else LocalDate.now().minusMonths(months.toLong()).toString()
    val points = all.filter { it.date >= from }
    fun nw(s: NetWorthSnapshotEntity) = s.assetsPaise - s.liabilitiesPaise
    val monthly = all.groupBy { YearMonth.parse(it.date.take(7)) }.toSortedMap().map { (m, l) -> m to nw(l.maxBy { it.date }) }
    val rows = monthly.mapIndexed { i, (m, v) -> Triple(m, v, if (i > 0) v - monthly[i - 1].second else null) }.reversed()

    Scaffold(topBar = {
        TopAppBar(title = { Text("Net worth history") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Tile(Modifier.fillMaxWidth(), title = "Net worth", color = TileColors.Purple, art = Icons.Outlined.ShowChart) {
                    val last = points.lastOrNull()
                    Text(last?.let { money(nw(it)) } ?: "–", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
                    if (points.size >= 2) {
                        val change = nw(points.last()) - nw(points.first())
                        Text((if (change >= 0) "▲ " else "▼ ") + money(kotlin.math.abs(change)) + " over this period", style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(3 to "3M", 6 to "6M", 12 to "1Y", 0 to "All").forEach { (m, l) ->
                            FilterChip(months == m, { months = m }, label = { Text(l) })
                        }
                    }
                    if (points.size >= 2) BigChart(points.map { nw(it).toFloat() })
                    else Text("The chart fills in as prices refresh each day.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                }
            }
            if (rows.isNotEmpty()) item { Text("Month by month", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp)) }
            items(rows, key = { it.first.toString() }) { (m, v, change) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(m.format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)), Modifier.weight(1f))
                    Text(money(v), Modifier.padding(end = 12.dp), fontWeight = FontWeight.Medium)
                    Text(change?.let { (if (it >= 0) "+" else "−") + money(kotlin.math.abs(it)) } ?: "",
                        color = when { change == null -> Color.Unspecified; change >= 0 -> TileColors.Green; else -> MaterialTheme.colorScheme.error })
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }
    }
}

@Composable
private fun BigChart(values: List<Float>) {
    Canvas(Modifier.fillMaxWidth().height(160.dp).padding(top = 12.dp)) {
        val min = values.min(); val max = values.max().let { if (it == min) min + 1 else it }
        fun pt(i: Int, v: Float) = Offset(size.width * i / (values.size - 1), size.height - (v - min) / (max - min) * size.height * 0.9f - size.height * 0.05f)
        val line = Path().apply { values.forEachIndexed { i, v -> val p = pt(i, v); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
        val fill = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        drawPath(fill, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.35f), Color.Transparent)))
        drawPath(line, Color.White, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
    }
}
