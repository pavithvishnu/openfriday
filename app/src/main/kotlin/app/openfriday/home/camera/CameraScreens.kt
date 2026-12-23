package app.openfriday.home.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlossyFilterChip as FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import androidx.navigation.NavController
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface CamerasEntryPoint { fun cameras(): Cameras }

@Composable
private fun rememberCameras(): Cameras {
    val context = LocalContext.current
    return remember { EntryPointAccessors.fromApplication(context, CamerasEntryPoint::class.java).cameras() }
}

/** Camera list with motion-alert switch; shown on the Home tab and its own screen. */
@Composable
fun CamerasSection(nav: NavController, addRequest: Int = 0) {
    val cams = rememberCameras()
    var version by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Cameras.Camera?>(null) }
    val list = remember(version) { cams.all() }
    // "Add camera" lives in the Home top bar; each tap bumps addRequest and opens the form here.
    androidx.compose.runtime.LaunchedEffect(addRequest) { if (addRequest > 0) editing = Cameras.Camera(0, "", "", "", "") }
    // The Cameras card only shows once a camera has been added.
    if (list.isNotEmpty()) Tile(Modifier.fillMaxWidth(), title = "Cameras", color = TileColors.Red, art = Icons.Outlined.Videocam) {
        list.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { nav.navigate("camera/${c.id}") }, modifier = Modifier.weight(1f)) {
                    Text("▶  ${c.name}", color = Color.White, modifier = Modifier.fillMaxWidth())
                }
                IconButton(onClick = { editing = c }) { Icon(Icons.Outlined.Edit, "Edit ${c.name}", tint = Color.White) }
            }
        }
        if (list.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Motion alerts (phone + watch)", Modifier.weight(1f))
            Switch(cams.motionAlerts, { cams.motionAlerts = it; version++ })
        }
    }
    editing?.let { c ->
        var name by remember { mutableStateOf(c.name) }
        var ip by remember { mutableStateOf(c.ip) }
        var user by remember { mutableStateOf(c.user) }
        var pass by remember { mutableStateOf(c.pass) }
        var motion by remember { mutableStateOf(c.motion) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (c.id == 0L) "Add camera" else c.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (c.id == 0L) Text("In the Tapo app: camera › Settings › Advanced › Camera account. Create a username and password there, then enter them here with the camera's IP address.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(name, { name = it.take(30) }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(ip, { ip = it.trim().take(40) }, label = { Text("IP address (e.g. 192.168.0.20)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    OutlinedTextField(user, { user = it.take(40) }, label = { Text("Camera account username") }, singleLine = true)
                    OutlinedTextField(pass, { pass = it.take(60) }, label = { Text("Camera account password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                    FilterChip(motion, { motion = !motion }, label = { Text("Motion alerts for this camera") })
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && ip.isNotBlank() && user.isNotBlank(), onClick = {
                    rememberCamerasSave(cams, c.copy(id = if (c.id == 0L) System.currentTimeMillis() else c.id, name = name, ip = ip, user = user, pass = pass, motion = motion))
                    editing = null; version++
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    if (c.id != 0L) TextButton(onClick = { cams.delete(c.id); editing = null; version++ }) { Icon(Icons.Outlined.Delete, null); Text(" Delete") }
                    TextButton(onClick = { editing = null }) { Text("Cancel") }
                }
            },
        )
    }
}

private fun rememberCamerasSave(cams: Cameras, c: Cameras.Camera) = cams.save(c)

/** Full-screen live view over RTSP on the home Wi-Fi. */
@OptIn(ExperimentalMaterial3Api::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun CameraScreen(nav: NavController, id: Long) {
    val context = LocalContext.current
    val cams = rememberCameras()
    val cam = remember { cams.get(id) }
    var hd by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(hd) {
        if (cam != null) {
            error = null
            player.setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true).createMediaSource(MediaItem.fromUri(cams.rtsp(cam, hd))))
            player.prepare(); player.playWhenReady = true
        }
        val l = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) { error = "Can't reach the camera. Check you're on the home Wi-Fi and the camera account details." }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.stop() }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }
    Scaffold(topBar = {
        TopAppBar(title = { Text(cam?.name ?: "Camera") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { FilterChip(hd, { hd = !hd }, label = { Text("HD") }, modifier = Modifier.padding(end = 8.dp)) })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (cam == null) { Text("Camera not found."); return@Column }
            Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).background(Color.Black)) {
                AndroidView({ PlayerView(it).apply { this.player = player; useController = false } }, Modifier.fillMaxSize())
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text("Live view works on the same Wi-Fi as the camera.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { nav.popBackStack() }, modifier = Modifier.fillMaxWidth()) { Text("Done") }
        }
    }
}
