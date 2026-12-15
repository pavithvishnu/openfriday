package app.openfriday.home.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import app.openfriday.core.db.DeviceEntity
import app.openfriday.home.Capabilities
import app.openfriday.home.DeviceKind
import app.openfriday.home.SmartThingsApi
import app.openfriday.ui.common.SectionCard

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(nav: NavController, vm: HomeViewModel = hiltViewModel()) {
    val connected by vm.connected.collectAsState()
    val devices by vm.devices.collectAsState()
    val scenes by vm.scenes.collectAsState()
    val busy by vm.busy.collectAsState()
    val message by vm.message.collectAsState()
    val tokenAt by vm.tokenSetAt.collectAsState()
    val lastError by vm.lastError.collectAsState()
    val confirm by vm.pendingConfirm.collectAsState()
    val snack = remember { SnackbarHostState() }
    var open by remember { mutableStateOf<DeviceEntity?>(null) }
    var changeToken by remember { mutableStateOf(false) }

    LaunchedEffect(message) { message?.let { snack.showSnackbar(it); vm.message.value = null } }
    DisposableEffect(connected) {
        vm.startPolling()
        onDispose { vm.stopPolling() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Home") },
                actions = {
                    if (connected) {
                        IconButton(onClick = { changeToken = true }) { Icon(Icons.Outlined.Key, "SmartThings token") }
                        IconButton(onClick = { vm.sync() }) { Icon(Icons.Outlined.Refresh, "Refresh") }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        if (!connected || changeToken) {
            ConnectCard(Modifier.padding(pad), busy, lastError, onCancel = if (connected) ({ changeToken = false }) else null, onDisconnect = if (connected) ({ vm.disconnect(); changeToken = false }) else null) {
                vm.connect(it); changeToken = false
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            val ageH = tokenAt?.let { (System.currentTimeMillis() - it) / 3_600_000 }
            if (lastError != null) item { SectionCard("SmartThings") { Text(lastError!!); TextButton(onClick = { changeToken = true }) { Text("Enter a new token") } } }
            else if (ageH != null && ageH >= 20) item {
                SectionCard("Token is $ageH hours old") {
                    Text("Free SmartThings tokens stop working after 24 hours. Paste a new one to keep control working.")
                    TextButton(onClick = { changeToken = true }) { Text("Enter a new token") }
                }
            }
            if (scenes.isNotEmpty()) {
                item { Text("Scenes", style = MaterialTheme.typography.titleMedium) }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(scenes, key = { it.id }) { s ->
                            AssistChip(
                                onClick = { vm.runScene(s.id, s.name) },
                                label = { Text(s.name) },
                                leadingIcon = if (s.favourite) ({ Icon(Icons.Filled.Star, null) }) else null,
                                modifier = Modifier.combinedClickable(onClick = { vm.runScene(s.id, s.name) }, onLongClick = { vm.toggleSceneFavourite(s.id, s.favourite) }),
                            )
                        }
                    }
                }
            }
            if (devices.isEmpty() && !busy) item { Text("No devices found in SmartThings yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val favs = devices.filter { it.favourite }
            if (favs.isNotEmpty()) {
                item { Text("Favourites", style = MaterialTheme.typography.titleMedium) }
                items(favs, key = { "f" + it.id }) { d -> DeviceRow(d, vm) { open = d } }
            }
            devices.groupBy { it.room ?: "No room" }.toSortedMap().forEach { (room, list) ->
                item { Text(room, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp)) }
                items(list, key = { it.id }) { d -> DeviceRow(d, vm) { open = d } }
            }
            item {
                Text("Long-press a scene to pin it. Star a device to show it on the watch and quick tile. Schedules and geofences: use SmartThings routines; they keep working as before.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    open?.let { d0 ->
        val d = devices.firstOrNull { it.id == d0.id } ?: d0
        DeviceDialog(d, vm) { open = null }
    }
    confirm?.let { (d, c) ->
        AlertDialog(
            onDismissRequest = { vm.pendingConfirm.value = null },
            title = { Text("Unlock ${d.name}?") },
            text = { Text("This is a security action.") },
            confirmButton = { TextButton(onClick = { vm.send(d, c, confirmed = true) }) { Text("Unlock") } },
            dismissButton = { TextButton(onClick = { vm.pendingConfirm.value = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ConnectCard(modifier: Modifier, busy: Boolean, error: String?, onCancel: (() -> Unit)?, onDisconnect: (() -> Unit)?, onConnect: (String) -> Unit) {
    val context = LocalContext.current
    var token by rememberSaveable { mutableStateOf("") }
    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard("Connect SmartThings") {
            Text("1. Open the SmartThings token page and sign in with your Samsung account.")
            Text("2. Generate a token with Devices, Locations and Scenes ticked (all boxes under each).")
            Text("3. Paste it here. It is stored encrypted on this phone only.")
            Spacer(Modifier.height(6.dp))
            Text("Free tokens last 24 hours. A token from the paid SmartThings Developer plan lasts longer and works here too.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SmartThingsApi.TOKEN_PAGE))) }) { Text("Open token page") }
            OutlinedTextField(token, { token = it.trim() }, label = { Text("Token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onConnect(token) }, enabled = token.length >= 20 && !busy) { Text(if (busy) "Connecting…" else "Connect") }
                onCancel?.let { TextButton(onClick = it) { Text("Cancel") } }
                onDisconnect?.let { TextButton(onClick = it) { Text("Disconnect", color = MaterialTheme.colorScheme.error) } }
            }
        }
    }
}

@Composable
private fun DeviceRow(d: DeviceEntity, vm: HomeViewModel, onOpen: () -> Unit) {
    val s = vm.status(d)
    val kind = vm.kind(d)
    val on = Capabilities.isOn(s)
    SectionCard(onClick = onOpen) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(d.name, fontWeight = FontWeight.SemiBold)
                Text(
                    (if (d.online == false) "Offline · " else "") + Capabilities.summary(kind, s),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (d.online == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { vm.toggleFavourite(d) }) { Icon(if (d.favourite) Icons.Filled.Star else Icons.Outlined.StarBorder, "Favourite") }
            if (on != null && kind != DeviceKind.LOCK) Switch(on, { vm.send(d, if (it) Capabilities.on() else Capabilities.off()) }, enabled = d.online != false)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DeviceDialog(d: DeviceEntity, vm: HomeViewModel, onClose: () -> Unit) {
    val s = vm.status(d)
    val caps = vm.caps(d)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(d.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(Capabilities.summary(vm.kind(d), s), color = MaterialTheme.colorScheme.onSurfaceVariant)
                if ("switch" in caps) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.send(d, Capabilities.on()) }) { Text("On") }
                    OutlinedButton(onClick = { vm.send(d, Capabilities.off()) }) { Text("Off") }
                }
                if ("switchLevel" in caps) {
                    var level by remember(d.statusJson) { mutableFloatStateOf(s["switchLevel.level"]?.toFloatOrNull() ?: 50f) }
                    Text("Brightness ${level.toInt()}%")
                    Slider(level, { level = it }, valueRange = 1f..100f, onValueChangeFinished = { vm.send(d, Capabilities.level(level.toInt())) })
                }
                if ("colorTemperature" in caps) {
                    Text("White")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Warm" to 2700, "Neutral" to 4000, "Daylight" to 6500).forEach { (l, k) ->
                            AssistChip(onClick = { vm.send(d, Capabilities.colorTemperature(k)) }, label = { Text(l) })
                        }
                    }
                }
                if ("colorControl" in caps) {
                    Text("Colour")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Warm" to (8.0 to 60.0), "White" to (0.0 to 0.0), "Red" to (0.0 to 100.0), "Green" to (33.0 to 100.0), "Blue" to (66.0 to 100.0), "Purple" to (80.0 to 100.0)).forEach { (l, hs) ->
                            AssistChip(onClick = { vm.send(d, Capabilities.hue(hs.first, hs.second)) }, label = { Text(l) })
                        }
                    }
                }
                if ("airConditionerMode" in caps) {
                    Text("Mode")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val cur = s["airConditionerMode.airConditionerMode"]
                        Capabilities.listValue(s, "airConditionerMode.supportedAcModes").ifEmpty { listOf("cool", "dry", "auto") }.forEach { m ->
                            FilterChip(cur == m, { vm.send(d, Capabilities.acMode(m)) }, label = { Text(m.replaceFirstChar(Char::uppercase)) })
                        }
                    }
                }
                if ("airConditionerFanMode" in caps) {
                    Text("Fan")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val cur = s["airConditionerFanMode.fanMode"]
                        Capabilities.listValue(s, "airConditionerFanMode.supportedAcFanModes").ifEmpty { listOf("auto", "low", "medium", "high") }.forEach { m ->
                            FilterChip(cur == m, { vm.send(d, Capabilities.acFanMode(m)) }, label = { Text(m.replaceFirstChar(Char::uppercase)) })
                        }
                    }
                }
                if ("tvChannel" in caps || "audioMute" in caps) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if ("audioVolume" in caps) { OutlinedButton(onClick = { vm.send(d, Capabilities.volumeStep(false)) }) { Text("Vol −") }; OutlinedButton(onClick = { vm.send(d, Capabilities.volumeStep(true)) }) { Text("Vol +") } }
                    if ("audioMute" in caps) OutlinedButton(onClick = { vm.send(d, Capabilities.mute(s["audioMute.mute"] != "muted")) }) { Text(if (s["audioMute.mute"] == "muted") "Unmute" else "Mute") }
                }
                if ("tvChannel" in caps) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { vm.send(d, Capabilities.channel(false)) }) { Text("Ch −") }
                    OutlinedButton(onClick = { vm.send(d, Capabilities.channel(true)) }) { Text("Ch +") }
                }
                if ("thermostatCoolingSetpoint" in caps) {
                    val sp = s["thermostatCoolingSetpoint.coolingSetpoint"]?.toDoubleOrNull() ?: 24.0
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.send(d, Capabilities.coolingSetpoint(sp - 1)) }) { Text("−") }
                        Text("${sp.toInt()}°C", style = MaterialTheme.typography.titleLarge)
                        OutlinedButton(onClick = { vm.send(d, Capabilities.coolingSetpoint(sp + 1)) }) { Text("+") }
                    }
                }
                if ("fanSpeed" in caps) {
                    Text("Fan speed")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (0..4).forEach { n -> FilterChip(s["fanSpeed.fanSpeed"]?.toDoubleOrNull()?.toInt() == n, { vm.send(d, Capabilities.fanSpeed(n)) }, label = { Text("$n") }) }
                    }
                }
                if ("lock" in caps) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.send(d, Capabilities.lock()) }) { Text("Lock") }
                    OutlinedButton(onClick = { vm.send(d, Capabilities.unlock()) }) { Text("Unlock") }
                }
                if ("windowShade" in caps) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.send(d, Capabilities.shade(true)) }) { Text("Open") }
                    OutlinedButton(onClick = { vm.send(d, Capabilities.shade(false)) }) { Text("Close") }
                }
                if ("audioVolume" in caps && "tvChannel" !in caps) {
                    var vol by remember(d.statusJson) { mutableFloatStateOf(s["audioVolume.volume"]?.toFloatOrNull() ?: 20f) }
                    Text("Volume ${vol.toInt()}")
                    Slider(vol, { vol = it }, valueRange = 0f..100f, onValueChangeFinished = { vm.send(d, Capabilities.volume(vol.toInt())) })
                }
                TextButton(onClick = { vm.toggleFavourite(d) }) { Text(if (d.favourite) "Remove from favourites" else "Add to favourites") }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}
