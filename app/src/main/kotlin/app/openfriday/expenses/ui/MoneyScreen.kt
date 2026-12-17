package app.openfriday.expenses.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyExtendedFab as ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.TimeRange
import app.openfriday.core.db.CategoryTotal
import app.openfriday.core.db.DayTotal
import app.openfriday.ui.common.BudgetBar
import app.openfriday.ui.common.CategoryBadge
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.TransactionItem
import app.openfriday.ui.common.dayFormat
import app.openfriday.ui.common.localDate
import app.openfriday.ui.common.money
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoneyScreen(nav: NavController, vm: MoneyViewModel = hiltViewModel()) {
    val month by vm.month.collectAsState()
    val spent by vm.spent.collectAsState()
    val byCategory by vm.byCategory.collectAsState()
    val byDay by vm.byDay.collectAsState()
    val top by vm.topMerchants.collectAsState()
    val rows by vm.rows.collectAsState()
    val budget by vm.overallBudget.collectAsState()
    val unparsed by vm.unparsedCount.collectAsState()
    val insights by vm.insights.collectAsState()
    var menu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Money") },
                actions = {
                    val hidden = app.openfriday.ui.common.LocalHideAmounts.current
                    IconButton(onClick = vm::toggleHide) {
                        Icon(if (hidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (hidden) "Show amounts" else "Hide amounts")
                    }
                    IconButton(onClick = { nav.navigate("scan_receipt") }) { Icon(Icons.Outlined.CameraAlt, "Scan a bill") }
                    IconButton(onClick = { nav.navigate("search") }) { Icon(Icons.Outlined.Search, "Search") }
                    BadgedBox(badge = { if (unparsed > 0) Badge(Modifier.offset(x = (-10).dp, y = 8.dp)) { Text("$unparsed") } }, modifier = Modifier.padding(end = 6.dp)) {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        listOf(
                            "Monthly report" to "month_report", "Budgets" to "budgets", "Bills and subscriptions" to "bills", "Renewals" to "renewals", "Split expenses" to "splits", "Subscriptions" to "subscriptions", "This month's payments" to "due_month", "Money owed to you" to "owed", "Credit cards" to "cards", "Scan a bill" to "scan_receipt", "Accounts" to "accounts",
                            "Categories and rules" to "categories",
                            (if (unparsed > 0) "Not parsed ($unparsed)" else "Not parsed") to "unparsed",
                            "Settings" to "settings",
                        ).forEach { (label, route) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; nav.navigate(route) })
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(modifier = Modifier.padding(bottom = app.openfriday.ui.common.LocalBarInset.current), onClick = { nav.navigate("add") }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add") })
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 96.dp + app.openfriday.ui.common.LocalBarInset.current)) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = vm::previousMonth) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                    Text(
                        month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)),
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = vm::nextMonth, enabled = month < YearMonth.now(TimeRange.zone)) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    app.openfriday.ui.common.Tile(Modifier.fillMaxWidth(), title = "Spent", color = app.openfriday.ui.common.TileColors.Blue) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                app.openfriday.ui.common.TileValue(money(spent), budget?.let { b ->
                                    if (b >= spent) "${money(b - spent)} left of ${money(b)}" else "${money(spent - b)} over budget"
                                })
                            }
                            budget?.let { b ->
                                val f = spent.toFloat() / b.coerceAtLeast(1)
                                app.openfriday.ui.common.Ring(f, if (f > 1f) Color(0xFFFFB4A9) else Color.White, Modifier.size(84.dp), stroke = 10.dp) {
                                    Text("${(f * 100).toInt()}%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        DailyBars(month, byDay, Color.White, divider = false)
                    }
                    MoneyShortcuts(nav)
                    if (insights.isNotEmpty()) app.openfriday.ui.common.Tile(Modifier.fillMaxWidth(), title = "Insights", color = app.openfriday.ui.common.TileColors.Teal,
                        art = Icons.Outlined.Insights) {
                        insights.forEach { i ->
                            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                                Text(if (i.up) "▲" else "▼", Modifier.padding(end = 8.dp, top = 1.dp), style = MaterialTheme.typography.labelMedium)
                                Text(if (app.openfriday.ui.common.LocalHideAmounts.current) i.text.replace(Regex("₹[\\d,]+"), "₹•••") else i.text,
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    if (byCategory.isNotEmpty()) SectionCard("By category", onClick = { nav.navigate("budgets") }) {
                        CategoryBreakdown(byCategory)
                    }
                    if (top.isNotEmpty()) SectionCard("Top merchants") {
                        top.forEach {
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(it.name ?: "?", Modifier.weight(1f))
                                Text("${it.count}×  ", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(money(it.totalPaise))
                            }
                        }
                    }
                    Text("Transactions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                }
            }
            if (rows.isEmpty()) item { EmptyState("No transactions this month yet.") }
            var lastDay: LocalDate? = null
            rows.forEach { row ->
                val d = row.occurredAt.localDate()
                if (d != lastDay) {
                    lastDay = d
                    item(key = "h$d") {
                        Text(row.occurredAt.let { dayFormat.format(d) }, style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp))
                    }
                }
                item(key = row.id) { TransactionItem(row) { nav.navigate("transaction/${row.id}") } }
            }
        }
    }
}

@Composable
fun CategoryBreakdown(items: List<CategoryTotal>) {
    val total = items.sumOf { it.totalPaise }.coerceAtLeast(1)
    // Stacked bar
    Canvas(Modifier.fillMaxWidth().height(14.dp)) {
        var x = 0f
        items.forEach {
            val w = size.width * it.totalPaise / total
            drawRect(Color(it.colour ?: 0xFFBDBDBD), Offset(x, 0f), Size(w, size.height))
            x += w
        }
    }
    Spacer(Modifier.height(8.dp))
    items.forEach {
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            CategoryBadge(it.icon, it.colour, size = 28)
            Spacer(Modifier.width(10.dp))
            Text(it.name ?: "Uncategorised", Modifier.weight(1f))
            Text("${it.totalPaise * 100 / total}%  ", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(money(it.totalPaise))
        }
    }
}

@Composable
fun DailyBars(month: YearMonth, days: List<DayTotal>, color: Color = MaterialTheme.colorScheme.primary, divider: Boolean = true) {
    val byDate = days.associate { it.day to it.totalPaise }
    val values = (1..month.lengthOfMonth()).map { byDate[month.atDay(it).toString()] ?: 0L }
    val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1)
    val bar = color
    val today = LocalDate.now(TimeRange.zone)
    Box(Modifier.fillMaxWidth().height(72.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val slot = size.width / values.size
            values.forEachIndexed { i, v ->
                val h = (size.height * v / max).coerceAtLeast(if (v > 0) 2f else 0f)
                val isToday = month.atDay(i + 1) == today
                drawRoundRect(
                    color = if (isToday) bar else bar.copy(alpha = 0.55f),
                    topLeft = Offset(i * slot + slot * 0.15f, size.height - h),
                    size = Size(slot * 0.7f, h),
                    cornerRadius = CornerRadius(3f, 3f),
                )
            }
        }
    }
    if (divider) HorizontalDivider()
}

@Composable
private fun MoneyShortcuts(nav: NavController) {
    val items = listOf(
        Triple("Bills", Icons.Outlined.Receipt, app.openfriday.ui.common.TileColors.Orange) to "bills",
        Triple("Budgets", Icons.Outlined.PieChart, app.openfriday.ui.common.TileColors.Gold) to "budgets",
        Triple("Cards", Icons.Outlined.CreditCard, app.openfriday.ui.common.TileColors.Indigo) to "cards",
        Triple("Subs", Icons.Outlined.Autorenew, app.openfriday.ui.common.TileColors.Pink) to "subscriptions",
        Triple("Owed", Icons.Outlined.Group, app.openfriday.ui.common.TileColors.Green) to "owed",
        Triple("Due", Icons.Outlined.CalendarMonth, app.openfriday.ui.common.TileColors.Teal) to "due_month",
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { items.chunked(3).forEach { rowItems ->
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        rowItems.forEach { (t, route) ->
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
