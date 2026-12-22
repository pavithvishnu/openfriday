package app.openfriday.assistant

import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.core.security.SecureStore
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.SectionCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** One request to a cloud model, exactly as it left the phone (after names and secrets were masked). */
@Serializable
data class Sent(val at: Long, val to: String, val what: String, val text: String, val turns: Int = 0, val tools: List<String> = emptyList())

/** Everything sent to a cloud model, so the person can check it. Encrypted, on the phone only, newest 150. */
@Singleton
class SentLog @Inject constructor(private val store: SecureStore) {
    fun all(): List<Sent> = store.list(KEY, Sent.serializer()).asReversed()

    fun add(s: Sent) { runCatching { store.update(KEY, Sent.serializer()) { (it + s.copy(text = s.text.take(1500))).takeLast(150) } } }

    fun clear() = store.save(KEY, Sent.serializer(), emptyList())

    private companion object { const val KEY = "sent_log" }
}

@HiltViewModel
class SentLogViewModel @Inject constructor(private val log: SentLog) : ViewModel() {
    val items = MutableStateFlow<List<Sent>?>(null)
    init { viewModelScope.launch(Dispatchers.IO) { items.value = log.all() } }
    fun clear() = viewModelScope.launch(Dispatchers.IO) { log.clear(); items.value = emptyList() }
}

private val sentTime = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)

@Composable
fun SentLogScreen(nav: NavController, vm: SentLogViewModel = hiltViewModel()) {
    val list by vm.items.collectAsState()
    Page("What was sent", nav, actions = {
        if (!list.isNullOrEmpty()) IconButton(onClick = { vm.clear() }) { Icon(Icons.Outlined.Delete, "Clear the list") }
    }) {
        item { Note("Every question or screen that went to a cloud AI, exactly as it left the phone. Your name, codes, card numbers and keys are masked first. This list stays on the phone.") }
        val l = list ?: return@Page
        if (l.isEmpty()) item { EmptyState("Nothing has been sent to a cloud AI yet.") }
        items(l) { s ->
            SectionCard {
                Text("${s.what} · ${s.to}", fontWeight = FontWeight.SemiBold)
                Note(Instant.ofEpochMilli(s.at).atZone(ZoneId.systemDefault()).format(sentTime) +
                    (if (s.turns > 0) " · with ${s.turns} earlier cloud answer${if (s.turns == 1) "" else "s"}" else "") +
                    (if (s.tools.isNotEmpty()) " · used ${s.tools.distinct().joinToString()}" else ""))
                Text(s.text, style = MaterialTheme.typography.bodySmall, maxLines = 12, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
