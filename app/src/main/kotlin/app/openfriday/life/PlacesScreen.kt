package app.openfriday.life

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlacesScreen(nav: NavController) {
    val context = LocalContext.current
    val places = remember { EntryPointAccessors.fromApplication(context, VaultEntryPoint::class.java).places() }
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    val restored by places.changes.collectAsState()
    val list = remember(version, restored) { places.places() }
    val reminders = remember(version, restored) { places.reminders() }
    val fine = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { version++ }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Places") }, navigationIcon = { IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Tile(Modifier.fillMaxWidth(), title = "Reminders by place", color = TileColors.Green, art = Icons.Outlined.Place) {
                    Text("Save places like office or the store, then tell Friday \"remind me to buy milk when I'm near the store\".")
                    if (!places.hasFine() || !places.hasBackground()) {
                        Text("Needs location \"Allow all the time\" so reminders work with the app closed.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        TextButton(onClick = {
                            if (!places.hasFine()) fine.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                            else context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                        }) { Text(if (!places.hasFine()) "Allow location" else "Open settings › Location › Allow all the time") }
                    }
                }
            }
            item { Button(onClick = { naming = true }, enabled = places.hasFine(), modifier = Modifier.fillMaxWidth()) { Text("Save where I am now") } }
            message?.let { item { Text(it, color = MaterialTheme.colorScheme.primary) } }
            items(list, key = { "p" + it.name }) { p ->
                Tile(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name.replaceFirstChar { it.uppercase() }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        if (p.name != "home") IconButton(onClick = { places.deletePlace(p.name); version++ }) { Icon(Icons.Outlined.Delete, "Delete ${p.name}") }
                    }
                    reminders.filter { it.place == p.name }.forEach { r ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text((if (r.leaving) "When leaving: " else "When arriving: ") + r.what, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            IconButton(onClick = { places.deleteReminder(r.id); version++ }) { Icon(Icons.Outlined.Delete, "Delete reminder") }
                        }
                    }
                }
            }
        }
    }
    if (naming) AlertDialog(
        onDismissRequest = { naming = false },
        title = { Text("Name this place") },
        text = { OutlinedTextField(name, { name = it.take(30) }, singleLine = true, placeholder = { Text("e.g. office, gym, store") }) },
        confirmButton = {
            TextButton(onClick = {
                val n = name; naming = false; name = ""
                scope.launch { message = if (places.saveCurrent(n) != null) "Saved \"$n\"." else "Couldn't get your location."; version++ }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
    )
}
