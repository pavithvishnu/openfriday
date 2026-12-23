package app.openfriday.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import app.openfriday.ui.common.GlossyButton as Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import app.openfriday.ui.common.GlassListItem as ListItem
import androidx.compose.material3.MaterialTheme
import app.openfriday.ui.common.GlassButton as OutlinedButton
import app.openfriday.ui.common.GlossyRadio as RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import app.openfriday.ui.common.FridayTopAppBar as TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.home.data.HomeRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AssistantSettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    val nano: GeminiNano,
    val wakeModel: WakeModel,
    val voiceId: VoiceId,
    private val voice: Voice,
    private val home: HomeRepository,
) : ViewModel() {
    val prefs = voice.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, VoicePrefs())
    val homeConnected = MutableStateFlow(home.hasToken())
    val tokenSetAt = home.tokenSetAt.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val wakeRunning = WakeControl.running

    init { viewModelScope.launch { nano.check() } }

    fun download() = viewModelScope.launch { nano.download() }
    fun setSpeak(on: Boolean) = viewModelScope.launch { voice.update { it[VoicePrefs.SPEAK] = on } }
    fun setFollowUp(on: Boolean) = viewModelScope.launch { voice.update { it[VoicePrefs.FOLLOW_UP] = on } }
    fun setCity(city: String) = viewModelScope.launch { voice.update { if (city.isBlank()) it.remove(VoicePrefs.HOME_CITY) else it[VoicePrefs.HOME_CITY] = city.trim() } }

    /** Sets the assistant's name, which is also the wake word. Restarts listening so the new word is used. */
    fun setName(name: String) = viewModelScope.launch {
        val n = name.trim().replace(Regex("\\s+"), " ")
        voice.update { if (n.isBlank() || n.equals("friday", true)) it.remove(VoicePrefs.NAME) else it[VoicePrefs.NAME] = n }
        if (WakeControl.running.value) { WakeWordService.stop(context); kotlinx.coroutines.delay(600); WakeWordService.start(context) }
    }

    /** Words the offline wake-word model can't hear. Empty when all are known or it can't tell. */
    fun unknownWords(name: String): List<String> = wakeModel.unknownWords(name)

    fun hasLocation(): Boolean = androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    fun disconnectHome() = viewModelScope.launch { home.setToken(null); homeConnected.value = false }

    /** Call after the microphone permission is granted. Downloads the spotting model the first time. */
    fun enableWake(activity: Context) = viewModelScope.launch {
        if (!wakeModel.download()) return@launch
        voice.update { it[VoicePrefs.WAKE] = true }
        WakeWordService.start(activity)
    }

    fun disableWake() = viewModelScope.launch {
        voice.update { it[VoicePrefs.WAKE] = false }
        WakeWordService.stop(context)
    }

    fun batteryOptimised(): Boolean = !context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
}

/** Settings → Assistant, in groups: the assistant itself, how to start it, AI, abilities and heads-ups. */
@Composable
fun AssistantSettingsSection(onOpenHome: () -> Unit, onOpenVoice: () -> Unit, onOpenConnections: () -> Unit = {}, vm: AssistantSettingsViewModel = hiltViewModel()) {
    val nanoState by vm.nano.state.collectAsState()
    val progress by vm.nano.progress.collectAsState()
    val prefs by vm.prefs.collectAsState()
    val connected by vm.homeConnected.collectAsState()
    val setAt by vm.tokenSetAt.collectAsState()
    val wakeModel by vm.wakeModel.state.collectAsState()
    val wakeRunning by vm.wakeRunning.collectAsState()
    val context = LocalContext.current
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.RECORD_AUDIO] == true) vm.enableWake(context)
    }
    var locationOk by remember { mutableStateOf(vm.hasLocation()) }
    val locPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { locationOk = it }
    var editName by remember { mutableStateOf(false) }
    var editCity by remember { mutableStateOf(false) }
    var showWake by remember { mutableStateOf(false) }

