package app.openfriday.expenses.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.PhotoLibrary
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import app.openfriday.ui.common.GlassButton as FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.navigation.NavController
import app.openfriday.core.TimeRange
import app.openfriday.parsing.ReceiptParser
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import app.openfriday.ui.common.money
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.io.File
import java.net.URLEncoder

/** Photo of a bill → amount, shop and date, read on the phone (ML Kit), then the Add expense form. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptScanScreen(nav: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ReceiptParser.Receipt?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val photo = remember { File(File(context.cacheDir, "receipts").apply { mkdirs() }, "receipt.jpg") }
    val photoUri = remember { FileProvider.getUriForFile(context, "app.openfriday.files", photo) }

    fun read(uri: Uri) = scope.launch {
        busy = true; error = null; result = null
        val r = runCatching { readReceipt(context, uri) }
        photo.delete()
        busy = false
        r.onSuccess { if (it.totalPaise == null && it.merchant == null) error = "Couldn't read this bill. Try a straighter, closer photo." else result = it }
            .onFailure { error = "Couldn't read this photo." }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) read(photoUri) }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::read) }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Scan a bill") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(Modifier.fillMaxWidth(), title = "Snap a bill or receipt", color = TileColors.Teal, art = Icons.Outlined.CameraAlt) {
                Text("Friday reads the total, shop and date on your phone. The photo isn't kept.")
            }
            Button(onClick = { camera.launch(photoUri) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.CameraAlt, null); Text("  Take photo")
            }
            FilledTonalButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.PhotoLibrary, null); Text("  Choose from gallery")
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            result?.let { r ->
                Tile(Modifier.fillMaxWidth(), title = "Found") {
                    Text(r.merchant ?: "Shop not found", style = MaterialTheme.typography.titleMedium)
                    Text(r.totalPaise?.let { money(it) } ?: "Total not found", style = MaterialTheme.typography.headlineMedium)
                    r.date?.let { Text(it.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Button(onClick = {
                    val at = r.date?.atTime(12, 0)?.atZone(TimeRange.zone)?.toInstant()?.toEpochMilli() ?: 0L
                    val m = r.merchant?.let { URLEncoder.encode(it, "UTF-8") } ?: ""
                    nav.navigate("add?amount=${r.totalPaise ?: 0}&at=$at&note=Scanned%20bill" + (if (m.isNotEmpty()) "&merchant=$m" else "")) {
                        popUpTo("scan_receipt") { inclusive = true }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Add expense") }
            }
        }
    }
}

private suspend fun readReceipt(context: Context, uri: Uri): ReceiptParser.Receipt {
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        val text = recognizer.process(InputImage.fromFilePath(context, uri)).await().text
        return ReceiptParser.parse(text)
    } finally {
        recognizer.close()
    }
}
