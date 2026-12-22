package app.openfriday.assistant

import androidx.compose.runtime.remember
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import kotlinx.coroutines.withTimeoutOrNull
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Color as C
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.foundation.layout.widthIn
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
import app.openfriday.ui.common.GlassChip as AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import app.openfriday.ui.common.GlassField as OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.openfriday.ui.common.PillTextButton as TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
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
    val draft: NotificationHub.Draft? = null,
)

@HiltViewModel
class AssistantViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: AssistantEngine,
    val voice: Voice,
    val nano: GeminiNano,
    private val settings: app.openfriday.core.settings.SettingsRepository,
    private val agent: PhoneAgent,
    models: ModelChoice,
) : ViewModel() {
    /** Phone control mode: requests go straight to the agent that uses apps. */
    val agentMode = agent.mode
    fun toggleAgentMode() {
        if (agent.mode.value) { agent.mode.value = false; caption.value = "Phone control off."; return }
        if (!agent.serviceOn() && !agent.enable()) {
            caption.value = if (agent.restricted()) "In App info, tap ⋮ → Allow restricted settings, then tap the hand again."
                else "Turn on the switch on the page that opened, then come back and tap the hand again."
            return
        }
        agent.mode.value = true
        caption.value = "Phone control on. Tell me what to do on your phone."
    }
    /** The model that answers open questions, shown on the chip in the header. */
    val modelLabel = models.label.stateIn(viewModelScope, SharingStarted.Eagerly, "")
    /** A permission to ask for, and the question to send again once granted. */
    val askPermission = kotlinx.coroutines.flow.MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 1)
    /** Asks the sheet to close (the phone-control agent needs the screen). */
    val close = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val lines = MutableStateFlow(listOf(ChatLine(false, greeting("", "Friday"))))
    val thinking = MutableStateFlow(false)
    /** Full-screen voice conversation: keeps listening after each answer until closed or muted. */
    val voiceMode = MutableStateFlow(false)
    val muted = MutableStateFlow(false)
    /** The latest reply, shown as a caption in voice mode. */
    val caption = MutableStateFlow("")
    val speak = voice.prefs.map { it.speakReplies }.stateIn(viewModelScope, SharingStarted.Eagerly, true)
    val assistantName = voice.prefs.map { it.name }.stateIn(viewModelScope, SharingStarted.Eagerly, "Friday")
    /** Intent URIs to open (Google Maps), for the screen to launch. */
    val launches = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 1)
    private val historyFile = java.io.File(context.filesDir, "assistant_chat.txt")

    init {
        viewModelScope.launch {
            val name = settings.current().userName
            val me = voice.prefs.first().name
            // 0.20.7: Auto model choice becomes the default for anyone still on the plain on-device setting (once).
            val flags = context.getSharedPreferences("phone_control", Context.MODE_PRIVATE)
            if (!flags.getBoolean("auto_default_done", false)) {
                if (voice.prefs.first().brain == null) voice.update { it[VoicePrefs.BRAIN] = OnDevice.AUTO }
                flags.edit().putBoolean("auto_default_done", true).apply()
            }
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
            lines.value = lines.value + ChatLine(false, r.text, r.route, r.confirm, r.usedModel, r.links, r.draft)
            caption.value = r.text
            persist()
            r.permission?.let { askPermission.tryEmit(it to text) }
            if (r.closeSheet) { r.launch?.let { launches.tryEmit(it) }; kotlinx.coroutines.delay(600); voiceMode.value = false; voice.stop(); close.tryEmit(Unit); return@launch }
            r.launch?.let { launches.tryEmit(it) }
            if (spoken && voiceMode.value) {
                // Voice mode always speaks and keeps the conversation going, unless it left the app or needs a tap.
                voice.speakAndWait(r.text.take(600))
                if (voiceMode.value && r.launch == null && r.confirm == null && !muted.value) { kotlinx.coroutines.delay(200); voiceTurn() }
                else if (r.launch != null || r.confirm != null) voiceMode.value = false
            } else if (spoken) {
                if (speak.value) voice.speakAndWait(r.text.take(400))
                // Conversation mode: listen again for a follow-up, unless we just left the app for Maps.
                if ((voice.prefs.first().followUp || r.draft != null) && r.launch == null && r.confirm == null) {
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

    fun sendDraft(d: NotificationHub.Draft) {
        val r = engine.sendDraft(d)
        lines.value = lines.value.map { if (it.draft == d) it.copy(draft = null) else it } + ChatLine(false, r.text)
    }

    fun cancelDraft(d: NotificationHub.Draft) = send("don't send")

    /** Something shared to Friday from another app. */
    fun askShared() {
        val s = ScreenAsk.shared ?: return
        ScreenAsk.shared = null
        lines.value = lines.value + ChatLine(true, if (s.startsWith("file:")) "What's in this picture?" else "Explain this: " + s.removePrefix("text:").take(120))
        viewModelScope.launch {
            thinking.value = true
            val r = engine.explainShared(s)
            thinking.value = false
            lines.value = lines.value + ChatLine(false, r.text, model = r.usedModel)
            if (speak.value) voice.speak(r.text.take(400))
        }
    }

    fun listen() = voice.listen { text -> if (text != null) send(text, spoken = true) }

    private var quietTurns = 0

    /** One voice-mode turn. Silence twice in a row pauses it (tap the orb to carry on). */
    fun voiceTurn() {
        if (!voiceMode.value || muted.value) return
        voice.listen { text ->
            if (!voiceMode.value) return@listen
            if (text.isNullOrBlank()) { if (++quietTurns < 2 && !muted.value) voiceTurn() }
            else { quietTurns = 0; send(text, spoken = true) }
        }
    }

    fun openVoiceMode() { voiceMode.value = true; muted.value = false; quietTurns = 0; caption.value = ""; voiceTurn() }
    fun closeVoiceMode() { voiceMode.value = false; voice.stop(); voice.stopSpeaking() }
    fun toggleMute() {
        muted.value = !muted.value
        if (muted.value) voice.stop() else { quietTurns = 0; voiceTurn() }
    }
    /** Tap on the orb: interrupt speech, or start listening again. */
    fun tapOrb() {
        if (voice.speaking.value) voice.stopSpeaking()
        else if (voice.state.value != Voice.State.LISTENING && !thinking.value) { muted.value = false; quietTurns = 0; voiceTurn() }
    }

    fun setSpeak(on: Boolean) = viewModelScope.launch { voice.update { it[VoicePrefs.SPEAK] = on }; if (!on) voice.stopSpeaking() }
}

private fun greeting(name: String, me: String) =
    "Hi${if (name.isBlank()) "" else " $name"}, I'm $me. Ask about spending, investments, health, your devices, the weather or the news, or tell me to do something."

/**
 * The assistant button. Tap: type to Friday. Drag up (or hold): voice mode. Drag right: phone control
 * (Skydive mode). While dragging, a small label above it says which one a release will open.
 */
@Composable
fun AssistantButton(onOpen: (voice: Boolean) -> Unit, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val threshold = with(density) { 36.dp.toPx() }
    var drag by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var pick by remember { mutableStateOf<String?>(null) }
    fun choose(d: androidx.compose.ui.geometry.Offset): String? = when {
        d.x > threshold && d.x > -d.y -> "skydive"
        -d.y > threshold && -d.y >= d.x -> "voice"
        else -> null
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        pick?.let { p ->
            Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                color = androidx.compose.ui.graphics.Color(0xE6161522),
                modifier = Modifier.align(Alignment.TopEnd).offset { androidx.compose.ui.unit.IntOffset(0, with(density) { -44.dp.roundToPx() }) },
            ) {
                Text(
                    if (p == "skydive") "Phone control →" else "↑ Voice",
                    color = androidx.compose.ui.graphics.Color(0xFFFFD18A),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    maxLines = 1,
                )
            }
        }
        Surface(
            shape = CircleShape, color = androidx.compose.ui.graphics.Color.Transparent, shadowElevation = 8.dp,
            modifier = Modifier.size(52.dp)
                .offset { androidx.compose.ui.unit.IntOffset((drag.x.coerceIn(-threshold, threshold) * 0.4f).toInt(), (drag.y.coerceIn(-threshold * 1.5f, threshold) * 0.4f).toInt()) }
                .clip(CircleShape)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        drag = androidx.compose.ui.geometry.Offset.Zero; pick = null
                        val started = System.currentTimeMillis()
                        var moved = false
                        var longFired = false
                        while (true) {
                            val ev = withTimeoutOrNull(60) { awaitPointerEvent() }
                            if (ev == null) {
                                // Held still: like before, holding opens voice mode.
                                if (!moved && !longFired && System.currentTimeMillis() - started > 500) {
                                    longFired = true
                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                    onOpen(true)
                                }
                                continue
                            }
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) {
                                c.consume()
                                val p = pick
                                drag = androidx.compose.ui.geometry.Offset.Zero; pick = null
                                if (longFired) break
                                when {
                                    p == "skydive" -> context.startActivity(PhoneControlSurfaces.startIntent(context))
                                    p == "voice" -> onOpen(true)
                                    !moved -> onOpen(false)
                                }
                                break
                            }
                            drag = c.position - down.position
                            if (drag.getDistance() > viewConfiguration.touchSlop) moved = true
                            val now = choose(drag)
                            if (now != pick && now != null) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            pick = now
                            c.consume()
                        }
                        drag = androidx.compose.ui.geometry.Offset.Zero; pick = null
                    }
                }
                .semantics {
                    contentDescription = "Assistant. Tap to type, drag up to talk, drag right for phone control"
                    customActions = listOf(
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Voice mode") { onOpen(true); true },
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Phone control") { context.startActivity(PhoneControlSurfaces.startIntent(context)); true },
                    )
                    onClick { onOpen(false); true }
                },
        ) { ArcCore(Modifier.fillMaxSize()) }
    }
}

