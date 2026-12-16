package app.openfriday.expenses.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.db.AccountEntity
import app.openfriday.parsing.Cycle
import app.openfriday.parsing.Money
import app.openfriday.ui.common.BudgetBar
import app.openfriday.ui.common.CategoryBadge
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.TransactionItem
import app.openfriday.ui.common.dateTimeFormat
import app.openfriday.ui.common.dayFormat
import app.openfriday.ui.common.format
import app.openfriday.ui.common.money
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SubScaffold(
    title: String,
    onBack: () -> Unit,
    fab: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
        },
        floatingActionButton = { fab?.invoke() },
        content = content,
    )
}

@Composable
private fun AmountDialog(
    title: String,
    initialRupees: String,
    extra: (@Composable () -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit,
) {
    var text by remember { mutableStateOf(initialRupees) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { v -> text = v.filter { it.isDigit() || it == '.' } }, label = { Text("Amount (₹)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                extra?.invoke()
            }
        },
        confirmButton = {
            TextButton(onClick = { Money.parseToPaise(text)?.let(onSave); onDismiss() }, enabled = (Money.parseToPaise(text) ?: 0) > 0) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---------- Budgets ----------

@Composable
fun BudgetsScreen(onBack: () -> Unit, vm: BudgetsViewModel = hiltViewModel()) {
    val categories by vm.categories.collectAsState()
    val budgets by vm.budgets.collectAsState()
    val spent by vm.spentByCategory.collectAsState()
    val total by vm.spentTotal.collectAsState()
    var editing by remember { mutableStateOf<Pair<Long?, String>?>(null) }

    SubScaffold("Budgets", onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp)) {
            item {
                Text("Monthly limits. You get an alert at 80% and at 100%.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                val overall = budgets.firstOrNull { it.categoryId == null }
                Column(Modifier.fillMaxWidth().clickable { editing = null to "Monthly total" }.padding(vertical = 12.dp)) {
                    if (overall != null) BudgetBar("Monthly total", total, overall.limitPaise)
                    else Text("Monthly total: ${money(total)} spent · tap to set a budget")
                }
                HorizontalDivider()
            }
            items(categories.filter { it.isSpending }, key = { it.id }) { c ->
                val b = budgets.firstOrNull { it.categoryId == c.id }
                val s = spent[c.id] ?: 0L
                Row(Modifier.fillMaxWidth().clickable { editing = c.id to c.name }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CategoryBadge(c.icon, c.colour, 32)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        if (b != null) BudgetBar(c.name, s, b.limitPaise, c.colour)
                        else Row { Text(c.name, Modifier.weight(1f)); Text(if (s > 0) money(s) else "No budget", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (b != null) IconButton(onClick = { vm.delete(b.id) }) { Icon(Icons.Outlined.Delete, "Remove budget") }
                }
            }
        }
    }
    editing?.let { (catId, name) ->
        val existing = budgets.firstOrNull { it.categoryId == catId }
        AmountDialog(
            "$name budget",
            existing?.limitPaise?.let { (it / 100).toString() } ?: "",
            onDismiss = { editing = null },
            onSave = { vm.set(catId, it, existing?.alertAtPct ?: 80) },
        )
    }
}

// ---------- Bills ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillsScreen(onBack: () -> Unit, onRenewals: () -> Unit = {}, vm: BillsViewModel = hiltViewModel()) {
    val bills by vm.bills.collectAsState()
    var adding by remember { mutableStateOf(false) }

    SubScaffold("Bills and subscriptions", onBack, fab = {
        FloatingActionButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Add bill") }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Text(
                    "Openfriday finds repeating payments by itself and reads credit card due dates from SMS. You get a reminder before each due date.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            item {
                ListItem(
                    modifier = Modifier.clickable(onClick = onRenewals),
                    headlineContent = { Text("Renewals") },
                    supportingContent = { Text("Insurance, PUC, licence and service dates") },
                )
            }
            if (bills.isEmpty()) item { EmptyState("No bills yet.") }
            items(bills, key = { it.id }) { b ->
                ListItem(
                    headlineContent = { Text(b.name) },
                    supportingContent = {
                        Text(listOfNotNull(
                            b.amountPaise?.let { money(it) },
                            b.cycle.lowercase().replaceFirstChar { it.uppercase() },
                            "due ${b.nextDue.format(dayFormat)}",
                            when (b.origin) { "DETECTED" -> "found automatically"; "SMS" -> "from card SMS"; else -> null },
                        ).joinToString(" · "))
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(b.active, { vm.setActive(b, it) })
                            IconButton(onClick = { vm.delete(b.id) }) { Icon(Icons.Outlined.Delete, "Delete") }
                        }
                    },
                )
            }
        }
    }

    if (adding) {
        var name by remember { mutableStateOf("") }
        var amount by remember { mutableStateOf("") }
        var cycle by remember { mutableStateOf(Cycle.MONTHLY) }
        var day by remember { mutableStateOf(LocalDate.now().dayOfMonth.toString()) }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add a bill") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Name, e.g. Electricity") }, singleLine = true)
                    OutlinedTextField(amount, { v -> amount = v.filter { it.isDigit() || it == '.' } }, label = { Text("Amount (₹, optional)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(day, { v -> day = v.filter { it.isDigit() }.take(2) }, label = { Text("Due day of month") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Cycle.entries.forEach { c -> FilterChip(cycle == c, { cycle = c }, label = { Text(c.name.lowercase()) }) }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && (day.toIntOrNull() ?: 0) in 1..31, onClick = {
                    val today = LocalDate.now()
                    val d = day.toInt().coerceAtMost(today.lengthOfMonth())
                    var due = today.withDayOfMonth(d)
                    if (due.isBefore(today)) due = due.plusMonths(1).let { it.withDayOfMonth(day.toInt().coerceAtMost(it.lengthOfMonth())) }
                    vm.add(name.trim(), Money.parseToPaise(amount), cycle.name, due.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
                    adding = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}

// ---------- Accounts ----------

@Composable
fun AccountsScreen(onBack: () -> Unit, vm: AccountsViewModel = hiltViewModel()) {
    val accounts by vm.accounts.collectAsState()
    var renaming by remember { mutableStateOf<AccountEntity?>(null) }
    SubScaffold("Accounts", onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Text("Accounts and cards appear here when an SMS mentions them. Balances come from the latest bank SMS.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (accounts.isEmpty()) item { EmptyState("No accounts found yet.") }
            items(accounts, key = { it.id }) { a ->
                ListItem(
                    modifier = Modifier.clickable { renaming = a },
                    headlineContent = { Text(a.name) },
                    supportingContent = {
                        Text(a.balanceAt?.let { "as of ${it.format(dateTimeFormat)}" } ?: a.type.lowercase().replaceFirstChar { it.uppercase() })
                    },
                    trailingContent = { a.balancePaise?.let { Text(money(it, showPaise = true), style = MaterialTheme.typography.titleMedium) } },
                )
            }
        }
    }
    renaming?.let { a ->
        var name by remember(a.id) { mutableStateOf(a.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename account") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.rename(a, name.trim()); renaming = null }, enabled = name.isNotBlank()) { Text("Save") } },
            dismissButton = { TextButton(onClick = { vm.delete(a); renaming = null }) { Text("Delete") } },
        )
    }
}

// ---------- Categories and rules ----------

private val palette = listOf(0xFFE57373, 0xFF64B5F6, 0xFF81C784, 0xFFFFB74D, 0xFFBA68C8, 0xFF4DB6AC, 0xFFF06292, 0xFF90A4AE)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CategoriesScreen(onBack: () -> Unit, vm: CategoriesViewModel = hiltViewModel()) {
    val categories by vm.categories.collectAsState()
    val rules by vm.rules.collectAsState()
    var adding by remember { mutableStateOf(false) }
    SubScaffold("Categories and rules", onBack, fab = {
        FloatingActionButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Add category") }
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp)) {
            item { Text("Categories", style = MaterialTheme.typography.titleMedium) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(vertical = 8.dp)) {
                    categories.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CategoryBadge(c.icon, c.colour, 28)
                            Text(" ${c.name}" + if (!c.isSpending) " (not spending)" else "", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            item {
                Text("Learned rules", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
                Text("Created when you change a transaction's category. Delete one to let Openfriday guess again.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (rules.isEmpty()) item { EmptyState("No learned rules yet.") }
            items(rules, key = { it.first.id }) { (rule, catName) ->
                ListItem(
                    headlineContent = { Text(rule.pattern) },
                    supportingContent = { Text("→ $catName" + if (rule.markTransfer) " (transfer)" else "") },
                    trailingContent = { IconButton(onClick = { vm.deleteRule(rule) }) { Icon(Icons.Outlined.Delete, "Delete rule") } },
                )
            }
        }
    }
    if (adding) {
        var name by remember { mutableStateOf("") }
        var colour by remember { mutableStateOf(palette.first()) }
        var spending by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("New category") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        palette.forEach { p -> FilterChip(colour == p, { colour = p }, label = { CategoryBadge("label", p, 20) }) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Counts as spending", Modifier.weight(1f)); Switch(spending, { spending = it })
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { vm.addCategory(name, colour, spending); adding = false }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}

// ---------- Not parsed inbox ----------

private val amountGuess = Regex("(?:Rs\\.?|INR|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)

@Composable
fun UnparsedScreen(nav: NavController, vm: UnparsedViewModel = hiltViewModel()) {
    val messages by vm.messages.collectAsState()
    SubScaffold("Not parsed", { nav.popBackStack() }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Text("Bank messages Openfriday could not read. Tap one to add it by hand, or delete it. These stay on this phone only.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (messages.isEmpty()) item { EmptyState("Nothing here.") }
            items(messages, key = { it.id }) { m ->
                ListItem(
                    modifier = Modifier.clickable {
                        val paise = amountGuess.find(m.body)?.groupValues?.get(1)?.let(Money::parseToPaise) ?: 0L
                        val note = URLEncoder.encode(m.sender, "UTF-8")
                        nav.navigate("add?amount=$paise&note=$note&at=${m.receivedAt}&unparsedId=${m.id}")
                    },
                    overlineContent = { Text("${m.sender} · ${m.receivedAt.format(dateTimeFormat)}") },
                    headlineContent = { Text(m.body, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) },
                    trailingContent = { IconButton(onClick = { vm.delete(m) }) { Icon(Icons.Outlined.Delete, "Delete") } },
                )
                HorizontalDivider()
            }
        }
    }
}

// ---------- Search ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(nav: NavController, vm: SearchViewModel = hiltViewModel()) {
    val filter by vm.filter.collectAsState()
    val results by vm.results.collectAsState()
    val categories by vm.categories.collectAsState()
    val accounts by vm.accounts.collectAsState()
    SubScaffold("Search", { nav.popBackStack() }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(filter.query, { vm.filter.value = filter.copy(query = it) }, label = { Text("Merchant, note, tag or UPI ID") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(filter.minRupees?.toString() ?: "", { v -> vm.filter.value = filter.copy(minRupees = v.filter(Char::isDigit).toLongOrNull()) },
                            label = { Text("Min ₹") }, singleLine = true, modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(filter.maxRupees?.toString() ?: "", { v -> vm.filter.value = filter.copy(maxRupees = v.filter(Char::isDigit).toLongOrNull()) },
                            label = { Text("Max ₹") }, singleLine = true, modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.forEach { c ->
                            FilterChip(filter.categoryId == c.id, { vm.filter.value = filter.copy(categoryId = if (filter.categoryId == c.id) null else c.id) },
                                label = { Text(c.name) })
                        }
                    }
                    if (accounts.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        accounts.forEach { a ->
                            FilterChip(filter.accountId == a.id, { vm.filter.value = filter.copy(accountId = if (filter.accountId == a.id) null else a.id) },
                                label = { Text(a.name) })
                        }
                    }
                    Text("${results.size} results · ${money(results.filter { it.direction == "DEBIT" }.sumOf { it.amountPaise })} spent",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(results, key = { it.id }) { TransactionItem(it) { nav.navigate("transaction/${it.id}") } }
        }
    }
}
