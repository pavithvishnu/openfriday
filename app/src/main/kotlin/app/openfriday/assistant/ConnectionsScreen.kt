package app.openfriday.assistant

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import app.openfriday.ui.common.GlassListItem as ListItem
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassField as OutlinedTextField
import app.openfriday.ui.common.GlossyRadio as RadioButton
import androidx.compose.material3.Scaffold
import app.openfriday.ui.common.GlossySwitch as Switch
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ConnectionsViewModel @Inject constructor(
    private val mcp: McpRepository,
    private val brain: CloudBrain,
    private val voice: Voice,
) : ViewModel() {
    val servers = mcp.servers.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val prefs = voice.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, VoicePrefs())
    val busy = MutableStateFlow<String?>(null)
    val keys = MutableStateFlow(CloudBrain.Provider.entries.associateWith { brain.hasKey(it) })
    val tools = MutableStateFlow<Pair<String, List<Mcp.Tool>>?>(null)

    fun setProvider(p: CloudBrain.Provider?) = viewModelScope.launch {
        voice.update { if (p == null) it.remove(VoicePrefs.BRAIN) else it[VoicePrefs.BRAIN] = p.id; it.remove(VoicePrefs.BRAIN_MODEL) }
    }
    fun setKey(p: CloudBrain.Provider, key: String?) { brain.setKey(p, key); keys.value = CloudBrain.Provider.entries.associateWith { brain.hasKey(it) } }
    fun setModel(m: String) = viewModelScope.launch { voice.update { if (m.isBlank()) it.remove(VoicePrefs.BRAIN_MODEL) else it[VoicePrefs.BRAIN_MODEL] = m.trim() } }

    val signInStatus = mcp.signInStatus
    /** A sign-in page to open in the browser. */
    val openBrowser = MutableStateFlow<String?>(null)

    fun add(name: String, url: String, token: String, header: String) = viewModelScope.launch {
        busy.value = "Connecting to $name…"
        if (token.isBlank()) {
            // No key given: if the server wants a sign-in, do it in the browser.
            val r = runCatching { mcp.beginSignIn(name, url) }
            r.getOrNull()?.let { openBrowser.value = it; busy.value = null; return@launch }
            r.exceptionOrNull()?.let { mcp.signInStatus.value = it.message; busy.value = null; return@launch }
        }
        runCatching { mcp.add(name, url, token, header) }
        busy.value = null
    }
    fun signInAgain(s: McpRepository.Server) = viewModelScope.launch {
        busy.value = "Opening sign-in for ${s.name}…"
        runCatching { mcp.beginSignIn(s.name, s.url, s.id) }
            .onSuccess { u -> if (u != null) openBrowser.value = u else mcp.test(s.id) }
            .onFailure { mcp.signInStatus.value = it.message }
        busy.value = null
    }
    fun browserOpened() { openBrowser.value = null }
    fun refresh(id: String) = viewModelScope.launch { busy.value = "Connecting…"; runCatching { mcp.test(id) }; busy.value = null }
    fun remove(id: String) = viewModelScope.launch { mcp.remove(id) }
    fun setEnabled(id: String, on: Boolean) = viewModelScope.launch { mcp.setEnabled(id, on) }
    fun showTools(s: McpRepository.Server) = viewModelScope.launch { tools.value = s.name to mcp.toolsOf(s.id) }
    fun hideTools() { tools.value = null }
}

