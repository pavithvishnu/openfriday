package app.openfriday.life

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.assistant.ShoppingText
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.db.RenewalEntity
import app.openfriday.core.security.SecureStore
import app.openfriday.health.Habits
import app.openfriday.parsing.ElectricityBills
import app.openfriday.parsing.ReceiptParser
import app.openfriday.portfolio.ui.DateField
import app.openfriday.portfolio.ui.NumberField
import app.openfriday.portfolio.ui.TextFieldRow
import app.openfriday.portfolio.ui.rupeesToPaise
import app.openfriday.ui.common.EmptyState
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
import app.openfriday.ui.common.GlassField as OutlinedTextField
import app.openfriday.ui.common.GlossyButton as Button
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import app.openfriday.ui.common.PillTextButton as TextButton
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

// ---------------------------------------------------------------- Habits

@Singleton
class HabitStore @Inject constructor(private val store: SecureStore) {
    /** [weekdays] 1 = Monday … 7 = Sunday; empty = every day. */
    @Serializable data class Habit(val id: Long, val name: String, val weekdays: List<Int> = emptyList(), val done: List<String> = emptyList()) {
        val doneDates get() = done.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.toSet()
        fun streak(today: LocalDate = LocalDate.now()) = Habits.streak(doneDates, weekdays.toSet(), today)
        fun doneToday(today: LocalDate = LocalDate.now()) = today.toString() in done
        fun dueToday(today: LocalDate = LocalDate.now()) = weekdays.isEmpty() || today.dayOfWeek.value in weekdays
    }

    private val _habits = MutableStateFlow(store.list(KEY, Habit.serializer()))
    val habits: StateFlow<List<Habit>> = _habits

    fun add(name: String, weekdays: List<Int>) { _habits.value = store.update(KEY, Habit.serializer()) { it + Habit(System.currentTimeMillis(), name.trim().replaceFirstChar(Char::uppercase), weekdays.sorted()) } }
    fun delete(id: Long) { _habits.value = store.update(KEY, Habit.serializer()) { l -> l.filter { it.id != id } } }

    fun toggle(id: Long, day: LocalDate = LocalDate.now()) {
        _habits.value = store.update(KEY, Habit.serializer()) { l ->
            l.map { h -> if (h.id != id) h else h.copy(done = if (day.toString() in h.done) h.done - day.toString() else (h.done + day.toString()).takeLast(400)) }
        }
    }

    /** Marks the habit whose name best matches [name] done today. Returns it, or null if none matches. */
    fun markDone(name: String): Habit? {
        val n = name.lowercase().trim()
        val h = _habits.value.firstOrNull { it.name.lowercase() == n } ?: _habits.value.firstOrNull { n in it.name.lowercase() || it.name.lowercase() in n } ?: return null
        if (!h.doneToday()) toggle(h.id)
        return _habits.value.first { it.id == h.id }
    }

    private companion object { const val KEY = "habits" }
}

@HiltViewModel
class HabitsViewModel @Inject constructor(val store: HabitStore, private val watch: app.openfriday.wear.WatchSync) : ViewModel() {
    val habits = store.habits
    fun add(name: String, days: List<Int>) { store.add(name, days); push() }
    fun toggle(id: Long) { store.toggle(id); push() }
    fun delete(id: Long) { store.delete(id); push() }
    private fun push() = viewModelScope.launch { runCatching { watch.push() } }
}

private val dayLetters = listOf("M", "T", "W", "T", "F", "S", "S")

