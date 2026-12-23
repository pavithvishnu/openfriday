package app.openfriday.expenses.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Receipt
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import app.openfriday.ui.common.GlossyFab as FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import app.openfriday.ui.common.GlassListItem as ListItem
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import app.openfriday.ui.common.GlossySwitch as Switch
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
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }, actions = actions)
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
    val suggestions by vm.suggestions.collectAsState()
    var editing by remember { mutableStateOf<Pair<Long?, String>?>(null) }

    SubScaffold("Budgets", onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 112.dp)) {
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
            val open = suggestions.filterKeys { k -> budgets.none { it.categoryId == k } && (k == null || categories.any { it.id == k && it.isSpending }) }
            if (open.isNotEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Suggested limits come from your last three months.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    app.openfriday.ui.common.GlassButton(onClick = { open.forEach { (k, v) -> vm.set(k, v, 80) } }) { Text(if (open.size == 1) "Use the suggestion" else "Use all ${open.size} suggestions") }
                }
            }
            items(categories.filter { it.isSpending }, key = { it.id }) { c ->
                val b = budgets.firstOrNull { it.categoryId == c.id }
                val s = spent[c.id] ?: 0L
                Row(Modifier.fillMaxWidth().clickable { editing = c.id to c.name }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CategoryBadge(c.icon, c.colour, 32)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        if (b != null) BudgetBar(c.name, s, b.limitPaise, c.colour)
                        else {
                            Row { Text(c.name, Modifier.weight(1f)); Text(if (s > 0) money(s) else "No budget", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            suggestions[c.id]?.let { Text("Suggested ${money(it)} a month", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                        }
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
            (existing?.limitPaise ?: suggestions[catId])?.let { (it / 100).toString() } ?: "",
            onDismiss = { editing = null },
            onSave = { vm.set(catId, it, existing?.alertAtPct ?: 80) },
        )
    }
}

// ---------- Bills ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BillsScreen(onBack: () -> Unit, vm: BillsViewModel = hiltViewModel()) {
    val bills by vm.bills.collectAsState()
    var adding by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val now = System.currentTimeMillis()
    val day = 86_400_000L
    val today0 = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    val active = bills.filter { it.active }
    val overdue = active.filter { it.nextDue < today0 }
    val soon = active.filter { it.nextDue >= today0 && it.nextDue <= now + 7 * day }
    val later = active.filter { it.nextDue > now + 7 * day }.sortedBy { it.nextDue }
    val paused = bills.filter { !it.active }
    val due30 = active.filter { it.nextDue <= now + 30 * day }
    val monthlySubs = active.filter { it.kind != "CARD_DUE" }.sumOf { b ->
        val p = b.amountPaise ?: 0
        when (b.cycle) { "WEEKLY" -> p * 52 / 12; "QUARTERLY" -> p / 3; "YEARLY" -> p / 12; else -> p }
    }

    // "Add bill" lives in the top bar so it never covers a card's "Mark paid" button.
    SubScaffold("Bills and subscriptions", onBack, actions = {
        IconButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Add bill") }
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            // Room below the last card for the "Add bill" button.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                androidx.compose.material3.Card(
                    shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
                    colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                ) {
                    Column(
                        Modifier.fillMaxWidth()
                            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(scheme.primaryContainer, scheme.tertiaryContainer)))
                            .padding(20.dp),
                    ) {
                        Text("Due in the next 30 days", style = MaterialTheme.typography.labelLarge, color = scheme.onPrimaryContainer)
                        Text(money(due30.sumOf { it.amountPaise ?: 0 }), style = MaterialTheme.typography.displaySmall,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = scheme.onPrimaryContainer)
                        Text(
                            "${due30.size} bill${if (due30.size == 1) "" else "s"}" +
                                (if (overdue.isNotEmpty()) " · ${overdue.size} overdue" else "") +
                                (if (monthlySubs > 0) " · subscriptions about ${money(monthlySubs)} a month" else ""),
                            style = MaterialTheme.typography.bodyMedium, color = scheme.onPrimaryContainer,
                        )
                    }
                }
            }
            if (bills.isEmpty()) item { EmptyState("No bills yet. Openfriday finds repeating payments and card due dates from bank messages by itself, or add one.") }
            fun section(title: String, list: List<app.openfriday.core.db.RecurringBillEntity>, color: androidx.compose.ui.graphics.Color? = null) {
                if (list.isEmpty()) return
                item(key = "h_$title") {
                    Text(title, style = MaterialTheme.typography.titleSmall, color = color ?: scheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, start = 4.dp))
                }
                items(list, key = { it.id }) { b -> BillCard(b, vm) }
            }
            section("Overdue", overdue.sortedBy { it.nextDue }, scheme.error)
            section("Due this week", soon.sortedBy { it.nextDue })
            section("Later", later)
            section("Paused", paused)
            item {
                Text(
                    "Friday finds repeating payments by itself and reads credit card due dates from bank messages, then reminds you before each one. A bill moves to its next date when its payment comes in or you mark it paid; until then it stays here as overdue.",
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 8.dp),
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

@Composable
private fun BillIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.layout.Box(
        Modifier.size(40.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = tint) }
}

