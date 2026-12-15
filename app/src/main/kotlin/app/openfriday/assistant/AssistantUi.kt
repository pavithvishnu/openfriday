package app.openfriday.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject


data class ChatLine(
    val fromMe: Boolean,
    val text: String,
    val route: String? = null,
    val confirm: AssistantEngine.PendingAction? = null,
    val model: Boolean = false,
    val links: List<Pair<String, String>> = emptyList(),
)

@HiltViewModel
class AssistantViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: AssistantEngine,
    val voice: Voice,
    val nano: GeminiNano,
    private val settings: app.openfriday.core.settings.SettingsRepository,
) : ViewModel() {
    val lines = MutableStateFlow(listOf(ChatLine(false, greeting("", "Friday"))))
    val thinking = MutableStateFlow(false)
    val speak = voice.prefs.map { it.speakReplies }.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val assistantName = voice.prefs.map { it.name }.stateIn(viewModelScope, SharingStarted.Eagerly, "Friday")
    /** Intent URIs to open (Google Maps), for the screen to launch. */
    val launches = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 1)
    private val historyFile = java.io.File(context.filesDir, "assistant_chat.txt")

    init {
        viewModelScope.launch {
            val name = settings.current().userName
            val me = voice.prefs.first().name
            val saved = restore()
            lines.value = listOf(ChatLine(false, greeting(name, me))) + saved
            nano.check(); nano.warmup()
        }
    }

    /** Keeps the last 40 lines between visits, so the conversation can continue. */
    private fun persist() = runCatching {
        historyFile.writeText(lines.value.drop(1).takeLast(40).joinToString("\u001e") { (if (it.fromMe) "Q" else "A") + it.text })
    }

    private fun restore(): List<ChatLine> = runCatching {
        if (!historyFile.exists()) return emptyList()
        historyFile.readText().split("\u001e").filter { it.length > 1 }.map { ChatLine(it[0] == 'Q', it.substring(1)) }
    }.getOrDefault(emptyList())

    fun newChat() = viewModelScope.launch {
        engine.reset()
        historyFile.delete()
        lines.value = listOf(ChatLine(false, greeting(settings.current().userName, voice.prefs.first().name)))
    }

    fun send(text: String, spoken: Boolean = false) {
        if (text.isBlank()) return
        lines.value = lines.value + ChatLine(true, text)
        viewModelScope.launch {
            thinking.value = true
            val r = engine.handle(text)
            thinking.value = false
            lines.value = lines.value + ChatLine(false, r.text, r.route, r.confirm, r.usedModel, r.links)
            persist()
            r.launch?.let { launches.tryEmit(it) }
            if (spoken) {
                if (speak.value) voice.speakAndWait(r.text.take(400))
                // Conversation mode: listen again for a follow-up, unless we just left the app for Maps.
                if (voice.prefs.first().followUp && r.launch == null && r.confirm == null) {
                    kotlinx.coroutines.delay(250)
                    followUp()
                }
            }
        }
    }

    /** One more turn; ends quietly when nothing is said. */
    private fun followUp() = voice.listen { text -> if (!text.isNullOrBlank()) send(text, spoken = true) }

    fun confirm(a: AssistantEngine.PendingAction) = viewModelScope.launch {
        val r = engine.confirm(a)
        lines.value = lines.value.map { if (it.confirm == a) it.copy(confirm = null) else it } + ChatLine(false, r.text)
    }

    fun listen() = voice.listen { text -> if (text != null) send(text, spoken = true) }

    fun setSpeak(on: Boolean) = viewModelScope.launch { voice.update { it[VoicePrefs.SPEAK] = on }; if (!on) voice.stopSpeaking() }
}

private fun greeting(name: String, me: String) =
    "Hi${if (name.isBlank()) "" else " $name"}, I'm $me. Ask about spending, investments, health, your devices, the weather or the news, or tell me to do something."

