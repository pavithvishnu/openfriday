package app.openfriday.portfolio.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import app.openfriday.ui.common.GlossyFab as FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.db.GoalEntity
import app.openfriday.core.db.LiabilityEntity
import app.openfriday.core.db.PriceAlertEntity
import app.openfriday.finance.CapitalGains
import app.openfriday.finance.PriceFeeds.GOLD_SYMBOL
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.money
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolScaffold(
    title: String,
    nav: NavController,
    fab: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        floatingActionButton = { fab?.invoke() },
        content = content,
    )
}

// ---------------------------------------------------------------- Import

@Composable
fun ImportScreen(nav: NavController, vm: ImportViewModel = hiltViewModel()) {
    val busy by vm.busy.collectAsState()
    val result by vm.result.collectAsState()
    val needsPassword by vm.needsPassword.collectAsState()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.import(uri) }

    ToolScaffold("Import holdings", nav) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard("Mutual funds and demat: CAS statement") {
                Text("The Consolidated Account Statement lists every mutual fund folio, with all transactions, so XIRR and capital gains are exact.")
                Spacer(Modifier.height(6.dp))
                Text(
                    "Get it free from camsonline.com (Investor Services, CAS - CAMS+KFintech, choose Detailed and a password), " +
                        "or from the NSDL/CDSL monthly e-CAS email. Then pick the PDF here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
            SectionCard("Groww, INDmoney or any broker: holdings file") {
                Text("Download the holdings report as Excel or CSV from the app or website, then pick it here. Columns are matched by name (name, ISIN or symbol, quantity, average price).\n\nFor tax: pick the realised P&L / capital gains report too (Groww: Reports → Stocks/Mutual funds → Capital gains; INDmoney: Reports → P&L). Its buy and sell dates fill in the Tax screen.")
            }
            SectionCard(if (app.openfriday.core.Edition.FULL) "PF (EPF): passbook PDF or EPFO SMS" else "PF (EPF): passbook PDF") {
                Text(if (!app.openfriday.core.Edition.FULL) "Friday keeps one EPF holding per PF account, from the passbook you pick here."
                    else "Friday reads EPFO's monthly credit and yearly interest SMS on its own and keeps one EPF holding per PF account up to date.")
                Spacer(Modifier.height(6.dp))
                Text(
                    "For the full balance now, download the member passbook from passbook.epfindia.gov.in (sign in with your UAN, pick the member ID, " +
                        "Download Passbook) and pick the PDF here. Do it once per member ID if you have an old and a new employer.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(
                onClick = { pick.launch(arrayOf("application/pdf", "text/csv", "text/comma-separated-values", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "*/*")) },
                enabled = !busy, modifier = Modifier.fillMaxWidth(),
            ) { Text("Choose a file") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            result?.let { SectionCard("Result") { Text(it) } }
            Text("The file is read on this phone and never uploaded.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    needsPassword?.let { uri ->
        var pw by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { vm.needsPassword.value = null },
            title = { Text("PDF password") },
            text = {
                Column {
                    Text("CAMS/KFintech: the password you chose. NSDL/CDSL e-CAS: PAN in capitals plus date of birth (DDMMYYYY).")
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(pw, { pw = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), label = { Text("Password") })
                    result?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = { vm.import(uri, pw) }, enabled = pw.isNotEmpty() && !busy) { Text("Open") } },
            dismissButton = { TextButton(onClick = { vm.needsPassword.value = null }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------- Goals

@Composable
fun GoalsScreen(nav: NavController, vm: GoalsViewModel = hiltViewModel()) {
    val goals by vm.goals.collectAsState()
    val state by vm.state.collectAsState()
    var editing by remember { mutableStateOf<GoalEntity?>(null) }
    var adding by remember { mutableStateOf(false) }

    ToolScaffold("Goals", nav, fab = { FloatingActionButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Add goal") } }) { pad ->
        if (goals.isEmpty()) {
            EmptyState("Add a goal such as Emergency fund or House, then link holdings to it from each holding's page.", Modifier.padding(pad))
        } else {
            LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(goals, key = { it.id }) { g ->
                    val linked = state.holdings.filter { it.holding.goalId == g.id }
                    val have = linked.sumOf { it.value.valuePaise }
                    val frac = if (g.targetPaise > 0) (have.toDouble() / g.targetPaise).coerceIn(0.0, 1.0) else 0.0
                    SectionCard(g.name, onClick = { editing = g }) {
                        Text("${money(have)} of ${money(g.targetPaise)}", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { frac.toFloat() }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        val pace = app.openfriday.portfolio.data.GoalTracker.pace(g, have, LocalDate.now())
                        val sub = buildString {
                            append("${linked.size} holding${if (linked.size == 1) "" else "s"} linked")
                            if (have >= g.targetPaise) append(" · reached")
                            else if (g.targetDate != null) {
                                append(" · ${pace.monthsLeft} months left")
                                pace.monthlyWithReturnPaise?.let { append("\nSIP about ${money(it)} a month at 10% returns (${money(pace.monthlyNoReturnPaise ?: 0)} without)") }
                            }
                        }
                        pace.aheadPaise?.takeIf { have < g.targetPaise }?.let { a ->
                            Text(if (a >= 0) "On track, ${money(a)} ahead" else "${money(-a)} behind where you'd want to be",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (a >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        }
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (adding || editing != null) {
        val g = editing
        var name by rememberSaveable { mutableStateOf(g?.name ?: "") }
        var target by rememberSaveable { mutableStateOf(g?.targetPaise?.paiseToRupeesText() ?: "") }
        var date by remember { mutableStateOf(g?.targetDate?.let(LocalDate::parse)) }
        val close = { adding = false; editing = null }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(if (g == null) "New goal" else "Edit goal") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextFieldRow("Name", name) { name = it }
                    NumberField("Target amount (₹)", target, { target = it })
                    DateField("Target date", date, { date = it })
                    if (g != null) TextButton(onClick = { vm.delete(g.id); close() }) { Text("Delete goal", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank() && (target.rupeesToPaise() ?: 0) > 0,
                    onClick = {
                        val base = g ?: GoalEntity(name = "", targetPaise = 0, targetDate = null)
                        vm.save(base.copy(name = name.trim(), targetPaise = target.rupeesToPaise()!!, targetDate = date?.toString(), updatedAt = System.currentTimeMillis()))
                        close()
                    },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------- Tax

@Composable
fun TaxScreen(nav: NavController, vm: TaxViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val fy by vm.fy.collectAsState()

    ToolScaffold("Capital gains and tax", nav) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    IconButton(onClick = { vm.setFy(fy - 1) }) { Icon(Icons.Outlined.ChevronLeft, "Previous year") }
                    Text(CapitalGains.fyLabel(fy), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { vm.setFy(fy + 1) }, enabled = fy < CapitalGains.fyOf(LocalDate.now())) { Icon(Icons.Outlined.ChevronRight, "Next year") }
                }
            }
            val u = ui
            if (u == null) {
                item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            } else {
                val s = u.summary
                item {
                    SectionCard("Realised gains") {
                        TaxLine("Equity short term (20%)", s.equityStcgPaise)
                        TaxLine("Equity long term (12.5% above ₹1.25 lakh)", s.equityLtcgPaise)
                        TaxLine("Other long term (12.5%)", s.otherLtcgPaise)
                        TaxLine("Taxed at your slab rate", s.slabGainsPaise)
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        TaxLine("Estimated tax (before cess, excluding slab gains)", s.estimatedTaxPaise, bold = true)
                    }
                }
                if (fy == CapitalGains.fyOf(LocalDate.now())) {
                    val room = (CapitalGains.LTCG_EXEMPTION_PAISE - maxOf(0L, s.equityLtcgPaise)).coerceAtLeast(0)
                    item {
                        SectionCard("Tax harvesting") {
                            Text(
                                if (room > 0) "You can still book about ${money(room)} of long-term equity gains tax free this year. " +
                                    "Unrealised equity gains now: ${money(u.unrealisedLtcgPaise)} (check each holding is over 12 months old)."
                                else "This year's ₹1.25 lakh long-term exemption is used up.",
                            )
                        }
                    }
                }
                item {
                    SectionCard("Section 80C investments") {
                        TaxLine("Counted so far", u.sec80c)
                        TaxLine("Room left in ₹1.5 lakh", (1_50_000_00L - u.sec80c).coerceAtLeast(0))
                        Text("Mark ELSS, PPF and similar holdings as 80C on their edit page. Only the old tax regime uses 80C.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (u.gains.isNotEmpty()) {
                    item { Text("Sales", style = MaterialTheme.typography.titleMedium) }
                    items(u.gains) { g ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(u.names[g.holdingId] ?: "Sold holding", maxLines = 1)
                                Text("Sold ${g.saleDate}, bought ${g.buyDate} · ${g.term.name.lowercase()}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(signedMoney(g.gainPaise), color = gainColour(g.gainPaise))
                        }
                    }
                }
                item {
                    Text("Estimates for planning only, using Budget 2024 rates. Check with your ITR or a tax professional.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun TaxLine(label: String, paise: Long, bold: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Text(label, Modifier.weight(1f).padding(end = 12.dp), fontWeight = if (bold) FontWeight.SemiBold else null)
        Text(money(paise), fontWeight = if (bold) FontWeight.SemiBold else null, maxLines = 1, softWrap = false)
    }
}

// ---------------------------------------------------------------- Alerts

private val alertKinds = listOf(
    "DROP_PCT_DAY" to "Falls by % in a day",
    "RISE_PCT_DAY" to "Rises by % in a day",
    "BELOW" to "Goes below price",
    "ABOVE" to "Goes above price",
)

private val alertPresets = listOf("^NSEI" to "Nifty 50", "^BSESN" to "Sensex", "^NSEBANK" to "Bank Nifty", GOLD_SYMBOL to "Gold (₹/g)", "BTC-INR" to "Bitcoin")

@Composable
fun AlertsScreen(nav: NavController, vm: AlertsViewModel = hiltViewModel()) {
    val alerts by vm.alerts.collectAsState()
    var adding by remember { mutableStateOf(false) }

    ToolScaffold("Price alerts", nav, fab = { FloatingActionButton(onClick = { adding = true }) { Icon(Icons.Filled.Add, "Add alert") } }) { pad ->
        if (alerts.isEmpty()) {
            EmptyState("Get a notification when Nifty drops 2% in a day, or gold goes below a price. Checked at each price refresh.", Modifier.padding(pad))
        } else {
            LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 112.dp)) {
                items(alerts, key = { it.id }) { a ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.label)
                            val kind = alertKinds.firstOrNull { it.first == a.kind }?.second ?: a.kind
                            val v = if (a.kind.endsWith("PCT_DAY")) "${a.value}%" else "₹${a.value}"
                            Text("$kind: $v" + (a.lastFiredDate?.let { " · last fired $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(a.enabled, { vm.toggle(a) })
                        IconButton(onClick = { vm.delete(a.id) }) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                }
            }
        }
    }

    if (adding) {
        var symbol by rememberSaveable { mutableStateOf("^NSEI") }
        var label by rememberSaveable { mutableStateOf("Nifty 50") }
        var kind by rememberSaveable { mutableStateOf("DROP_PCT_DAY") }
        var value by rememberSaveable { mutableStateOf("2") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("New alert") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Watch", style = MaterialTheme.typography.labelLarge)
                    FlowChips(alertPresets.map { it.second }, label) { picked ->
                        alertPresets.first { it.second == picked }.let { symbol = it.first; label = it.second }
                    }
                    TextFieldRow("Yahoo symbol, e.g. RELIANCE.NS", symbol) { symbol = it.trim() }
                    TextFieldRow("Label", label) { label = it }
                    Text("When it", style = MaterialTheme.typography.labelLarge)
                    alertKinds.forEach { (k, l) ->
                        Row(Modifier.fillMaxWidth().clickable { kind = k }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            app.openfriday.ui.common.GlossyRadio(kind == k, { kind = k })
                            Text(l)
                        }
                    }
                    NumberField(if (kind.endsWith("PCT_DAY")) "Percent" else "Price (₹)", value, { value = it })
                }
            },
            confirmButton = {
                TextButton(enabled = symbol.isNotBlank() && value.toDoubleOrNull() != null, onClick = {
                    vm.add(PriceAlertEntity(symbol = symbol, label = label.ifBlank { symbol }, kind = kind, value = value.toDouble()))
                    adding = false
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun FlowChips(options: List<String>, selected: String, onPick: (String) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o -> FilterChip(o == selected, { onPick(o) }, label = { Text(o) }) }
    }
}

// ---------------------------------------------------------------- Loans

@Composable
fun LoansScreen(nav: NavController, vm: LiabilitiesViewModel = hiltViewModel()) {
    val state by vm.state.collectAsState()
    var editing by remember { mutableStateOf<LiabilityEntity?>(null) }

    ToolScaffold("Loans", nav, fab = { FloatingActionButton(onClick = { nav.navigate("addAsset?loan=true") }) { Icon(Icons.Filled.Add, "Add loan") } }) { pad ->
        if (state.liabilities.isEmpty()) {
            EmptyState("Add a home, car or personal loan to see what you owe and your true net worth.", Modifier.padding(pad))
        } else {
            LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    SectionCard("Total outstanding") { Text(money(state.liabilitiesPaise), style = MaterialTheme.typography.headlineSmall) }
                }
                items(state.liabilities, key = { it.liability.id }) { v ->
                    val l = v.liability
                    val paid = app.openfriday.finance.Loans.monthsPaid(LocalDate.parse(l.start), LocalDate.now()).coerceAtMost(l.tenureMonths)
                    SectionCard(l.name, onClick = { editing = l }) {
                        Text("${money(v.outstandingPaise)} left", fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { if (l.tenureMonths > 0) paid.toFloat() / l.tenureMonths else 0f }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Text("EMI ${money(l.emiPaise)} · ${l.ratePct}% · $paid of ${l.tenureMonths} months paid" +
                            (if (l.outstandingOverridePaise != null) " · balance set by you" else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    editing?.let { l ->
        var balance by rememberSaveable { mutableStateOf(l.outstandingOverridePaise?.paiseToRupeesText() ?: "") }
        var rate by rememberSaveable { mutableStateOf(l.ratePct.toString()) }
        var emi by rememberSaveable { mutableStateOf(l.emiPaise.paiseToRupeesText()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(l.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Interest rate (%)", rate, { rate = it })
                    NumberField("EMI (₹)", emi, { emi = it })
                    NumberField("Actual balance from bank (₹, optional)", balance, { balance = it })
                    Text("Leave the balance empty to estimate it from the EMI schedule.", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.delete(l.id); editing = null }) { Text("Delete loan", color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.save(l.copy(
                        ratePct = rate.toDoubleOrNull() ?: l.ratePct,
                        emiPaise = emi.rupeesToPaise() ?: l.emiPaise,
                        outstandingOverridePaise = balance.rupeesToPaise(),
                        updatedAt = System.currentTimeMillis(),
                    ))
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}
