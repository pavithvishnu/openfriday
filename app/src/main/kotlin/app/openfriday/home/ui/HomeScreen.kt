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
import app.openfriday.ui.common.GlassChip as AssistChip
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassButton as OutlinedButton
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Blinds
import androidx.compose.material.icons.outlined.DevicesOther
import androidx.compose.material.icons.outlined.Kitchen
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LocalLaundryService
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Power
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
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
    var roomFilter by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(message) { message?.let { snack.showSnackbar(it); vm.message.value = null } }
    DisposableEffect(connected) {
        vm.startPolling()
        onDispose { vm.stopPolling() }
    }

    var addCamera by remember { mutableIntStateOf(0) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Home") },
                actions = {
                    IconButton(onClick = { addCamera++ }) { Icon(Icons.Outlined.Videocam, "Add camera") }
                    if (connected) {
                        app.openfriday.ui.common.PillTextButton(onClick = { nav.navigate("routines") }) { Text("Routines") }
                        IconButton(onClick = { changeToken = true }) { Icon(Icons.Outlined.Key, "SmartThings token") }
                    }
                },
            )
        },
        snackbarHost = { app.openfriday.ui.common.FridaySnackbarHost(snack) },
    ) { pad ->
        if (!connected || changeToken) {
            Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = app.openfriday.ui.common.LocalBarInset.current)) {
            Box(Modifier.padding(16.dp)) { app.openfriday.home.camera.CamerasSection(nav, addCamera) }
            ConnectCard(Modifier, busy, lastError, onCancel = if (connected) ({ changeToken = false }) else null, onDisconnect = if (connected) ({ vm.disconnect(); changeToken = false }) else null) {
                vm.connect(it); changeToken = false
            }
            }
            return@Scaffold
        }
        androidx.compose.material3.pulltorefresh.PullToRefreshBox(isRefreshing = busy, onRefresh = { vm.sync() }, modifier = Modifier.fillMaxSize().padding(pad)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + app.openfriday.ui.common.LocalBarInset.current), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val ageH = tokenAt?.let { (System.currentTimeMillis() - it) / 3_600_000 }
                if (lastError != null) item { SectionCard("SmartThings") { Text(lastError!!); TextButton(onClick = { changeToken = true }) { Text("Enter a new token") } } }
                else if (ageH != null && ageH >= 20) item {
                    SectionCard("Token is $ageH hours old") {
                        Text("Free SmartThings tokens stop working after 24 hours. Paste a new one to keep control working.")
                        TextButton(onClick = { changeToken = true }) { Text("Enter a new token") }
                    }
                }
                val controllable = devices.filter { vm.kind(it) !in passive }
                val passiveList = devices.filter { vm.kind(it) in passive }
                val rooms = controllable.mapNotNull { it.room }.distinct().sorted()
                item {
                    val onCount = controllable.count { it.online != false && Capabilities.isOn(vm.status(it)) == true }
                    val offline = devices.count { it.online == false }
                    Text(
                        listOfNotNull("$onCount on", offline.takeIf { it > 0 }?.let { "$it offline" }, "${devices.size} devices").joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                item { app.openfriday.home.camera.CamerasSection(nav, addCamera) }
                if (scenes.isNotEmpty()) item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(scenes, key = { it.id }) { sc ->
                            Card(
                                shape = RoundedCornerShape(20.dp),
                                colors = CardDefaults.cardColors(containerColor = app.openfriday.ui.common.TileColors.Gold, contentColor = Color.White),
                                modifier = Modifier.combinedClickable(onClick = { vm.runScene(sc.id, sc.name) }, onLongClick = { vm.toggleSceneFavourite(sc.id, sc.favourite) }),
                            ) {
                                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.PlayArrow, null, tint = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text(sc.name, fontWeight = FontWeight.SemiBold, color = Color.White)
                                    if (sc.favourite) Icon(Icons.Filled.Star, "Pinned", Modifier.padding(start = 6.dp).size(16.dp), tint = Color.White)
                                }
                            }
                        }
                    }
                }
                if (rooms.size > 1) item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(end = 24.dp)) {
                        item { FilterChip(roomFilter == null, { roomFilter = null }, label = { Text("All") }) }
                        item { FilterChip(roomFilter == FAV, { roomFilter = FAV }, label = { Text("Favourites") }, leadingIcon = { Icon(Icons.Filled.Star, null, Modifier.size(16.dp)) }) }
                        items(rooms) { r -> FilterChip(roomFilter == r, { roomFilter = r }, label = { Text(r) }) }
                    }
                }
                if (devices.isEmpty() && !busy) item { Text("No devices found in SmartThings yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                val shown = when (roomFilter) {
                    null -> controllable
                    FAV -> controllable.filter { it.favourite }
                    else -> controllable.filter { it.room == roomFilter }
                }.sortedWith(compareBy({ it.online == false }, { !it.favourite }, { it.name.lowercase() }))
                val grouped = if (roomFilter == null) shown.groupBy { it.room ?: "Other" }.toSortedMap() else sortedMapOf((roomFilter ?: "") to shown)
                grouped.forEach { (room, list) ->
                    if (roomFilter == null) item(key = "room-$room") { Text(room, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp)) }
                    list.chunked(2).forEach { pair ->
                        item(key = "row-" + pair.joinToString { it.id }) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { d -> DeviceTile(d, vm, Modifier.weight(1f)) { open = d } }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                if (passiveList.isNotEmpty() && (roomFilter == null)) {
                    item { Text("Sensors, cameras and people", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                    item {
                        SectionCard {
                            passiveList.forEachIndexed { i, d ->
                                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                Row(Modifier.fillMaxWidth().clickable { open = d }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(kindIcon(vm.kind(d)), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        d.room?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    }
                                    Text(
                                        if (d.online == false) "Offline" else Capabilities.summary(vm.kind(d), vm.status(d)).ifBlank { "–" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (d.online == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Text("Tap a tile's icon to switch it, the tile for more controls, hold to star it for Today and the watch. Hold a scene to pin it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 80.dp))
                }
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

private const val FAV = "\u0000favourites"
private val passive = setOf(DeviceKind.CAMERA, DeviceKind.SENSOR, DeviceKind.MOTION, DeviceKind.CONTACT, DeviceKind.LEAK, DeviceKind.PRESENCE, DeviceKind.OTHER)

fun kindIcon(k: DeviceKind): ImageVector = when (k) {
    DeviceKind.LIGHT -> Icons.Outlined.Lightbulb
    DeviceKind.AC, DeviceKind.THERMOSTAT -> Icons.Outlined.AcUnit
    DeviceKind.TV -> Icons.Outlined.Tv
    DeviceKind.PLUG, DeviceKind.SWITCH -> Icons.Outlined.Power
    DeviceKind.FAN -> Icons.Outlined.Air
    DeviceKind.LOCK -> Icons.Outlined.Lock
    DeviceKind.SPEAKER -> Icons.Outlined.Speaker
    DeviceKind.WASHER, DeviceKind.DRYER -> Icons.Outlined.LocalLaundryService
    DeviceKind.FRIDGE -> Icons.Outlined.Kitchen
    DeviceKind.BLIND -> Icons.Outlined.Blinds
    DeviceKind.CAMERA -> Icons.Outlined.Videocam
    DeviceKind.PRESENCE -> Icons.Outlined.Person
    DeviceKind.CONTACT, DeviceKind.MOTION, DeviceKind.LEAK, DeviceKind.SENSOR -> Icons.Outlined.Sensors
    DeviceKind.OTHER -> Icons.Outlined.DevicesOther
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeviceTile(d: DeviceEntity, vm: HomeViewModel, modifier: Modifier, onOpen: () -> Unit) {
    val s = vm.status(d)
    val kind = vm.kind(d)
    val offline = d.online == false
    val on = Capabilities.isOn(s).takeUnless { offline }
    val scheme = MaterialTheme.colorScheme
    val bg = when { offline -> app.openfriday.ui.common.glass(MaterialTheme.colorScheme.onSurface.red > 0.5f); on == true -> app.openfriday.ui.common.TileColors.Sky; else -> app.openfriday.ui.common.glass(MaterialTheme.colorScheme.onSurface.red > 0.5f) }
    val fg = if (on == true) Color.White else scheme.onSurface
    Card(
        modifier = modifier.height(116.dp).combinedClickable(onClick = onOpen, onLongClick = { vm.toggleFavourite(d) }),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg),
    ) {
        // Offline tiles are dimmer than online ones but still readable.
        Column(Modifier.fillMaxSize().padding(14.dp).alpha(if (offline) 0.8f else 1f)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape)
                        .background(if (on == true) Color.White.copy(alpha = 0.25f) else scheme.surfaceContainerHighest)
                        .clickable(enabled = on != null && kind != DeviceKind.LOCK) { vm.send(d, if (on == true) Capabilities.off() else Capabilities.on()) },
                    contentAlignment = Alignment.Center,
                ) { Icon(kindIcon(kind), if (on == true) "Turn off" else "Turn on", tint = if (on == true) Color.White else scheme.onSurfaceVariant) }
                Spacer(Modifier.weight(1f))
                if (d.favourite) Icon(Icons.Filled.Star, "Favourite", Modifier.size(16.dp), tint = if (on == true) Color.White else app.openfriday.ui.common.TileColors.Gold)
            }
            Spacer(Modifier.weight(1f))
            Text(d.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (offline) "Offline" else Capabilities.summary(kind, s).ifBlank { "–" },
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (offline) scheme.onSurfaceVariant else fg.copy(alpha = 0.75f),
            )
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
    val caps = Capabilities.enabledCaps(vm.caps(d), s)
    val isAc = vm.kind(d) == DeviceKind.AC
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
                if ("fanOscillationMode" in caps) {
                    Text("Swing")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val cur = s["fanOscillationMode.fanOscillationMode"]
                        Capabilities.listValue(s, "fanOscillationMode.supportedFanOscillationModes").ifEmpty { listOf("fixed", "vertical", "horizontal", "all") }.forEach { m ->
                            FilterChip(cur == m, { vm.send(d, Capabilities.swing(m)) }, label = { Text(Capabilities.swingLabel(m)) })
                        }
                    }
                }
                if ("custom.airConditionerOptionalMode" in caps) {
                    val modes = Capabilities.listValue(s, "custom.airConditionerOptionalMode.supportedAcOptionalMode")
                    if (modes.isNotEmpty()) {
                        Text("Special mode")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val cur = s["custom.airConditionerOptionalMode.acOptionalMode"]
                            modes.forEach { m ->
                                FilterChip(cur == m, { vm.send(d, Capabilities.acOptionalMode(m)) }, label = { Text(Capabilities.optionalModeLabel(m)) })
                            }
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
                if ("audioVolume" in caps && isAc) {
                    // On Samsung ACs this is the remote/beep sound, not media volume: on or off.
                    val beepOn = (s["audioVolume.volume"]?.toDoubleOrNull() ?: 100.0) > 0
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Beep sound", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(beepOn, { on -> vm.send(d, Capabilities.volume(if (on) 100 else 0)) })
                    }
                } else if ("audioVolume" in caps && "tvChannel" !in caps) {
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