@Composable
fun ArcCore(modifier: Modifier = Modifier) {
    val cyan = C(0xFFB8F4FF)
    val gold = androidx.compose.ui.graphics.Brush.linearGradient(listOf(C(0xFFFFE08A), C(0xFFC8912E), C(0xFFFFD36B)))
    androidx.compose.foundation.Canvas(modifier) {
        val r = size.minDimension / 2
        val u = r / 47f // drawn on a 100-unit disc
        drawCircle(androidx.compose.ui.graphics.Brush.linearGradient(listOf(C(0xFFD32023), C(0xFF8E1116), C(0xFF560A0D)), start = androidx.compose.ui.geometry.Offset.Zero, end = androidx.compose.ui.geometry.Offset(size.width, size.height)), r)
        drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(C(0xFF7FE8FF).copy(alpha = 0.55f), C(0xFF2FB8F5).copy(alpha = 0.25f), C.Transparent), center = center, radius = 34 * u), 34 * u)
        val seg = androidx.compose.ui.graphics.drawscope.Stroke(width = 6 * u)
        val box = androidx.compose.ui.geometry.Size(48 * u, 48 * u)
        val tl = androidx.compose.ui.geometry.Offset(center.x - 24 * u, center.y - 24 * u)
        for (i in 0 until 10) drawArc(cyan, i * 36f, 26f, false, tl, box, style = seg)
        drawCircle(gold, 31 * u, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5f * u))
        drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(C.White, cyan, C(0xFF2FB8F5).copy(alpha = 0.6f), C.Transparent), center = center, radius = 11 * u), 11 * u)
        drawCircle(C.White, 6 * u)
        drawCircle(androidx.compose.ui.graphics.Brush.verticalGradient(0f to C.White.copy(alpha = 0.26f), 0.5f to C.Transparent), r)
        drawCircle(gold, r - 1.5f * u, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3 * u))
    }
}

