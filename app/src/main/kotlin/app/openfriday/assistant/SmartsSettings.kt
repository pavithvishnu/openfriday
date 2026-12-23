package app.openfriday.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.ui.common.GlossyRadio as RadioButton
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.settings.SwitchRow
import app.openfriday.ui.common.GlossySwitch as Switch
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SmartsSettingsViewModel @Inject constructor(
    private val voice: Voice,
    private val memory: FridayMemory,
    private val nudgePrefs: NudgePrefs,
    private val language: Language,
    private val agent: PhoneAgent,
    private val chats: ChatHistory,
    models: ModelChoice,
) : ViewModel() {
    fun agentOn() = agent.serviceOn()
    fun agentBlocked() = agent.restricted()
    fun agentOneTap() = agent.canSwitchItself()
    fun setAgent(on: Boolean) { if (on) agent.enable() else agent.disable() }
    val agentDriver = MutableStateFlow<String?>("…")
    fun refreshDriver() = viewModelScope.launch { agentDriver.value = runCatching { agent.driverLabel() }.getOrNull() }
    val prefs = voice.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, VoicePrefs())
    val model = models.label.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val facts = MutableStateFlow(memory.all())
    val nudges = MutableStateFlow(nudgePrefs.get())
    val langStatus = MutableStateFlow<String?>(null)

    val chatsOn = MutableStateFlow(chats.enabled)
    val chatCount = MutableStateFlow(chats.count())
    fun setChats(on: Boolean) { chats.enabled = on; chatsOn.value = on; chatCount.value = chats.count() }
    fun clearChats() { chats.clear(); chatCount.value = 0 }
    fun deleteFact(id: Long) { memory.delete(id); facts.value = memory.all() }
    fun setNudge(key: String, on: Boolean) { nudgePrefs.set(key, on); nudges.value = nudgePrefs.get() }
    fun setLanguage(code: String) = viewModelScope.launch {
        voice.update { it[VoicePrefs.LANGUAGE] = code }
        if (code != "en") {
            langStatus.value = "Getting ${language.label(code)} ready…"
            langStatus.value = if (language.prepare(code)) null else "${language.label(code)} isn't ready yet. " +
                if (code == "ml") "Malayalam uses the on-device model, which is still setting up." else "Check the internet and try again."
        } else langStatus.value = null
    }
    fun label(code: String) = language.label(code)
}

