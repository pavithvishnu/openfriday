package app.openfriday.portfolio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.db.NetWorthSnapshotEntity
import app.openfriday.finance.Allocation
import app.openfriday.finance.Bucket
import app.openfriday.portfolio.data.ValuedHolding
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.money

val bucketColours = mapOf(
    Bucket.EQUITY to Color(0xFF42A5F5), Bucket.DEBT to Color(0xFF66BB6A), Bucket.GOLD to Color(0xFFFFCA28),
    Bucket.CASH to Color(0xFF90A4AE), Bucket.OTHER to Color(0xFFAB47BC),
)

@Composable
fun gainColour(paise: Long): Color = when {
    paise > 0 -> Color(0xFF2E7D32)
    paise < 0 -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun signedMoney(paise: Long) = (if (paise > 0) "+" else if (paise < 0) "-" else "") + money(kotlin.math.abs(paise))

fun pct(v: Double?) = v?.let { "%+.1f%%".format(it) } ?: "–"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvestScreen(nav: NavController, vm: InvestViewModel = hiltViewModel()) {
    val state by vm.state.collectAsState()
    val history by vm.history.collectAsState()
    val allocation by vm.allocation.collectAsState()
    val target by vm.target.collectAsState()
    val xirr by vm.xirr.collectAsState()
    val sips by vm.sips.collectAsState()
    val refreshing by vm.refreshing.collectAsState()
    val message by vm.message.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Invest") },
                actions = {
                    IconButton(onClick = vm::refresh, enabled = !refreshing) { Icon(Icons.Outlined.Refresh, "Refresh prices") }
                    IconButton(onClick = { nav.navigate("import") }) { Icon(Icons.Outlined.FileUpload, "Import") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        listOf("Goals" to "goals", "Tax view" to "tax", "Loans" to "loans", "Price alerts" to "alerts").forEach { (l, r) ->
                            DropdownMenuItem(text = { Text(l) }, onClick = { menu = false; nav.navigate(r) })
                        }
                        DropdownMenuItem(text = { Text("Target mix") }, onClick = { menu = false; editTarget = true })
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { nav.navigate("addAsset") }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add") })
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (refreshing) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            message?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) } }
            item {
                SectionCard("Net worth") {
                    Text(money(state.netWorthPaise), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("Today ${signedMoney(state.dayChangePaise)}", color = gainColour(state.dayChangePaise))
                        val gain = state.assetsPaise - state.investedPaise
                        Text("Overall ${signedMoney(gain)}", color = gainColour(gain))
                        xirr?.let { Text("XIRR ${"%.1f".format(it * 100)}%") }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("Assets ${money(state.assetsPaise)} · Loans ${money(state.liabilitiesPaise)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (history.size >= 2) {
                        Spacer(Modifier.height(12.dp))
                        NetWorthChart(history)
                    }
                }
            }
            if (state.holdings.isEmpty() && state.liabilities.isEmpty()) {
                item {
                    SectionCard {
                        Text("Add your investments", style = MaterialTheme.typography.titleMedium)
                        Text("Import a CAMS/KFintech CAS PDF for mutual funds, or a holdings export from Groww or INDmoney, " +
                            "or add FDs, gold, crypto, EPF and PPF by hand.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { nav.navigate("import") }) { Text("Import") }
                            TextButton(onClick = { nav.navigate("addAsset") }) { Text("Add by hand") }
                        }
                    }
                }
            }
            if (allocation.isNotEmpty()) item {
                SectionCard("Allocation", onClick = { editTarget = true }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Donut(allocation, Modifier.size(110.dp))
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            allocation.forEach { l ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(10.dp).padding(0.dp)) { Canvas(Modifier.fillMaxSize()) { drawCircle(bucketColours.getValue(l.bucket)) } }
                                    Text(" ${l.bucket.label}", Modifier.weight(1f))
                                    Text("${"%.0f".format(l.pct)}%" + (l.targetPct?.let { " / ${"%.0f".format(it)}%" } ?: ""),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    Allocation.hints(allocation).forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            if (sips.isNotEmpty()) item {
                SectionCard("SIPs") {
                    sips.forEach { s ->
                        val name = state.holdings.firstOrNull { it.holding.id == s.holdingId }?.holding?.name ?: "Fund"
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(money(s.amountPaise) + "  ")
                            Text(if (s.missed) "missed · next ${s.nextDate.dayOfMonth}/${s.nextDate.monthValue}" else "on ${s.nextDate.dayOfMonth}/${s.nextDate.monthValue}",
                                color = if (s.missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            state.holdings.groupBy { it.assetClass }.forEach { (cls, list) ->
                item(key = "h-${cls.name}") {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(cls.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text(money(list.sumOf { it.value.valuePaise }), style = MaterialTheme.typography.titleMedium)
                    }
                }
                items(list, key = { it.holding.id }) { HoldingRow(it) { nav.navigate("holding/${it.holding.id}") } }
            }
            if (state.liabilities.isNotEmpty()) {
                item { Text("Loans", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp).clickable { nav.navigate("loans") }) }
                items(state.liabilities, key = { "l${it.liability.id}" }) { l ->
                    Row(Modifier.fillMaxWidth().clickable { nav.navigate("loans") }.padding(vertical = 8.dp)) {
                        Text(l.liability.name, Modifier.weight(1f))
                        Text("-" + money(l.outstandingPaise), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (editTarget) TargetDialog(target, onDismiss = { editTarget = false }) { vm.setTarget(it); editTarget = false }
}

@Composable
fun HoldingRow(v: ValuedHolding, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(v.holding.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = buildList {
                if (v.holding.units > 0 && v.assetClass.name !in setOf("FD", "RD", "EPF", "PPF", "REAL_ESTATE", "OTHER", "NPS", "CASH")) {
                    add("%,.3f".format(v.holding.units).trimEnd('0').trimEnd('.') + if (v.assetClass.name.contains("GOLD")) " g" else " units")
                }
                v.value.gainPct?.let { add(pct(it)) }
            }.joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(money(v.value.valuePaise), fontWeight = FontWeight.Medium)
            v.value.dayChangePaise?.let { Text(signedMoney(it), style = MaterialTheme.typography.bodySmall, color = gainColour(it)) }
        }
    }
}

@Composable
fun Donut(lines: List<Allocation.Line>, modifier: Modifier) {
    Canvas(modifier) {
        var start = -90f
        val stroke = size.minDimension * 0.18f
        lines.forEach { l ->
            val sweep = (l.pct * 3.6).toFloat()
            drawArc(bucketColours.getValue(l.bucket), start, sweep - 1.5f, false,
                topLeft = Offset(stroke / 2, stroke / 2), size = Size(size.width - stroke, size.height - stroke), style = Stroke(stroke))
            start += sweep
        }
    }
}

@Composable
fun NetWorthChart(points: List<NetWorthSnapshotEntity>) {
    val values = points.takeLast(365).map { (it.assetsPaise - it.liabilitiesPaise).toFloat() }
    val line = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(90.dp)) {
        val min = values.min()
        val max = values.max().let { if (it == min) min + 1 else it }
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1).coerceAtLeast(1)
            val y = size.height - (v - min) / (max - min) * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
}

@Composable
private fun TargetDialog(target: Map<Bucket, Double>, onDismiss: () -> Unit, onSave: (Map<Bucket, Double>) -> Unit) {
    val values = remember { Bucket.entries.associateWith { mutableStateOf("%.0f".format(target[it] ?: 0.0)) } }
    val total = values.values.sumOf { it.value.toDoubleOrNull() ?: 0.0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Target mix") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Bucket.entries.forEach { b ->
                    OutlinedTextField(values.getValue(b).value, { values.getValue(b).value = it.filter(Char::isDigit).take(3) },
                        label = { Text("${b.label} %") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Text("Total ${"%.0f".format(total)}%", color = if (total == 100.0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = total == 100.0, onClick = { onSave(values.mapValues { it.value.value.toDoubleOrNull() ?: 0.0 }) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
