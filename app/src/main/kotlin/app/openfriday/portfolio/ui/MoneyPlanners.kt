package app.openfriday.portfolio.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.BeachAccess
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.security.SecureStore
import app.openfriday.finance.AssetClass
import app.openfriday.finance.CapitalGains
import app.openfriday.finance.FdLadder
import app.openfriday.finance.Fire
import app.openfriday.finance.FundOverlap
import app.openfriday.finance.SipTracker
import app.openfriday.finance.TaxPlan
import app.openfriday.portfolio.data.PortfolioRepository
import app.openfriday.ui.common.Hints
import app.openfriday.ui.common.KeyValue
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileBar
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.TileValue
import app.openfriday.ui.common.money
import app.openfriday.ui.common.GlassButton as OutlinedButton
import app.openfriday.ui.common.GlossyButton as Button
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import app.openfriday.ui.common.GlossySwitch as Switch
import app.openfriday.ui.common.PillTextButton as TextButton
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

// ---------------------------------------------------------------- Tax-saving planner

@Singleton
class TaxPlanStore @Inject constructor(@ApplicationContext context: Context, private val store: SecureStore) {
    @Serializable
    data class Item(val id: Long, val fy: Int, val section: String, val label: String, val amountPaise: Long, val txId: Long? = null)

    private val prefs = context.getSharedPreferences("tax_plan", Context.MODE_PRIVATE)
    var selfSenior: Boolean get() = prefs.getBoolean("self_senior", false); set(v) = prefs.edit().putBoolean("self_senior", v).apply()
    var parentsSenior: Boolean get() = prefs.getBoolean("parents_senior", false); set(v) = prefs.edit().putBoolean("parents_senior", v).apply()
    var slabPct: Int get() = prefs.getInt("slab", 30); set(v) = prefs.edit().putInt("slab", v).apply()

    fun items(fy: Int) = store.list(KEY, Item.serializer()).filter { it.fy == fy }
    fun add(i: Item) { store.update(KEY, Item.serializer()) { it + i } }
    fun delete(id: Long) { store.update(KEY, Item.serializer()) { l -> l.filter { it.id != id } } }

    private companion object { const val KEY = "tax_plan_items" }
}

/** Payments that usually count as deductions, matched on the merchant or note. */
private val deductionHints = listOf(
    TaxPlan.Section.D_SELF to listOf("star health", "care health", "niva bupa", "max bupa", "hdfc ergo", "icici lombard", "aditya birla health", "manipal cigna",
        "bajaj allianz", "health insurance", "mediclaim", "tata aig", "acko health", "digit health"),
    TaxPlan.Section.CCD1B to listOf("nps", "pran", "protean", "nsdl cra", "kfin cra"),
    TaxPlan.Section.C80 to listOf("lic ", "life insurance", "tata aia", "hdfc life", "icici pru", "max life", "sbi life", "bajaj life", "ppf", "sukanya",
        "tuition", "school fee", "elss", "tax saver"),
)

