package app.openfriday.expenses.ui

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.TimeRange
import app.openfriday.core.db.PortfolioDao
import app.openfriday.core.db.RecurringBillDao
import app.openfriday.core.db.RecurringBillEntity
import app.openfriday.core.db.TransactionDao
import app.openfriday.core.security.SecureStore
import app.openfriday.finance.Loans
import app.openfriday.finance.MoneyBack
import app.openfriday.finance.SipTracker
import app.openfriday.parsing.Money
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.open
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.money
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

private val dayFmt = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private fun Long.day() = Instant.ofEpochMilli(this).atZone(TimeRange.zone).toLocalDate()

// ---------------- Subscriptions ----------------

data class SubRow(val bill: RecurringBillEntity, val yearlyPaise: Long, val latestPaise: Long?, val priceUp: Boolean, val unusedDays: Int?)

/** Known apps behind common Indian subscriptions, to check when they were last opened. */
private val subscriptionApps = mapOf(
    "netflix" to "com.netflix.mediaclient", "spotify" to "com.spotify.music", "hotstar" to "in.startv.hotstar",
    "jiohotstar" to "in.startv.hotstar", "prime" to "com.amazon.avod.thirdpartyclient", "youtube" to "com.google.android.youtube",
    "zee5" to "com.graymatrix.did", "sonyliv" to "com.sonyliv", "swiggy" to "in.swiggy.android", "zomato" to "com.application.zomato",
    "cult" to "fit.cure.android", "audible" to "com.audible.application", "apple" to "com.apple.android.music",
    "linkedin" to "com.linkedin.android", "chatgpt" to "com.openai.chatgpt", "claude" to "com.anthropic.claude",
)

