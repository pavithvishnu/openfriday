package app.openfriday.expenses.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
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
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.expenses.capture.ReviewItem
import app.openfriday.expenses.capture.ReviewQueue
import app.openfriday.expenses.capture.TransactionIngestor
import app.openfriday.ui.common.EmptyState
import app.openfriday.ui.common.GlassButton
import app.openfriday.ui.common.GlossyButton
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.dateTimeFormat
import app.openfriday.ui.common.money
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ReviewQueueViewModel @Inject constructor(val queue: ReviewQueue, private val ingestor: TransactionIngestor) : ViewModel() {
    fun add(i: ReviewItem) = viewModelScope.launch { queue.remove(i.id)?.let { ingestor.ingest(it.toParsed(), quiet = true, checked = true) } }
    fun ignore(i: ReviewItem) { queue.remove(i.id) }
}

/** "Payments to check": payments Friday parsed but wasn't sure about. Nothing here counts in spending until added. */
@Composable
fun ReviewQueueScreen(nav: NavController, vm: ReviewQueueViewModel = hiltViewModel()) {
    val items by vm.queue.items.collectAsState()
    Page("Payments to check", nav) {
        item {
            Text(
                "These looked like payments, but something was unclear, so they aren't in your spending yet. Add the real ones; ignore the rest.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        if (items.isEmpty()) item { EmptyState("Nothing to check. Unclear payments show up here instead of going straight into your spending.") }
        items(items, key = { it.id }) { i ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        (if (i.direction == "CREDIT") "+ " else "− ") + money(i.amountPaise, showPaise = true) + (i.counterparty?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    )
                    val where = listOfNotNull(i.bank?.lowercase()?.replaceFirstChar { it.uppercase() }, i.last4?.let { "••$it" }, i.upiId).joinToString(" ")
                    Text(
                        listOf(where, java.time.Instant.ofEpochMilli(i.occurredAt).atZone(java.time.ZoneId.systemDefault()).format(dateTimeFormat), "from ${i.source.lowercase()} ${i.origin}")
                            .filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("Unclear: " + i.doubts.joinToString("; "), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlossyButton(onClick = { vm.add(i) }) { Text("Add to spending") }
                        GlassButton(onClick = { vm.ignore(i) }) { Text("Ignore") }
                    }
                }
            }
        }
    }
}
