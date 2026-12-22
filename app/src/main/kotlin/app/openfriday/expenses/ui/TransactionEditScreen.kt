package app.openfriday.expenses.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassButton as OutlinedButton
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import androidx.compose.material3.TimePicker
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import app.openfriday.parsing.Money
import app.openfriday.ui.common.format
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** Add (id = 0) or edit a transaction. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionEditScreen(id: Long, onDone: () -> Unit, vm: TransactionEditViewModel = hiltViewModel()) {
    val categories by vm.categories.collectAsState()
    val accounts by vm.accounts.collectAsState()
    val loaded by vm.loaded.collectAsState()
    val isEdit = id != 0L

    var amount by rememberSaveable { mutableStateOf(if (vm.prefillAmount > 0) (vm.prefillAmount / 100.0).toString().removeSuffix(".0") else "") }
    var direction by rememberSaveable { mutableStateOf("DEBIT") }
    var merchant by rememberSaveable { mutableStateOf(vm.prefillMerchant ?: "") }
    var categoryId by rememberSaveable { mutableStateOf<Long?>(null) }
    var at by rememberSaveable { mutableLongStateOf(if (vm.prefillAt > 0) vm.prefillAt else System.currentTimeMillis()) }
    var note by rememberSaveable { mutableStateOf(vm.prefillNote ?: "") }
    var tags by rememberSaveable { mutableStateOf("") }
    var isTransfer by rememberSaveable { mutableStateOf(false) }
    var accountId by rememberSaveable { mutableStateOf<Long?>(null) }
    var applyToMerchant by rememberSaveable { mutableStateOf(true) }
    var initialised by rememberSaveable { mutableStateOf(!isEdit) }
    var showDate by rememberSaveable { mutableStateOf(false) }
    var showTime by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var splitting by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(loaded) {
        val l = loaded ?: return@LaunchedEffect
        if (initialised) return@LaunchedEffect
        amount = Money.formatInr(l.tx.amountPaise).removePrefix("₹").replace(",", "").removeSuffix(".00")
        direction = l.tx.direction
        merchant = l.merchantName.orEmpty()
        categoryId = l.tx.categoryId
        at = l.tx.occurredAt
        note = l.tx.note.orEmpty()
        tags = l.tx.tags.orEmpty()
        isTransfer = l.tx.isTransfer
        accountId = l.tx.accountId
        initialised = true
    }
    LaunchedEffect(categories) {
        if (!isEdit && categoryId == null) categoryId = categories.firstOrNull { it.name == "Other" }?.id
    }

    val amountPaise = Money.parseToPaise(amount)
    val originalCategory = loaded?.tx?.categoryId

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isEdit) "Transaction" else "Add expense") },
                navigationIcon = { IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (isEdit && loaded?.tx?.direction == "DEBIT") TextButton(onClick = { splitting = true }) { Text("Split") }
                    if (isEdit) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("DEBIT" to "Spent", "CREDIT" to "Received").forEachIndexed { i, (value, label) ->
                    SegmentedButton(selected = direction == value, onClick = { direction = value },
                        shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
            OutlinedTextField(
                value = amount, onValueChange = { v -> amount = v.filter { it.isDigit() || it == '.' } },
                label = { Text("Amount (₹)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                textStyle = MaterialTheme.typography.headlineSmall,
            )
            OutlinedTextField(merchant, { merchant = it }, label = { Text(if (direction == "DEBIT") "Paid to" else "Received from") },
                singleLine = true, modifier = Modifier.fillMaxWidth())

            Text("Category", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { c ->
                    FilterChip(selected = categoryId == c.id, onClick = {
                        categoryId = c.id
                        if (c.name == "Transfers") isTransfer = true
                    }, label = { Text(c.name) })
                }
            }
            if (isEdit && loaded?.merchantName != null && categoryId != originalCategory) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(applyToMerchant, { applyToMerchant = it })
                    Text("Always file ${loaded?.merchantName} here, including past transactions")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { showDate = true }) { Text(at.format(app.openfriday.ui.common.dayFormat)) }
                OutlinedButton(onClick = { showTime = true }) { Text(at.format(app.openfriday.ui.common.timeFormat)) }
            }

            if (accounts.isNotEmpty()) AccountPicker(accounts.map { it.id to it.name }, accountId) { accountId = it }

            OutlinedTextField(note, { note = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(tags, { tags = it }, label = { Text("Tags, e.g. #goa-trip") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Transfer between my accounts")
                    Text("Not counted as spending or income", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(isTransfer, { isTransfer = it })
            }
            loaded?.tx?.let { tx ->
                Text(
                    listOfNotNull("Source: ${tx.source.lowercase()}", tx.refNo?.let { "Ref $it" }, tx.upiId).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    vm.save(amountPaise!!, direction, merchant.ifBlank { null }, categoryId, at, note, tags, isTransfer, accountId, applyToMerchant, onDone)
                },
                enabled = amountPaise != null && amountPaise > 0,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }
        }
    }

    if (showDate) {
        val state = rememberDatePickerState(initialSelectedDateMillis = localDateUtcMillis(at))
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { at = combineDate(it, at) }
                    showDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
    if (showTime) {
        val ldt = LocalDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault())
        val state = rememberTimePickerState(ldt.hour, ldt.minute)
        AlertDialog(
            onDismissRequest = { showTime = false },
            confirmButton = {
                TextButton(onClick = {
                    at = ldt.withHour(state.hour).withMinute(state.minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    showTime = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("Cancel") } },
            text = { TimePicker(state) },
        )
    }
    if (splitting) {
        loaded?.let { l ->
            app.openfriday.life.SplitDialog(onDismiss = { splitting = false }, totalPaise = l.tx.amountPaise, note = l.merchantName, transactionId = l.tx.id)
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this transaction?") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(onDone) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountPicker(options: List<Pair<Long, String>>, selected: Long?, onSelect: (Long?) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == selected }?.second ?: "No account",
            onValueChange = {}, readOnly = true, label = { Text("Account") },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("No account") }, onClick = { onSelect(null); open = false })
            options.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { onSelect(id); open = false }) }
        }
    }
}

/** The date picker works in UTC midnight millis. */
private fun localDateUtcMillis(at: Long): Long =
    Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun combineDate(utcDateMillis: Long, at: Long): Long {
    val date = Instant.ofEpochMilli(utcDateMillis).atZone(ZoneOffset.UTC).toLocalDate()
    val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalTime()
    return date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}