@Composable
fun HabitsScreen(nav: NavController, vm: HabitsViewModel = hiltViewModel()) {
    val habits by vm.habits.collectAsState()
    var adding by rememberSaveable { mutableStateOf(false) }
    val today = LocalDate.now()
    Page("Habits", nav, actions = { IconButton(onClick = { adding = true }) { Icon(Icons.Outlined.Add, "Add habit") } }) {
        val due = habits.filter { it.dueToday(today) }
        item {
            Tile(Modifier.fillMaxWidth(), title = "Today", color = TileColors.Orange, art = Icons.Outlined.LocalFireDepartment) {
                TileValue("${due.count { it.doneToday(today) }} of ${due.size}", "habits done", big = false)
                Spacer(Modifier.height(8.dp))
                TileBar(if (due.isEmpty()) 0f else due.count { it.doneToday(today) }.toFloat() / due.size, Color.White)
            }
        }
        if (habits.isEmpty()) item { EmptyState("Add a habit with + (like yoga, 10 pages, no sugar). Tick it here, on the watch, or say \"I did yoga\".") }
        items(habits, key = { it.id }) { h ->
            val streak = h.streak(today)
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.toggle(h.id) }) {
                        Icon(if (h.doneToday(today)) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, if (h.doneToday(today)) "Done" else "Not done",
                            tint = if (h.doneToday(today)) TileColors.Green else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(h.name, fontWeight = FontWeight.SemiBold)
                        Note((if (streak > 0) "🔥 $streak day streak" else "No streak yet") + " · best ${Habits.best(h.doneDates, h.weekdays.toSet())}" +
                            (if (h.weekdays.isNotEmpty()) " · " + h.weekdays.joinToString("") { dayLetters[it - 1] } else ""))
                    }
                    IconButton(onClick = { vm.delete(h.id) }) { Icon(Icons.Outlined.Delete, "Delete") }
                }
                // Last 14 days as dots.
                Row(Modifier.padding(start = 12.dp, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (13 downTo 0).forEach { i ->
                        val d = today.minusDays(i.toLong())
                        val isDue = h.weekdays.isEmpty() || d.dayOfWeek.value in h.weekdays
                        val done = d.toString() in h.done
                        Text(if (done) "●" else if (isDue) "○" else "·", color = if (done) TileColors.Green else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item { Note("Streaks show on your watch too. Stored encrypted on this phone.") }
    }
    if (adding) {
        var name by rememberSaveable { mutableStateOf("") }
        var days by remember { mutableStateOf(setOf<Int>()) }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("New habit") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextFieldRow("Habit", name) { name = it }
                    Text("Days (none = every day)")
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (1..7).forEach { d -> FilterChip(d in days, { days = if (d in days) days - d else days + d }, label = { Text(dayLetters[d - 1]) }) }
                    }
                }
            },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.add(name, days.toList()); adding = false }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------- Shopping list

@Singleton
class ShoppingStore @Inject constructor(private val store: SecureStore) {
    @Serializable data class Item(val id: Long, val text: String, val done: Boolean = false)

    private val _items = MutableStateFlow(store.list(KEY, Item.serializer()))
    val items: StateFlow<List<Item>> = _items

    /** Adds items not already open on the list. Returns what was added. */
    fun add(texts: List<String>): List<String> {
        val open = _items.value.filter { !it.done }.map { it.text.lowercase() }.toSet()
        val fresh = texts.map { it.trim() }.filter { it.isNotBlank() && it.lowercase() !in open }
        var id = System.currentTimeMillis()
        _items.value = store.update(KEY, Item.serializer()) { l -> l + fresh.map { Item(id++, it) } }
        return fresh
    }
    fun toggle(id: Long) { _items.value = store.update(KEY, Item.serializer()) { l -> l.map { if (it.id == id) it.copy(done = !it.done) else it } } }
    fun clearDone() { _items.value = store.update(KEY, Item.serializer()) { l -> l.filter { !it.done } } }
    fun delete(id: Long) { _items.value = store.update(KEY, Item.serializer()) { l -> l.filter { it.id != id } } }

    fun shareText(): String = "Shopping list\n" + _items.value.filter { !it.done }.joinToString("\n") { "• ${it.text}" }

    private companion object { const val KEY = "shopping_list" }
}

@HiltViewModel
class ShoppingViewModel @Inject constructor(val store: ShoppingStore) : ViewModel()

@Composable
fun ShoppingScreen(nav: NavController, vm: ShoppingViewModel = hiltViewModel()) {
    val items by vm.store.items.collectAsState()
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { vm.store.add(ShoppingText.split(it)) }
    }
    Page("Shopping list", nav, actions = {
        IconButton(onClick = {
            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.store.shareText()), "Share list"))
        }, enabled = items.any { !it.done }) { Icon(Icons.Outlined.Share, "Share") }
    }) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it }, Modifier.weight(1f), label = { Text("Add items (milk, eggs and bread)") }, singleLine = true)
                IconButton(onClick = { vm.store.add(ShoppingText.split(text)); text = "" }, enabled = text.isNotBlank()) { Icon(Icons.Outlined.Add, "Add") }
                IconButton(onClick = {
                    voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Say what to add").putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
                }) { Icon(Icons.Outlined.Mic, "Speak") }
            }
        }
        val open = items.filter { !it.done }
        val done = items.filter { it.done }
        if (items.isEmpty()) item { EmptyState("Type or say what you need, or tell Friday \"add milk to my shopping list\".") }
        if (open.isNotEmpty()) item {
            SectionCard("To buy (${open.size})") {
                open.forEach { i -> ShopRow(i, { vm.store.toggle(i.id) }, { vm.store.delete(i.id) }) }
            }
        }
        if (done.isNotEmpty()) item {
            SectionCard("In the cart (${done.size})") {
                done.forEach { i -> ShopRow(i, { vm.store.toggle(i.id) }, { vm.store.delete(i.id) }) }
                TextButton(onClick = { vm.store.clearDone() }) { Text("Clear these") }
            }
        }
        item { Note("Share sends the list as text to WhatsApp or anyone you pick.") }
    }
}

