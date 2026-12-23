package app.openfriday.life

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyExtendedFab as ExtendedFloatingActionButton
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import app.openfriday.ui.common.GlassListItem as ListItem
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.db.RenewalEntity
import app.openfriday.parsing.DateParser
import app.openfriday.parsing.Money
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject

@HiltViewModel
class RenewalsViewModel @Inject constructor(private val renewals: Renewals) : ViewModel() {
    val all = renewals.all.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val scanning = MutableStateFlow(false)
    init { viewModelScope.launch { renewals.scanOnce() } }
    fun save(r: RenewalEntity) = viewModelScope.launch { renewals.save(r) }
    fun delete(id: Long) = viewModelScope.launch { renewals.delete(id) }
    fun renewed(r: RenewalEntity, next: LocalDate?) = viewModelScope.launch { renewals.renewed(r, next) }
    fun scan() = viewModelScope.launch { scanning.value = true; renewals.scanInbox(); scanning.value = false }
}

/** Insurance, PUC, licence and service dates, found in SMS or added by hand. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RenewalsScreen(nav: NavController, vm: RenewalsViewModel = hiltViewModel()) {
    val all by vm.all.collectAsState()
    val scanning by vm.scanning.collectAsState()
    var editing by remember { mutableStateOf<RenewalEntity?>(null) }
    var renewing by remember { mutableStateOf<RenewalEntity?>(null) }
    val today = LocalDate.now()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Renewals") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editing = RenewalEntity(title = "", kind = "INSURANCE", dueDate = today.plusMonths(1).toString()) },
                icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add") },
            )
        },
    ) { padding ->
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing = scanning, onRefresh = { vm.scan() }, modifier = Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 112.dp)) {
                item {
                    Text(
                        if (scanning) "Looking through your messages…"
                        else if (!app.openfriday.core.Edition.FULL) "Friday reminds you a week before each date. Tap one to mark it renewed."
                        else "Friday reads expiry dates from insurer, PUC and service SMS, and reminds you a week before. Tap one to mark it renewed.",
                        Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val open = all.filter { !it.done }
                if (open.isEmpty()) item { Text("Nothing to renew yet. Add your policies with the Add button.", Modifier.padding(16.dp)) }
                items(open, key = { it.id }) { r ->
                    val due = runCatching { LocalDate.parse(r.dueDate) }.getOrNull()
                    val left = due?.let { ChronoUnit.DAYS.between(today, it) }
                    ListItem(
                        modifier = Modifier.clickable { renewing = r },
                        headlineContent = { Text(r.title) },
                        supportingContent = {
                            Text(
                                listOfNotNull(
                                    Renewals.kinds.firstOrNull { it.first == r.kind }?.second,
                                    r.amountPaise?.let { Money.formatInr(it, false) },
                                    if (r.source == "SMS") "from SMS" else null,
                                ).joinToString(" · "),
                            )
                        },
                        trailingContent = {
                            Text(
                                when {
                                    due == null || left == null -> r.dueDate
                                    left < 0 -> "Expired"
                                    left == 0L -> "Today"
                                    left <= 60 -> "$left days"
                                    else -> Renewals.describe(due)
                                },
                                color = when {
                                    left == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    left <= 7 -> MaterialTheme.colorScheme.error
                                    left <= 30 -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        },
                    )
                }
                val done = all.filter { it.done }
                if (done.isNotEmpty()) {
                    item { Text("Finished", Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleSmall) }
                    items(done, key = { it.id }) { r ->
                        ListItem(modifier = Modifier.clickable { editing = r }, headlineContent = { Text(r.title) },
                            supportingContent = { Text("Was due ${r.dueDate}") })
                    }
                }
            }
        }
    }

    renewing?.let { r ->
        val base = runCatching { LocalDate.parse(r.dueDate) }.getOrDefault(today).let { if (it.isBefore(today)) today else it }
        val next = Renewals.nextPeriod(r.kind, base)
        AlertDialog(
            onDismissRequest = { renewing = null },
            title = { Text(r.title) },
            text = { Text("Renewed? The next due date will be ${Renewals.describe(next)}. You can change it with Edit.") },
            confirmButton = { Button(onClick = { vm.renewed(r, next); renewing = null }) { Text("Renewed") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { editing = r; renewing = null }) { Text("Edit") }
                    TextButton(onClick = { vm.renewed(r, null); renewing = null }) { Text("Not renewing") }
                }
            },
        )
    }

    editing?.let { r ->
        var title by remember(r.id) { mutableStateOf(r.title) }
        var kind by remember(r.id) { mutableStateOf(r.kind) }
        var dateText by remember(r.id) { mutableStateOf(runCatching { LocalDate.parse(r.dueDate) }.getOrNull()?.let { "${it.dayOfMonth}-${it.monthValue}-${it.year}" } ?: "") }
        var amount by remember(r.id) { mutableStateOf(r.amountPaise?.let { (it / 100).toString() } ?: "") }
        var days by remember(r.id) { mutableStateOf(r.remindDaysBefore.toString()) }
        val date = remember(dateText) { DateParser.parse(dateText.replace('.', '-')) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (r.id == 0L) "New renewal" else "Edit renewal") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it.take(60) }, label = { Text("Name") }, singleLine = true,
                        placeholder = { Text("Car insurance, Bike PUC…") })
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Renewals.kinds.forEach { (k, label) -> FilterChip(kind == k, { kind = k }, label = { Text(label) }) }
                    }
                    OutlinedTextField(dateText, { dateText = it.take(20) }, label = { Text("Due date") }, singleLine = true,
                        placeholder = { Text("15-06-2027") },
                        supportingText = { Text(date?.let { Renewals.describe(it) } ?: "Day-month-year, like 15-06-2027") })
                    OutlinedTextField(amount, { amount = it.filter(Char::isDigit).take(8) }, label = { Text("Amount (₹, optional)") }, singleLine = true)
                    OutlinedTextField(days, { days = it.filter(Char::isDigit).take(2) }, label = { Text("Remind days before") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(enabled = title.isNotBlank() && date != null, onClick = {
                    vm.save(r.copy(title = title, kind = kind, dueDate = date.toString(), amountPaise = amount.toLongOrNull()?.times(100),
                        remindDaysBefore = days.toIntOrNull()?.coerceIn(0, 60) ?: 7, done = false, lastNotifiedDate = null))
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    if (r.id != 0L) TextButton(onClick = { vm.delete(r.id); editing = null }) { Text("Delete") }
                    TextButton(onClick = { editing = null }) { Text("Cancel") }
                }
            },
        )
    }
}
