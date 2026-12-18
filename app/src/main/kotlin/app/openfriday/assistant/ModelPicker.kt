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
class ModelChoice @Inject constructor(private val voice: Voice, private val brain: CloudBrain) {
    val onDevice = CloudBrain.ModelOption(null, null, "Gemini Nano (on this phone)")

    val label: Flow<String> = voice.prefs.map { p -> labelOf(p) }

    fun labelOf(p: VoicePrefs): String {
        val prov = CloudBrain.Provider.of(p.brain) ?: return "On-device"
        val id = p.brainModel ?: if (prov == CloudBrain.Provider.CLAUDE) CloudBrain.DEFAULT_CLAUDE else CloudBrain.DEFAULT_GEMINI
        return pretty(id)
    }

    /** "claude-sonnet-5-5" → "Claude Sonnet 5.5", "gemini-3.8-flash" → "Gemini 3.8 Flash". */
    fun pretty(id: String): String = id.split('-').joinToString(" ") { w -> w.replaceFirstChar(Char::uppercase) }
        .replace(Regex("""(\d) (\d)\b"""), "$1.$2")

    /** On-device first, then every model each saved key can use. */
    suspend fun options(refresh: Boolean = false): List<CloudBrain.ModelOption> =
        listOf(onDevice) + CloudBrain.Provider.entries.filter { brain.hasKey(it) }.flatMap { brain.models(it, refresh) }

    suspend fun choose(o: CloudBrain.ModelOption) = voice.update {
        if (o.provider == null) it.remove(VoicePrefs.BRAIN) else it[VoicePrefs.BRAIN] = o.provider.id
        if (o.id == null) it.remove(VoicePrefs.BRAIN_MODEL) else it[VoicePrefs.BRAIN_MODEL] = o.id
    }

    /** Picks the best match for a spoken name ("claude sonnet", "gemini flash", "on device"). */
    suspend fun chooseByName(name: String): CloudBrain.ModelOption? {
        val n = name.lowercase()
        if (Regex("on-?device|offline|nano|local|phone").containsMatchIn(n)) return onDevice.also { choose(it) }
        val words = n.split(Regex("[^a-z0-9.]+")).filter { it.isNotBlank() && it != "model" }
        val all = options().filter { it.provider != null }
        val best = all.map { o -> o to words.count { w -> "${o.id} ${o.label}".lowercase().contains(w) } }
            .filter { it.second > 0 }
            // Ties go to the newest (lists are newest first) and to the default family.
            .maxWithOrNull(compareBy<Pair<CloudBrain.ModelOption, Int>> { it.second }.thenBy { -all.indexOf(it.first) })?.first
            ?: return null
        choose(best)
        return best
    }

    suspend fun current(): String = labelOf(voice.prefs.first())
}

@HiltViewModel
class ModelPickerViewModel @Inject constructor(private val choice: ModelChoice, voice: Voice) : ViewModel() {
    val prefs = voice.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, VoicePrefs())
    val options = MutableStateFlow<List<CloudBrain.ModelOption>?>(null)
    init { load(false) }
    fun load(refresh: Boolean) = viewModelScope.launch { options.value = null; options.value = runCatching { choice.options(refresh) }.getOrDefault(listOf(choice.onDevice)) }
    fun choose(o: CloudBrain.ModelOption) = viewModelScope.launch { choice.choose(o) }
    fun pretty(id: String) = choice.pretty(id)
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
                list.groupBy { it.provider?.label?.substringBefore(" (") ?: "On this phone" }.forEach { (group, inGroup) ->
                item { Text(group, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                items(inGroup) { o ->
                    val chosen = if (o.provider == null) prefs.brain == null
                    else prefs.brain == o.provider.id && (prefs.brainModel ?: if (o.provider == CloudBrain.Provider.CLAUDE) CloudBrain.DEFAULT_CLAUDE else CloudBrain.DEFAULT_GEMINI) == o.id
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.choose(o); onDismiss() }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(chosen, { vm.choose(o); onDismiss() })
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(o.label)
                            o.id?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                }
                if (list.size == 1) item {
                    Text("Add a Gemini (free) or Claude key to pick a cloud model.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                    onKeys?.let { TextButton(onClick = { onDismiss(); it() }) { Text("Add a key") } }
                }
            }
        }
    }
}