@Composable
private fun ShopRow(i: ShoppingStore.Item, toggle: () -> Unit, delete: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(i.done, { toggle() })
        Text(i.text, Modifier.weight(1f), textDecoration = if (i.done) TextDecoration.LineThrough else null,
            color = if (i.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
        IconButton(onClick = delete) { Icon(Icons.Outlined.Delete, "Delete") }
    }
}

// ---------------------------------------------------------------- Warranty vault

@HiltViewModel
class WarrantyViewModel @Inject constructor(
    private val store: SecureStore,
    private val vault: DocumentVault,
    private val renewals: Renewals,
) : ViewModel() {
    @Serializable data class Warranty(
        val id: Long, val product: String, val shop: String? = null, val bought: String, val months: Int,
        val pricePaise: Long? = null, val billDoc: String? = null,
    ) {
        val ends: LocalDate get() = LocalDate.parse(bought).plusMonths(months.toLong())
    }

    val items = MutableStateFlow(store.list(KEY, Warranty.serializer()).sortedBy { it.ends })
    val scanning = MutableStateFlow(false)
    /** Prefill from a scanned bill: shop, date, amount, bill title in the documents vault. */
    val prefill = MutableStateFlow<Warranty?>(null)

    fun scan(uri: Uri) = viewModelScope.launch {
        scanning.value = true
        runCatching {
            val doc = vault.add("Bill ${LocalDate.now()}", uri)
            val r = ReceiptParser.parse(doc.text)
            prefill.value = Warranty(0, "", r.merchant, (r.date ?: LocalDate.now()).toString(), 12, r.totalPaise, doc.title)
        }
        scanning.value = false
    }

    fun save(w: Warranty) = viewModelScope.launch {
        val saved = w.copy(id = if (w.id == 0L) System.currentTimeMillis() else w.id)
        saved.billDoc?.let { t -> vault.find(t)?.let { vault.rename(it, "Bill: ${saved.product}") } }
        // Warns 30 days ahead through Renewals' reminders.
        val old = items.value.firstOrNull { it.id == saved.id }
        linkRenewal(old, saved)
        items.value = store.update(KEY, Warranty.serializer()) { l -> l.filter { it.id != saved.id } + saved }.sortedBy { it.ends }
        prefill.value = null
    }

    fun delete(w: Warranty) = viewModelScope.launch {
        items.value = store.update(KEY, Warranty.serializer()) { l -> l.filter { it.id != w.id } }.sortedBy { it.ends }
        linkRenewal(w, null)
        app.openfriday.ui.common.Undo.offer("Deleted ${w.product}") {
            items.value = store.update(KEY, Warranty.serializer()) { l -> l + w }.sortedBy { it.ends }
            linkRenewal(null, w)
        }
    }

    /** Keeps one reminder per warranty: the old one is changed or removed, extra copies from earlier edits too. */
    private suspend fun linkRenewal(old: Warranty?, new: Warranty?) {
        val titles = listOfNotNull(old, new).map { "${it.product.trim()} warranty" }
        val linked = renewals.fromWarranty().filter { r -> titles.any { it.equals(r.title, true) } }
        linked.drop(if (new == null) 0 else 1).forEach { renewals.delete(it.id) }
        if (new == null) return
        val r = linked.firstOrNull() ?: RenewalEntity(title = "", kind = "OTHER", dueDate = "", source = "WARRANTY", remindDaysBefore = 30)
        val due = new.ends.toString()
        renewals.save(r.copy(title = "${new.product.trim()} warranty", dueDate = due,
            done = r.done && r.dueDate == due, lastNotifiedDate = if (r.dueDate == due) r.lastNotifiedDate else null))
    }

    private companion object { const val KEY = "warranties" }
}

@Composable
fun WarrantyScreen(nav: NavController, vm: WarrantyViewModel = hiltViewModel()) {
    val items by vm.items.collectAsState()
    val scanning by vm.scanning.collectAsState()
    val prefill by vm.prefill.collectAsState()
    var editing by remember { mutableStateOf<WarrantyViewModel.Warranty?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.scan(it) } }
    androidx.compose.runtime.LaunchedEffect(prefill) { prefill?.let { editing = it } }
    val today = LocalDate.now()
    Page("Warranties", nav, actions = {
        IconButton(onClick = { editing = WarrantyViewModel.Warranty(0, "", null, today.toString(), 12) }) { Icon(Icons.Outlined.Add, "Add") }
    }) {
        item {
            Tile(Modifier.fillMaxWidth(), title = "Warranty vault", color = TileColors.Indigo, art = Icons.Outlined.VerifiedUser) {
                val active = items.count { !it.ends.isBefore(today) }
                TileValue("$active active", items.firstOrNull { !it.ends.isBefore(today) }?.let { "next ends: ${it.product}, ${it.ends}" } ?: "add a bill to start", big = false)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !scanning) {
                    Text(if (scanning) "Reading the bill…" else "Scan a bill photo")
                }
            }
        }
        if (items.isEmpty()) item { EmptyState("Scan or add a bill. Friday reminds you a month before the warranty ends.") }
        items(items, key = { it.id }) { w ->
            val left = ChronoUnit.DAYS.between(today, w.ends)
            SectionCard(onClick = { editing = w }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(w.product, fontWeight = FontWeight.SemiBold)
                        Note(listOfNotNull(w.shop, "bought ${w.bought}", w.pricePaise?.let { money(it) }, w.billDoc?.let { "bill in Docs" }).joinToString(" · "))
                    }
                    Text(when { left < 0 -> "Ended"; left <= 30 -> "$left days left"; else -> "Till ${w.ends}" },
                        color = if (left in 0..30) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        item { Note("Bill photos go to your encrypted Documents. Nothing leaves the phone.") }
    }
    editing?.let { start ->
        var w by remember(start) { mutableStateOf(start) }
        var price by rememberSaveable(start) { mutableStateOf(start.pricePaise?.let { (it / 100).toString() }.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = null; vm.prefill.value = null },
            title = { Text(if (start.id == 0L) "Add warranty" else "Warranty") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextFieldRow("Product", w.product) { w = w.copy(product = it) }
                    TextFieldRow("Shop", w.shop.orEmpty()) { w = w.copy(shop = it.ifBlank { null }) }
                    DateField("Bought", LocalDate.parse(w.bought), { w = w.copy(bought = it.toString()) }, Modifier.fillMaxWidth())
                    Text("Warranty")
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(6, 12, 24, 36, 60).forEach { m -> FilterChip(w.months == m, { w = w.copy(months = m) }, label = { Text(if (m < 12) "$m months" else "${m / 12} yr") }) }
                    }
                    NumberField("Price (₹, optional)", price, { price = it })
                }
            },
            confirmButton = {
                TextButton(enabled = w.product.isNotBlank(), onClick = { vm.save(w.copy(pricePaise = price.rupeesToPaise())); editing = null }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    if (start.id != 0L) TextButton(onClick = { vm.delete(start); editing = null }) { Text("Delete") }
                    TextButton(onClick = { editing = null; vm.prefill.value = null }) { Text("Cancel") }
                }
            },
        )
    }
}

