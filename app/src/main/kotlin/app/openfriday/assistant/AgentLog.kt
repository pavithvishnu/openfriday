package app.openfriday.assistant

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.navigation.NavController
import app.openfriday.core.security.SecureStore
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.Page
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** One phone-control task: what was asked, each tap and type, and how it ended. Kept encrypted on the phone only. */
@Serializable
data class AgentRun(val at: Long, val goal: String, val model: String, val steps: List<String>, val result: String)

@Singleton
class AgentLog @Inject constructor(private val store: SecureStore) {
    private val _runs = MutableStateFlow(load())
    val runs: StateFlow<List<AgentRun>> = _runs

    private fun load() = runCatching { store.list(KEY, AgentRun.serializer()) }.getOrDefault(emptyList())

    fun add(run: AgentRun) {
        _runs.value = store.update(KEY, AgentRun.serializer()) { (listOf(run) + it).take(MAX) }
    }

    fun clear() { store.save(KEY, AgentRun.serializer(), emptyList()); _runs.value = emptyList() }

    /** "What did you do?": the last task in one sentence. */
    fun lastSummary(): String? = _runs.value.firstOrNull()?.let { r ->
        val acts = r.steps.filter { it.startsWith("tapped") || it.startsWith("typed") || it.startsWith("opened") }
        "Last time you asked me to ${r.goal.removePrefix("to ").trimEnd('.')}. I " +
            (if (acts.isEmpty()) "didn't tap anything" else acts.takeLast(4).joinToString(", ")) + ". " + r.result
    }

    companion object { private const val KEY = "agent_log"; private const val MAX = 30 }
}

@HiltViewModel
class AgentLogViewModel @Inject constructor(val log: AgentLog) : ViewModel()

@Composable
fun AgentLogScreen(nav: NavController, vm: AgentLogViewModel = hiltViewModel()) {
    val runs by vm.log.runs.collectAsState()
    val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM, h:mm a")
    Page("What Friday did", nav, actions = {
        if (runs.isNotEmpty()) IconButton(onClick = { vm.log.clear() }) { Icon(Icons.Outlined.Delete, "Clear the log") }
    }) {
        if (runs.isEmpty()) item { EmptyState("Every time Friday uses apps for you, each tap and everything it typed is listed here. Nothing yet.") }
        items(runs) { r ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(r.goal, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        java.time.Instant.ofEpochMilli(r.at).atZone(java.time.ZoneId.systemDefault()).format(fmt) + " · " + r.model,
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    r.steps.forEachIndexed { i, s -> Text("${i + 1}. $s", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
                    Text(r.result, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}
