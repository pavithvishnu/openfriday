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
    private val hub: NotificationHub,
    private val agent: PhoneAgent,
    models: ModelChoice,
) : ViewModel() {
    fun agentOn() = agent.serviceOn()
    fun openAgentSettings() = agent.openSettings()
    val prefs = voice.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, VoicePrefs())
    val model = models.label.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    val facts = MutableStateFlow(memory.all())
    val nudges = MutableStateFlow(nudgePrefs.get())
    val driving = hub.driving
    val langStatus = MutableStateFlow<String?>(null)

    fun deleteFact(id: Long) { memory.delete(id); facts.value = memory.all() }
    fun setNudge(key: String, on: Boolean) { nudgePrefs.set(key, on); nudges.value = nudgePrefs.get() }
    fun setDriving(on: Boolean) { hub.driving.value = on }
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
fun SmartsSettings(onOpenConnections: () -> Unit, vm: SmartsSettingsViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsState()
    val model by vm.model.collectAsState()
    val facts by vm.facts.collectAsState()
    val nudges by vm.nudges.collectAsState()
    val driving by vm.driving.collectAsState()
    val langStatus by vm.langStatus.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var lang by remember { mutableStateOf(false) }
    var showFacts by remember { mutableStateOf(false) }

    ListItem(
        modifier = Modifier.clickable { picking = true },
        headlineContent = { Text("Answer with") },
        supportingContent = { Text("$model. Switch any time from the chip in the ${prefs.name} sheet, or say “switch to Claude Sonnet”.") },
    )
    ListItem(
        modifier = Modifier.clickable { lang = true },
        headlineContent = { Text("Language") },
        supportingContent = { Text(langStatus ?: (vm.label(prefs.language) + if (prefs.language != "en") ". Translated on the phone." else "")) },
    )
    ListItem(
        modifier = Modifier.clickable { showFacts = true },
        headlineContent = { Text("What ${prefs.name} remembers") },
        supportingContent = { Text(if (facts.isEmpty()) "Nothing yet. Say “remember that my car is parked on level 2”." else "${facts.size} ${if (facts.size == 1) "thing" else "things"}, kept encrypted on this phone.") },
    )
    var agentOn by remember { mutableStateOf(vm.agentOn()) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { agentOn = vm.agentOn(); onPauseOrDispose { } }
    ListItem(
        modifier = Modifier.clickable { vm.openAgentSettings() },
        headlineContent = { Text("Phone control") },
        supportingContent = {
            Text(if (agentOn) "On. Say “book an Uber home”. ${prefs.name} asks before paying or sending, and bank, UPI and health screens never go to a cloud AI."
                else "Off. Lets ${prefs.name} tap through apps for you. Tap, then Installed apps → Openfriday.")
        },
        trailingContent = { Switch(agentOn, { vm.openAgentSettings() }) },
    )
    SwitchRow("Proactive nudges", "Morning heads-ups when something stands out", nudges.enabled) { vm.setNudge("on", it) }
    if (nudges.enabled) {
        SwitchRow("Spending spikes", "A category well above your usual week", nudges.spending) { vm.setNudge("spending", it) }
        SwitchRow("Short sleep", "Three short nights in a row, with an earlier bedtime offer", nudges.sleep) { vm.setNudge("sleep", it) }
        SwitchRow("Umbrella", "When rain is likely today", nudges.weather) { vm.setNudge("weather", it) }
        SwitchRow("Weekly life review", "Sunday evening: money, sleep, steps, habits, mood and goals", nudges.review) { vm.setNudge("review", it) }
    }
    SwitchRow("Driving mode", "Reads new messages aloud. Replies are sent only after you say yes. Or say “I'm driving”.", driving) { vm.setDriving(it) }

    if (picking) ModelPickerSheet(onDismiss = { picking = false }, onKeys = onOpenConnections)
    if (lang) AlertDialog(
        onDismissRequest = { lang = false },
        title = { Text("Language") },
        text = {
            Column {
                listOf("en", "hi", "ta", "ml").forEach { c ->
                    Row(Modifier.fillMaxWidth().clickable { vm.setLanguage(c); lang = false }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(prefs.language == c, { vm.setLanguage(c); lang = false })
                        Text(vm.label(c), Modifier.padding(start = 8.dp))
                    }
                }
                Text("Commands are understood after translating to English on the phone. Hindi and Tamil use an offline pack (about 30 MB, downloaded once); Malayalam uses the on-device model.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { lang = false }) { Text("Close") } },
    )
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
