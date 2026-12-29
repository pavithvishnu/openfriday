package app.openfriday.assistant

import androidx.compose.runtime.remember
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.wrapContentSize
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
import androidx.compose.material.icons.outlined.TouchApp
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
    private val keys: app.openfriday.core.security.DatabaseKeyStore,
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

    /** Keeps the last 40 lines between visits (encrypted), so the conversation can continue. */
    private suspend fun persist() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { keys.saveSecret(CHAT, lines.value.drop(1).takeLast(40).joinToString(SEP) { (if (it.fromMe) "Q" else "A") + it.text }) }
    }

    private suspend fun restore(): List<ChatLine> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            // Before 0.26 this was a plain text file: move it into encrypted storage once.
            val old = java.io.File(context.filesDir, "assistant_chat.txt")
            if (old.exists()) { keys.saveSecret(CHAT, old.readText()); old.delete() }
            keys.secret(CHAT).orEmpty().split(SEP).filter { it.length > 1 }.map { ChatLine(it[0] == 'Q', it.substring(1)) }
        }.getOrDefault(emptyList())
    }

    private companion object { const val CHAT = "assistant_chat"; const val SEP = "\u001e" }

    fun newChat() = viewModelScope.launch {
        engine.reset()
        keys.saveSecret(CHAT, null)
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
        // The button goes first, so a second tap can't run it twice.
        if (lines.value.none { it.confirm == a }) return@launch
        lines.value = lines.value.map { if (it.confirm == a) it.copy(confirm = null) else it }
        val r = engine.confirm(a)
        lines.value = lines.value + ChatLine(false, r.text)
        persist()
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
 * The assistant button. Tap: type to Friday. Drag up (or hold): voice mode. Drag sideways: phone control.
 * On press two targets fade in, a mic above and a pointer to the left, joined to the button by faint tracks.
 * The button follows the finger with some resistance, the track it heads along fills, and its target grows,
 * turns amber and pulses once it's reached (with a buzz). Letting go there opens it; anywhere else the
 * button springs back. Our own artwork, in Openfriday's amber.
 */
@Composable
fun AssistantButton(onOpen: (voice: Boolean) -> Unit, modifier: Modifier = Modifier, onHeld: (Boolean) -> Unit = {}) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val reach = with(density) { 96.dp.toPx() }
    val threshold = with(density) { 40.dp.toPx() }
    val amber = androidx.compose.ui.graphics.Color(0xFFFFB347)
    val lightTheme = MaterialTheme.colorScheme.onSurface.let { (it.red + it.green + it.blue) < 1.5f }
    // The pool behind the targets: dark in the dark theme, frosted white in the light theme.
    val pool = if (lightTheme) androidx.compose.ui.graphics.Color(0xFFF4F6FA) else androidx.compose.ui.graphics.Color(0xFF050B16)
    val deep = androidx.compose.ui.graphics.Color(0xFFE87516)
    val pos = remember { androidx.compose.animation.core.Animatable(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.ui.geometry.Offset.VectorConverter) }
    var pressed by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf<String?>(null) }
    // The tab bar steps aside while the button is held, so the targets have room.
    LaunchedEffect(pressed) { onHeld(pressed) }
    val show by androidx.compose.animation.core.animateFloatAsState(if (pressed) 1f else 0f, androidx.compose.animation.core.tween(180), label = "targets")
    val press by androidx.compose.animation.core.animateFloatAsState(if (pressed) 1.14f else 1f, androidx.compose.animation.core.spring(0.55f, 600f), label = "press")
    val upOn by androidx.compose.animation.core.animateFloatAsState(if (pick == "voice") 1f else 0f, androidx.compose.animation.core.spring(0.5f, 700f), label = "up")
    val sideOn by androidx.compose.animation.core.animateFloatAsState(if (pick == "skydive") 1f else 0f, androidx.compose.animation.core.spring(0.5f, 700f), label = "side")
    // How far along each track the button is, 0..1 (fills the track).
    val upFill = (-pos.value.y / threshold).coerceIn(0f, 1f)
    val sideFill = (kotlin.math.abs(pos.value.x) / threshold).coerceIn(0f, 1f)

    fun choose(d: androidx.compose.ui.geometry.Offset): String? = when {
        app.openfriday.core.Edition.FULL && kotlin.math.abs(d.x) > threshold && kotlin.math.abs(d.x) > -d.y -> "skydive"
        -d.y > threshold && -d.y >= kotlin.math.abs(d.x) -> "voice"
        else -> null
    }
    // Rubber band: free near the button, slower further out, and kept on the nearer track.
    fun band(raw: androidx.compose.ui.geometry.Offset): androidx.compose.ui.geometry.Offset {
        fun r(v: Float) = kotlin.math.sign(v) * reach * (1f - kotlin.math.exp(-kotlin.math.abs(v) / reach))
        val up = (-raw.y).coerceAtLeast(0f); val side = kotlin.math.abs(raw.x)
        return if (up >= side) androidx.compose.ui.geometry.Offset(r(raw.x) * 0.25f, -r(up)) else androidx.compose.ui.geometry.Offset(r(raw.x), -r(up) * 0.25f)
    }

    Box(modifier.size(52.dp), contentAlignment = Alignment.Center) {
        // Tracks and targets, drawn outside the button's own box.
        if (show > 0.01f) {
            androidx.compose.foundation.Canvas(Modifier.size(52.dp).wrapContentSize(unbounded = true).size(380.dp)) {
                val c = center
                // A soft dark pool behind the targets, so the cards and tab bar underneath fade away.
                drawCircle(
                    androidx.compose.ui.graphics.Brush.radialGradient(
                        0f to pool.copy(alpha = 0.95f), 0.55f to pool.copy(alpha = if (lightTheme) 0.8f else 0.85f), 1f to androidx.compose.ui.graphics.Color.Transparent,
                        center = c, radius = 175.dp.toPx(),
                    ),
                    radius = 175.dp.toPx(), center = c, alpha = show,
                )
                // The button's own glow while it's held.
                drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(amber.copy(alpha = 0.45f * show), androidx.compose.ui.graphics.Color.Transparent), center = c, radius = 46.dp.toPx()), radius = 46.dp.toPx(), center = c)
                val stroke = 5.dp.toPx()
                // Glow under the filled part of each track.
                drawLine(amber.copy(alpha = 0.25f * upFill * show), c, c.copy(y = c.y - reach * upFill), stroke * 3, androidx.compose.ui.graphics.StrokeCap.Round)
                if (app.openfriday.core.Edition.FULL) drawLine(amber.copy(alpha = 0.25f * sideFill * show), c, c.copy(x = c.x - reach * sideFill), stroke * 3, androidx.compose.ui.graphics.StrokeCap.Round)
                val faint = amber.copy(alpha = 0.3f * show)
                // up track
                drawLine(faint, c, c.copy(y = c.y - reach), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(amber.copy(alpha = (0.35f + 0.65f * upFill) * show), c, c.copy(y = c.y - reach * upFill), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                // side track (to the left: the button is at the right edge)
                if (app.openfriday.core.Edition.FULL) drawLine(faint, c, c.copy(x = c.x - reach), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                if (app.openfriday.core.Edition.FULL) drawLine(amber.copy(alpha = (0.35f + 0.65f * sideFill) * show), c, c.copy(x = c.x - reach * sideFill), stroke, androidx.compose.ui.graphics.StrokeCap.Round)
                // lock pulse around the reached target
                listOf(upOn to androidx.compose.ui.geometry.Offset(c.x, c.y - reach), sideOn to androidx.compose.ui.geometry.Offset(c.x - reach, c.y)).forEach { (on, at) ->
                    if (on > 0.01f) drawCircle(amber.copy(alpha = 0.5f * (1f - on.coerceAtMost(1f)) + 0.25f * on), radius = (22.dp.toPx() + 10.dp.toPx() * on), center = at, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                }
            }
            @Composable
            fun Target(icon: androidx.compose.ui.graphics.vector.ImageVector?, label: String, on: Float, dx: Float, dy: Float, fill: Float) {
                val size = 54.dp + 8.dp * on
                Box(
                    Modifier.size(52.dp).wrapContentSize(unbounded = true)
                        .offset { androidx.compose.ui.unit.IntOffset(dx.toInt(), dy.toInt()) }
                        .graphicsLayer { alpha = show; scaleX = (0.7f + 0.3f * show) * (1f + 0.08f * fill); scaleY = scaleX },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(size).clip(CircleShape)
                            // Solid, so nothing behind (the tab bar) shows through.
                            .background(if (on > 0.5f) deep else androidx.compose.ui.graphics.Color(0xFF161522))
                            .border(2.dp, amber.copy(alpha = 0.6f + 0.4f * maxOf(on, fill)), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (icon != null) Icon(icon, contentDescription = null, tint = if (on > 0.5f) androidx.compose.ui.graphics.Color.White else amber, modifier = Modifier.size(26.dp + 4.dp * on))
                        else androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(app.openfriday.R.drawable.joy_cursor), contentDescription = null, modifier = Modifier.size(26.dp + 4.dp * on).offset(x = 3.dp, y = 3.dp))
                    }
                    // The label shows from the start (so you know where to drag) and brightens on arrival.
                    Text(
                        label, color = if (on > 0.5f) androidx.compose.ui.graphics.Color.White else amber, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                        modifier = Modifier.wrapContentSize(unbounded = true)
                            .offset { androidx.compose.ui.unit.IntOffset(0, with(density) { (-44).dp.roundToPx() }) }
                            .graphicsLayer { alpha = 0.75f + 0.25f * on.coerceIn(0f, 1f); scaleX = 1f + 0.1f * on; scaleY = scaleX }
                            .background(if (on > 0.5f) deep else androidx.compose.ui.graphics.Color(0xFF161522), androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            Target(Icons.Default.Mic, "Voice", upOn, 0f, -reach, upFill)
            if (app.openfriday.core.Edition.FULL) Target(null, "Control", sideOn, -reach, 0f, sideFill)
        }
        Surface(
            shape = CircleShape, color = androidx.compose.ui.graphics.Color.Transparent, shadowElevation = 8.dp,
            modifier = Modifier.size(52.dp)
                .offset { androidx.compose.ui.unit.IntOffset(pos.value.x.toInt(), pos.value.y.toInt()) }
                .graphicsLayer { scaleX = press; scaleY = press }
                .clip(CircleShape)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        pressed = true; pick = null
                        val started = System.currentTimeMillis()
                        var moved = false
                        var longFired = false
                        var release: String? = null
                        while (true) {
                            val ev = withTimeoutOrNull(60) { awaitPointerEvent() }
                            if (ev == null) {
                                // Held still: the targets stay up until the finger moves or lifts (no jump into voice).
                                if (!moved && !longFired && System.currentTimeMillis() - started > 400) {
                                    longFired = true
                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                }
                                continue
                            }
                            val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) {
                                c.consume()
                                // A quick tap opens chat; a hold released in place just springs back.
                                release = pick ?: if (!moved && !longFired) "tap" else null
                                break
                            }
                            val raw = c.position - down.position
                            if (raw.getDistance() > viewConfiguration.touchSlop) moved = true
                            val b = band(raw)
                            scope.launch { pos.snapTo(b) }
                            val now = choose(b)
                            if (now != pick && now != null) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            pick = now
                            c.consume()
                        }
                        val chosen = release
                        val target = when (chosen) {
                            "voice" -> androidx.compose.ui.geometry.Offset(0f, -reach)
                            "skydive" -> androidx.compose.ui.geometry.Offset(-reach, 0f)
                            else -> null
                        }
                        scope.launch {
                            // Into the chosen target, then home; or straight home with a little overshoot.
                            if (target != null) pos.animateTo(target, androidx.compose.animation.core.tween(120))
                            pressed = false; pick = null
                            when (chosen) {
                                "voice" -> onOpen(true)
                                "skydive" -> context.startActivity(PhoneControlSurfaces.startIntent(context))
                                "tap" -> onOpen(false)
                            }
                            pos.animateTo(androidx.compose.ui.geometry.Offset.Zero, androidx.compose.animation.core.spring(0.45f, 500f))
                        }
                    }
                }
                .semantics {
                    contentDescription = "Assistant. Tap to type, drag up to talk" + if (app.openfriday.core.Edition.FULL) ", drag sideways for phone control" else ""
                    customActions = listOfNotNull(
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Voice mode") { onOpen(true); true },
                        androidx.compose.ui.semantics.CustomAccessibilityAction("Phone control") { context.startActivity(PhoneControlSurfaces.startIntent(context)); true }.takeIf { app.openfriday.core.Edition.FULL },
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
    "prices", "price_item" -> "Open Price tracker"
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

            // The button's drag gestures are easy to miss, so both live here too, with a hint until it's dismissed.
            val hints = androidx.compose.runtime.remember { context.getSharedPreferences("hints", android.content.Context.MODE_PRIVATE) }
            var gestureHint by androidx.compose.runtime.remember { mutableStateOf(!hints.getBoolean("friday_gestures", false)) }
            if (gestureHint) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
                Text(if (app.openfriday.core.Edition.FULL) "Tip: drag the Friday button up to talk, or sideways to let Friday use the phone." else "Tip: drag the Friday button up to talk.", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                app.openfriday.ui.common.PillTextButton(onClick = { hints.edit().putBoolean("friday_gestures", true).apply(); gestureHint = false }) { Text("Got it") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                app.openfriday.ui.common.GlassChip(onClick = { startListening() }, label = { Text("Voice") }, leadingIcon = { Icon(Icons.Filled.Mic, null, Modifier.size(18.dp)) }, shape = RoundedCornerShape(50))
                if (app.openfriday.core.Edition.FULL) app.openfriday.ui.common.GlassChip(onClick = { onDismiss(); context.startActivity(PhoneControlSurfaces.startIntent(context)) },
                    label = { Text("Control phone") }, leadingIcon = { Icon(androidx.compose.material.icons.Icons.Outlined.TouchApp, null, Modifier.size(18.dp)) }, shape = RoundedCornerShape(50))
            }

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
