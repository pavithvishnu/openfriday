package app.openfriday.watch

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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth()) {
            item { ListHeader { Text("Home") } }
            status?.let { item { Text(it, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) } }
            s?.scenes.orEmpty().forEach { sc ->
                item {
                    Button(onClick = { status = "Running…"; scope.launch { if (!PhoneLink.scene(context, sc.id)) status = "Phone not reachable" } },
                        modifier = Modifier.fillMaxWidth(), label = { Text(sc.name) }, secondaryLabel = { Text("Scene") })
                }
            }
            s?.devices.orEmpty().forEach { d ->
                item {
                    SwitchButton(
                        checked = d.on == true,
                        onCheckedChange = { status = "Sending…"; scope.launch { if (!PhoneLink.toggle(context, d.id)) status = "Phone not reachable" } },
                        enabled = d.on != null,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(d.name, maxLines = 1) },
                        secondaryLabel = { Text(d.state, maxLines = 1) },
                    )
                }
            }
            if (s?.devices.isNullOrEmpty()) {
                item { Text("Star devices on the phone's Home tab to show them here.", textAlign = TextAlign.Center, modifier = Modifier.padding(8.dp)) }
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
    LaunchedEffect(answer) { if (answer != null) status = null }

    ScreenScaffold(scrollState = state) { pad ->
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth()) {
            question?.let { q -> item { Text("“$q”", style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) } }
            status?.let { item { Text(it, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) } }
            answer?.takeIf { question != null }?.let { a -> item { Text(a, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(4.dp)) } }
            item { Button(onClick = { listen() }, modifier = Modifier.fillMaxWidth(), label = { Text(if (question == null) "Speak" else "Ask again") }) }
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
        Text(status, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(pad).padding(24.dp))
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
        ScalingLazyColumn(state = state, contentPadding = pad, modifier = Modifier.fillMaxWidth()) {
            item { ListHeader { Text("Habits") } }
            status?.let { item { Text(it, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) } }
            s?.habits.orEmpty().forEach { h ->
                item {
                    SwitchButton(
                        checked = h.doneToday,
                        onCheckedChange = { status = "Sending…"; scope.launch { if (!PhoneLink.habit(context, h.id)) status = "Phone not reachable" } },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(h.name) },
                        secondaryLabel = { Text(if (h.streak > 0) "🔥 ${h.streak} days" else if (h.dueToday) "Due today" else "Rest day") },
                    )
                }
            }
        }
    }
}
