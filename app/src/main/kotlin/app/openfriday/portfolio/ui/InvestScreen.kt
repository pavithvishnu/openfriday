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
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.BeachAccess
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyExtendedFab as ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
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
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.Card
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextAlign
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
                    IconButton(onClick = { nav.navigate("addAsset") }) { Icon(Icons.Filled.Add, "Add holding") }
                    IconButton(onClick = { nav.navigate("import") }) { Icon(Icons.Outlined.FileUpload, "Import") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        listOf("Net worth history" to "networth_history", "Goals" to "goals", "Tax view" to "tax", "Loans" to "loans", "Price alerts" to "alerts").forEach { (l, r) ->
                            DropdownMenuItem(text = { Text(l) }, onClick = { menu = false; nav.navigate(r) })
                        }
                        DropdownMenuItem(text = { Text("Target mix") }, onClick = { menu = false; editTarget = true })
                    }
                },
            )
        },
    ) { padding ->
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing = refreshing, onRefresh = { vm.refresh() }, modifier = Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp + app.openfriday.ui.common.LocalBarInset.current),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                message?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) } }
                item {
                    val gain = state.assetsPaise - state.investedPaise
                    val scheme = MaterialTheme.colorScheme
                    Card(onClick = { nav.navigate("networth_history") }, shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = Color.Transparent)) {
                        Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(app.openfriday.ui.common.TileColors.Purple, app.openfriday.ui.common.TileColors.Indigo))).padding(20.dp)) {
                            Text("Net worth", style = MaterialTheme.typography.labelLarge, color = Color.White)
                            Text(money(state.netWorthPaise), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold, color = Color.White)
                            Text("Bank ${money(state.cashPaise)} · Investments ${money(state.assetsPaise)}" + (if (state.liabilitiesPaise > 0) " · Loans −${money(state.liabilitiesPaise)}" else ""),
                                style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.85f))
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GainPill("Today", state.dayChangePaise, null)
                                GainPill("Overall", gain, if (state.investedPaise > 0) gain * 100.0 / state.investedPaise else null)
                                xirr?.let { Pill("XIRR ${"%.1f".format(it * 100)}%") }
                            }
                            Spacer(Modifier.height(8.dp))
                            Text("Invested ${money(state.investedPaise)}" + if (state.liabilitiesPaise > 0) " · Loans ${money(state.liabilitiesPaise)}" else "",
                                style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
                            if (history.size >= 2) {
                                Spacer(Modifier.height(12.dp))
                                NetWorthChart(history, Color.White)
                            }
                        }
                    }
                }
                item { InvestShortcuts(nav) }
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
                    var showHints by remember { mutableStateOf(false) }
                    val hints = Allocation.hints(allocation)
                    SectionCard("Allocation") {
                        StackedBar(allocation)
                        Spacer(Modifier.height(12.dp))
                        allocation.filter { it.valuePaise > 0 || (it.targetPct ?: 0.0) > 0 }.forEach { l ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(12.dp).clip(CircleShape).background(bucketColours.getValue(l.bucket)))
                                Text("  ${l.bucket.label}", Modifier.weight(1f))
                                Text(money(l.valuePaise), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 12.dp))
                                Text("${"%.0f".format(l.pct)}%", fontWeight = FontWeight.SemiBold, modifier = Modifier.width(44.dp), textAlign = TextAlign.End)
                                Text(l.targetPct?.let { " / ${"%.0f".format(it)}%" } ?: "", style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(44.dp))
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (hints.isNotEmpty()) TextButton(onClick = { showHints = !showHints }) {
                                Text(if (showHints) "Hide suggestions" else "${hints.size} rebalancing suggestion" + if (hints.size > 1) "s" else "")
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { editTarget = true }) { Text("Edit target") }
                        }
                        if (showHints) hints.forEach {
                            Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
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
                state.holdings.groupBy { it.assetClass }.toList().sortedByDescending { (_, l) -> l.sumOf { it.value.valuePaise } }.forEach { (cls, list) ->
                    item(key = "h-${cls.name}") {
                        val total = list.sumOf { it.value.valuePaise }
                        val invested = list.sumOf { it.value.investedPaise }
                        SectionCard {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(cls.label, style = MaterialTheme.typography.titleMedium)
                                    Text("${list.size} holding" + (if (list.size > 1) "s" else ""), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(money(total), style = MaterialTheme.typography.titleMedium)
                                    if (invested > 0) Text(pct((total - invested) * 100.0 / invested), style = MaterialTheme.typography.bodySmall, color = gainColour(total - invested))
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            list.sortedByDescending { it.value.valuePaise }.forEachIndexed { i, v ->
                                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                HoldingRow(v) { nav.navigate("holding/${v.holding.id}") }
                            }
                        }
                    }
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
    }

    if (editTarget) TargetDialog(target, onDismiss = { editTarget = false }) { vm.setTarget(it); editTarget = false }
}

@Composable
fun HoldingRow(v: ValuedHolding, onClick: () -> Unit) {
    val noPrice = v.price == null && v.value.valuePaise == 0L && v.holding.units > 0
    val colour = bucketColours.getValue(app.openfriday.finance.BucketSplit.of(v.assetClass, v.holding.name).maxBy { it.value }.key)
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(colour.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Text(v.holding.name.trim().take(1).uppercase(), fontWeight = FontWeight.SemiBold, color = colour.copy(alpha = 1f))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(v.holding.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            val sub = buildList {
                if (v.holding.units > 0 && v.assetClass.name !in setOf("FD", "RD", "EPF", "PPF", "REAL_ESTATE", "OTHER", "NPS", "CASH")) {
                    add("%,.3f".format(v.holding.units).trimEnd('0').trimEnd('.') + if (v.assetClass.name.contains("GOLD")) " g" else " units")
                }
                v.holding.symbol?.takeIf { v.assetClass.name.contains("STOCK") || v.assetClass.name == "ETF" }?.let { add(it) }
            }.joinToString(" · ")
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            val src = v.source
            Text(src.short(), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (src.stale) androidx.compose.ui.graphics.Color(0xFFFFB347) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f))
        }
        Column(horizontalAlignment = Alignment.End) {
            if (noPrice) {
                Text("No price yet", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Text("Tap to check", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(money(v.value.valuePaise), fontWeight = FontWeight.Medium)
                val parts = listOfNotNull(v.value.gainPct?.let { pct(it) }, v.value.dayChangePaise?.takeIf { it != 0L }?.let { "today " + signedMoney(it) })
                if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                    color = gainColour(v.value.dayChangePaise ?: ((v.value.gainPct ?: 0.0) * 100).toLong()))
            }
        }
    }
}

@Composable
private fun Pill(text: String, colour: Color = Color.White) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = colour,
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 5.dp))
}

