package app.openfriday.ui.settings

import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import android.app.PendingIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import app.openfriday.ui.common.GlassListItem as ListItem
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassButton as OutlinedButton
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.core.backup.BackupCrypto
import app.openfriday.core.backup.BackupManager
import app.openfriday.core.backup.DriveAuth
import app.openfriday.core.backup.DriveClient
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.ui.common.dateTimeFormat
import app.openfriday.ui.common.format
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val auth: DriveAuth,
    private val backups: BackupManager,
    private val keys: DatabaseKeyStore,
    private val settings: SettingsRepository,
) : ViewModel() {
    val settingsFlow = settings.settings
    val token = MutableStateFlow<String?>(null)
    val consent = MutableStateFlow<PendingIntent?>(null)
    val files = MutableStateFlow<List<DriveClient.DriveFile>>(emptyList())
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
    val hasPassphrase = MutableStateFlow(keys.hasBackupPassphrase())

    fun connect() = viewModelScope.launch {
        when (val r = runCatching { auth.authorize() }.getOrElse { message.value = "Google sign-in failed: ${it.message}"; return@launch }) {
            is DriveAuth.Result.Token -> onToken(r.accessToken)
            is DriveAuth.Result.NeedsConsent -> consent.value = r.pendingIntent
        }
    }

    fun onConsentResult(data: android.content.Intent?) {
        consent.value = null
        val t = auth.resultFromIntent(data)
        if (t == null) message.value = "Google Drive access was not granted." else onToken(t)
    }

    private fun onToken(t: String) {
        token.value = t
        refresh()
    }

    fun refresh() = viewModelScope.launch {
        val t = token.value ?: return@launch
        busy.value = true
        runCatching { backups.list(t) }.onSuccess { files.value = it }.onFailure { message.value = "Could not list backups: ${it.message}" }
        busy.value = false
    }

    fun setPassphrase(p: String) = viewModelScope.launch {
        keys.saveBackupPassphrase(p.toCharArray())
        hasPassphrase.value = true
        settings.setBackupEnabled(true)
        backUpNow()
    }

    fun backUpNow() = viewModelScope.launch {
        val t = token.value ?: run { connect(); return@launch }
        busy.value = true
        message.value = "Backing up…"
        runCatching { backups.backUp(t) }
            .onSuccess { message.value = "Backed up to Google Drive."; refresh() }
            .onFailure { message.value = "Backup failed: ${it.message}" }
        busy.value = false
    }

    /** Opens the newest backup from Drive with the saved passphrase, without changing anything. */
    fun check() = viewModelScope.launch {
        val t = token.value ?: return@launch
        val newest = files.value.firstOrNull() ?: return@launch
        busy.value = true
        message.value = "Checking the newest backup…"
        message.value = runCatching { backups.check(t, newest.id) }
            .fold({ "The newest backup opens fine. Inside: $it." }, { "The newest backup couldn't be opened: ${it.message}" })
        busy.value = false
    }

    fun restore(fileId: String, passphrase: String) = viewModelScope.launch {
        val t = token.value ?: return@launch
        busy.value = true
        message.value = "Restoring… this takes a few seconds."
        runCatching { backups.restore(t, fileId, passphrase.toCharArray()) }
            .onSuccess { missing ->
                hasPassphrase.value = true
                message.value = "Restored" + (if (missing > 0) ", but $missing photos couldn't be brought back" else "") + ". Openfriday is starting again…"
                kotlinx.coroutines.delay(2500)
                backups.restartApp()
            }
            .onFailure {
                message.value = if (it is BackupCrypto.WrongPassphraseException) "Wrong passphrase." else "Restore failed: ${it.message}"
            }
        busy.value = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(onBack: () -> Unit, vm: BackupViewModel = hiltViewModel()) {
    val token by vm.token.collectAsState()
    val consent by vm.consent.collectAsState()
    val files by vm.files.collectAsState()
    val busy by vm.busy.collectAsState()
    val message by vm.message.collectAsState()
    val hasPassphrase by vm.hasPassphrase.collectAsState()
    val s by vm.settingsFlow.collectAsState(initial = null)
    var restoring by remember { mutableStateOf<DriveClient.DriveFile?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { vm.onConsentResult(it.data) }
    LaunchedEffect(consent) { consent?.let { launcher.launch(IntentSenderRequest.Builder(it.intentSender).build()) } }
    LaunchedEffect(Unit) { vm.connect() }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Backup and restore") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Backups are encrypted on this phone with your passphrase, then saved in a hidden Openfriday folder in your Google Drive. " +
                    "Google cannot read them. They run every night on Wi-Fi while charging; the last 7 daily and 4 weekly copies are kept.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Included: money, investments, health, habits, journal, shopping, tracked prices, warranties, vehicles, documents and their photos, places, " +
                    "Friday's memory and chats, camera addresses, SmartThings favourites and your settings. Not included: keys and sign-ins " +
                    "(SmartThings, AI, connected servers), your voiceprint and downloaded models. Add those again on a new phone.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            if (token == null) {
                Button(onClick = vm::connect) { Text("Connect Google Drive") }
                return@Column
            }

            if (!hasPassphrase) {
                PassphraseForm(onSet = vm::setPassphrase)
            } else {
                Text(s?.lastBackupAt?.let { "Last backup: ${it.format(dateTimeFormat)}" } ?: "No backup yet")
                Button(onClick = vm::backUpNow, enabled = !busy) { Text("Back up now") }
                if (files.isNotEmpty()) TextButton(onClick = { vm.check() }, enabled = !busy) { Text("Check the newest backup") }
            }

            Text("Backups in Drive", style = MaterialTheme.typography.titleMedium)
            if (files.isEmpty()) Text("None yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            files.forEach { f ->
                ListItem(
                    modifier = Modifier.clickable { restoring = f },
                    headlineContent = { Text(f.createdAtMillis.format(dateTimeFormat)) },
                    supportingContent = { Text("${(f.size?.toLongOrNull() ?: 0) / 1024} KB · tap to restore") },
                )
            }
        }
    }

    restoring?.let { f ->
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { restoring = null },
            title = { Text("Restore this backup?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Everything in Openfriday on this phone will be replaced by the backup from ${f.createdAtMillis.format(dateTimeFormat)}.")
                    OutlinedTextField(pass, { pass = it }, label = { Text("Backup passphrase") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                }
            },
            confirmButton = { TextButton(enabled = pass.isNotEmpty(), onClick = { vm.restore(f.id, pass); restoring = null }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { restoring = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PassphraseForm(onSet: (String) -> Unit) {
    var p1 by remember { mutableStateOf("") }
    var p2 by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val ok = p1.length >= 10 && p1 == p2
    Text("Choose a backup passphrase", style = MaterialTheme.typography.titleMedium)
    Text(
        "You need it to restore on a new phone. Save it in your password manager now: if it is lost, the backups cannot be opened by anyone, including you.",
        color = MaterialTheme.colorScheme.error,
    )
    val eye: @Composable () -> Unit = {
        androidx.compose.material3.IconButton(onClick = { show = !show }) {
            androidx.compose.material3.Icon(
                if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                if (show) "Hide passphrase" else "Show passphrase",
            )
        }
    }
    val vt = if (show) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation()
    val kb = androidx.compose.foundation.text.KeyboardOptions(
        capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
    )
    OutlinedTextField(p1, { p1 = it }, label = { Text("Passphrase (10+ characters)") }, singleLine = true,
        visualTransformation = vt, keyboardOptions = kb, trailingIcon = eye, modifier = Modifier.fillMaxWidth(),
        supportingText = { if (p1.isNotEmpty() && p1.length < 10) Text("${10 - p1.length} more characters needed") })
    OutlinedTextField(p2, { p2 = it }, label = { Text("Repeat passphrase") }, singleLine = true,
        visualTransformation = vt, keyboardOptions = kb, trailingIcon = eye, modifier = Modifier.fillMaxWidth(),
        isError = p2.isNotEmpty() && p2 != p1,
        supportingText = { if (p2.isNotEmpty() && p2 != p1) Text("Passphrases don't match (check capitals and spaces)") })
    OutlinedButton(onClick = { onSet(p1) }, enabled = ok) { Text("Save and back up") }
}
