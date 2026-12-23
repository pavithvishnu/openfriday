package app.openfriday.life

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyExtendedFab as ExtendedFloatingActionButton
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import app.openfriday.ui.common.GlassListItem as ListItem
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassButton as OutlinedButton
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import androidx.compose.material3.TimePicker
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.db.DeviceEntity
import app.openfriday.core.db.HomeDao
import app.openfriday.core.db.RoutineEntity
import app.openfriday.core.db.SceneEntity
import app.openfriday.health.ReminderSchedule
import app.openfriday.home.Capabilities
import app.openfriday.home.data.HomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import javax.inject.Inject

@HiltViewModel
class RoutinesViewModel @Inject constructor(
    val routines: Routines,
    private val home: HomeRepository,
    homeDao: HomeDao,
) : ViewModel() {
    val list = routines.all.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val devices = homeDao.observeDevices().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val scenes = homeDao.observeScenes().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val message = MutableStateFlow<String?>(null)
    val hasHome = MutableStateFlow(routines.home() != null)

    fun save(r: RoutineEntity, actions: List<RoutineAction>) = viewModelScope.launch { routines.save(r.copy(actionsJson = routines.encode(actions))) }
    fun delete(id: Long) = viewModelScope.launch { routines.delete(id) }
    fun toggle(r: RoutineEntity, on: Boolean) = viewModelScope.launch { routines.save(r.copy(enabled = on)) }
    fun run(r: RoutineEntity) { routines.runNow(r.id); message.value = "Running ${r.name}…" }
    fun setHome() = viewModelScope.launch {
        val ok = runCatching { routines.setHomeToCurrentLocation() }.getOrDefault(false)
        hasHome.value = routines.home() != null
        message.value = if (ok) "Home set to where you are now." else "Couldn't get your location. Allow precise location and try again."
    }
    fun rearm() = viewModelScope.launch { routines.rearm() }

    fun status(d: DeviceEntity) = home.status(d)
    fun caps(d: DeviceEntity) = home.capabilities(d)

    /** What a routine can do with a device, based on what it supports. */
    fun options(d: DeviceEntity): List<RoutineAction> {
        val caps = Capabilities.enabledCaps(caps(d), status(d))
        val out = mutableListOf<RoutineAction>()
        fun cmd(label: String, cap: String, command: String, args: String = "[]") =
            RoutineAction("${d.name}: $label", deviceId = d.id, capability = cap, command = command, args = args)
        if ("switch" in caps) { out += cmd("on", "switch", "on"); out += cmd("off", "switch", "off") }
        if ("thermostatCoolingSetpoint" in caps) (18..28 step 2).forEach { t -> out += cmd("$t°C", "thermostatCoolingSetpoint", "setCoolingSetpoint", "[$t]") }
        if ("airConditionerMode" in caps) Capabilities.listValue(status(d), "airConditionerMode.supportedAcModes").ifEmpty { listOf("cool", "dry", "auto") }
            .forEach { m -> out += cmd("${m.replaceFirstChar(Char::uppercase)} mode", "airConditionerMode", "setAirConditionerMode", "[\"$m\"]") }
        if ("custom.airConditionerOptionalMode" in caps) Capabilities.listValue(status(d), "custom.airConditionerOptionalMode.supportedAcOptionalMode")
            .forEach { m -> out += cmd(Capabilities.optionalModeLabel(m), "custom.airConditionerOptionalMode", "setAcOptionalMode", "[\"$m\"]") }
        if ("switchLevel" in caps) listOf(10, 30, 60, 100).forEach { l -> out += cmd("$l%", "switchLevel", "setLevel", "[$l]") }
        if ("windowShade" in caps) { out += cmd("open", "windowShade", "open"); out += cmd("close", "windowShade", "close") }
        if ("lock" in caps) out += cmd("lock", "lock", "lock")
        fun check(want: String) = RoutineAction("Check ${d.name} is $want", check = listOf(d.id), want = want)
        if ("switch" in caps) out += check("off")
        if ("lock" in caps) out += check("locked")
        if ("contactSensor" in caps || "windowShade" in caps || "doorControl" in caps) out += check("closed")
        return out
    }

    fun sceneAction(s: SceneEntity) = RoutineAction("Scene: ${s.name}", sceneId = s.id)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutinesScreen(nav: NavController, vm: RoutinesViewModel = hiltViewModel()) {
    val list by vm.list.collectAsState()
    val message by vm.message.collectAsState()
    var editing by remember { mutableStateOf<RoutineEntity?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Home routines") }, navigationIcon = {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            })
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { editing = RoutineEntity(name = "", trigger = RoutineTrigger.SLEEP_ON.name) },
                icon = { Icon(Icons.Filled.Add, null) }, text = { Text("New routine") })
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 112.dp)) {
            item {
                Text("Routines run by themselves: at bedtime, when you wake, when you get home or leave, or at a set time. They can control devices, check what was left on, and remind you. " +
                    "Tell Friday in one sentence, like \"when I leave home, turn off the AC, check the lights are off and remind me to carry my laptop\". Device steps need a working SmartThings token.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            message?.let { m -> item { Text(m, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.primary) } }
            if (list.isEmpty()) item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No routines yet. Some ideas:")
                    Text("• Going to sleep: AC to WindFree sleep, all lights off")
                    Text("• Arriving home: AC on at 24°C, hall light on")
                    Text("• Leaving home: everything off")
                }
            }
            items(list, key = { it.id }) { r ->
                val trig = runCatching { RoutineTrigger.valueOf(r.trigger) }.getOrDefault(RoutineTrigger.TIME)
                ListItem(
                    modifier = Modifier.clickable { editing = r },
                    headlineContent = { Text(r.name) },
                    supportingContent = {
                        Column {
                            Text(if (trig == RoutineTrigger.TIME) "%02d:%02d, %s".format(r.hour, r.minute, ReminderSchedule.describe(r.daysMask)) else trig.label + if (r.daysMask == 127) "" else ", " + ReminderSchedule.describe(r.daysMask))
                            Text("${vm.routines.actions(r).size} actions" + (r.lastResult?.let { " · last: $it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        }
                    },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { vm.run(r) }) { Icon(Icons.Outlined.PlayArrow, "Run now") }
                            Switch(r.enabled, { vm.toggle(r, it) })
                        }
                    },
                )
            }
        }
    }
    editing?.let { r -> RoutineEditor(r, vm) { editing = null } }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RoutineEditor(start: RoutineEntity, vm: RoutinesViewModel, close: () -> Unit) {
    var name by remember { mutableStateOf(start.name) }
    var trigger by remember { mutableStateOf(runCatching { RoutineTrigger.valueOf(start.trigger) }.getOrDefault(RoutineTrigger.SLEEP_ON)) }
    var mask by remember { mutableStateOf(start.daysMask) }
    val time = rememberTimePickerState(start.hour, start.minute)
    val actions = remember { mutableStateListOf<RoutineAction>().apply { addAll(vm.routines.actions(start)) } }
    var picking by remember { mutableStateOf(false) }
    var reminding by remember { mutableStateOf(false) }
    val hasHome by vm.hasHome.collectAsState()
    val fine = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (it.values.any { g -> g }) vm.setHome() }
    val background = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.rearm() }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (start.id == 0L) "New routine" else "Edit routine") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(30) }, label = { Text("Name") }, singleLine = true, placeholder = { Text("Bedtime") })
                Text("When", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RoutineTrigger.entries.forEach { t -> FilterChip(trigger == t, { trigger = t }, label = { Text(t.label) }) }
                }
                Text(trigger.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (trigger == RoutineTrigger.TIME) {
                    TimePicker(time)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DayOfWeek.entries.forEach { d ->
                        val bit = 1 shl (d.value - 1)
                        FilterChip(mask and bit != 0, { mask = mask xor bit }, label = { Text(d.name.take(2).lowercase().replaceFirstChar(Char::uppercase)) })
                    }
                }
                if (trigger == RoutineTrigger.ARRIVE || trigger == RoutineTrigger.LEAVE) {
                    OutlinedButton(onClick = { fine.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) {
                        Text(if (hasHome) "Home is set. Set it again here" else "I'm at home now: set home")
                    }
                    if (hasHome && !vm.routines.hasBackgroundLocation()) OutlinedButton(onClick = { background.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) {
                        Text("Allow location all the time")
                    }
                    Text("Home is stored encrypted on this phone only.", style = MaterialTheme.typography.bodySmall)
                }
                Text("Do this", style = MaterialTheme.typography.labelLarge)
                actions.forEachIndexed { i, a ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(a.label, Modifier.weight(1f).padding(top = 12.dp))
                        IconButton(onClick = { actions.removeAt(i) }) { Icon(Icons.Outlined.Close, "Remove") }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { picking = true }) { Text("Add an action") }
                    OutlinedButton(onClick = { reminding = true }) { Text("Add a reminder") }
                }
                if (start.id != 0L) TextButton(onClick = { vm.delete(start.id); close() }) { Text("Delete routine", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank() && actions.isNotEmpty() && mask != 0, onClick = {
                vm.save(start.copy(name = name.trim(), trigger = trigger.name, hour = time.hour, minute = time.minute, daysMask = mask), actions.toList())
                close()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
    if (reminding) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { reminding = false },
            title = { Text("Remind me to") },
            text = { OutlinedTextField(text, { text = it.take(80) }, singleLine = true, placeholder = { Text("Carry my laptop") }) },
            confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { text.trim().let { actions += RoutineAction("Reminder: $it", remind = it) }; reminding = false }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { reminding = false }) { Text("Cancel") } },
        )
    }
    if (picking) ActionPicker(vm, onPick = { actions += it; picking = false }, onClose = { picking = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActionPicker(vm: RoutinesViewModel, onPick: (RoutineAction) -> Unit, onClose: () -> Unit) {
    val devices by vm.devices.collectAsState()
    val scenes by vm.scenes.collectAsState()
    var device by remember { mutableStateOf<DeviceEntity?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(device?.name ?: "Pick a device or scene") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val d = device
                if (d == null) {
                    if (devices.isEmpty() && scenes.isEmpty()) Text("No devices yet. Connect SmartThings on the Home tab first.")
                    devices.forEach { dev ->
                        if (vm.options(dev).isNotEmpty()) ListItem(modifier = Modifier.clickable { device = dev }, headlineContent = { Text(dev.name) },
                            supportingContent = { dev.room?.let { Text(it) } })
                    }
                    if (scenes.isNotEmpty()) Text("Scenes", style = MaterialTheme.typography.labelLarge)
                    scenes.forEach { s -> ListItem(modifier = Modifier.clickable { onPick(vm.sceneAction(s)) }, headlineContent = { Text(s.name) }) }
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        vm.options(d).forEach { a -> OutlinedButton(onClick = { onPick(a) }) { Text(a.label.removePrefix("${d.name}: ")) } }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { if (device != null) device = null else onClose() }) { Text(if (device != null) "Back" else "Cancel") } },
    )
}
