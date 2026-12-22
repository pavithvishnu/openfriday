package app.openfriday.assistant

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import app.openfriday.ui.common.GlassListItem as ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.ui.common.GlassField as OutlinedTextField
import app.openfriday.ui.common.GlossyButton as Button
import app.openfriday.ui.common.PillTextButton as TextButton
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class LocalModelsViewModel @Inject constructor(
    val local: LocalModels,
    private val brain: CloudBrain,
    private val choice: ModelChoice,
    voice: Voice,
) : ViewModel() {
    val prefs = voice.prefs.stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, VoicePrefs())
    val installed = MutableStateFlow(local.installed())
    val error = MutableStateFlow<String?>(null)
    val homeUrl = MutableStateFlow(brain.localUrl())
    val homeModels = MutableStateFlow<List<String>?>(null)
    val hasToken = MutableStateFlow(local.hasToken())

    init {
        viewModelScope.launch {
            while (isActive) {
                local.poll()?.let { error.value = it }
                installed.value = local.installed()
                delay(if (local.progress.value.isEmpty()) 5000 else 1000)
            }
        }
        testHome()
    }

    fun download(s: LocalModels.Spec) = viewModelScope.launch { error.value = null; runCatching { local.download(s) }.onFailure { error.value = it.message ?: "Download didn't start." } }
    fun cancel(id: String) = local.cancel(id)
    fun delete(id: String) { local.delete(id); installed.value = local.installed() }
    fun use(id: String) = viewModelScope.launch { choice.choose(CloudBrain.ModelOption(null, ModelChoice.OFFLINE_PREFIX + id, local.label(id))) }
    fun setToken(t: String?) { local.setToken(t); hasToken.value = local.hasToken() }
    fun addFile(uri: Uri, name: String) = viewModelScope.launch {
        runCatching { local.addFile(uri, name) }.onFailure { error.value = "Couldn't copy that file: ${it.message}" }
        installed.value = local.installed()
    }
    fun setHome(url: String, key: String) { brain.setLocal(url, key); homeUrl.value = brain.localUrl(); testHome() }
    fun testHome() = viewModelScope.launch {
        homeModels.value = null
        if (brain.localUrl() == null) return@launch
        homeModels.value = runCatching { brain.models(CloudBrain.Provider.LOCAL, refresh = true).mapNotNull { it.id } }.getOrDefault(emptyList())
    }
}

