package app.openfriday.agents

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.assistant.AgentDomain
import app.openfriday.assistant.ContextPolicy
import app.openfriday.assistant.Redactor
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.ui.common.Group
import app.openfriday.ui.common.GroupDivider
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.settings.SwitchRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AgentsViewModel @Inject constructor(
    private val friday: FridayCoordinator,
    private val prefs: AgentPrefs,
    private val settings: SettingsRepository,
) : ViewModel() {
    /** [knows] = what it reads now, [hears] = what the others tell it, [canTell] = who may hear from it. */
    data class Card(val domain: AgentDomain, val knows: List<String>, val hears: List<String>, val canTell: List<AgentDomain>, val shares: Boolean)

    val cards = MutableStateFlow<List<Card>>(emptyList())

    fun refresh() = viewModelScope.launch {
        val hide = settings.current().hideAmounts
        cards.value = AgentDomain.entries.map { d ->
            Card(
                d, friday.facts(d).map { if (hide) Redactor.hideAmounts(it.text) else it.text }, friday.sharedWith(d),
                AgentDomain.entries.filter { ContextPolicy.keys(it, d).isNotEmpty() }, prefs.shares(d),
            )
        }
    }

    fun setShares(d: AgentDomain, on: Boolean) { prefs.setShares(d, on); refresh() }
}

/** Friday's four agents: what each one reads right now, and what they tell each other. */
@Composable
fun AgentsScreen(nav: NavController, vm: AgentsViewModel = hiltViewModel()) {
    val cards by vm.cards.collectAsState()
    LaunchedEffect(Unit) { vm.refresh() }
    Page("Friday's agents", nav) {
        item {
            Note("Four specialists answer questions about you. Each reads only its own area. They can pass each other a few plain words, like \"last night's sleep was short\", never amounts or readings. All of it stays on this phone.",
                Modifier.padding(horizontal = 4.dp))
        }
        cards.forEach { c ->
            item(key = c.domain.name) {
                Group(c.domain.label) {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(c.domain.does, style = MaterialTheme.typography.bodyLarge)
                        if (c.knows.isEmpty()) Note("Nothing to read yet.")
                        c.knows.forEach { Note("• $it") }
                        if (c.hears.isNotEmpty()) Text("Told by the others: " + c.hears.joinToString("; "), style = MaterialTheme.typography.bodySmall)
                    }
                    GroupDivider()
                    SwitchRow("Can tell the others", "May pass a few words to " + c.canTell.joinToString(" and ") { it.label.lowercase() }, c.shares) { vm.setShares(c.domain, it) }
                }
            }
        }
    }
}
