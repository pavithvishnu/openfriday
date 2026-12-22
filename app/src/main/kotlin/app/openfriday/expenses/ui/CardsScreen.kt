package app.openfriday.expenses.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.TimeRange
import app.openfriday.core.db.AccountDao
import app.openfriday.core.db.AccountEntity
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.TransactionDao
import app.openfriday.finance.CardCycle
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.money
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class CardRow(val account: AccountEntity, val plan: CardCycle.Plan, val spentPaise: Long, val rewardPaise: Long, val configured: Boolean)

@HiltViewModel
class CardsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accounts: AccountDao,
    private val bills: RecurringBillDao,
    private val transactions: TransactionDao,
) : ViewModel() {
    private val prefs = context.getSharedPreferences("cards", Context.MODE_PRIVATE)
    val rows = MutableStateFlow<List<CardRow>>(emptyList())
    val loaded = MutableStateFlow(false)

    init { load() }

    fun load() = viewModelScope.launch {
        val today = LocalDate.now(TimeRange.zone)
        val dueBills = bills.all().filter { it.kind == "CARD_DUE" }
        rows.value = accounts.all().filter { it.type == "CARD" }.map { a ->
            val saved = prefs.getString("${a.id}", null)?.split('|')
            val billDue = dueBills.firstOrNull { b -> b.accountId == a.id || (a.last4 != null && b.cardLast4 == a.last4) }
                ?.let { Instant.ofEpochMilli(it.nextDue).atZone(TimeRange.zone).dayOfMonth }
            val due = saved?.getOrNull(1)?.toIntOrNull() ?: billDue ?: 5
            val stmt = saved?.getOrNull(0)?.toIntOrNull() ?: ((due + 31 - 20 - 1) % 31 + 1)
            val rate = saved?.getOrNull(2)?.toDoubleOrNull() ?: 1.0
            val card = CardCycle.Card(cardName(a), stmt, due, rate)
            val plan = CardCycle.plan(card, today)
            val from = plan.lastStatement.plusDays(1).atStartOfDay(TimeRange.zone).toInstant().toEpochMilli()
            val spent = transactions.spentOnAccount(a.id, from, System.currentTimeMillis())
            CardRow(a, plan, spent, CardCycle.rewardPaise(spent, rate), saved != null)
        }.sortedWith(compareByDescending<CardRow> { it.plan.interestFreeDays }.thenByDescending { it.plan.card.rewardPct })
        loaded.value = true
    }

    fun save(a: AccountEntity, stmt: Int, due: Int, rate: Double) {
        prefs.edit().putString("${a.id}", "$stmt|$due|$rate").apply()
        load()
    }

    companion object {
        fun cardName(a: AccountEntity) = listOfNotNull(a.bank ?: a.name, a.last4?.let { "··$it" }).joinToString(" ")
    }
}

private val dFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardsScreen(nav: NavController, vm: CardsViewModel = hiltViewModel()) {
    val rows by vm.rows.collectAsState()
    val loaded by vm.loaded.collectAsState()
    var editing by remember { mutableStateOf<CardRow?>(null) }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Credit cards") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (loaded && rows.isEmpty()) item { EmptyState("No credit cards yet. They appear here once a card payment SMS or email is read.") }
            rows.firstOrNull()?.let { best ->
                item {
                    Tile(Modifier.fillMaxWidth(), title = "Best card to use today", color = TileColors.Gold, art = Icons.Outlined.CreditCard) {
                        Text(best.plan.card.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text("Pay by ${CardCycle.dueAfter(best.plan.nextStatement, best.plan.card.dueDay).format(dFmt)}: ${best.plan.interestFreeDays} days interest-free" +
                            if (best.plan.card.rewardPct > 0) " · ${best.plan.card.rewardPct}% back" else "")
                        if (rows.any { !it.configured }) Text("Tap the pencil on each card to set its statement and due dates.",
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            items(rows, key = { it.account.id }) { r ->
                Tile(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.plan.card.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("Statement ${r.plan.nextStatement.format(dFmt)} · Due ${r.plan.nextDue.format(dFmt)}" + if (!r.configured) " (estimated)" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { editing = r }) { Icon(Icons.Outlined.Edit, "Edit ${r.plan.card.name}") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text("This cycle", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(money(r.spentPaise), style = MaterialTheme.typography.titleLarge)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Rewards (est.)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(money(r.rewardPaise), style = MaterialTheme.typography.titleLarge, color = TileColors.Green)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Swipe today", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${r.plan.interestFreeDays} days", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            }
        }
    }
    editing?.let { r ->
        var stmt by remember { mutableStateOf(r.plan.card.statementDay.toString()) }
        var due by remember { mutableStateOf(r.plan.card.dueDay.toString()) }
        var rate by remember { mutableStateOf(r.plan.card.rewardPct.toString()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(r.plan.card.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(stmt, { stmt = it.filter(Char::isDigit).take(2) }, label = { Text("Statement day (1-31)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(due, { due = it.filter(Char::isDigit).take(2) }, label = { Text("Payment due day (1-31)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(rate, { rate = it.filter { c -> c.isDigit() || c == '.' }.take(5) }, label = { Text("Rewards (% back)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val s = stmt.toIntOrNull()?.coerceIn(1, 31); val d = due.toIntOrNull()?.coerceIn(1, 31)
                    if (s != null && d != null) vm.save(r.account, s, d, rate.toDoubleOrNull() ?: 0.0)
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}