@Composable
private fun GainPill(label: String, paise: Long, pctValue: Double?) {
    Pill((if (paise > 0) "▲ " else if (paise < 0) "▼ " else "") + "$label ${signedMoney(paise)}" + (pctValue?.let { " (${"%+.1f".format(it)}%)" } ?: ""))
}

@Composable
fun StackedBar(lines: List<Allocation.Line>) {
    Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))) {
        lines.filter { it.pct > 0 }.forEach { l ->
            Box(Modifier.weight(l.pct.toFloat().coerceAtLeast(0.5f)).fillMaxHeight().background(bucketColours.getValue(l.bucket)))
        }
    }
    lines.filter { (it.targetPct ?: 0.0) > 0 }.takeIf { it.isNotEmpty() }?.let { targets ->
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))) {
            targets.forEach { l -> Box(Modifier.weight(l.targetPct!!.toFloat()).fillMaxHeight().background(bucketColours.getValue(l.bucket).copy(alpha = 0.45f))) }
        }
        Text("Top: now · bottom: target", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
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
fun NetWorthChart(points: List<NetWorthSnapshotEntity>, line: Color = MaterialTheme.colorScheme.primary) {
    val values = points.takeLast(365).map { (it.assetsPaise - it.liabilitiesPaise).toFloat() }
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

@Composable
private fun InvestShortcuts(nav: NavController) {
    val items = listOf(
        Triple("Goals", Icons.Outlined.Flag, app.openfriday.ui.common.TileColors.Green) to "goals",
        Triple("Tax", Icons.Outlined.Receipt, app.openfriday.ui.common.TileColors.Orange) to "tax",
        Triple("Loans", Icons.Outlined.AccountBalance, app.openfriday.ui.common.TileColors.Red) to "loans",
        Triple("Alerts", Icons.Outlined.NotificationsActive, app.openfriday.ui.common.TileColors.Sky) to "alerts",
        Triple("Save tax", Icons.Outlined.Savings, app.openfriday.ui.common.TileColors.Teal) to "tax_planner",
        Triple("Checks", Icons.Outlined.FactCheck, app.openfriday.ui.common.TileColors.Purple) to "portfolio_checks",
        Triple("FIRE", Icons.Outlined.BeachAccess, app.openfriday.ui.common.TileColors.Gold) to "fire",
        Triple("History", Icons.Outlined.ShowChart, app.openfriday.ui.common.TileColors.Blue) to "networth_history",
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { items.chunked(4).forEach { row ->
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        row.forEach { (t, route) ->
            val (label, icon, c) = t
            androidx.compose.material3.Surface(onClick = { nav.navigate(route) }, modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(22.dp), color = app.openfriday.ui.common.glass(MaterialTheme.colorScheme.onSurface.red > 0.5f)) {
                Column(Modifier.padding(vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(c), contentAlignment = Alignment.Center) {
                        Icon(icon, null, Modifier.size(22.dp), tint = Color.White)
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(label, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    } }
}
