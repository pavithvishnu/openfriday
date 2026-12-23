package app.openfriday.life

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyExtendedFab as ExtendedFloatingActionButton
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
import app.openfriday.assistant.WhenParser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class RemindersListViewModel @Inject constructor(private val tasks: TaskReminders) : ViewModel() {
    val open = tasks.open.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun done(id: Long) = viewModelScope.launch { tasks.complete(id) }
    fun delete(id: Long) = viewModelScope.launch { tasks.delete(id) }
    fun add(text: String, at: Long) = viewModelScope.launch { tasks.add(text, at) }
}

private val fmt = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH)
fun reminderTime(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)

/** Friday's one-off reminders. Say "remind me to … at …" or add one here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindersListScreen(nav: NavController, startAdding: Boolean = false, vm: RemindersListViewModel = hiltViewModel()) {
    val open by vm.open.collectAsState()
    var adding by remember { mutableStateOf(startAdding) }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Reminders") }, navigationIcon = {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            })
        },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { adding = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Add") }) },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 112.dp)) {
            item {
                Text("Tip: say \"remind me to pay rent on the 1st at 9\" to Friday.", Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open.isEmpty()) item { Text("No reminders.", Modifier.padding(16.dp)) }
            items(open, key = { it.id }) { r ->
                ListItem(
                    headlineContent = { Text(r.text) },
                    supportingContent = { Text(reminderTime(r.at), color = if (r.at < System.currentTimeMillis()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
                    trailingContent = {
                        androidx.compose.foundation.layout.Row {
                            IconButton(onClick = { vm.done(r.id) }) { Icon(Icons.Outlined.Check, "Done") }
                            IconButton(onClick = { vm.delete(r.id) }) { Icon(Icons.Outlined.Delete, "Delete") }
                        }
                    },
                )
            }
        }
    }
    if (adding) {
        var text by remember { mutableStateOf("") }
        var whenText by remember { mutableStateOf("") }
        val parsed = remember(whenText) { WhenParser.find(whenText, LocalDateTime.now()) }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("New reminder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(text, { text = it.take(80) }, label = { Text("What") }, singleLine = true)
                    OutlinedTextField(whenText, { whenText = it.take(40) }, label = { Text("When") }, singleLine = true,
                        placeholder = { Text("tomorrow at 9, friday 6 pm, in 2 hours") })
                    androidx.compose.foundation.layout.Row(
                        Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("in 1 hour", "this evening at 7", "tomorrow at 9 am", "this weekend at 10 am").forEach { q ->
                            app.openfriday.ui.common.GlassChip(onClick = { whenText = q.replace("this weekend", "saturday") }, label = { Text(q) })
                        }
                    }
                    Text(parsed?.let { "Set for " + it.at.format(fmt) } ?: "Type a time, like \"tomorrow at 9\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (parsed != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                Button(enabled = text.isNotBlank() && parsed != null, onClick = {
                    vm.add(text, parsed!!.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()); adding = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }
}
