package app.openfriday.assistant

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.ui.common.GlossyRadio as RadioButton
import app.openfriday.ui.common.PillTextButton as TextButton
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Which model answers open questions: on-device Gemini Nano, or a Gemini or Claude model with the person's own key. */
@Singleton
class ModelChoice @Inject constructor(private val voice: Voice, private val brain: CloudBrain, private val local: LocalModels) {
    val onDevice = CloudBrain.ModelOption(null, null, "Gemini Nano (on this phone)")
    /** Friday picks per request: easy ones on the phone, hard ones on whichever free cloud model is available. */
    val auto = CloudBrain.ModelOption(null, AUTO_ID, "Auto (picks for each task)")

    val label: Flow<String> = voice.prefs.map { p -> labelOf(p) }

    fun labelOf(p: VoicePrefs): String {
        if (p.brain == OnDevice.AUTO) return "Auto"
        if (p.brain == OnDevice.OFFLINE) return p.brainModel?.let { local.label(it) } ?: "On-device"
        val prov = CloudBrain.Provider.of(p.brain) ?: return "On-device"
        if (prov == CloudBrain.Provider.LOCAL) return p.brainModel ?: "Home model"
        val id = p.brainModel ?: CloudBrain.defaultModel(prov) ?: return prov.label
        return pretty(id.substringAfterLast('/').removeSuffix(":free"))
    }

    /** "claude-sonnet-5-5" → "Claude Sonnet 5.5", "gemini-3.8-flash" → "Gemini 3.8 Flash". */
    fun pretty(id: String): String = id.split('-').joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) }
        .replace(Regex("""(\d) (\d)\b"""), "$1.$2")

    /** On-device first, then every model each saved key can use. */
    suspend fun options(refresh: Boolean = false): List<CloudBrain.ModelOption> =
        listOf(auto, onDevice) + local.installedChat().map { CloudBrain.ModelOption(null, "$OFFLINE_PREFIX$it", local.label(it)) } +
            CloudBrain.Provider.entries.filter { brain.hasKey(it) }.flatMap { runCatching { brain.models(it, refresh) }.getOrDefault(emptyList()) }

    suspend fun choose(o: CloudBrain.ModelOption) = voice.update {
        if (o.id == AUTO_ID) { it[VoicePrefs.BRAIN] = OnDevice.AUTO; it.remove(VoicePrefs.BRAIN_MODEL); return@update }
        val offline = o.id?.startsWith(OFFLINE_PREFIX) == true
        when {
            offline -> it[VoicePrefs.BRAIN] = OnDevice.OFFLINE
            o.provider == null -> it.remove(VoicePrefs.BRAIN)
            else -> it[VoicePrefs.BRAIN] = o.provider.id
        }
        val id = o.id?.removePrefix(OFFLINE_PREFIX)
        if (id == null) it.remove(VoicePrefs.BRAIN_MODEL) else it[VoicePrefs.BRAIN_MODEL] = id
    }

    /** Whether [o] is the model in use. */
    fun isChosen(o: CloudBrain.ModelOption, p: VoicePrefs): Boolean = when {
        o.id == AUTO_ID -> p.brain == OnDevice.AUTO
        o.id?.startsWith(OFFLINE_PREFIX) == true -> p.brain == OnDevice.OFFLINE && p.brainModel == o.id.removePrefix(OFFLINE_PREFIX)
        o.provider == null -> p.brain == null || (p.brain == OnDevice.OFFLINE && p.brainModel == null)
        else -> p.brain == o.provider.id && (p.brainModel ?: CloudBrain.defaultModel(o.provider)) == o.id
    }

    /** Picks the best match for a spoken name ("claude sonnet", "gemini flash", "on device"). */
    suspend fun chooseByName(name: String): CloudBrain.ModelOption? {
        val n = name.lowercase()
        if (Regex("""^(?:auto|automatic|automatically|smart|best|any)(?: model| mode| choice)?$""").containsMatchIn(n.trim())) { choose(auto); return auto }
        val words = n.split(Regex("[^a-z0-9.]+")).filter { it.isNotBlank() && it !in setOf("model", "the", "my", "offline", "on", "device", "on-device", "local", "home") }
        val all = options().filter { (it.provider != null || it.id != null) && it.id != AUTO_ID }
        if (words.isEmpty() || Regex("^(?:on-?device|nano|gemini nano|phone)( model)?$").containsMatchIn(n.trim())) {
            val pick = when {
                Regex("home|network|server|ollama|lm studio").containsMatchIn(n) -> all.firstOrNull { it.provider == CloudBrain.Provider.LOCAL }
                Regex("offline").containsMatchIn(n) -> all.firstOrNull { it.id?.startsWith(OFFLINE_PREFIX) == true }
                else -> null
            } ?: onDevice
            choose(pick); return pick
        }
        val best = all.map { o -> o to words.count { w -> "${o.id} ${o.label}".lowercase().contains(w) } }
            .filter { it.second > 0 }
            // Ties go to the newest (lists are newest first) and to the default family.
            .maxWithOrNull(compareBy<Pair<CloudBrain.ModelOption, Int>> { it.second }.thenBy { -all.indexOf(it.first) })?.first
            ?: return null
        choose(best)
        return best
    }

    suspend fun current(): String = labelOf(voice.prefs.first())

    companion object { const val OFFLINE_PREFIX = "offline:"; const val AUTO_ID = "auto" }
}

@HiltViewModel
class ModelPickerViewModel @Inject constructor(private val choice: ModelChoice, voice: Voice) : ViewModel() {
    val prefs = voice.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, VoicePrefs())
    val options = MutableStateFlow<List<CloudBrain.ModelOption>?>(null)
    init { load(false) }
    fun load(refresh: Boolean) = viewModelScope.launch { options.value = null; options.value = runCatching { choice.options(refresh) }.getOrDefault(listOf(choice.onDevice)) }
    fun choose(o: CloudBrain.ModelOption) = viewModelScope.launch { choice.choose(o) }
    fun pretty(id: String) = choice.pretty(id)
    fun isChosen(o: CloudBrain.ModelOption, p: VoicePrefs) = choice.isChosen(o, p)
}

/** The quick model switcher, opened from the model chip in the Friday sheet and from Settings → Connections. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(onDismiss: () -> Unit, onKeys: (() -> Unit)? = null, vm: ModelPickerViewModel = hiltViewModel()) {
    val options by vm.options.collectAsState()
    val prefs by vm.prefs.collectAsState()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Answer with", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.load(true) }) { Text("Refresh") }
            }
            Text(
                "Built-in commands always run on the phone. This model answers everything else. Cloud models get only your question " +
                    "and the recent chat, never your money, health or home data.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            val list = options
            if (list == null) Row(Modifier.padding(24.dp)) { CircularProgressIndicator() }
            else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                list.groupBy { it.provider?.label?.substringBefore(" (") ?: "On this phone (private)" }.forEach { (group, inGroup) ->
                item { Text(group, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                items(inGroup) { o ->
                    val chosen = vm.isChosen(o, prefs)
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.choose(o); onDismiss() }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(chosen, { vm.choose(o); onDismiss() })
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(o.label)
                            o.id?.takeUnless { it.startsWith(ModelChoice.OFFLINE_PREFIX) || it == ModelChoice.AUTO_ID || it == o.label }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                }
                item {
                    Text("Download offline models or add your home-network server in Settings → Connections.", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                    onKeys?.let { TextButton(onClick = { onDismiss(); it() }) { Text("Manage models") } }
                }
            }
        }
    }
}
