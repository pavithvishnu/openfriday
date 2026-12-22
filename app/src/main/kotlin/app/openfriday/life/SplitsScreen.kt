package app.openfriday.life

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.db.SplitEntity
import app.openfriday.parsing.Money
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SplitsViewModel @Inject constructor(val splits: Splits) : ViewModel() {
    val all = splits.all.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun splitEqually(total: Long, people: List<String>, note: String?, txId: Long?, includeMe: Boolean) =
        viewModelScope.launch { splits.splitEqually(total, people, note, txId, includeMe) }
    fun add(person: String, paise: Long, note: String?) = viewModelScope.launch { splits.add(person, paise, note) }
    fun settle(person: String) = viewModelScope.launch { splits.settle(person) }
    fun settleOne(s: SplitEntity) = viewModelScope.launch { splits.settleOne(s) }
    fun delete(id: Long) = viewModelScope.launch { splits.delete(id) }
}

private fun rs(p: Long) = Money.formatInr(p, false)

/** Who owes you and whom you owe, with UPI payment requests. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitsScreen(nav: NavController, vm: SplitsViewModel = hiltViewModel()) {
    val all by vm.all.collectAsState()
    val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var person by remember { mutableStateOf<String?>(null) }
    var upi by remember { mutableStateOf(vm.splits.myUpiId) }
    var editingUpi by remember { mutableStateOf(false) }
    val balances = Splits.balancesOf(all)
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Split expenses") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
        },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { adding = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Split") }) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 112.dp)) {
            item {
                val owed = balances.filter { it.paise > 0 }.sumOf { it.paise }
                val owe = -balances.filter { it.paise < 0 }.sumOf { it.paise }
                Column(Modifier.padding(16.dp)) {
                    Text("Owed to you ${rs(owed)}", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                    if (owe > 0) Text("You owe ${rs(owe)}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                    Text("When someone pays you back by UPI, Friday settles it by itself. You can also split a payment from its transaction screen.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                }
            }
            item {
                ListItem(
                    modifier = Modifier.clickable { editingUpi = true },
                    headlineContent = { Text("Your UPI ID") },
                    supportingContent = { Text(upi.ifBlank { "Not set. Add it to send payment requests" }) },
                )
            }
            if (balances.isEmpty()) item { Text("All settled.", Modifier.padding(16.dp)) }
            items(balances, key = { "b_" + it.person }) { b ->
                ListItem(
                    modifier = Modifier.clickable { person = b.person },
                    headlineContent = { Text(b.person) },
                    supportingContent = { Text("${b.open} open item${if (b.open == 1) "" else "s"}") },
                    trailingContent = {
                        Text(if (b.paise > 0) "owes you ${rs(b.paise)}" else "you owe ${rs(-b.paise)}",
                            color = if (b.paise > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    },
                )
            }
            val settled = all.filter { it.settled }.take(20)
            if (settled.isNotEmpty()) {
                item { Text("Settled", Modifier.padding(16.dp, 16.dp, 16.dp, 4.dp), style = MaterialTheme.typography.titleSmall) }
                items(settled, key = { it.id }) { s ->
                    ListItem(headlineContent = { Text("${s.person} · ${rs(kotlin.math.abs(s.amountPaise))}") },
                        supportingContent = { Text(s.note.orEmpty()) },
                        trailingContent = { IconButton(onClick = { vm.delete(s.id) }) { Icon(Icons.Outlined.Delete, "Delete") } })
                }
            }
        }
    }

    person?.let { p ->
        val items = all.filter { !it.settled && it.person.equals(p, true) }
        val total = items.sumOf { it.amountPaise }
        AlertDialog(
            onDismissRequest = { person = null },
            title = { Text(p) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text((s.note ?: "Split") + " · " + rs(kotlin.math.abs(s.amountPaise)) + if (s.amountPaise < 0) " (you owe)" else "", Modifier.weight(1f))
                            TextButton(onClick = { vm.settleOne(s) }) { Text("Settle") }
                        }
                    }
                }
            },
            confirmButton = {
                if (total > 0) Button(onClick = {
                    val text = vm.splits.requestText(p, total, items.singleOrNull()?.note)
                    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Ask $p to pay"))
                }) { Text("Request ${rs(total)}") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.settle(p); person = null }) { Text("Settle all") }
                    TextButton(onClick = { person = null }) { Text("Close") }
                }
            },
        )
    }

    if (editingUpi) {
        var v by remember { mutableStateOf(upi) }
        AlertDialog(
            onDismissRequest = { editingUpi = false },
            title = { Text("Your UPI ID") },
            text = { OutlinedTextField(v, { v = it.trim().take(60) }, label = { Text("name@bank") }, singleLine = true) },
            confirmButton = { Button(enabled = v.isEmpty() || v.contains('@'), onClick = { vm.splits.myUpiId = v; upi = v; editingUpi = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editingUpi = false }) { Text("Cancel") } },
        )
    }

    if (adding) SplitDialog(onDismiss = { adding = false }, vm = vm)
}

/** Split a bill: equally with people, or one amount someone owes you (or you owe them). */
@Composable
fun SplitDialog(onDismiss: () -> Unit, totalPaise: Long? = null, note: String? = null, transactionId: Long? = null, vm: SplitsViewModel = hiltViewModel()) {
    var amount by remember { mutableStateOf(totalPaise?.let { (it / 100).toString() } ?: "") }
    var people by remember { mutableStateOf("") }
    var what by remember { mutableStateOf(note.orEmpty()) }
    var includeMe by remember { mutableStateOf(true) }
    var iOwe by remember { mutableStateOf(false) }
    val paise = Money.parseToPaise(amount) ?: 0
    val names = people.split(',', '&').map { it.trim() }.filter { it.isNotEmpty() }
    val share = if (names.isEmpty()) 0 else if (iOwe) paise else paise / (names.size + if (includeMe) 1 else 0)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Split") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' }.take(9) }, label = { Text("Amount (₹)") }, singleLine = true)
                OutlinedTextField(people, { people = it.take(80) }, label = { Text("With") }, placeholder = { Text("Ravi, Anu") }, singleLine = true)
                OutlinedTextField(what, { what = it.take(40) }, label = { Text("For") }, placeholder = { Text("Dinner") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!iOwe, { iOwe = false }, label = { Text("They owe me") })
                    FilterChip(iOwe, { iOwe = true }, label = { Text("I owe them") })
                }
                if (!iOwe) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includeMe, { includeMe = it }); Text("Include my share")
                }
                if (share > 0) Text(
                    if (iOwe) "You owe ${names.joinToString()} ${rs(share)}" + if (names.size > 1) " each" else ""
                    else "${names.joinToString()} owe${if (names.size == 1) "s" else ""} you ${rs(share)}" + if (names.size > 1) " each" else "",
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = {
            Button(enabled = share > 0, onClick = {
                if (iOwe) names.forEach { vm.add(it, -share, what.ifBlank { null }) }
                else vm.splitEqually(paise, names, what.ifBlank { null }, transactionId, includeMe)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