// ---------------------------------------------------------------- Electricity bills

@HiltViewModel
class ElectricityViewModel @Inject constructor(private val db: AppDatabase, private val inbox: SmartInbox) : ViewModel() {
    data class Ui(val months: List<ElectricityBills.Month>, val lines: List<String>, val sources: Int)
    val ui = MutableStateFlow<Ui?>(null)

    init {
        viewModelScope.launch {
            val zone = ZoneId.systemDefault()
            val from = LocalDate.now().minusMonths(24).atStartOfDay(zone).toInstant().toEpochMilli()
            val tx = db.transactions().rows(from, System.currentTimeMillis())
                .filter { it.direction == "DEBIT" && ElectricityBills.matches(listOfNotNull(it.merchantName, it.note, it.upiId).joinToString(" ")) }
                .map { YearMonth.from(Instant.ofEpochMilli(it.occurredAt).atZone(zone)) to it.amountPaise }
            val mails = inbox.items.value.filter { it.kind == "BILL" && it.amountPaise != null && ElectricityBills.matches(it.title + " " + it.source) }
                .map { YearMonth.from(Instant.ofEpochMilli(it.receivedAt).atZone(zone)) to it.amountPaise!! }
            val months = ElectricityBills.byMonth(tx + mails)
            ui.value = Ui(months, ElectricityBills.lines(months), tx.size + mails.size)
        }
    }
}