@Composable
private fun BillCard(b: app.openfriday.core.db.RecurringBillEntity, vm: BillsViewModel) {
    val scheme = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), java.time.Instant.ofEpochMilli(b.nextDue).atZone(ZoneId.systemDefault()).toLocalDate())
    val (icon, tint) = when (b.kind) {
        "CARD_DUE" -> Icons.Outlined.CreditCard to androidx.compose.ui.graphics.Color(0xFFFF8A65)
        "SUBSCRIPTION" -> Icons.Outlined.Autorenew to scheme.tertiary
        else -> Icons.Outlined.Receipt to scheme.primary
    }
    val dueText = when {
        !b.active -> "Paused"
        days < 0 -> "Overdue ${-days} day${if (days == -1L) "" else "s"}"
        days == 0L -> "Due today"
        days == 1L -> "Due tomorrow"
        days <= 7 -> "Due in $days days"
        else -> "Due ${b.nextDue.format(dayFormat)}"
    }
    val dueColor = when { !b.active -> scheme.outline; days < 0 -> scheme.error; days <= 3 -> androidx.compose.ui.graphics.Color(0xFFFFB74D); else -> scheme.onSurfaceVariant }
    androidx.compose.material3.Card(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = app.openfriday.ui.common.glass(MaterialTheme.colorScheme.onSurface.red > 0.5f)),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BillIcon(icon, tint)
                androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 12.dp))
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text(app.openfriday.parsing.MerchantNormalizer.tidy(b.name), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(
                            if (b.kind == "CARD_DUE") "Card bill" else b.cycle.lowercase().replaceFirstChar { it.uppercase() },
                            when (b.origin) { "DETECTED" -> "found automatically"; "SMS" -> "from card SMS"; else -> null },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                    )
                }
                b.amountPaise?.let { Text(money(it), style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold) }
                androidx.compose.foundation.layout.Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                    androidx.compose.material3.DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        androidx.compose.material3.DropdownMenuItem(text = { Text(if (b.active) "Pause reminders" else "Resume") }, onClick = { menu = false; vm.setActive(b, !b.active) })
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Delete", color = scheme.error) }, onClick = { menu = false; vm.delete(b) })
                    }
                }
            }
            if (b.active && days < 0) Text("Did you pay this? I haven't seen a matching payment.",
                Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            if (b.active) {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(50), color = dueColor.copy(alpha = 0.14f)) {
                        Text(dueText, color = dueColor, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    app.openfriday.ui.common.GlassButton(onClick = { vm.markPaid(b) }) {
                        Icon(Icons.Outlined.Check, null, Modifier.size(18.dp))
                        androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 6.dp))
                        Text(if (days < 0) "Yes, paid" else "Mark paid")
                    }
                }
            }
        }
    }
}

// ---------- Accounts ----------

@Composable
fun AccountsScreen(onBack: () -> Unit, vm: AccountsViewModel = hiltViewModel()) {
    val accounts by vm.accounts.collectAsState()
    var renaming by remember { mutableStateOf<AccountEntity?>(null) }
    SubScaffold("Accounts", onBack) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 112.dp)) {
            item {
                Text("Accounts and cards appear here when a bank message mentions them. Balances come from the latest one.",
                    Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (accounts.isEmpty()) item { EmptyState("No accounts found yet.") }
            items(accounts, key = { it.id }) { a ->
                ListItem(
                    modifier = Modifier.clickable { renaming = a },
                    headlineContent = { Text(a.name) },
                    supportingContent = {
                        Text(a.balanceAt?.let { "From bank messages · as of ${it.format(dateTimeFormat)}" } ?: a.type.lowercase().replaceFirstChar { it.uppercase() })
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
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 112.dp)) {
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
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 112.dp)) {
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
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 112.dp)) {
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
                    Text("${results.size} results · ${money(results.filter { it.direction == "DEBIT" && !it.isTransfer }.sumOf { it.amountPaise })} spent",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(results, key = { it.id }) { TransactionItem(it) { nav.navigate("transaction/${it.id}") } }
        }
    }
}