app.openfriday.ui.common.Group("Assistant") {
        ListItem(
            modifier = Modifier.clickable { editName = true },
            headlineContent = { Text("Name") },
            supportingContent = { Text("“${prefs.name}”") },
        )
        ListItem(
            modifier = Modifier.clickable { onOpenVoice() },
            headlineContent = { Text("Voice") },
            supportingContent = {
                Text(
                    when {
                        prefs.engine == NATURAL -> NaturalVoice.SPEAKERS.firstOrNull { it.id.toString() == prefs.voice }?.label ?: "Bella"
                        prefs.voice != null -> "Custom voice"
                        else -> "Phone's Indian English voice"
                    } + ". Tamil, Hindi and Malayalam voices too.",
                )
            },
        )
        app.openfriday.ui.settings.SwitchRow("Spoken replies", "Read answers aloud after a voice question", prefs.speakReplies, vm::setSpeak)
        app.openfriday.ui.settings.SwitchRow("Keep the conversation going", "Listen again for a follow-up like “and tomorrow?”", prefs.followUp, vm::setFollowUp)
    }

    val wakeText = when (val w = wakeModel) {
        is WakeModel.State.Downloading -> "Downloading the offline listening model… ${w.percent}%"
        is WakeModel.State.Failed -> "Download failed (${w.reason}). Tap the switch to try again."
        else -> when {
            prefs.wakeWord && wakeRunning -> "Listening offline. A notification stays while it's on."
            prefs.wakeWord -> "On, but paused. Open the app to resume (needed after a restart)."
            else -> "Hands-free and offline. Keeps the mic listening in the background, so it uses more battery."
        }
    }
    app.openfriday.ui.common.Group("How to start ${prefs.name}") {
        ListItem(
            modifier = Modifier.clickable {
                runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            },
            headlineContent = { Text("Swipe up from a corner") },
            supportingContent = { Text("Recommended, no background mic. Tap, then Digital assistant app → Openfriday.") },
        )
        // An always-on microphone is offered only to those who ask for it.
        if (!prefs.wakeWord && !showWake) app.openfriday.ui.common.PillTextButton(onClick = { showWake = true }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Advanced: wake word") }
        else app.openfriday.ui.settings.SwitchRow("Wake word “${prefs.name}”", wakeText, prefs.wakeWord) { on ->
            if (on) perms.launch(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)) else vm.disableWake()
        }
        if (prefs.wakeWord) VoiceIdRow(vm.voiceId, prefs.name)
        if (prefs.wakeWord && vm.batteryOptimised()) {
            ListItem(
                modifier = Modifier.clickable {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                    }
                },
                headlineContent = { Text("Keep listening in the background") },
                supportingContent = { Text("Tap so Samsung doesn't stop the wake word.") },
            )
        }
    }

    app.openfriday.ui.common.Group("AI") {
        SmartsSettings(onOpenConnections, part = "ai")
        if (nanoState != GeminiNano.State.READY) ListItem(
            modifier = Modifier.clickable(enabled = nanoState == GeminiNano.State.DOWNLOADABLE || nanoState == GeminiNano.State.FAILED) { vm.download() },
            headlineContent = { Text("On-device AI") },
            supportingContent = {
                Text(
                    when (nanoState) {
                        GeminiNano.State.DOWNLOADABLE -> "Not downloaded. Tap to download (Wi-Fi recommended)."
                        GeminiNano.State.DOWNLOADING -> "Downloading" + (progress?.let { " (${it / 1_000_000} MB)" } ?: "…")
                        GeminiNano.State.FAILED -> "Download failed. Tap to try again."
                        GeminiNano.State.CHECKING -> "Checking…"
                        else -> "Not available on this phone right now. Commands still work."
                    },
                )
            },
        )
        ListItem(
            modifier = Modifier.clickable { onOpenConnections() },
            headlineContent = { Text("Cloud AI and models") },
            supportingContent = {
                Text(when (prefs.brain) {
                    "gemini" -> "Gemini is on"
                    "claude" -> "Claude is on"
                    "local" -> "Home network model is on"
                    else -> "Off. Add Gemini (free) for better answers"
                })
            },
        )
        SmartsSettings(onOpenConnections, part = "memory")
    }

    app.openfriday.ui.common.Group("Abilities") {
        PhoneActionsRow(prefs.name)
        if (app.openfriday.core.Edition.FULL) SmartsSettings(onOpenConnections, part = "control")
        app.openfriday.ui.settings.SwitchRow(
            "Use my location",
            if (locationOk) "For local weather and news. Only the city is used." else "Off. ${prefs.name} uses your home city.",
            locationOk,
        ) { on ->
            if (on) locPerm.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            else runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        ListItem(
            modifier = Modifier.clickable { editCity = true },
            headlineContent = { Text("Home city") },
            supportingContent = { Text(prefs.homeCity ?: "Not set") },
        )
    }

    app.openfriday.ui.common.Group("Heads-ups") {
        SmartsSettings(onOpenConnections, part = "nudges")
    }

    if (editName) {
        var text by remember { mutableStateOf(prefs.name) }
        val unknown = remember(text) { vm.unknownWords(text) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editName = false },
            title = { Text("Assistant name") },
            text = {
                Column {
                    app.openfriday.ui.common.GlassField(text, { text = it.take(24) }, singleLine = true, placeholder = { Text("Friday") })
                    Text(
                        if (unknown.isNotEmpty()) "The offline listener doesn't know “${unknown.joinToString()}”, so the wake word may not trigger. Try a common English word or name."
                        else "This is also the wake word. Short, distinct names of two or three syllables work best (Friday, Jarvis, Nova, Max).",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (unknown.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = { TextButton(onClick = { vm.setName(text); editName = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { vm.setName("Friday"); editName = false }) { Text("Reset to Friday") } },
        )
    }
    if (editCity) {
        var text by remember { mutableStateOf(prefs.homeCity.orEmpty()) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { editCity = false },
            title = { Text("Home city") },
            text = { app.openfriday.ui.common.GlassField(text, { text = it.take(40) }, singleLine = true, placeholder = { Text("e.g. Chennai") }) },
            confirmButton = { TextButton(onClick = { vm.setCity(text); editCity = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editCity = false }) { Text("Cancel") } },
        )
    }

}

@HiltViewModel
class VoiceSettingsViewModel @Inject constructor(
    private val voice: Voice,
    private val settings: app.openfriday.core.settings.SettingsRepository,
) : ViewModel() {
    val prefs = voice.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, VoicePrefs())
    val engines = MutableStateFlow<List<TtsEngine>>(emptyList())
    val naturalState = voice.natural.state
    val asrProgress = voice.offlineAsr.progress
    val asrChoice = MutableStateFlow(voice.asr)
    val asrReady = MutableStateFlow(OfflineAsr.Model.entries.associate { it.id to voice.offlineAsr.isReady(it) })
    val asrError = MutableStateFlow<String?>(null)

    fun chooseAsr(id: String) = viewModelScope.launch {
        asrError.value = null
        val m = OfflineAsr.Model.entries.firstOrNull { it.id == id }
        if (m != null && !voice.offlineAsr.isReady(m)) {
            if (!voice.offlineAsr.download(m)) { asrError.value = "${m.label} didn't download. Check your connection."; return@launch }
            asrReady.value = OfflineAsr.Model.entries.associate { it.id to voice.offlineAsr.isReady(it) }
        }
        voice.update { it[VoicePrefs.ASR] = id }
        asrChoice.value = id
    }
    fun deleteAsr(m: OfflineAsr.Model) = viewModelScope.launch {
        if (asrChoice.value == m.id) { voice.update { it[VoicePrefs.ASR] = "phone" }; asrChoice.value = "phone" }
        voice.offlineAsr.delete(m)
        asrReady.value = OfflineAsr.Model.entries.associate { it.id to voice.offlineAsr.isReady(it) }
    }

    fun downloadNatural() = viewModelScope.launch {
        if (voice.natural.download()) { voice.natural.warmup(); test() }
    }
    val voices = MutableStateFlow<List<TtsVoice>?>(null)
    /** Voices per detected language, and the chosen one for each. */
    val langVoices = MutableStateFlow<Map<String, List<TtsVoice>>>(emptyMap())
    val langChosen = MutableStateFlow<Map<String, String?>>(emptyMap())

    init { reload(); loadLang() }

    private fun loadLang() = viewModelScope.launch {
        val langs = listOf(INDIAN_ENGLISH, "ta", "hi", "ml")
        langVoices.value = langs.associateWith { voice.voicesFor(it) }
        langChosen.value = langs.associateWith { voice.voiceFor(it) }
    }

    fun setLangVoice(lang: String, name: String?) = viewModelScope.launch {
        voice.setVoiceFor(lang, name)
        langChosen.value = langChosen.value + (lang to name)
        voice.preview(lang, name, sample(lang))
    }

    fun previewLang(lang: String, name: String?) = viewModelScope.launch { voice.preview(lang, name, sample(lang)) }

    private fun sample(lang: String) = when (lang) {
        "ta" -> "வணக்கம்! இந்த மாதம் உங்கள் பட்ஜெட்டில் பன்னிரண்டாயிரம் ரூபாய் மீதம் உள்ளது."
        "hi" -> "नमस्ते! इस महीने आपके बजट में बारह हज़ार रुपये बचे हैं।"
        "ml" -> "നമസ്കാരം! ഈ മാസം നിങ്ങളുടെ ബജറ്റിൽ പന്ത്രണ്ടായിരം രൂപ ബാക്കിയുണ്ട്."
        else -> "Vanakkam! Inniku unga budget-la twelve thousand rupees irukku."
    }

    private fun reload() = viewModelScope.launch {
        engines.value = voice.engines()
        voices.value = voice.voices()
    }

    fun setEngine(pkg: String) = viewModelScope.launch {
        voice.update { it[VoicePrefs.ENGINE] = pkg; if (pkg == NATURAL) it[VoicePrefs.VOICE] = "1" else it.remove(VoicePrefs.VOICE) }
        voices.value = null
        reload()
        if (pkg == NATURAL && !voice.natural.isReady()) downloadNatural()
    }

    fun setVoice(name: String?) = viewModelScope.launch {
        voice.update { if (name == null) it.remove(VoicePrefs.VOICE) else it[VoicePrefs.VOICE] = name }
        test()
    }

    fun setRate(v: Float) = viewModelScope.launch { voice.update { it[VoicePrefs.RATE] = v } }
    fun setPitch(v: Float) = viewModelScope.launch { voice.update { it[VoicePrefs.PITCH] = v } }
    fun test() = viewModelScope.launch {
        val name = settings.current().userName
        val me = voice.prefs.first().name
        voice.speak("Hi${if (name.isBlank()) "" else " $name"}, I'm $me. You have twelve thousand rupees left in this month's budget.")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceSettingsScreen(nav: NavController, vm: VoiceSettingsViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsState()
    val engines by vm.engines.collectAsState()
    val voices by vm.voices.collectAsState()
    val naturalState by vm.naturalState.collectAsState()
    val langVoices by vm.langVoices.collectAsState()
    val langChosen by vm.langChosen.collectAsState()
    val isNatural = prefs.engine == NATURAL
    var rate by remember { mutableFloatStateOf(1f) }
    var pitch by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(prefs.rate, prefs.pitch) { rate = prefs.rate; pitch = prefs.pitch }
    val context = LocalContext.current

    Scaffold(topBar = {
        TopAppBar(title = { Text("Assistant voice") }, navigationIcon = {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            item {
                Column(Modifier.padding(16.dp)) {
                    Text("Speed ${"%.1f".format(rate)}×", style = MaterialTheme.typography.labelLarge)
                    Slider(rate, { rate = it }, valueRange = 0.6f..1.8f, onValueChangeFinished = { vm.setRate(rate) })
                    if (!isNatural) {
                        Text("Pitch ${"%.1f".format(pitch)}", style = MaterialTheme.typography.labelLarge)
                        Slider(pitch, { pitch = it }, valueRange = 0.6f..1.6f, onValueChangeFinished = { vm.setPitch(pitch) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = vm::test) { Text("Test voice") }
                        TextButton(onClick = {
                            runCatching { context.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }) { Text("Get more voices") }
                    }
                }
            }
            if (isNatural && naturalState !is NaturalVoice.State.Ready) item {
                ListItem(
                    modifier = Modifier.clickable(enabled = naturalState !is NaturalVoice.State.Downloading) { vm.downloadNatural() },
                    headlineContent = { Text("Natural voice model") },
                    supportingContent = {
                        Text(
                            when (val st = naturalState) {
                                is NaturalVoice.State.Downloading -> "Downloading… ${st.percent}% (about 100 MB, once)"
                                is NaturalVoice.State.Failed -> "Download failed (${st.reason}). Tap to retry."
                                else -> "Tap to download (about 100 MB, Wi-Fi recommended). Until then the phone's voice is used."
                            },
                        )
                    },
                )
            }
            if (engines.size > 1) {
                item { Header("Speech engine") }
                items(engines) { e ->
                    val selected = (prefs.engine ?: engines.firstOrNull { it.isDefault }?.pkg) == e.pkg
                    ListItem(
                        modifier = Modifier.clickable { vm.setEngine(e.pkg) },
                        headlineContent = { Text(e.label) },
                        leadingContent = { RadioButton(selected, { vm.setEngine(e.pkg) }) },
                    )
                }
            }
            item { Header("Voice (tap to hear it)") }
            if (!isNatural) item {
                ListItem(
                    modifier = Modifier.clickable { vm.setVoice(null) },
                    headlineContent = { Text("Default Indian English") },
                    leadingContent = { RadioButton(prefs.voice == null, { vm.setVoice(null) }) },
                )
            }
            val list = voices
            if (list == null) item { Text("Loading voices…", Modifier.padding(16.dp)) }
            else items(list) { v ->
                ListItem(
                    modifier = Modifier.clickable { vm.setVoice(v.name) },
                    headlineContent = { Text(v.label) },
                    supportingContent = { if (!v.offline) Text("Needs internet") },
                    leadingContent = { RadioButton(prefs.voice == v.name, { vm.setVoice(v.name) }) },
                )
            }
            item { Header("Speech recognition") }
            item {
                val choice by vm.asrChoice.collectAsState()
                val ready by vm.asrReady.collectAsState()
                val progress by vm.asrProgress.collectAsState()
                val err by vm.asrError.collectAsState()
                Column {
                    ListItem(
                        modifier = Modifier.clickable { vm.chooseAsr("phone") },
                        headlineContent = { Text("Phone's speech service") },
                        supportingContent = { Text("Best accuracy and all four languages. Needs internet for Tamil, Hindi and Malayalam.") },
                        leadingContent = { RadioButton(choice == "phone", { vm.chooseAsr("phone") }) },
                    )
                    OfflineAsr.Model.entries.forEach { m ->
                        val p = progress[m.id]
                        ListItem(
                            modifier = Modifier.clickable(enabled = p == null) { vm.chooseAsr(m.id) },
                            headlineContent = { Text(m.label + " (offline)") },
                            supportingContent = {
                                Column {
                                    Text(if (ready[m.id] == true) m.note.substringBefore(" ·") + " · downloaded" else m.note)
                                    if (p != null) androidx.compose.material3.LinearProgressIndicator(progress = { p / 100f }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                                }
                            },
                            leadingContent = { RadioButton(choice == m.id, { vm.chooseAsr(m.id) }, enabled = p == null) },
                            trailingContent = { if (ready[m.id] == true) TextButton(onClick = { vm.deleteAsr(m) }) { Text("Delete") } },
                        )
                    }
                    Text("A downloaded offline model also steps in by itself when there's no internet.",
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    err?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) }
                }
            }
            item { Header("Indian language voices") }
            item {
                Text("Used when you talk to ${prefs.name} in that language. Tap one to hear it. Voices marked not downloaded install from Get more voices → Google → Install voice data.",
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(listOf(INDIAN_ENGLISH to "English (India), also for Tanglish", "ta" to "Tamil", "hi" to "Hindi", "ml" to "Malayalam")) { (lang, label) ->
                val list = langVoices[lang].orEmpty()
                val chosen = langChosen[lang]
                var open by remember { mutableStateOf(false) }
                ListItem(
                    modifier = Modifier.clickable { open = true },
                    headlineContent = { Text(label) },
                    supportingContent = { Text(list.firstOrNull { it.name == chosen }?.label ?: if (list.isEmpty()) "No voices on this phone yet" else "Default") },
                )
                if (open) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { open = false },
                    title = { Text("$label voice") },
                    text = {
                        LazyColumn {
                            item {
                                Row(Modifier.fillMaxWidth().clickable { vm.setLangVoice(lang, null) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(chosen == null, { vm.setLangVoice(lang, null) }); Text("Default", Modifier.padding(start = 8.dp))
                                }
                            }
                            items(list) { v ->
                                Row(Modifier.fillMaxWidth().clickable { vm.setLangVoice(lang, v.name) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(chosen == v.name, { vm.setLangVoice(lang, v.name) }); Text(v.label, Modifier.padding(start = 8.dp))
                                }
                            }
                        }
                    },
                    confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
                    dismissButton = { TextButton(onClick = {
                        runCatching { context.startActivity(Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text("Get more") } },
                )
            }
            item {
                OutlinedButton(onClick = { nav.popBackStack() }, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("Done") }
            }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(text, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}


/** Permissions for "call Mom" and "turn on Do Not Disturb". */
@Composable
private fun PhoneActionsRow(name: String) {
    val context = LocalContext.current
    fun ok(p: String) = androidx.core.content.ContextCompat.checkSelfPermission(context, p) == android.content.pm.PackageManager.PERMISSION_GRANTED
    var calls by remember { mutableStateOf(ok(Manifest.permission.READ_CONTACTS) && ok(Manifest.permission.CALL_PHONE)) }
    val nm = context.getSystemService(android.app.NotificationManager::class.java)
    var dnd by remember { mutableStateOf(nm.isNotificationPolicyAccessGranted) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { calls = ok(Manifest.permission.READ_CONTACTS) && ok(Manifest.permission.CALL_PHONE) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { dnd = nm.isNotificationPolicyAccessGranted; onPauseOrDispose { } }
    // One row: short once everything is allowed; otherwise it says what's missing.
    ListItem(
        modifier = Modifier.clickable {
            if (!calls) launcher.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE))
            else if (!dnd) runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
        headlineContent = { Text("Calls and Do Not Disturb") },
        supportingContent = {
            Text(when {
                calls && dnd -> "Allowed"
                !calls && !dnd -> "Tap to allow, so “call Mom” and “phone on silent” work"
                !calls -> "Tap to allow Contacts and Phone for “call Mom”"
                else -> "Tap and turn on Openfriday for “phone on silent”"
            })
        },
    )
}