/** The assistant button: tap to type, hold to talk. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AssistantButton(onOpen: (voice: Boolean) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape, color = MaterialTheme.colorScheme.tertiaryContainer, shadowElevation = 6.dp,
        modifier = modifier.size(52.dp).clip(CircleShape).combinedClickable(onClick = { onOpen(false) }, onLongClick = { onOpen(true) }),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.AutoAwesome, "Assistant (hold to talk)", tint = MaterialTheme.colorScheme.onTertiaryContainer) }
    }
}

private val suggestions = listOf("Weather", "Top news", "Local news", "Budget left", "Spent this week", "Net worth", "How did I sleep", "Bills due", "Turn off all lights")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantSheet(startVoice: Boolean, onNavigate: (String) -> Unit, onDismiss: () -> Unit, vm: AssistantViewModel = hiltViewModel()) {
    val lines by vm.lines.collectAsState()
    val thinking by vm.thinking.collectAsState()
    val listening by vm.voice.state.collectAsState()
    val partial by vm.voice.partial.collectAsState()
    val speak by vm.speak.collectAsState()
    val nanoState by vm.nano.state.collectAsState()
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) vm.listen() }
    fun startListening() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.listen()
        else mic.launch(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(Unit) { if (startVoice) startListening() }
    // Free the microphone from the wake-word listener while the sheet is open.
    androidx.compose.runtime.DisposableEffect(Unit) {
        WakeControl.holds.value += 1
        onDispose { WakeControl.holds.value -= 1 }
    }
    LaunchedEffect(lines.size) { listState.animateScrollToItem(maxOf(0, lines.size - 1)) }
    val name by vm.assistantName.collectAsState()
    LaunchedEffect(Unit) {
        vm.launches.collect { uri ->
            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    ModalBottomSheet(onDismissRequest = { vm.voice.stop(); onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                Text(
                    when (nanoState) {
                        GeminiNano.State.READY -> "On-device AI ready"
                        GeminiNano.State.DOWNLOADING -> "AI model downloading"
                        GeminiNano.State.DOWNLOADABLE -> "AI model not downloaded"
                        GeminiNano.State.CHECKING -> ""
                        else -> "Commands only"
                    },
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = { vm.setSpeak(!speak) }) { Icon(if (speak) Icons.Outlined.VolumeUp else Icons.Outlined.VolumeOff, "Spoken replies") }
                IconButton(onClick = { vm.voice.stop(); vm.voice.stopSpeaking(); vm.newChat() }) { Icon(Icons.Outlined.AddComment, "New conversation") }
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 420.dp), state = listState, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(lines) { l ->
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (l.fromMe) Alignment.End else Alignment.Start) {
                        Text(
                            l.text,
                            modifier = Modifier.clip(RoundedCornerShape(16.dp))
                                .background(if (l.fromMe) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                        l.links.take(8).forEach { (title, url) ->
                            Text(
                                "↗ $title", maxLines = 2, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp, top = 4.dp).clickable {
                                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
                                },
                            )
                        }
                        Row {
                            l.confirm?.let { a -> TextButton(onClick = { vm.confirm(a) }) { Text("Yes, do it") } }
                            l.route?.let { r -> TextButton(onClick = { onNavigate(r); onDismiss() }) { Text("Open") } }
                            if (l.model) Text("on-device AI", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                        }
                    }
                }
                if (thinking) item { Text("…", style = MaterialTheme.typography.titleLarge) }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                items(suggestions) { s -> AssistChip(onClick = { vm.send(s) }, label = { Text(s) }) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 16.dp)) {
                OutlinedTextField(
                    value = if (listening == Voice.State.LISTENING) partial.ifEmpty { "Listening…" } else text,
                    onValueChange = { text = it }, modifier = Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("Ask or say \"add 200 auto\"") },
                )
                if (text.isNotBlank()) IconButton(onClick = { vm.send(text); text = "" }) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
                IconButton(onClick = { if (listening == Voice.State.LISTENING) vm.voice.stop() else startListening() }) {
                    Icon(if (listening == Voice.State.LISTENING) Icons.Filled.Stop else Icons.Filled.Mic, "Talk")
                }
            }
        }
    }
}