@HiltViewModel
class SubscriptionsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bills: RecurringBillDao,
    private val transactions: TransactionDao,
) : ViewModel() {
    val rows = MutableStateFlow<List<SubRow>>(emptyList())
    val usageAccess = MutableStateFlow(false)

    fun load() = viewModelScope.launch {
        usageAccess.value = hasUsageAccess()
        val lastUsed = if (usageAccess.value) lastUsed() else emptyMap()
        val now = System.currentTimeMillis()
        val recent = transactions.rows(now - 400L * 86_400_000, now).filter { it.direction == "DEBIT" }
        rows.value = bills.all().filter { it.active && (it.kind == "SUBSCRIPTION" || it.cycle in setOf("MONTHLY", "YEARLY", "QUARTERLY") && it.kind != "CARD_DUE") }.map { b ->
            val cycleDays = when (b.cycle) { "WEEKLY" -> 7; "QUARTERLY" -> 91; "YEARLY" -> 365; else -> 30 }
            val latest = recent.firstOrNull { (b.merchantId != null && it.merchantId == b.merchantId) || (it.merchantName ?: "").equals(b.name, true) }?.amountPaise
            val usual = b.amountPaise ?: latest ?: 0
            val key = subscriptionApps.keys.firstOrNull { b.name.lowercase().replace(" ", "").contains(it) }
            val pkg = key?.let { subscriptionApps[it] }
            val unused = pkg?.let { p -> lastUsed[p]?.let { ((now - it) / 86_400_000).toInt() } ?: if (isInstalled(p)) 30 else null }
            SubRow(b, MoneyBack.yearly(usual, cycleDays), latest, latest != null && MoneyBack.priceRise(usual, latest), unused?.takeIf { it >= 21 })
        }.sortedByDescending { it.yearlyPaise }
    }

    private fun isInstalled(p: String) = runCatching { context.packageManager.getPackageInfo(p, 0) }.isSuccess

    private fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    }

    private fun lastUsed(): Map<String, Long> {
        val usm = context.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        return usm.queryAndAggregateUsageStats(now - 60L * 86_400_000, now).mapValues { it.value.lastTimeUsed }.filterValues { it > 0 }
    }

    fun cancel(b: RecurringBillEntity) = viewModelScope.launch {
        bills.update(b.copy(active = false)); load()
        app.openfriday.ui.common.Undo.offer("${b.name} marked cancelled") { bills.update(b); load() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(nav: NavController, vm: SubscriptionsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val rows by vm.rows.collectAsState()
    val usage by vm.usageAccess.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    Scaffold(topBar = { TopAppBar(title = { Text("Subscriptions") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Tile(Modifier.fillMaxWidth(), title = "Repeating charges", color = TileColors.Pink, art = Icons.Outlined.Autorenew) {
                    Text(money(rows.sumOf { it.yearlyPaise }) + " a year", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text("${rows.size} subscriptions and bills found in your payments", style = MaterialTheme.typography.bodyMedium)
                    val unused = rows.count { it.unusedDays != null }
                    if (unused > 0) Text("$unused look unused: worth cancelling?", fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
                    if (!usage) TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
                        Text("Allow usage access to spot apps you don't open", color = androidx.compose.ui.graphics.Color.White)
                    }
                }
            }
            if (rows.isEmpty()) item { EmptyState("No repeating charges found yet. They show up after two or three payments to the same place.") }
            items(rows, key = { it.bill.id }) { r ->
                Tile(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(app.openfriday.parsing.MerchantNormalizer.tidy(r.bill.name), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text((r.bill.amountPaise?.let { money(it) } ?: "Varies") + " " + r.bill.cycle.lowercase() + " · " + money(r.yearlyPaise) + "/yr",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (r.priceUp) Text("Price went up to ${money(r.latestPaise!!)}", color = TileColors.Orange, style = MaterialTheme.typography.bodySmall)
                            r.unusedDays?.let { Text("App not opened in $it+ days", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        }
                        TextButton(onClick = { vm.cancel(r.bill) }) { Text("I cancelled") }
                    }
                }
            }
        }
    }
}

// ---------------- Everything due (bills, SIPs, EMIs, renewals, warranties) ----------------

typealias DueItem = app.openfriday.context.DueItem
data class LoanLeft(val name: String, val outstandingPaise: Long, val monthsLeft: Int, val emiPaise: Long)

@HiltViewModel
class DueViewModel @Inject constructor(
    private val dues: app.openfriday.context.DueList,
    private val portfolio: PortfolioDao,
) : ViewModel() {
    val items = MutableStateFlow<List<DueItem>>(emptyList())
    val loans = MutableStateFlow<List<LoanLeft>>(emptyList())

    fun load() = viewModelScope.launch {
        val today = LocalDate.now(TimeRange.zone)
        val out = dues.everything(today)
        val ls = portfolio.allLiabilities()
        loans.value = ls.map { l ->
            val paid = Loans.monthsPaid(LocalDate.parse(l.start), today)
            LoanLeft(l.name, l.outstandingOverridePaise ?: Loans.outstanding(l.principalPaise, l.ratePct, l.emiPaise, paid), (l.tenureMonths - paid).coerceAtLeast(0), l.emiPaise)
        }
        items.value = out
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DueScreen(nav: NavController, vm: DueViewModel = hiltViewModel()) {
    val items by vm.items.collectAsState()
    val loans by vm.loans.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    val today = LocalDate.now(TimeRange.zone)
    Scaffold(topBar = { TopAppBar(title = { Text("Due") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } }) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val overdue = items.filter { it.date < today && !it.automatic }
            val monthEnd = today.withDayOfMonth(today.lengthOfMonth())
            item {
                val left = overdue + items.filter { it.date in today..monthEnd }
                fun sum(l: List<DueItem>) = l.sumOf { it.amountPaise ?: 0 }
                Tile(Modifier.fillMaxWidth(), title = "Still to pay this month", color = TileColors.Blue, art = Icons.Outlined.CalendarMonth) {
                    Text(money(sum(left)), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text("SIPs ${money(sum(left.filter { it.kind == "SIP" }))} · EMIs ${money(sum(left.filter { it.kind == "EMI" }))} · Bills ${money(sum(left.filter { !it.automatic }))}")
                    if (overdue.isNotEmpty()) Text("${overdue.size} overdue", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                }
            }
            if (items.isEmpty()) item { EmptyState("Nothing due. Bills come from your payments, SIPs from imported fund statements, EMIs from Invest › Loans, renewals from messages or added by hand.") }
            fun section(title: String, list: List<DueItem>, late: Boolean = false, past: Boolean = false) {
                if (list.isEmpty()) return
                item(key = "h_$title") {
                    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                        color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(list.size, key = { i -> "$title$i${list[i].title}" }) { i -> DueRow(list[i], past) { nav.open(list[i].route) } }
            }
            section("Overdue", overdue, late = true)
            section("Next 7 days", items.filter { it.date in today..today.plusDays(7) })
            section("Later", items.filter { it.date > today.plusDays(7) })
            section("Already gone out this month", items.filter { it.date < today && it.automatic }, past = true)
            if (loans.isNotEmpty()) item { Text("Loans left", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
            items(loans, key = { "loan" + it.name }) { l ->
                Tile(Modifier.fillMaxWidth()) {
                    Text(l.name, style = MaterialTheme.typography.titleMedium)
                    Text(money(l.outstandingPaise) + " left · ${l.monthsLeft} EMIs of " + money(l.emiPaise), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun DueRow(d: DueItem, past: Boolean, onClick: () -> Unit) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(app.openfriday.parsing.MerchantNormalizer.tidy(d.title), fontWeight = FontWeight.Medium, color = if (past) soft else MaterialTheme.colorScheme.onSurface)
            Text(d.kind + " · " + d.date.format(dayFmt) + (d.note?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = soft)
        }
        Text(d.amountPaise?.let { money(it) } ?: if (d.kind == "Renewal" || d.kind == "Warranty") "" else "–")
    }
}

// ---------------- Money owed to you ----------------

@Serializable
data class OwedItem(val id: Long, val kind: String, val from: String, val amountPaise: Long, val since: Long, val note: String? = null,
                    val settledAt: Long? = null, val settledBy: Long? = null)

@Singleton
class MoneyOwed @Inject constructor(private val store: SecureStore, private val transactions: TransactionDao, private val notifier: app.openfriday.core.notify.Notifier) {
    fun all(): List<OwedItem> = store.list(KEY, OwedItem.serializer())
    fun add(i: OwedItem) = store.update(KEY, OwedItem.serializer()) { it + i }
    fun delete(id: Long) = store.update(KEY, OwedItem.serializer()) { l -> l.filter { it.id != id } }
    fun settle(id: Long, by: Long? = null) = store.update(KEY, OwedItem.serializer()) { l -> l.map { if (it.id == id) it.copy(settledAt = System.currentTimeMillis(), settledBy = by) else it } }

    /** Marks items paid back by a matching credit; tells the user about each. */
    suspend fun matchCredits(): Int {
        val open = all().filter { it.settledAt == null }
        if (open.isEmpty()) return 0
        val from = open.minOf { it.since }
        val credits = transactions.rows(from, System.currentTimeMillis()).filter { it.direction == "CREDIT" && !it.isTransfer }
            .map { MoneyBack.Credit(it.id, it.amountPaise, it.occurredAt, it.merchantName ?: it.upiId ?: it.note) }
        val used = all().mapNotNull { it.settledBy }.toMutableSet()
        var n = 0
        open.forEach { o ->
            val kind = runCatching { MoneyBack.Kind.valueOf(o.kind) }.getOrDefault(MoneyBack.Kind.OTHER)
            MoneyBack.match(MoneyBack.Expected(o.id, kind, o.from, o.amountPaise, o.since), credits, used)?.let { c ->
                settle(o.id, c.id); used += c.id; n++
                notifier.post(app.openfriday.core.notify.Notifier.Channel.TRANSACTIONS, (7_650_000 + o.id % 1000).toInt(),
                    "${kind.label} received", "${Money.formatInr(o.amountPaise)} from ${o.from} came back.", route = "owed")
            }
        }
        return n
    }

    private companion object { const val KEY = "money_owed" }
}

@HiltViewModel
class OwedViewModel @Inject constructor(val owed: MoneyOwed, private val splits: app.openfriday.core.db.LifeDao) : ViewModel() {
    val items = MutableStateFlow(owed.all())
    val friendTotal = MutableStateFlow(0L)
    fun load() = viewModelScope.launch {
        owed.matchCredits(); items.value = owed.all()
        friendTotal.value = runCatching { splits.splits().filter { !it.settled }.sumOf { it.amountPaise } }.getOrDefault(0L)
    }
    fun add(kind: MoneyBack.Kind, from: String, paise: Long, note: String?) {
        owed.add(OwedItem(System.currentTimeMillis(), kind.name, from, paise, System.currentTimeMillis() - 86_400_000L, note)); load()
    }
    fun settle(id: Long) { owed.settle(id); items.value = owed.all() }
    fun delete(id: Long) {
        val old = owed.all().firstOrNull { it.id == id }
        owed.delete(id); items.value = owed.all()
        if (old != null) app.openfriday.ui.common.Undo.offer("Deleted ${old.from}") { owed.add(old); items.value = owed.all() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OwedScreen(nav: NavController, vm: OwedViewModel = hiltViewModel()) {
    val items by vm.items.collectAsState()
    val friends by vm.friendTotal.collectAsState()
    var adding by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.load() }
    val open = items.filter { it.settledAt == null }
    Scaffold(topBar = { TopAppBar(title = { Text("Money owed to you") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        actions = { TextButton(onClick = { adding = true }) { Text("+ Add") } }) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Tile(Modifier.fillMaxWidth(), title = "Waiting to come back", color = TileColors.Teal, art = Icons.Outlined.Undo) {
                    Text(money(open.sumOf { it.amountPaise } + friends), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text("Refunds, deposits and loans: ${open.size}" + if (friends > 0) " · Splits with friends ${money(friends)}" else "")
                    Text("Ticked off by itself when a matching amount is credited.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
            if (items.isEmpty()) item { EmptyState("Add a refund you're waiting for, a deposit, or money you lent.") }
            items(items.sortedBy { it.settledAt != null }, key = { it.id }) { o ->
                Tile(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${o.from} · ${money(o.amountPaise)}", style = MaterialTheme.typography.titleMedium,
                                color = if (o.settledAt != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                            Text(runCatching { MoneyBack.Kind.valueOf(o.kind).label }.getOrDefault(o.kind) + " · since " + o.since.day().format(dayFmt) +
                                (o.settledAt?.let { " · back on " + it.day().format(dayFmt) } ?: "") + (o.note?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (o.settledAt == null) IconButton(onClick = { vm.settle(o.id) }) { Icon(Icons.Outlined.Check, "Mark received") }
                        IconButton(onClick = { vm.delete(o.id) }) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                }
            }
        }
    }
    if (adding) {
        var kind by remember { mutableStateOf(MoneyBack.Kind.REFUND) }
        var from by remember { mutableStateOf("") }
        var amount by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Money to come back") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(MoneyBack.Kind.REFUND, MoneyBack.Kind.DEPOSIT, MoneyBack.Kind.LENT).forEach { k -> FilterChip(kind == k, { kind = k }, label = { Text(k.label) }) }
                    }
                    OutlinedTextField(from, { from = it.take(40) }, label = { Text(if (kind == MoneyBack.Kind.LENT) "Who" else "From (shop, landlord…)") }, singleLine = true)
                    OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Amount (₹)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(note, { note = it.take(60) }, label = { Text("Note (optional)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(enabled = from.isNotBlank() && (Money.parseToPaise(amount) ?: 0) > 0, onClick = {
                    vm.add(kind, from.trim(), Money.parseToPaise(amount)!!, note.ifBlank { null }); adding = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}