/** Settings → Connections: offline models on the phone and a model server on the home network. */
@Composable
fun LocalModelSections(onUse: (CloudBrain.Provider) -> Unit, vm: LocalModelsViewModel = hiltViewModel()) {
    val installed by vm.installed.collectAsState()
    val progress by vm.local.progress.collectAsState()
    val error by vm.error.collectAsState()
    val homeUrl by vm.homeUrl.collectAsState()
    val homeModels by vm.homeModels.collectAsState()
    val hasToken by vm.hasToken.collectAsState()
    val prefs by vm.prefs.collectAsState()
    val context = LocalContext.current
    var showAll by remember { mutableStateOf(false) }
    var editHome by remember { mutableStateOf(false) }
    var editToken by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "model"
        vm.addFile(uri, name)
    }
    fun gb(b: Long) = "%.1f GB".format(b / 1e9)

    Column {
        Text("Offline models", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp))
        Text(
            "Run on this phone with no internet, so they can use your own data privately. Downloaded from Hugging Face over your connection. Pick one from the model chip in the Friday sheet.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp),
        )
        error?.let { e ->
            Text(e, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Regex("""huggingface\.co/[\w.-]+/[\w.-]+""").find(e)?.value?.let { page ->
                TextButton(onClick = {
                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://$page"))) }
                }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Open the model page") }
            }
        }
        // Three good picks and anything already here; the rest are for people who like trying models.
        val all = showAll
        vm.local.catalog.filter { s -> all || s.id in LocalModels.RECOMMENDED || s.id in installed || s.id in progress }.forEach { s ->
            val have = s.id in installed
            val p = progress[s.id]
            val inUse = have && prefs.brain == OnDevice.OFFLINE && prefs.brainModel == s.id
            ListItem(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                headlineContent = { Text(if (inUse) "${s.label}  ✓ In use" else if (have) "${s.label}  · ${if (s.kind == LocalModels.Kind.CHAT) "Downloaded" else "On"}" else s.label) },
                supportingContent = {
                    Column {
                        Text("${gb(s.bytes)} · ${s.note}" + if (s.gated && !hasToken) " · needs a Hugging Face token" else "")
                        if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                    }
                },
                trailingContent = {
                    when {
                        p != null -> TextButton(onClick = { vm.cancel(s.id) }) { Text("Cancel") }
                        have -> Row {
                            if (!inUse && s.kind == LocalModels.Kind.CHAT) TextButton(onClick = { vm.use(s.id) }) { Text("Use") }
                            TextButton(onClick = { vm.delete(s.id) }) { Text("Delete") }
                        }
                        else -> TextButton(onClick = { if (s.gated && !hasToken) editToken = true else vm.download(s) }) { Text("Download") }
                    }
                },
            )
        }
        installed.filter { id -> vm.local.catalog.none { it.id == id } }.forEach { id ->
            ListItem(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), headlineContent = { Text(id) }, supportingContent = { Text("Your own file") }, trailingContent = {
                Row { TextButton(onClick = { vm.use(id) }) { Text("Use") }; TextButton(onClick = { vm.delete(id) }) { Text("Delete") } }
            })
        }
        TextButton(onClick = { showAll = !showAll }, modifier = Modifier.padding(horizontal = 8.dp)) { Text(if (showAll) "Show fewer models" else "Advanced: more models") }
        if (showAll || hasToken) Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text("Add a .litertlm file") }
            TextButton(onClick = { editToken = true }) { Text(if (hasToken) "Hugging Face token ✓" else "Hugging Face token") }
        }

        Text("Home network model", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp))
        ListItem(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).clickable { editHome = true },
            headlineContent = { Text((homeUrl ?: "No server yet") + if (prefs.brain == CloudBrain.Provider.LOCAL.id) "  ✓ In use" else "") },
            supportingContent = {
                Column {
                    Text(when {
                        homeUrl == null -> "Ollama, LM Studio, llama.cpp or any OpenAI-compatible server on your Wi-Fi. Only your question and the chat go to it, like a cloud model."
                        homeModels == null -> "Checking…"
                        homeModels!!.isEmpty() -> "Can't reach it, or it lists no models. Check the address and that the server listens on your network (Ollama: OLLAMA_HOST=0.0.0.0)."
                        else -> "${homeModels!!.size} models: " + homeModels!!.take(4).joinToString()
                    })
                    Row(Modifier.padding(top = 8.dp)) {
                        when {
                            homeUrl == null -> Button(onClick = { editHome = true }) { Text("+ Add server") }
                            !homeModels.isNullOrEmpty() && prefs.brain != CloudBrain.Provider.LOCAL.id -> {
                                Button(onClick = { onUse(CloudBrain.Provider.LOCAL) }) { Text("Use") }
                                TextButton(onClick = { editHome = true }) { Text("Edit") }
                            }
                            else -> TextButton(onClick = { editHome = true }) { Text("Edit") }
                        }
                    }
                }
            },
        )
    }

    if (editHome) {
        var url by remember { mutableStateOf(homeUrl.orEmpty()) }
        var key by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editHome = false },
            title = { Text("Home network model") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(url, { url = it.trim() }, label = { Text("Address") }, singleLine = true, placeholder = { Text("192.168.0.20:11434") })
                    OutlinedTextField(key, { key = it.trim() }, label = { Text("API key (if the server needs one)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    Text("Ollama uses port 11434, LM Studio 1234. Stored encrypted on this phone.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(onClick = { vm.setHome(url, key); editHome = false }) { Text("Save") } },
            dismissButton = { Row { if (homeUrl != null) TextButton(onClick = { vm.setHome("", ""); editHome = false }) { Text("Remove") }; TextButton(onClick = { editHome = false }) { Text("Cancel") } } },
        )
    }
    if (editToken) {
        var t by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editToken = false },
            title = { Text("Hugging Face token") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Gemma models need Google's licence accepted on Hugging Face (free). Sign in at huggingface.co, open the model page, accept, then create a read token under Settings → Access Tokens.")
                    TextButton(onClick = { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/settings/tokens"))) } }) { Text("Open the token page") }
                    OutlinedTextField(t, { t = it.trim() }, label = { Text("Token (hf_…)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    Text("Stored encrypted on this phone, sent only to huggingface.co.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(enabled = t.startsWith("hf_"), onClick = { vm.setToken(t); editToken = false }) { Text("Save") } },
            dismissButton = { Row { if (hasToken) TextButton(onClick = { vm.setToken(null); editToken = false }) { Text("Remove") }; TextButton(onClick = { editToken = false }) { Text("Cancel") } } },
        )
    }
}
