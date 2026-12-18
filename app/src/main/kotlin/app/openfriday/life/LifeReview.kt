package app.openfriday.life

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CurrencyRupee
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.PieChart
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import app.openfriday.assistant.Smarts
import app.openfriday.ui.common.Note
import app.openfriday.ui.common.Page
import app.openfriday.ui.common.Tile
import app.openfriday.ui.common.TileColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LifeReviewViewModel @Inject constructor(private val smarts: Smarts) : ViewModel() {
    val lines = MutableStateFlow<List<Smarts.ReviewLine>?>(null)
    init { viewModelScope.launch { lines.value = runCatching { smarts.weekReview() }.getOrDefault(emptyList()) } }
}

/** This week so far against last week: money, sleep, steps, workouts, habits, mood, journal and goals. */
@Composable
fun LifeReviewScreen(nav: NavController, vm: LifeReviewViewModel = hiltViewModel()) {
    val lines by vm.lines.collectAsState()
    val palette = listOf(TileColors.Blue, TileColors.Purple, TileColors.Green, TileColors.Teal, TileColors.Orange, TileColors.Pink, TileColors.Indigo, TileColors.Sky)
    Page("Week in review", nav) {
        item { Note("Monday to today, compared with the same days last week. Worked out on this phone; nothing is sent anywhere.") }
        val l = lines
        if (l == null) item { Text("Adding up your week…") }
        else {
            // Money and goals get full-width tiles; the small stats sit two to a row.
            val wide = l.filter { it.label == "Spent" || it.label.startsWith("Goal") || it.label == "Top category" }
            val small = l - wide.toSet()
            var colour = 0
            fun next() = palette[colour++ % palette.size]
            items(wide.map { it to next() }) { (r, c) -> ReviewTile(r, c, Modifier.fillMaxWidth()) }
            items(small.chunked(2).map { row -> row.map { it to next() } }) { row ->
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                    row.forEach { (r, c) -> ReviewTile(r, c, Modifier.weight(1f)) }
                    if (row.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

private fun iconFor(label: String) = when {
    label == "Spent" -> Icons.Outlined.CurrencyRupee
    label == "Top category" -> Icons.Outlined.PieChart
    label == "Sleep" -> Icons.Outlined.Bedtime
    label == "Steps" -> Icons.AutoMirrored.Outlined.DirectionsWalk
    label == "Workouts" -> Icons.Outlined.FitnessCenter
    label == "Habits" -> Icons.Outlined.LocalFireDepartment
    label == "Mood" -> Icons.Outlined.Mood
    label == "Journal" -> Icons.Outlined.EditNote
    else -> Icons.Outlined.Flag
}

@Composable
private fun ReviewTile(r: Smarts.ReviewLine, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Tile(modifier, title = r.label, color = color, art = iconFor(r.label)) {
        Text(r.value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 2)
        r.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2) }
    }
}
