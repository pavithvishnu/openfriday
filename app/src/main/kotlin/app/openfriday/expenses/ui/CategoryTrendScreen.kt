package app.openfriday.expenses.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.TransactionRow
import app.openfriday.life.SmartInbox
import app.openfriday.parsing.ElectricityBills
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.Hints
import app.openfriday.ui.common.LocalHideAmounts
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileBar
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.TileValue
import app.openfriday.ui.common.money
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

private val monthFmt = DateTimeFormatter.ofPattern("MMM yy", Locale.ENGLISH)

/** Twelve months of one spending category, and the electricity bills inside it when there are any. */
@HiltViewModel
class CategoryTrendViewModel @Inject constructor(private val db: AppDatabase, private val inbox: SmartInbox) : ViewModel() {
    data class Ui(
        val name: String, val months: List<Pair<YearMonth, Long>>, val shops: List<Pair<String, Long>>,
        val power: List<ElectricityBills.Month>, val powerLines: List<String>,
    )
    val ui = MutableStateFlow<Ui?>(null)

    /** [categoryId] null: just electricity, whichever category its payments are in. */
    fun load(categoryId: Long?) = viewModelScope.launch {
        val now = YearMonth.now(TimeRange.zone)
        fun month(at: Long) = YearMonth.from(Instant.ofEpochMilli(at).atZone(TimeRange.zone))
        fun isPower(r: TransactionRow) = ElectricityBills.matches(listOfNotNull(r.merchantName, r.note, r.upiId).joinToString(" "))
        val rows = db.transactions().rows(TimeRange.month(now.minusMonths(23)).first, System.currentTimeMillis())
            .filter { it.direction == "DEBIT" && !it.isTransfer && (categoryId == null || it.categoryId == categoryId) }
        val paid = rows.filter(::isPower).map { month(it.occurredAt) to it.amountPaise }
        // Bills paid from elsewhere still show up through their email.
        val mails = if (categoryId != null && paid.isEmpty()) emptyList()
            else inbox.items.value.filter { it.kind == "BILL" && it.amountPaise != null && ElectricityBills.matches(it.title + " " + it.source) }
                .map { month(it.receivedAt) to it.amountPaise!! }
        val power = ElectricityBills.byMonth(paid + mails)
        val year = if (categoryId == null) emptyList() else rows.filter { month(it.occurredAt) > now.minusMonths(12) }
        val byMonth = year.groupBy { month(it.occurredAt) }.mapValues { (_, l) -> l.sumOf { it.amountPaise } }
        ui.value = Ui(
            name = categoryId?.let { db.categories().get(it)?.name } ?: "Electricity",
            months = if (year.isEmpty()) emptyList() else (11 downTo 0).map { now.minusMonths(it.toLong()) }.map { it to (byMonth[it] ?: 0L) }.dropWhile { it.second == 0L },
            shops = year.groupBy { it.merchantName ?: "Other" }.map { (n, l) -> n to l.sumOf { it.amountPaise } }.sortedByDescending { it.second }.take(6),
            power = power, powerLines = ElectricityBills.lines(power),
        )
    }
}

@Composable
fun CategoryTrendScreen(nav: NavController, categoryId: Long?, vm: CategoryTrendViewModel = hiltViewModel()) {
    LaunchedEffect(categoryId) { vm.load(categoryId) }
    val ui by vm.ui.collectAsState()
    val hide = LocalHideAmounts.current
    Page(ui?.name ?: "", nav) {
        val u = ui ?: return@Page
        if (u.months.isEmpty() && u.power.isEmpty()) {
            item { EmptyState(if (categoryId == null) "No electricity bills found yet. Friday looks for your board's name in bank alerts and in bill emails." else "Nothing spent here in the last 12 months.") }
            return@Page
        }
        if (u.months.isNotEmpty()) {
            item {
                Tile(Modifier.fillMaxWidth(), title = "Last 12 months", color = TileColors.Blue, art = Icons.Outlined.Insights) {
                    TileValue(money(u.months.sumOf { it.second }), "about ${money(u.months.sumOf { it.second } / u.months.size)} a month")
                }
            }
            item { SectionCard("By month") { MonthBars(u.months.reversed()) } }
            if (u.shops.isNotEmpty()) item {
                SectionCard("Where it went") {
                    u.shops.forEach { (n, p) -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Text(n, Modifier.weight(1f)); Text(money(p)) } }
                }
            }
        }
        if (u.power.isNotEmpty()) {
            item { SectionCard(if (categoryId == null) "By month" else "Electricity") { MonthBars(u.power.takeLast(12).reversed().map { it.month to it.amountPaise }) } }
            if (u.powerLines.isNotEmpty()) item {
                SectionCard("Electricity trend") { Hints(if (hide) u.powerLines.map { it.replace(Regex("₹[\\d,.]+\\d"), "₹•••") } else u.powerLines) }
            }
            item { Note("From payments and, with Smart inbox on, bill emails.") }
        }
    }
}

@Composable
private fun MonthBars(months: List<Pair<YearMonth, Long>>) {
    val max = months.maxOf { it.second }.coerceAtLeast(1)
    months.forEach { (m, p) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(m.format(monthFmt), Modifier.width(64.dp), style = MaterialTheme.typography.bodySmall)
            Column(Modifier.weight(1f)) { TileBar(p.toFloat() / max, TileColors.Gold, track = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)) }
            Text(money(p), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}
