package app.openfriday.watch

import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Favourite SmartThings devices and scenes, sent through the phone. */
@Composable
fun DevicesScreen() {
    val s by SummaryStore.summary.collectAsState()
    val ack by SummaryStore.ack.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    val state = rememberScalingLazyListState()
    LaunchedEffect(ack) { ack?.let { status = it; SummaryStore.ack.value = null; delay(1500); PhoneLink.requestSync(context) } }

    ScreenScaffold(scrollState = state) { pad ->
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth(), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp)) {
            item { Header("Home") }
            status?.let { item { StatusPill(it) } }
            s?.scenes.orEmpty().forEach { sc ->
                item { GlassChip(sc.name, secondary = "Scene", icon = Icons.Rounded.AutoAwesome, onClick = { status = "Running…"; scope.launch { if (!PhoneLink.scene(context, sc.id)) status = "Phone not reachable" } }) }
            }
            s?.devices.orEmpty().forEach { d ->
                item {
                    GlassChip(
                        d.name, secondary = d.state, selected = d.on == true,
                        onClick = if (d.on != null) ({ status = "Sending…"; scope.launch { if (!PhoneLink.toggle(context, d.id)) status = "Phone not reachable" } }) else null,
                        trailing = d.on?.let { on -> { GlossyToggle(on) } },
                    )
                }
            }
            if (s?.devices.isNullOrEmpty()) {
                item { StatusPill("Star devices on the phone's Home tab to show them here.") }
            }
        }
    }
}

/** Speak a question; the phone's assistant answers. */
@Composable
fun AskScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val answer by SummaryStore.answer.collectAsState()
    var question by rememberSaveable { mutableStateOf<String?>(null) }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    val state = rememberScalingLazyListState()
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val text = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (r.resultCode == Activity.RESULT_OK && !text.isNullOrBlank()) {
            question = text
            SummaryStore.answer.value = null
            status = "Thinking…"
            scope.launch { if (!PhoneLink.ask(context, text)) status = "Phone not reachable" }
        }
    }
    fun listen() = runCatching {
        speech.launch(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Openfriday"),
        )
    }.onFailure { status = "Speech input isn't available" }

    LaunchedEffect(Unit) { if (question == null) listen() }
    // Spoken answers through the watch speaker (or connected earbuds), unless turned off.
    val prefs = remember { context.getSharedPreferences("ask", android.content.Context.MODE_PRIVATE) }
    var speakOn by remember { mutableStateOf(prefs.getBoolean("speak", true)) }
    val tts = remember { arrayOfNulls<android.speech.tts.TextToSpeech>(1) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        tts[0] = android.speech.tts.TextToSpeech(context) { ok -> if (ok == android.speech.tts.TextToSpeech.SUCCESS) tts[0]?.language = java.util.Locale("en", "IN") }
        onDispose { tts[0]?.shutdown() }
    }
    LaunchedEffect(answer) {
        if (answer != null) status = null
        val a = answer
        if (a != null && question != null && speakOn) tts[0]?.speak(a.take(300), android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "answer")
    }

    ScreenScaffold(scrollState = state) { pad ->
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth(), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp)) {
            item { Header("Ask Friday") }
            question?.let { q -> item { Text("“$q”", style = MaterialTheme.typography.labelMedium, color = Brand.Cyan, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) } }
            status?.let { item { StatusPill(it) } }
            answer?.takeIf { question != null }?.let { a ->
                item {
                    Text(a, color = androidx.compose.ui.graphics.Color.White, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                            .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.12f)).padding(10.dp))
                }
            }
            item { PillButton(if (question == null) "Speak" else "Ask again", onClick = { tts[0]?.stop(); listen() }) }
            item {
                GlassChip("Spoken answers", icon = Icons.AutoMirrored.Rounded.VolumeUp, onClick = { speakOn = !speakOn; prefs.edit().putBoolean("speak", speakOn).apply(); if (!speakOn) tts[0]?.stop() },
                    trailing = { GlossyToggle(speakOn) })
            }
        }
    }
}

/** Runs a toggle or scene from the Home tile, shows the result, then closes. */
@Composable
fun RunScreen(action: String) {
    val context = LocalContext.current
    val ack by SummaryStore.ack.collectAsState()
    var status by rememberSaveable { mutableStateOf("Sending…") }
    LaunchedEffect(action) {
        SummaryStore.ack.value = null
        val ok = when {
            action.startsWith("toggle:") -> PhoneLink.toggle(context, action.removePrefix("toggle:"))
            action.startsWith("scene:") -> PhoneLink.scene(context, action.removePrefix("scene:"))
            else -> false
        }
        if (!ok) status = "Phone not reachable"
        delay(6000)
        (context as? Activity)?.finish()
    }
    LaunchedEffect(ack) {
        ack?.let { status = it; SummaryStore.ack.value = null; PhoneLink.requestSync(context); delay(1500); (context as? Activity)?.finish() }
    }
    ScreenScaffold { pad ->
        androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().padding(pad).padding(24.dp)) { StatusPill(status) }
    }
}


/** Habits with streaks; tap to tick today (sent to the phone, which keeps the list). */
@Composable
fun HabitsScreen() {
    val s by SummaryStore.summary.collectAsState()
    val ack by SummaryStore.ack.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    val state = rememberScalingLazyListState()
    LaunchedEffect(ack) { ack?.let { status = it; SummaryStore.ack.value = null; delay(1200); PhoneLink.requestSync(context) } }
    ScreenScaffold(scrollState = state) { pad ->
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth(), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(5.dp)) {
            item { Header("Habits") }
            status?.let { item { StatusPill(it) } }
            s?.habits.orEmpty().forEach { h ->
                item {
                    GlassChip(
                        h.name, secondary = if (h.streak > 0) "🔥 ${h.streak} days" else if (h.dueToday) "Due today" else "Rest day",
                        selected = h.doneToday,
                        onClick = { status = "Sending…"; scope.launch { if (!PhoneLink.habit(context, h.id)) status = "Phone not reachable" } },
                        trailing = { GlossyToggle(h.doneToday) },
                    )
                }
            }
        }
    }
}