/** Settings → Connections: the cloud AI that uses tools, and the MCP servers that provide them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionsScreen(nav: NavController, vm: ConnectionsViewModel = hiltViewModel()) {
    val servers by vm.servers.collectAsState()
    val prefs by vm.prefs.collectAsState()
    val busy by vm.busy.collectAsState()
    val keys by vm.keys.collectAsState()
    val toolList by vm.tools.collectAsState()
    val signIn by vm.signInStatus.collectAsState()
    val browserUrl by vm.openBrowser.collectAsState()
    val context = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(browserUrl) {
        browserUrl?.let { u ->
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            vm.browserOpened()
        }
    }
    var showServers by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var keyFor by remember { mutableStateOf<CloudBrain.Provider?>(null) }
    var editModel by remember { mutableStateOf(false) }
    var pickModel by remember { mutableStateOf(false) }
    if (pickModel) ModelPickerSheet(onDismiss = { pickModel = false })
    val provider = CloudBrain.Provider.of(prefs.brain)
    fun open(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Connections") }, navigationIcon = {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            })
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 120.dp)) {
            item { Header("Cloud AI") }
            item {
                Text(
                    "${prefs.name} answers built-in commands on the phone. For anything else, and to use tools from MCP servers, " +
                        "it can ask a cloud AI with your own key. Only your question and the recent conversation are sent, " +
                        "never your money, health or home data.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            item {
                ListItem(
                    modifier = Modifier.clickable { vm.setProvider(null) },
                    headlineContent = { Text("Off (on-device only)") },
                    supportingContent = { Text("Gemini Nano on the phone. MCP servers aren't used.") },
                    leadingContent = { RadioButton(provider == null, { vm.setProvider(null) }) },
                )
            }
            items(CloudBrain.Provider.cloud) { p ->
                ListItem(
                    modifier = Modifier.clickable { vm.setProvider(p); if (keys[p] != true) keyFor = p },
                    headlineContent = { Text(p.label) },
                    supportingContent = {
                        Text(
                            (if (keys[p] == true) "Key saved. " else "No key yet. ") + when (p) {
                                CloudBrain.Provider.GEMINI -> "Free with daily limits. Requests go to Google."
                                CloudBrain.Provider.CLAUDE -> "Most reliable with tools. Paid per use on your Anthropic account."
                                CloudBrain.Provider.NVIDIA -> "Free with rate limits. Nemotron and other open models, hosted by NVIDIA."
                                CloudBrain.Provider.OPENROUTER -> "Free models only (names ending in :free), with daily limits."
                                CloudBrain.Provider.LOCAL -> ""
                            },
                        )
                    },
                    leadingContent = { RadioButton(provider == p, { vm.setProvider(p); if (keys[p] != true) keyFor = p }) },
                    trailingContent = { TextButton(onClick = { keyFor = p }) { Text(if (keys[p] == true) "Change key" else "Add key") } },
                )
            }
            if (provider != null) item {
                ListItem(
                    modifier = Modifier.clickable { pickModel = true },
                    trailingContent = { TextButton(onClick = { editModel = true }) { Text("Type a name") } },
                    headlineContent = { Text("Model") },
                    supportingContent = {
                        Text(prefs.brainModel ?: (CloudBrain.defaultModel(provider)?.let { "$it (default)" } ?: "First model the server lists"))
                    },
                )
            }

            item { LocalModelSections(onUse = { vm.setProvider(it) }) }

            // Most people never need these, so they stay folded away until there's a server or someone asks.
            if (servers.isEmpty() && !showServers) item {
                TextButton(onClick = { showServers = true }, modifier = Modifier.padding(start = 8.dp, top = 12.dp)) { Text("Advanced: connect other services (MCP)") }
            } else {
                item { Header("MCP servers") }
                item {
                    Text(
                        "Connect remote MCP servers (Streamable HTTP, usually an address ending in /mcp) to give ${prefs.name} new abilities. " +
                            "If the server needs a key, paste it when adding. Leave the key empty to sign in through the browser instead." +
                            if (provider == null) "\nTurn on a cloud AI above so ${prefs.name} can use them." else "",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                item {
                    Button(onClick = { adding = true }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Icon(Icons.Filled.Add, null); Text("Add MCP server", Modifier.padding(start = 6.dp))
                    }
                }
            }
            busy?.let { b -> item { Text(b, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.primary) } }
            signIn?.let { m -> item { Text(m, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.primary) } }
            items(servers, key = { it.id }) { s ->
                ListItem(
                    modifier = Modifier.clickable { vm.showTools(s) },
                    headlineContent = { Text(s.name) },
                    supportingContent = {
                        Column {
                            Text(s.url + if (s.oauth) " · signed in with browser" else "", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            if (s.oauth && s.lastError != null) TextButton(onClick = { vm.signInAgain(s) }) { Text("Sign in again") }
                            Text(
                                s.lastError ?: s.toolCount?.let { "$it tools. Tap to see them." } ?: "Not checked yet",
                                color = if (s.lastError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { vm.refresh(s.id) }) { Icon(Icons.Outlined.Refresh, "Reconnect") }
                            IconButton(onClick = { vm.remove(s.id) }) { Icon(Icons.Outlined.Delete, "Remove") }
                            Switch(s.enabled, { vm.setEnabled(s.id, it) })
                        }
                    },
                )
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.padding(48.dp)) }
        }
    }

    if (adding) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("https://") }
        var token by remember { mutableStateOf("") }
        var header by remember { mutableStateOf("Authorization") }
        var advanced by remember { mutableStateOf(false) }
        val ok = name.isNotBlank() && Mcp.safeAddress(url.trim())
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Add MCP server") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(30) }, label = { Text("Name") }, singleLine = true, placeholder = { Text("e.g. Notion") })
                    OutlinedTextField(url, { url = it.trim() }, label = { Text("Server URL") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    OutlinedTextField(token, { token = it }, label = { Text("Key or token (optional)") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                    if (advanced) OutlinedTextField(header, { header = it }, label = { Text("Header for the key") }, singleLine = true,
                        supportingText = { Text("\"Authorization\" sends Bearer <key>. Some servers want e.g. \"X-API-Key\".") })
                    else TextButton(onClick = { advanced = true }) { Text("Advanced") }
                    Text("The key is stored encrypted on this phone.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(enabled = ok, onClick = { vm.add(name, url, token, header); adding = false }) { Text("Connect") } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } },
        )
    }

    keyFor?.let { p ->
        var key by remember(p) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { keyFor = null },
            title = { Text("${p.label} API key") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(when (p) {
                        CloudBrain.Provider.GEMINI -> "Create a free key in Google AI Studio, then paste it here."
                        CloudBrain.Provider.CLAUDE -> "Create a key in the Claude Console (billing needed), then paste it here."
                        CloudBrain.Provider.NVIDIA -> "Sign in at build.nvidia.com, open a Nemotron model and tap Get API Key (it starts with nvapi-). Free, no card."
                        CloudBrain.Provider.OPENROUTER -> "Sign in at openrouter.ai, open Keys and create one (it starts with sk-or-). Only free models are used."
                        CloudBrain.Provider.LOCAL -> ""
                    })
                    TextButton(onClick = {
                        open(when (p) {
                            CloudBrain.Provider.GEMINI -> "https://aistudio.google.com/apikey"
                            CloudBrain.Provider.CLAUDE -> "https://console.anthropic.com/settings/keys"
                            CloudBrain.Provider.NVIDIA -> "https://build.nvidia.com"
                            CloudBrain.Provider.OPENROUTER -> "https://openrouter.ai/keys"
                            CloudBrain.Provider.LOCAL -> "https://ollama.com"
                        })
                    }) { Text("Open the key page") }
                    OutlinedTextField(key, { key = it.trim() }, label = { Text("API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    Text("Stored encrypted on this phone only.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { Button(enabled = key.length >= 10, onClick = { vm.setKey(p, key); vm.setProvider(p); keyFor = null }) { Text("Save") } },
            dismissButton = {
                Row {
                    if (keys[p] == true) TextButton(onClick = { vm.setKey(p, null); if (provider == p) vm.setProvider(null); keyFor = null }) { Text("Remove") }
                    TextButton(onClick = { keyFor = null }) { Text("Cancel") }
                }
            },
        )
    }

    if (editModel) {
        var m by remember { mutableStateOf(prefs.brainModel.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editModel = false },
            title = { Text("Model") },
            text = {
                OutlinedTextField(m, { m = it.trim() }, singleLine = true, label = { Text("Model name") },
                    placeholder = { Text(provider?.let { CloudBrain.defaultModel(it) } ?: "") },
                    supportingText = { Text("Leave empty for the default.") })
            },
            confirmButton = { TextButton(onClick = { vm.setModel(m); editModel = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editModel = false }) { Text("Cancel") } },
        )
    }

    toolList?.let { (name, list) ->
        AlertDialog(
            onDismissRequest = vm::hideTools,
            title = { Text("$name tools") },
            text = {
                LazyColumn {
                    if (list.isEmpty()) item { Text("No tools found. Tap reconnect to try again.") }
                    items(list) { t ->
                        Column(Modifier.padding(vertical = 6.dp)) {
                            Text(t.name, style = MaterialTheme.typography.titleSmall)
                            if (t.description.isNotBlank()) Text(t.description.take(200), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = vm::hideTools) { Text("Close") } },
        )
    }
}

@Composable
private fun Header(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary)
}
