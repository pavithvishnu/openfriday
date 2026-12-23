package app.openfriday.life

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.transformable
import androidx.compose.ui.draw.clipToBounds
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlassButton as FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.navigation.NavController
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch
import java.io.File

@EntryPoint
@InstallIn(SingletonComponent::class)
interface VaultEntryPoint { fun vault(): DocumentVault; fun places(): Places }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentsScreen(nav: NavController) {
    val context = LocalContext.current
    val vault = remember { EntryPointAccessors.fromApplication(context, VaultEntryPoint::class.java).vault() }
    val scope = rememberCoroutineScope()
    val restored by vault.changes.collectAsState()
    var docs by remember(restored) { mutableStateOf(vault.all()) }
    var pendingUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var title by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Pair<DocumentVault.Doc, Bitmap?>?>(null) }
    val photo = remember { File(File(context.cacheDir, "receipts").apply { mkdirs() }, "doc.jpg") }
    val photoUri = remember { FileProvider.getUriForFile(context, "app.openfriday.files", photo) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) pendingUri = photoUri }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { u -> pendingUri = u } }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Documents") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Tile(Modifier.fillMaxWidth(), title = "Ask Friday about your papers", color = TileColors.Indigo, art = Icons.Outlined.Description) {
                    Text("Save photos of your PAN, Aadhaar, RC, licence or insurance, then ask \"what's my policy number?\". They're encrypted on this phone and never sent anywhere.")
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { camera.launch(photoUri) }, enabled = !busy, modifier = Modifier.weight(1f)) { Icon(Icons.Outlined.CameraAlt, null); Text("  Photo") }
                    FilledTonalButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.PhotoLibrary, null); Text("  Gallery")
                    }
                }
            }
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (docs.isEmpty()) item { EmptyState("No documents saved yet.") }
            items(docs, key = { it.id }) { d ->
                Tile(Modifier.fillMaxWidth(), onClick = { viewing = d to vault.image(d) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.title, style = MaterialTheme.typography.titleMedium)
                            Text(if (d.text.isBlank()) "No text found" else d.text.lines().filter { it.isNotBlank() }.take(2).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        IconButton(onClick = { vault.delete(d); docs = vault.all() }) { Icon(Icons.Outlined.Delete, "Delete ${d.title}") }
                    }
                }
            }
        }
    }

    pendingUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingUri = null },
            title = { Text("Name this document") },
            text = { OutlinedTextField(title, { title = it.take(40) }, singleLine = true, placeholder = { Text("e.g. PAN card, Car insurance, Bike RC") }) },
            confirmButton = {
                TextButton(onClick = {
                    val t = title; pendingUri = null; title = ""; busy = true
                    scope.launch {
                        runCatching { vault.add(t, uri) }
                        photo.delete()
                        docs = vault.all(); busy = false
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { pendingUri = null; photo.delete() }) { Text("Cancel") } },
        )
    }
    viewing?.let { (d, bmp) -> DocViewer(d, bmp) { viewing = null } }
}


/** Full-screen view of a saved document: pinch to zoom, drag to pan, the read text below. */
@Composable
private fun DocViewer(d: DocumentVault.Doc, bmp: Bitmap?, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        val state = androidx.compose.foundation.gestures.rememberTransformableState { zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, 6f); offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
        }
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Black) {
            Column(Modifier.fillMaxSize()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Close", tint = androidx.compose.ui.graphics.Color.White) }
                    Text(d.title, style = MaterialTheme.typography.titleLarge, color = androidx.compose.ui.graphics.Color.White)
                }
                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().weight(1f).clipToBounds().transformable(state), contentAlignment = Alignment.Center) {
                    if (bmp != null) Image(bmp.asImageBitmap(), d.title, Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                    }, contentScale = ContentScale.Fit)
                    else Text("Image not found", color = androidx.compose.ui.graphics.Color.White)
                }
                if (d.text.isNotBlank()) Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()).padding(16.dp)) {
                    Text("Text read from it", style = MaterialTheme.typography.labelMedium, color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.7f))
                    Text(d.text, style = MaterialTheme.typography.bodySmall, color = androidx.compose.ui.graphics.Color.White)
                }
            }
        }
    }
}
