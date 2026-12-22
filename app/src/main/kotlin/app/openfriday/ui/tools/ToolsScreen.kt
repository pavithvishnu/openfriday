package app.openfriday.ui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.TimeRange
import app.openfriday.core.db.AppDatabase
import app.openfriday.life.DocumentVault
import app.openfriday.life.HabitStore
import app.openfriday.life.JournalStore
import app.openfriday.life.ShoppingStore
import app.openfriday.parsing.MerchantNormalizer
import app.openfriday.ui.common.GlassField
import app.openfriday.ui.common.LocalHideAmounts
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.PillTextButton
import app.openfriday.ui.common.SectionCard
import app.openfriday.ui.common.money
import app.openfriday.ui.open
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

private val dayFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

/** Searches everything saved in the app. Runs on the phone only. */
@OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class ToolsViewModel @Inject constructor(
    private val db: AppDatabase,
    private val vault: DocumentVault,
    private val journal: JournalStore,
    private val habits: HabitStore,
    private val shopping: ShoppingStore,
) : ViewModel() {
    /** [amountPaise] is kept apart from the text so "Hide amounts" can cover it. */
    data class Hit(val kind: String, val title: String, val detail: String, val route: String, val amountPaise: Long? = null)

    val query = MutableStateFlow("")
    val hits = query.debounce(200).mapLatest { q -> if (q.trim().length < 2) emptyList() else find(q.trim()) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private fun day(at: Long) = Instant.ofEpochMilli(at).atZone(TimeRange.zone).toLocalDate().format(dayFmt)

    private suspend fun find(q: String): List<Hit> {
        fun hit(vararg t: String?) = Tools.matches(q, *t.filterNotNull().toTypedArray())
        val life = db.life()
        return buildList {
            db.bills().all().filter { hit(it.name) }.take(4).forEach { add(Hit("Bill", MerchantNormalizer.tidy(it.name), "due " + day(it.nextDue), "bills", it.amountPaise)) }
            life.renewals().filter { !it.done && hit(it.title) }.take(4).forEach { add(Hit("Renewal", it.title, it.dueDate, "renewals")) }
            life.openReminders().filter { hit(it.text) }.take(4).forEach { add(Hit("Reminder", it.text, day(it.at), "my_reminders")) }
            vault.all().filter { hit(it.title, it.text) }.take(4).forEach { add(Hit("Document", it.title, "in Documents", "documents")) }
            db.portfolio().allHoldings().filter { hit(it.name, it.symbol) }.take(4).forEach { add(Hit("Holding", it.name, it.assetClass.lowercase().replace('_', ' '), "holding/${it.id}")) }
            db.home().devices().filter { hit(it.name, it.room) }.take(4).forEach { add(Hit("Device", it.name, it.room ?: "Home", "home")) }
            habits.habits.value.filter { hit(it.name) }.take(3).forEach { add(Hit("Habit", it.name, "streak ${it.streak()}", "habits")) }
            shopping.items.value.filter { !it.done && hit(it.text) }.take(3).forEach { add(Hit("Shopping", it.text, "on the list", "shopping")) }
            life.splits().filter { !it.settled && hit(it.person, it.note) }.take(3).forEach { add(Hit("Split", it.person, it.note ?: "Split", "splits", kotlin.math.abs(it.amountPaise))) }
            journal.entries.value.filter { hit(it.text) }.take(4).forEach { add(Hit("Journal", it.text.take(80), day(it.at), "journal")) }
            db.transactions().search(q, null, null, 0, Long.MAX_VALUE, 0, Long.MAX_VALUE).first().take(8)
                .forEach { add(Hit("Payment", it.merchantName ?: it.upiId ?: it.note ?: "Payment", day(it.occurredAt), "transaction/${it.id}", it.amountPaise)) }
        }
    }
}

/** Every tool with its name, in groups, and one search box for tools, settings and saved things. */
@Composable
fun ToolsScreen(nav: NavController, vm: ToolsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val query by vm.query.collectAsState()
    val hits by vm.hits.collectAsState()
    var choosing by rememberSaveable { mutableStateOf(false) }
    var rail by remember { mutableStateOf(Rail.get(context).map { it.route }) }
    val used = remember { UsageCounts.top(context, 4) }
    val hidden = LocalHideAmounts.current

    fun tap(t: Tool) {
        if (!choosing) { nav.open(t.route); return }
        rail = if (t.route in rail) rail - t.route else if (rail.size < Rail.SIZE) rail + t.route else return
        Rail.set(context, rail)
    }

    Page(if (choosing) "Choose shortcuts" else "All tools", nav, actions = {
        PillTextButton(onClick = { choosing = !choosing }) { Text(if (choosing) "Done" else "Edit shortcuts") }
    }) {
        item {
            GlassField(query, { vm.query.value = it.take(60) }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Search tools, payments, documents…") }, leadingIcon = { Icon(Icons.Outlined.Search, null) })
        }
        if (query.isNotBlank()) {
            val tools = Tools.all.filter { Tools.matches(query, it.label, it.hint, it.words) }
            val settings = Tools.settings.filter { Tools.matches(query, it.first, it.second) }
            if (tools.isNotEmpty()) item(key = "tools") { ToolGrid("Tools", tools, null, ::tap) }
            if (settings.isNotEmpty()) item(key = "settings") {
                SectionCard("Settings") { settings.forEach { (label, _, route) -> HitRow(label, "Setting", null) { nav.open(route) } } }
            }
            if (hits.isNotEmpty()) item(key = "hits") {
                SectionCard("Saved in Openfriday") {
                    hits.forEach { h -> HitRow(h.title, "${h.kind} · ${h.detail}", h.amountPaise) { nav.open(h.route) } }
                }
            }
            if (tools.isEmpty() && settings.isEmpty() && hits.isEmpty() && query.trim().length >= 2) item { Note("Nothing matches \"$query\".") }
        } else {
            if (choosing) item { Note("Tap up to ${Rail.SIZE} tools to keep on Today. ${rail.size} of ${Rail.SIZE} chosen.") }
            else if (used.size >= 3) item(key = "used") { ToolGrid("Used most", used, null, ::tap) }
            Tools.groups.forEach { (name, list) -> item(key = name) { ToolGrid(name, list, rail.takeIf { choosing }, ::tap) } }
            if (!hidden && !choosing) item { Note("Ask Friday for any of these by name, like \"open budgets\".") }
        }
    }
}

@Composable
private fun ToolGrid(title: String, tools: List<Tool>, chosen: List<String>?, onTap: (Tool) -> Unit) {
    SectionCard(title) {
        tools.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { t ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).clickable(onClickLabel = t.hint) { onTap(t) }.padding(vertical = 10.dp, horizontal = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(t.color), contentAlignment = Alignment.Center) {
                                Icon(t.icon, null, Modifier.size(23.dp), tint = Color.White)
                            }
                            if (chosen != null && t.route in chosen) Box(
                                Modifier.align(Alignment.TopEnd).size(18.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Outlined.Check, "On Today", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onPrimary) }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(t.label, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun HitRow(title: String, detail: String, amountPaise: Long?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        amountPaise?.let { Text(money(it)) }
    }
}
