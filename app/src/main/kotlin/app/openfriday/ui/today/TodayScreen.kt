package app.openfriday.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.brief.MorningBriefBuilder
import app.openfriday.core.TimeRange
import app.openfriday.core.db.BudgetDao
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.ui.common.BudgetBar
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.TransactionItem
import app.openfriday.ui.common.dayFormat
import app.openfriday.ui.common.format
import app.openfriday.ui.common.money
import app.openfriday.ui.switchTab
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class TodayViewModel @Inject constructor(
    transactions: TransactionDao,
    budgets: BudgetDao,
    bills: RecurringBillDao,
    settings: SettingsRepository,
    briefBuilder: MorningBriefBuilder,
    portfolio: app.openfriday.portfolio.data.PortfolioRepository,
    health: app.openfriday.core.db.HealthDao,
) : ViewModel() {
    private val month = TimeRange.month()
    private val today = TimeRange.day()
    private fun <T> kotlinx.coroutines.flow.Flow<T>.st(init: T) = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), init)

    val monthSpent = transactions.observeSpent(month.first, month.last).st(0L)
    val todaySpent = transactions.observeSpent(today.first, today.last).st(0L)
    val budget = budgets.observeAll().map { b -> b.firstOrNull { it.categoryId == null }?.limitPaise }.st(null)
    val recent = transactions.observeRecent(5).st(emptyList())
    val billsDue = bills.observeActive().map { list ->
        val limit = System.currentTimeMillis() + 7 * 86_400_000L
        list.filter { it.nextDue <= limit }
    }.st(emptyList())
    val netWorth = portfolio.observeState().map { it.takeIf { s -> s.holdings.isNotEmpty() || s.liabilities.isNotEmpty() } }.st(null)
    val health = health.observeDailySince(LocalDate.now().toString()).map { it.lastOrNull() }.st(null)
    val brief = combine(settings.settings, monthSpent) { s, _ -> s }.mapLatest { briefBuilder.build(it) }.st(null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TodayScreen(nav: NavController, vm: TodayViewModel = hiltViewModel()) {
    val monthSpent by vm.monthSpent.collectAsState()
    val todaySpent by vm.todaySpent.collectAsState()
    val budget by vm.budget.collectAsState()
    val recent by vm.recent.collectAsState()
    val bills by vm.billsDue.collectAsState()
    val brief by vm.brief.collectAsState()
    val netWorth by vm.netWorth.collectAsState()
    val health by vm.health.collectAsState()
    val greeting = when (LocalTime.now().hour) { in 4..11 -> "Good morning"; in 12..16 -> "Good afternoon"; else -> "Good evening" }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(greeting)
                        Text(LocalDate.now().format(dayFormat), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = { IconButton(onClick = { nav.navigate("settings") }) { Icon(Icons.Outlined.Settings, "Settings") } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            brief?.let { b ->
                SectionCard("Morning brief") {
                    b.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            }
            SectionCard("Spending", onClick = { nav.switchTab("money") }) {
                Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("This month", style = MaterialTheme.typography.bodySmall)
                        Text(money(monthSpent), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Today", style = MaterialTheme.typography.bodySmall)
                        Text(money(todaySpent), style = MaterialTheme.typography.headlineMedium)
                    }
                }
                budget?.let { BudgetBar("Budget left: ${money((it - monthSpent).coerceAtLeast(0))}", monthSpent, it) }
            }
            if (bills.isNotEmpty()) SectionCard("Bills due this week", onClick = { nav.navigate("bills") }) {
                bills.forEach { b ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(b.name, Modifier.weight(1f))
                        b.amountPaise?.let { Text(money(it) + "  ") }
                        Text(b.nextDue.format(dayFormat), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            SectionCard("Latest transactions", onClick = { nav.switchTab("money") }) {
                if (recent.isEmpty()) EmptyState("Transactions from your bank SMS and UPI apps will appear here.")
                recent.forEach { TransactionItem(it) { nav.navigate("transaction/${it.id}") } }
            }
            netWorth?.let { s ->
                SectionCard("Net worth", onClick = { nav.switchTab("invest") }) {
                    Text(money(s.netWorthPaise), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    if (s.dayChangePaise != 0L) Text(
                        (if (s.dayChangePaise > 0) "+" else "-") + money(kotlin.math.abs(s.dayChangePaise)) + " today",
                        color = if (s.dayChangePaise > 0) androidx.compose.ui.graphics.Color(0xFF2E7D32) else MaterialTheme.colorScheme.error,
                    )
                }
            }
            SectionCard("Health", onClick = { nav.switchTab("health") }) {
                val h = health
                if (h == null) {
                    Text("Connect Health Connect on the Health tab to see sleep, steps and heart rate here.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                } else Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Steps", style = MaterialTheme.typography.bodySmall)
                        Text("%,d".format(h.steps ?: 0), style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Sleep", style = MaterialTheme.typography.bodySmall)
                        Text(h.sleepMin?.let { app.openfriday.health.formatMinutes(it) } ?: "–", style = MaterialTheme.typography.titleLarge)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("Resting HR", style = MaterialTheme.typography.bodySmall)
                        Text(h.restingHr?.let { "$it" } ?: "–", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
    }
}