@Composable
fun ElectricityScreen(nav: NavController, vm: ElectricityViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    Page("Electricity", nav) {
        val u = ui ?: return@Page
        if (u.months.isEmpty()) {
            item { EmptyState("No electricity bills found yet. Friday looks for your board's name (BESCOM, TANGEDCO, MSEDCL, Tata Power…) in bank alerts and bill emails in Smart inbox.") }
            return@Page
        }
        val last = u.months.last()
        item {
            Tile(Modifier.fillMaxWidth(), title = "Latest bill", color = TileColors.Gold, art = Icons.Outlined.Bolt) {
                TileValue(money(last.amountPaise), last.month.month.name.lowercase().replaceFirstChar(Char::uppercase) + " " + last.month.year)
            }
        }
        if (u.lines.isNotEmpty()) item { SectionCard("Trend") { Hints(u.lines) } }
        item {
            SectionCard("By month") {
                val max = u.months.maxOf { it.amountPaise }.coerceAtLeast(1)
                u.months.takeLast(12).reversed().forEach { m ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(m.month.month.name.take(3).lowercase().replaceFirstChar(Char::uppercase) + " " + (m.month.year % 100), Modifier.width(64.dp),
                            style = MaterialTheme.typography.bodySmall)
                        Column(Modifier.weight(1f)) { TileBar(m.amountPaise.toFloat() / max, TileColors.Gold, track = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)) }
                        Text(money(m.amountPaise), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item { Note("From ${u.sources} payments and bill emails. Turn on Smart inbox to catch bills you pay elsewhere.") }
    }
}
