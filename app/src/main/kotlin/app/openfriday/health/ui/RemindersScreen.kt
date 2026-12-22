package app.openfriday.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import app.openfriday.ui.common.GlossyFab as FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import androidx.compose.material3.TimeInput
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.db.ReminderEntity
import app.openfriday.health.ReminderSchedule
import app.openfriday.portfolio.ui.TextFieldRow
import app.openfriday.ui.common.EmptyState
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindersScreen(nav: NavController, vm: RemindersViewModel = hiltViewModel()) {
    val reminders by vm.reminders.collectAsState()
    // A medicine read by the camera opens as a filled-in reminder to check.
    var editing by remember {
        mutableStateOf(app.openfriday.vision.ScanHandoff.take(app.openfriday.parsing.ScanSorter.Kind.MEDICINE)
            ?.let { ReminderEntity(title = it.scan.name.orEmpty(), kind = "MEDICINE", hour = 21, minute = 0) })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reminders") },
                navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { editing = ReminderEntity(title = "", kind = "MEDICINE", hour = 21, minute = 0) }) { Icon(Icons.Filled.Add, "Add reminder") }
        },
    ) { pad ->
        run {
            LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 112.dp)) {
                item { WaterCard(vm) }
                if (reminders.isEmpty()) item {
                    EmptyState("Add a medicine or habit reminder with +. Tap \"Taken\" on the notification, on your phone or watch, to log it.")
                }
                items(reminders, key = { it.id }) { r ->
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 10.dp))
                    app.openfriday.ui.common.Tile(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            TextButton(onClick = { editing = r }, contentPadding = PaddingValues(0.dp)) {
                                Text(r.title, style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                LocalTime.of(r.hour, r.minute).format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)) + " · " +
                                    ReminderSchedule.describe(r.daysMask) + " · " + (if (r.kind == "MEDICINE") "Medicine" else "Habit"),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(r.enabled, { vm.toggle(r) })
                        IconButton(onClick = { vm.delete(r) }) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                    }
                }
            }
        }
    }

    editing?.let { r ->
        var title by rememberSaveable { mutableStateOf(r.title) }
        var kind by rememberSaveable { mutableStateOf(r.kind) }
        var mask by rememberSaveable { mutableIntStateOf(r.daysMask) }
        val time = rememberTimePickerState(r.hour, r.minute, is24Hour = false)
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (r.id == 0L) "New reminder" else "Edit reminder") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextFieldRow("What, e.g. Vitamin D", title) { title = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(kind == "MEDICINE", { kind = "MEDICINE" }, label = { Text("Medicine") })
                        FilterChip(kind == "HABIT", { kind = "HABIT" }, label = { Text("Habit") })
                    }
                    TimeInput(time)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { i, l ->
                            FilterChip(mask and (1 shl i) != 0, { mask = mask xor (1 shl i) }, label = { Text(l) })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank() && mask != 0, onClick = {
                    vm.save(r.copy(title = title.trim(), kind = kind, hour = time.hour, minute = time.minute, daysMask = mask, enabled = true))
                    editing = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun WaterCard(vm: RemindersViewModel) {
    val c by vm.waterConfig.collectAsState()
    app.openfriday.ui.common.Tile(Modifier.fillMaxWidth().padding(bottom = 12.dp), title = "Water reminders", color = app.openfriday.ui.common.TileColors.Sky,
        art = androidx.compose.material.icons.Icons.Outlined.WaterDrop) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (c.enabled) "Every ${c.everyHours} h, ${c.fromHour}:00 to ${c.toHour}:00" else "Off", Modifier.weight(1f))
            app.openfriday.ui.common.GlossySwitch(c.enabled, { vm.saveWater(c.copy(enabled = it)) })
        }
        Text("Skipped once you reach your daily goal. Tap +250 ml on the phone or watch to log.", style = MaterialTheme.typography.bodySmall)
        if (c.enabled) {
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3).forEach { h -> FilterChip(c.everyHours == h, { vm.saveWater(c.copy(everyHours = h)) }, label = { Text("Every $h h") }) }
                listOf(7 to 21, 9 to 21, 9 to 18).forEach { (f, t) -> FilterChip(c.fromHour == f && c.toHour == t, { vm.saveWater(c.copy(fromHour = f, toHour = t)) }, label = { Text("$f–$t") }) }
            }
        }
    }
}