/** Settings → Assistant: model, language, memory, nudges and driving mode. */
@Composable
fun SmartsSettings(onOpenConnections: () -> Unit, part: String, vm: SmartsSettingsViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsState()
    val model by vm.model.collectAsState()
    val facts by vm.facts.collectAsState()
    val nudges by vm.nudges.collectAsState()
    val langStatus by vm.langStatus.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var lang by remember { mutableStateOf(false) }
    var showFacts by remember { mutableStateOf(false) }

    if (part == "ai") ListItem(
        modifier = Modifier.clickable { picking = true },
        headlineContent = { Text("Answer with") },
        supportingContent = { Text(model) },
    )
    if (part == "memory") ListItem(
        modifier = Modifier.clickable { showFacts = true },
        headlineContent = { Text("What ${prefs.name} remembers") },
        supportingContent = { Text(if (facts.isEmpty()) "Nothing yet. Say “remember my car is on level 2”." else "${facts.size} ${if (facts.size == 1) "thing" else "things"}, encrypted on this phone") },
    )
    if (part == "memory") {
        val chatsOn by vm.chatsOn.collectAsState()
        val chatCount by vm.chatCount.collectAsState()
        var confirmClear by remember { mutableStateOf(false) }
        ListItem(
            modifier = Modifier.clickable { vm.setChats(!chatsOn) },
            headlineContent = { Text("Remember our chats") },
            supportingContent = {
                Text(if (chatsOn) "So you can ask “what about the second option we discussed last week?”. ${chatCount} messages, encrypted on this phone for 90 days. Turning it off deletes them."
                else "Off. Each chat starts fresh.")
            },
            trailingContent = { Switch(chatsOn, { vm.setChats(it) }) },
        )
        if (chatsOn && chatCount > 0) ListItem(
            modifier = Modifier.clickable { confirmClear = true },
            headlineContent = { Text("Clear chat history") },
            supportingContent = { Text("Deletes every saved chat. Things you asked ${prefs.name} to remember stay.") },
        )
        if (confirmClear) androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear chat history?") },
            text = { Text("All $chatCount saved messages will be deleted from this phone.") },
            confirmButton = { TextButton({ vm.clearChats(); confirmClear = false }) { Text("Clear") } },
            dismissButton = { TextButton({ confirmClear = false }) { Text("Cancel") } },
        )
    }
    if (part == "control") {
        var agentOn by remember { mutableStateOf(vm.agentOn()) }
        var blocked by remember { mutableStateOf(false) }
        var oneTap by remember { mutableStateOf(false) }
        val driver by vm.agentDriver.collectAsState()
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
            agentOn = vm.agentOn(); blocked = vm.agentBlocked(); oneTap = vm.agentOneTap(); vm.refreshDriver(); onPauseOrDispose { }
        }
        fun flip(on: Boolean) {
            vm.setAgent(on)
            // With one-tap access the service connects within a moment; read the real state again.
            scope.launch { repeat(6) { kotlinx.coroutines.delay(500); agentOn = vm.agentOn() } }
        }
        ListItem(
            modifier = Modifier.clickable { flip(!agentOn) },
            headlineContent = { Text("Phone control") },
            supportingContent = {
                Text(when {
                    agentOn && driver == null -> "On, but it needs a model that can use apps: add a free Gemini, NVIDIA or OpenRouter key in Connections."
                    agentOn -> "On · drives with ${driver ?: "…"}. Tap the hand in voice mode, or say “phone control on”. Asks before paying or sending."
                    blocked && !oneTap -> "Blocked by Android. Tap, then ⋮ at the top right → Allow restricted settings, and tap here again."
                    oneTap -> "Off. Tap to switch it on."
                    else -> "Off. Tap, then turn on the switch on Openfriday's page."
                })
            },
            trailingContent = { Switch(agentOn, { flip(it) }) },
        )
        val ctx = androidx.compose.ui.platform.LocalContext.current
        ListItem(
            modifier = Modifier.clickable {
                ctx.startActivity(android.content.Intent(ctx, app.openfriday.ui.MainActivity::class.java)
                    .putExtra(app.openfriday.ui.MainActivity.EXTRA_ROUTE, "agent_log").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            headlineContent = { Text("What ${prefs.name} did") },
            supportingContent = { Text("Every tap and everything typed, for each task. Stop a task with the Stop button or volume-down twice.") },
        )
    }
    if (part == "nudges") {
        SwitchRow("Morning heads-ups", "When something stands out", nudges.enabled) { vm.setNudge("on", it) }
        if (nudges.enabled) {
            SwitchRow("Spending spikes", "A category well above your usual week", nudges.spending) { vm.setNudge("spending", it) }
            SwitchRow("Short sleep", "Three short nights in a row", nudges.sleep) { vm.setNudge("sleep", it) }
        }
        SwitchRow("Devices offline", "When a home device can't be reached for 20 minutes", nudges.home) { vm.setNudge("home", it) }
        SwitchRow("Goals falling behind", "Once a month, with what it takes to catch up", nudges.goals) { vm.setNudge("goals", it) }
        SwitchRow("Weekly life review", "Sunday evening summary", nudges.review) { vm.setNudge("review", it) }
    }

    if (picking) ModelPickerSheet(onDismiss = { picking = false }, onKeys = onOpenConnections)
    if (showFacts) AlertDialog(
        onDismissRequest = { showFacts = false },
        title = { Text("What ${prefs.name} remembers") },
        text = {
            if (facts.isEmpty()) Text("Nothing yet.")
            else LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(facts, key = { it.id }) { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(f.text, Modifier.weight(1f))
                        IconButton(onClick = { vm.deleteFact(f.id) }) { Icon(Icons.Outlined.Delete, "Forget") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showFacts = false }) { Text("Done") } },
    )
}