/** Suggestions that fit the time of day. */
private fun suggestionsNow(): List<String> {
    val h = java.time.LocalTime.now().hour
    val day = when (h) {
        in 5..10 -> listOf("Weather", "What's on today", "How did I sleep", "Top news")
        in 11..17 -> listOf("Spent today", "Budget left", "Remind me in 1 hour to", "Weather")
        else -> listOf("Spent today", "What's on tomorrow", "Turn off all lights", "Remind me tomorrow at 9 to")
    }
    return (day + listOf("Monthly report", "Who owes me", "Any renewals coming up", "Net worth", "Bills due", "Local news")).distinct()
}

/** A glowing orb: the assistant's face. Pulses while listening or thinking. */
@Composable
private fun Orb(size: androidx.compose.ui.unit.Dp, active: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "orb")
    val pulse by t.animateFloat(
        initialValue = 1f, targetValue = if (active) 1.18f else 1.04f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(if (active) 520 else 1800), androidx.compose.animation.core.RepeatMode.Reverse,
        ), label = "pulse",
    )
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(size).graphicsLayer { scaleX = pulse; scaleY = pulse; alpha = 0.35f }.clip(CircleShape)
                .background(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color(0xFF2E9BF0), Color.Transparent))),
        )
        Box(
            Modifier.size(size * 0.78f).clip(CircleShape)
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF1A2D4A), Color(0xFF0B1424)))),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Image(
                androidx.compose.ui.res.painterResource(app.openfriday.R.drawable.ic_logo_mark), "Friday",
                Modifier.size(size * 0.62f),
            )
        }
    }
}

@Composable
private fun TypingDots() {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "dots")
    Row(
        Modifier.clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        repeat(3) { i ->
            val a by t.animateFloat(
                0.25f, 1f,
                androidx.compose.animation.core.infiniteRepeatable(
                    androidx.compose.animation.core.tween(500, delayMillis = i * 160), androidx.compose.animation.core.RepeatMode.Reverse,
                ), label = "d$i",
            )
            Box(Modifier.size(7.dp).graphicsLayer { alpha = a }.clip(CircleShape).background(MaterialTheme.colorScheme.onSurfaceVariant))
        }
    }
}

