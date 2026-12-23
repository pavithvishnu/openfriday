package app.openfriday.report

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.TimeRange
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.parsing.Money
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject

@HiltViewModel
class MonthlyReportViewModel @Inject constructor(
    private val reports: MonthlyReports,
    private val settings: SettingsRepository,
) : ViewModel() {
    /** Opens on last month during the first week, otherwise on this month. */
    val month = MutableStateFlow(YearMonth.now(TimeRange.zone).let { if (java.time.LocalDate.now(TimeRange.zone).dayOfMonth <= 7) it.minusMonths(1) else it })
    val report = MutableStateFlow<MonthReport?>(null)
    val hide = MutableStateFlow(false)

    init { load() }

    fun shift(by: Long) {
        val next = month.value.plusMonths(by)
        if (next > YearMonth.now(TimeRange.zone)) return
        month.value = next; load()
    }

    private fun load() = viewModelScope.launch {
        hide.value = settings.current().hideAmounts
        report.value = null
        report.value = reports.build(month.value)
    }
}

/** Month in review: spending, categories against last month, top places, income saved, subscriptions and autopays. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MonthlyReportScreen(nav: NavController, vm: MonthlyReportViewModel = hiltViewModel()) {
    val month by vm.month.collectAsState()
    val r by vm.report.collectAsState()
    val hide by vm.hide.collectAsState()
    fun rs(p: Long) = if (hide) "₹•••" else Money.formatInr(p, false)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Monthly report") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.shift(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous month") }
                    Text(MonthlyReports.monthName(month), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.shift(1) }, enabled = month < YearMonth.now(TimeRange.zone)) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next month")
                    }
                }
            }
            val rep = r
            if (rep == null) { item { Text("Working it out…") }; return@LazyColumn }
            item {
                Card(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = app.openfriday.ui.common.glass(MaterialTheme.colorScheme.onSurface.red > 0.5f))) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Spent", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(rs(rep.spentPaise), style = MaterialTheme.typography.displaySmall)
                        if (rep.prevSpentPaise > 0) {
                            val diff = rep.spentPaise - rep.prevSpentPaise
                            Text(
                                (if (diff > 0) "${rs(diff)} more" else "${rs(-diff)} less") + " than ${MonthlyReports.monthName(month.minusMonths(1))}",
                                color = if (diff > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                        }
                        Text("Spent on ${rep.spendDays} of ${rep.days} days · about ${rs(rep.spentPaise / rep.days.coerceAtLeast(1))} a day",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (rep.incomePaise > 0) {
                            Spacer(Modifier.padding(2.dp))
                            Text("Money in ${rs(rep.incomePaise)} · " + if (rep.savedPaise >= 0) "saved ${rs(rep.savedPaise)} (${rep.savedPaise * 100 / rep.incomePaise}%)" else "spent ${rs(-rep.savedPaise)} more than came in")
                        }
                        rep.biggest?.let { Text("Biggest: ${rs(it.amountPaise)} at ${it.merchantName ?: "unknown"}", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            if (rep.categories.isNotEmpty()) item {
                Section("Where it went") {
                    val top = rep.categories.first().paise.coerceAtLeast(1)
                    rep.categories.take(8).forEach { c ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Row {
                                Text(c.name, Modifier.weight(1f))
                                Text(rs(c.paise))
                            }
                            LinearProgressIndicator(progress = { c.paise.toFloat() / top }, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp))
                            if (c.prevPaise > 0) {
                                val pct = (c.paise - c.prevPaise) * 100 / c.prevPaise
                                Text(if (pct >= 0) "up $pct% on last month" else "down ${-pct}% on last month",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else Text("new this month", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (rep.merchants.isNotEmpty()) item {
                Section("Top places") {
                    rep.merchants.forEach { m ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            Text(m.name, Modifier.weight(1f), maxLines = 1)
                            Text("${m.count}×", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(12.dp))
                            Text(rs(m.paise))
                        }
                    }
                }
            }
            item {
                Section("Subscriptions and autopays") {
                    if (rep.subscriptions.isEmpty() && rep.mandates.isEmpty()) {
                        Text("None found yet. Repeating payments show up here after two or three months.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (rep.subscriptions.isNotEmpty()) {
                        Text("About ${rs(rep.autopayMonthlyPaise)} a month, ${rs(rep.autopayMonthlyPaise * 12)} a year",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    (rep.subscriptions + rep.mandates).forEach { a ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(a.name, maxLines = 1)
                                Text("${a.cycle.lowercase()} · ${a.note}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(a.paise?.let { rs(it) } ?: "")
                        }
                    }
                    Text("Manage these in Money → Bills and subscriptions.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                }
            }
            item { Spacer(Modifier.padding(16.dp)) }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp), colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = app.openfriday.ui.common.glass(MaterialTheme.colorScheme.onSurface.red > 0.5f))) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
            content()
        }
    }
}