@HiltViewModel
class TaxPlannerViewModel @Inject constructor(
    private val repo: PortfolioRepository,
    private val db: AppDatabase,
    val store: TaxPlanStore,
) : ViewModel() {
    data class Found(val txId: Long, val name: String, val date: LocalDate, val amountPaise: Long, val section: TaxPlan.Section)
    data class Ui(val lines: List<TaxPlan.Line>, val auto80c: Long, val items: List<TaxPlanStore.Item>, val found: List<Found>, val hints: List<String>)

    val fy = CapitalGains.fyOf(LocalDate.now())
    val ui = MutableStateFlow<Ui?>(null)

    init { load() }

    fun load() = viewModelScope.launch {
        val auto = runCatching { repo.section80c(fy) }.getOrDefault(0L)
        val items = store.items(fy)
        fun manual(s: TaxPlan.Section) = items.filter { it.section == s.name }.sumOf { it.amountPaise }
        val lines = TaxPlan.Section.entries.map { s ->
            TaxPlan.Line(s, manual(s) + if (s == TaxPlan.Section.C80) auto else 0, TaxPlan.limit(s, store.selfSenior, store.parentsSenior))
        }
        val zone = ZoneId.systemDefault()
        val range = CapitalGains.fyRange(fy)
        val used = items.mapNotNull { it.txId }.toSet()
        val rows = db.transactions().rows(range.start.atStartOfDay(zone).toInstant().toEpochMilli(), range.endInclusive.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        val found = rows.filter { it.direction == "DEBIT" && it.id !in used }.mapNotNull { r ->
            val text = " " + listOfNotNull(r.merchantName, r.note, r.upiId).joinToString(" ").lowercase() + " "
            val section = deductionHints.firstOrNull { (_, keys) -> keys.any { it in text } }?.first ?: return@mapNotNull null
            Found(r.id, r.merchantName ?: r.note ?: "Payment", java.time.Instant.ofEpochMilli(r.occurredAt).atZone(zone).toLocalDate(), r.amountPaise, section)
        }.take(20)
        ui.value = Ui(lines, auto, items, found, TaxPlan.suggestions(lines, TaxPlan.monthsLeft(LocalDate.now())))
    }

    fun add(section: TaxPlan.Section, label: String, paise: Long, txId: Long? = null) {
        store.add(TaxPlanStore.Item(System.currentTimeMillis(), fy, section.name, label.trim().ifBlank { section.label }, paise, txId)); load()
    }
    fun delete(id: Long) {
        val old = store.items(fy).firstOrNull { it.id == id }
        store.delete(id); load()
        if (old != null) app.openfriday.ui.common.Undo.offer("Removed ${old.label}") { store.add(old); load() }
    }
    fun setSenior(self: Boolean? = null, parents: Boolean? = null) { self?.let { store.selfSenior = it }; parents?.let { store.parentsSenior = it }; load() }
    fun setSlab(p: Int) { store.slabPct = p; load() }
}

@Composable
fun TaxPlannerScreen(nav: NavController, vm: TaxPlannerViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    var adding by rememberSaveable { mutableStateOf<String?>(null) }
    Page("Tax-saving planner", nav, actions = { IconButton(onClick = { adding = TaxPlan.Section.C80.name }) { Icon(Icons.Outlined.Add, "Add") } }) {
        val u = ui ?: return@Page
        val totalCounted = u.lines.sumOf { it.counted }
        item {
            Tile(Modifier.fillMaxWidth(), title = CapitalGains.fyLabel(vm.fy), color = TileColors.Teal, art = Icons.Outlined.Savings) {
                TileValue(money(totalCounted), "deductions so far · saves about ${money(TaxPlan.taxSaved(totalCounted, vm.store.slabPct.toDouble()))} at ${vm.store.slabPct}%")
            }
        }
        items(u.lines) { l ->
            SectionCard(l.section.label) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(money(l.usedPaise), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("  of ${money(l.limitPaise)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(6.dp))
                TileBar(l.usedPaise.toFloat() / l.limitPaise, MaterialTheme.colorScheme.primary, track = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                if (l.section == TaxPlan.Section.C80 && u.auto80c > 0) Note("Includes ${money(u.auto80c)} bought into holdings marked 80C.", Modifier.padding(top = 6.dp))
                u.items.filter { it.section == l.section.name }.forEach { i ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(i.label, Modifier.weight(1f)); Text(money(i.amountPaise))
                        IconButton(onClick = { vm.delete(i.id) }) { Icon(Icons.Outlined.Delete, "Remove") }
                    }
                }
                TextButton(onClick = { adding = l.section.name }) { Text("Add to ${l.section.label}") }
            }
        }
        if (u.hints.isNotEmpty()) item { SectionCard("What you could still do") { Hints(u.hints) } }
        if (u.found.isNotEmpty()) item {
            SectionCard("Payments that may count") {
                Note("Found in your transactions this year. Tap Add if they qualify.")
                u.found.forEach { f ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.name, maxLines = 1)
                            Note("${f.date} · ${money(f.amountPaise)} · ${f.section.label}")
                        }
                        TextButton(onClick = { vm.add(f.section, f.name, f.amountPaise, f.txId) }) { Text("Add") }
                    }
                }
            }
        }
        item {
            SectionCard("About you") {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("I'm 60 or older", Modifier.weight(1f)); Switch(vm.store.selfSenior, { vm.setSenior(self = it) }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Parents are 60 or older", Modifier.weight(1f)); Switch(vm.store.parentsSenior, { vm.setSenior(parents = it) }) }
                Text("Your tax slab", Modifier.padding(top = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 20, 30).forEach { p -> FilterChip(vm.store.slabPct == p, { vm.setSlab(p) }, label = { Text("$p%") }) }
                }
            }
        }
        item { Note("These deductions only apply under the old tax regime. Under the new regime (the default) only employer NPS (80CCD(2)) still counts. Estimates for planning, not tax advice.") }
    }

    adding?.let { sec ->
        var section by rememberSaveable { mutableStateOf(sec) }
        var label by rememberSaveable { mutableStateOf("") }
        var amount by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = null },
            title = { Text("Add a deduction") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TaxPlan.Section.entries.forEach { s -> FilterChip(section == s.name, { section = s.name }, label = { Text(s.label) }) }
                    }
                    TextFieldRow("What (e.g. EPF employee share, LIC)", label) { label = it }
                    NumberField("Amount for the year (₹)", amount, { amount = it })
                }
            },
            confirmButton = {
                TextButton(enabled = (amount.rupeesToPaise() ?: 0) > 0, onClick = {
                    vm.add(TaxPlan.Section.valueOf(section), label, amount.rupeesToPaise() ?: 0); adding = null
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { adding = null }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------- Portfolio checks

@HiltViewModel
class PortfolioChecksViewModel @Inject constructor(private val repo: PortfolioRepository, private val prefs: InvestPrefs) : ViewModel() {
    data class Ui(
        val overlap: List<FundOverlap.Group>,
        val allocation: List<app.openfriday.finance.Allocation.Line>,
        val rebalance: List<String>,
        val ladder: List<FdLadder.Quarter>,
        val ladderHints: List<String>,
        val maturingSoon: List<FdLadder.Rung>,
    )
    val ui = MutableStateFlow<Ui?>(null)

    init { load() }

    private fun load() = viewModelScope.launch {
        val s = repo.state()
        val funds = s.holdings.filter { it.assetClass in setOf(AssetClass.MUTUAL_FUND, AssetClass.ETF) }.map { it.holding.name }
        val target = prefs.target.first()
        val lines = app.openfriday.finance.Allocation.compute(s.byBucket, target)
        val today = LocalDate.now()
        val rungs = s.holdings.filter { it.assetClass in setOf(AssetClass.FD, AssetClass.RD) && it.holding.maturityDate != null }.mapNotNull { h ->
            runCatching { FdLadder.Rung(h.holding.name, LocalDate.parse(h.holding.maturityDate), h.value.valuePaise) }.getOrNull()
        }.filter { !it.maturity.isBefore(today) }
        val quarters = FdLadder.quarters(rungs, today)
        ui.value = Ui(FundOverlap.groups(funds), lines, app.openfriday.finance.Allocation.hints(lines), quarters, FdLadder.hints(quarters),
            rungs.filter { !it.maturity.isAfter(today.plusDays(60)) }.sortedBy { it.maturity })
    }
}

@Composable
fun PortfolioChecksScreen(nav: NavController, vm: PortfolioChecksViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    Page("Portfolio checks", nav) {
        val u = ui ?: return@Page
        item {
            SectionCard("Rebalancing") {
                u.allocation.forEach { l -> KeyValue(l.bucket.label, "%.0f%%".format(l.pct) + (l.targetPct?.let { " (target %.0f%%)".format(it) } ?: "")) }
                Spacer(Modifier.height(6.dp))
                if (u.rebalance.isEmpty()) Text("Every asset class is within 5 points of your target. Nothing to do.") else Hints(u.rebalance)
                TextButton(onClick = { nav.navigate("invest") }) { Text("Change target mix on Invest") }
            }
        }
        item {
            SectionCard("Mutual fund overlap") {
                if (u.overlap.isEmpty()) Text("No two of your funds are in the same category, so overlap is likely low.")
                u.overlap.forEach { g ->
                    Text(g.category, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                    g.funds.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
                    Note(g.note)
                }
                Note("Judged from fund names and categories; Friday doesn't download fund portfolios.", Modifier.padding(top = 6.dp))
            }
        }
        item {
            SectionCard("FD ladder") {
                if (u.ladder.all { it.totalPaise == 0L }) Text("No fixed deposits with a maturity date yet. Add them on Invest with their maturity date.")
                else {
                    val max = u.ladder.maxOf { it.totalPaise }.coerceAtLeast(1)
                    u.ladder.forEach { q ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(q.label, Modifier.weight(1.2f), style = MaterialTheme.typography.bodySmall)
                            Column(Modifier.weight(1f)) { TileBar(q.totalPaise.toFloat() / max, TileColors.Teal, track = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)) }
                            Text(if (q.totalPaise > 0) money(q.totalPaise) else "–", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (u.maturingSoon.isNotEmpty()) {
                        Text("Maturing in the next 60 days", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                        u.maturingSoon.forEach { KeyValue("${it.name} · ${it.maturity}", money(it.valuePaise)) }
                    }
                    if (u.ladderHints.isNotEmpty()) { Spacer(Modifier.height(6.dp)); Hints(u.ladderHints) }
                }
            }
        }
        item { Note("Friday also reminds you once a month if your mix drifts more than 5 points, and a week before an FD matures.") }
    }
}

// ---------------------------------------------------------------- Retirement / FIRE

@HiltViewModel
class FireViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: PortfolioRepository,
    private val db: AppDatabase,
) : ViewModel() {
    private val prefs = context.getSharedPreferences("fire", Context.MODE_PRIVATE)
    data class Form(val age: String, val retireAge: String, val expense: String, val invest: String, val returnPct: String, val inflation: String)
    val form = MutableStateFlow<Form?>(null)
    val corpus = MutableStateFlow(0L)
    val epf = MutableStateFlow(0L)

    init {
        viewModelScope.launch {
            val s = repo.state()
            corpus.value = s.assetsPaise
            epf.value = s.holdings.filter { it.assetClass == AssetClass.EPF }.sumOf { it.value.valuePaise }
            val zone = ZoneId.systemDefault()
            val now = System.currentTimeMillis()
            val rows = db.transactions().rows(now - 90L * 86_400_000, now)
            val spend = rows.filter { it.direction == "DEBIT" && !it.isTransfer && it.categoryName !in setOf("Investments", "Transfers") }.sumOf { it.amountPaise } / 3
            val txns = db.portfolio().allTxns()
            val sips = SipTracker.detect(txns.filter { it.type == "SIP" || it.type == "BUY" }.map { SipTracker.Purchase(it.holdingId, LocalDate.parse(it.date), it.amountPaise) }, LocalDate.now())
                .sumOf { it.amountPaise }
            form.value = Form(
                prefs.getString("age", "") ?: "",
                prefs.getString("retire", "50") ?: "50",
                prefs.getString("expense", null) ?: (spend / 100).takeIf { it > 0 }?.toString().orEmpty(),
                prefs.getString("invest", null) ?: (sips / 100).takeIf { it > 0 }?.toString().orEmpty(),
                prefs.getString("return", "11") ?: "11",
                prefs.getString("inflation", "6") ?: "6",
            )
        }
    }

    fun set(f: Form) {
        form.value = f
        prefs.edit().putString("age", f.age).putString("retire", f.retireAge).putString("expense", f.expense).putString("invest", f.invest)
            .putString("return", f.returnPct).putString("inflation", f.inflation).apply()
    }
}

@Composable
fun FireScreen(nav: NavController, vm: FireViewModel = hiltViewModel()) {
    val f by vm.form.collectAsState()
    val corpus by vm.corpus.collectAsState()
    val epf by vm.epf.collectAsState()
    Page("Retirement and FIRE", nav) {
        val form = f ?: return@Page
        val age = form.age.toIntOrNull()
        val retire = form.retireAge.toIntOrNull()
        val result = if (age != null && retire != null && retire > age && (form.expense.rupeesToPaise() ?: 0) > 0) Fire.plan(
            Fire.Input(age, retire, form.expense.rupeesToPaise()!!, corpus, form.invest.rupeesToPaise() ?: 0,
                inflationPct = form.inflation.toDoubleOrNull() ?: 6.0, returnPct = form.returnPct.toDoubleOrNull() ?: 11.0),
        ) else null
        item {
            Tile(Modifier.fillMaxWidth(), title = "Financial independence", color = if (result?.onTrack == true) TileColors.Green else TileColors.Purple, art = Icons.Outlined.BeachAccess) {
                if (result == null) TileValue("Fill in your age", "and monthly spending below")
                else {
                    TileValue(money(result.corpusNeededPaise), "needed at $retire (${result.years} years away)")
                    Spacer(Modifier.height(8.dp))
                    TileBar((result.projectedPaise.toFloat() / result.corpusNeededPaise).coerceIn(0f, 1f), Color.White)
                    Text("On track for ${money(result.projectedPaise)} · " + (result.fireAge?.let { "free at $it" } ?: "not free by 75 at this pace"),
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
        result?.let { r ->
            item {
                SectionCard("The plan") {
                    KeyValue("Today's spending at $retire", money(r.expenseAtRetirePaise) + " a month")
                    KeyValue("Corpus needed", money(r.corpusNeededPaise))
                    KeyValue("Invested today", money(corpus))
                    if (epf > 0) Note("Includes EPF ${money(epf)}.")
                    KeyValue("Monthly investing needed", money(r.sipNeededPaise), bold = true)
                    KeyValue("You invest now", money(form.invest.rupeesToPaise() ?: 0))
                    Spacer(Modifier.height(6.dp))
                    Text(if (r.onTrack) "At this pace you reach the corpus by $retire." else "You're short by ${money(r.corpusNeededPaise - r.projectedPaise)}. Raising your monthly investing to ${money(r.sipNeededPaise)} closes the gap.")
                }
            }
        }
        item {
            SectionCard("Your numbers") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Age", form.age, { vm.set(form.copy(age = it)) }, Modifier.weight(1f))
                    NumberField("Retire at", form.retireAge, { vm.set(form.copy(retireAge = it)) }, Modifier.weight(1f))
                }
                NumberField("Monthly spending today (₹)", form.expense, { vm.set(form.copy(expense = it)) })
                NumberField("Monthly investing now (₹)", form.invest, { vm.set(form.copy(invest = it)) })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Return %", form.returnPct, { vm.set(form.copy(returnPct = it)) }, Modifier.weight(1f))
                    NumberField("Inflation %", form.inflation, { vm.set(form.copy(inflation = it)) }, Modifier.weight(1f))
                }
                Note("Spending starts from your last 3 months and investing from your SIPs; change them as you like. Uses a 3.5% yearly withdrawal rate.")
            }
        }
        item { Note("A planning estimate, not financial advice. Returns are never guaranteed.") }
    }
}