private fun routeLabel(r: String): String = when (r.substringBefore('?').substringBefore('/')) {
    "money", "transaction" -> "Open Money"
    "invest", "holding" -> "Open Invest"
    "home" -> "Open Home"
    "health", "health_detail" -> "Open Health"
    "shopping" -> "Open shopping list"
    "agent_log" -> "Open the log"
    "habits" -> "Open Habits"
    "life_review" -> "Week in review"
    "mood" -> "Open Mood"
    "bills" -> "Open Bills"
    "renewals" -> "Open Renewals"
    "splits" -> "Open Split expenses"
    "month_report" -> "Open report"
    "my_reminders" -> "Open Reminders"
    "goals" -> "Open Goals"
    "alerts" -> "Open Price alerts"
    else -> "Open"
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AssistantSheet(startVoice: Boolean, onNavigate: (String) -> Unit, onDismiss: () -> Unit, vm: AssistantViewModel = hiltViewModel()) {
    val lines by vm.lines.collectAsState()
    val thinking by vm.thinking.collectAsState()
    val listening by vm.voice.state.collectAsState()
    val partial by vm.voice.partial.collectAsState()
    val speak by vm.speak.collectAsState()
    val nanoState by vm.nano.state.collectAsState()
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    var text by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) vm.openVoiceMode() }
    val voiceMode by vm.voiceMode.collectAsState()
    fun startListening() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.openVoiceMode()
        else mic.launch(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(Unit) { if (ScreenAsk.shared != null) vm.askShared() else if (startVoice) startListening() }
    var retry by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> retry?.let { q -> if (ok) vm.send(q) }; retry = null }
    LaunchedEffect(Unit) { vm.close.collect { onDismiss() } }
    LaunchedEffect(Unit) { vm.askPermission.collect { (perm, q) -> retry = q; permLauncher.launch(perm) } }
    var picking by androidx.compose.runtime.remember { mutableStateOf(false) }
    val modelLabel by vm.modelLabel.collectAsState()
    if (picking) ModelPickerSheet(onDismiss = { picking = false }, onKeys = { onNavigate("connections"); onDismiss() })
    // Free the microphone from the wake-word listener while the sheet is open.
    androidx.compose.runtime.DisposableEffect(Unit) {
        WakeControl.holds.value += 1
        onDispose { WakeControl.holds.value -= 1 }
    }
    LaunchedEffect(lines.size, thinking) { listState.animateScrollToItem(maxOf(0, lines.size - 1 + if (thinking) 1 else 0)) }
    val name by vm.assistantName.collectAsState()
    LaunchedEffect(Unit) {
        vm.launches.collect { uri ->
            AssistantEngine.startLaunch(context, uri)
        }
    }
    val isListening = listening == Voice.State.LISTENING
    // Opened by voice (digital assistant gesture, wake word, holding the Friday button): ✕ closes everything; the keyboard drops to the chat.
    if (voiceMode) VoiceModeScreen(vm, name, onKeyboard = { vm.closeVoiceMode() }, onClose = { vm.closeVoiceMode(); if (startVoice) onDismiss() })
    val suggestions = androidx.compose.runtime.remember { suggestionsNow() }
    fun useSuggestion(sug: String) {
        if (sug.endsWith(" to")) text = "$sug " else vm.send(sug)
    }

    ModalBottomSheet(
        onDismissRequest = { vm.closeVoiceMode(); onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = scheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).imePadding()) {
            // Header: orb, name, status
            Row(verticalAlignment = Alignment.CenterVertically) {
                Orb(44.dp, active = isListening || thinking)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    val (status, dot) = when {
                        isListening -> "Listening…" to Color(0xFFEF5350)
                        thinking -> "Thinking…" to Color(0xFFFFC857)
                        nanoState == GeminiNano.State.READY -> "On-device AI ready" to Color(0xFF66BB6A)
                        nanoState == GeminiNano.State.DOWNLOADING -> "AI model downloading" to Color(0xFFFFC857)
                        nanoState == GeminiNano.State.CHECKING -> "Starting…" to scheme.outline
                        else -> "Commands only" to scheme.outline
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
                        Spacer(Modifier.width(6.dp))
                        Text(status, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    }
                }
                if (modelLabel.isNotEmpty()) app.openfriday.ui.common.GlassChip(
                    onClick = { picking = true }, label = { Text(modelLabel, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                    shape = RoundedCornerShape(50), modifier = Modifier.widthIn(max = 132.dp),
                )
                IconButton(onClick = { vm.setSpeak(!speak) }) { Icon(if (speak) Icons.Outlined.VolumeUp else Icons.Outlined.VolumeOff, "Spoken replies") }
                IconButton(onClick = { vm.voice.stop(); vm.voice.stopSpeaking(); vm.newChat() }) { Icon(Icons.Outlined.AddComment, "New conversation") }
            }
            Spacer(Modifier.height(8.dp))

            LazyColumn(
                Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 470.dp), state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(lines) { l ->
                    if (l.fromMe) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                            Text(
                                l.text, color = scheme.onPrimary,
                                modifier = Modifier.padding(start = 48.dp)
                                    .clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp))
                                    .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(scheme.primary, scheme.tertiary)))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().padding(end = 32.dp), verticalAlignment = Alignment.Top) {
                            Orb(26.dp, active = false)
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(
                                    l.text,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp, 20.dp, 20.dp, 20.dp))
                                        .background(scheme.surfaceContainerHigh)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                )
                                l.links.take(8).forEach { (title, url) ->
                                    Text(
                                        "↗ $title", maxLines = 2, style = MaterialTheme.typography.bodySmall, color = scheme.primary,
                                        modifier = Modifier.padding(start = 6.dp, top = 6.dp).clickable {
                                            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
                                        },
                                    )
                                }
                                l.draft?.let { d ->
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                                        app.openfriday.ui.common.GlossyButton(onClick = { vm.sendDraft(d) }, modifier = Modifier.height(34.dp)) { Text("Send") }
                                        app.openfriday.ui.common.GlassButton(onClick = { vm.cancelDraft(d) }, modifier = Modifier.height(34.dp)) { Text("Don't send") }
                                    }
                                }
                                if (l.confirm != null || l.route != null || l.model) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                                        l.confirm?.let { a -> app.openfriday.ui.common.GlossyButton(onClick = { vm.confirm(a) }, modifier = Modifier.height(34.dp)) { Text("Yes, do it") } }
                                        l.route?.let { r ->
                                            app.openfriday.ui.common.GlassButton(onClick = { onNavigate(r); onDismiss() }, modifier = Modifier.height(34.dp),
                                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) { Text(routeLabel(r) + " →", style = MaterialTheme.typography.labelLarge) }
                                        }
                                        if (l.model) Text(if (modelLabel == "On-device" || modelLabel.isEmpty()) "✦ on-device AI" else "✦ AI", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
                if (thinking) item {
                    Row(verticalAlignment = Alignment.CenterVertically) { Orb(26.dp, active = true); Spacer(Modifier.width(8.dp)); TypingDots() }
                }
                if (lines.size <= 1 && !thinking) item {
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        suggestions.take(6).forEach { sug ->
                            Surface(
                                onClick = { useSuggestion(sug) }, shape = RoundedCornerShape(16.dp), color = scheme.surfaceContainerHigh,
                            ) { Text(sug.removeSuffix(" to"), Modifier.padding(horizontal = 14.dp, vertical = 12.dp), style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
            }

            if (lines.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 8.dp)) {
                    items(suggestions) { sug ->
                        app.openfriday.ui.common.GlassChip(onClick = { useSuggestion(sug) }, label = { Text(sug.removeSuffix(" to")) }, shape = RoundedCornerShape(50))
                    }
                }
            } else Spacer(Modifier.height(10.dp))

            // Input pill
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 16.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp))
                    .background(scheme.surfaceContainerHighest).padding(start = 6.dp, end = 6.dp),
            ) {
                androidx.compose.material3.TextField(
                    value = if (isListening) partial.ifEmpty { "Listening…" } else text,
                    onValueChange = { text = it }, modifier = Modifier.weight(1f), singleLine = true,
                    placeholder = { Text("Ask $name anything") },
                    colors = androidx.compose.material3.TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Send),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { if (text.isNotBlank()) { vm.send(text); text = "" } }),
                )
                if (text.isNotBlank() && !isListening) {
                    androidx.compose.material3.FilledIconButton(onClick = { vm.send(text); text = "" }) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
                } else {
                    androidx.compose.material3.FilledIconButton(
                        onClick = { if (isListening) vm.voice.stop() else startListening() },
                        colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                            containerColor = if (isListening) Color(0xFFEF5350) else scheme.primary,
                        ),
                        modifier = Modifier.size(48.dp),
                    ) { Icon(if (isListening) Icons.Filled.Stop else Icons.Filled.Mic, "Talk") }
                }
            }
        }
    }
}
