package app.openfriday.life

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.assistant.LifeNode
import app.openfriday.assistant.NodeKind
import app.openfriday.assistant.RecallQuery
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.parsing.Money
import app.openfriday.ui.common.GlassField
import app.openfriday.ui.common.Group
import app.openfriday.ui.common.KeyValue
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.PillTextButton
import app.openfriday.ui.settings.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class RecallViewModel @Inject constructor(
    private val recall: LifeRecall,
    private val log: PlaceLog,
    private val settings: SettingsRepository,
) : ViewModel() {
    val answer = MutableStateFlow<LifeRecall.Answer?>(null)
    val hidden = MutableStateFlow(true)
    val logOn = MutableStateFlow(log.enabled)
    val stays = MutableStateFlow(log.all().size)

    fun ask(q: String) = viewModelScope.launch {
        hidden.value = settings.current().hideAmounts
        val t = q.trim().lowercase()
        // A bare name ("Goa", "Ravi") looks up everything about it.
        val query = RecallQuery.parse(t, LocalDate.now()) ?: RecallQuery.period(t, LocalDate.now()) ?: RecallQuery.Subject(t.trimEnd('?'))
        answer.value = runCatching { recall.answer(query) }.getOrNull()?.let { if (it.text == null) it.copy(text = "I couldn't find anything about that.") else it }
            ?: LifeRecall.Answer("That didn't work. Try another way of asking.", emptyList())
    }

    fun setLog(on: Boolean) { log.enabled = on; logOn.value = on; if (on) viewModelScope.launch { runCatching { log.note() }; stays.value = log.all().size } }
    fun clearLog() { log.clear(); stays.value = 0 }
}

/** "What happened during my last trip to Goa?" with the expenses, events, places and notes behind the answer. */
@Composable
fun RecallScreen(nav: NavController, start: String?, vm: RecallViewModel = hiltViewModel()) {
    var q by rememberSaveable { mutableStateOf(start.orEmpty()) }
    val answer by vm.answer.collectAsState()
    val hidden by vm.hidden.collectAsState()
    val logOn by vm.logOn.collectAsState()
    val stays by vm.stays.collectAsState()
    LaunchedEffect(start) { if (!start.isNullOrBlank()) vm.ask(start) }
    Page("Look back", nav) {
        item {
            GlassField(
                q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("A trip, a day, a person or a place") },
                trailingIcon = { IconButton(onClick = { if (q.isNotBlank()) vm.ask(q) }) { Icon(Icons.Outlined.Search, "Look up") } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { if (q.isNotBlank()) vm.ask(q) }),
            )
        }
        val a = answer
        if (a == null) item { Note("Try \"my last trip to Goa\", \"last weekend\", \"12 December\" or someone's name. It joins your expenses, calendar, bookings, places, journal, workouts and documents, on this phone.") }
        else {
            item { Text(a.text.orEmpty(), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyLarge) }
            NodeKind.entries.forEach { k ->
                val list = a.nodes.filter { it.kind == k }.sortedBy { it.start }
                if (list.isNotEmpty()) item(key = k.name) {
                    Group("${k.plural} (${list.size})") {
                        Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) { list.take(30).forEach { NodeRow(it, hidden) } }
                    }
                }
            }
        }
        item {
            Group("City log") {
                SwitchRow("Remember which city I'm in", "Notes the city every few hours, never the exact spot. Android looks up the city's name. Encrypted on this phone.", logOn) { vm.setLog(it) }
                if (stays > 0) PillTextButton(onClick = { vm.clearLog() }, modifier = Modifier.padding(horizontal = 12.dp)) { Text("Clear the city log") }
            }
        }
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

@Composable
private fun NodeRow(n: LifeNode, hidden: Boolean) {
    val dated = n.kind !in setOf(NodeKind.PERSON, NodeKind.PLACE, NodeKind.DEVICE)
    val right = n.amountPaise?.let { if (hidden) "₹•••" else Money.formatInr(it, false) }
    val label = (if (n.kind == NodeKind.JOURNAL) n.text.take(160) else n.title) + if (dated && n.start != null) "\n" + n.start!!.format(dayFmt) else ""
    KeyValue(label, right.orEmpty())
}
