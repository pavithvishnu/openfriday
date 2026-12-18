package app.openfriday.life

import androidx.compose.foundation.layout.Column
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
        else items(l.withIndex().toList()) { (i, r) ->
            Tile(Modifier.fillMaxWidth(), title = r.label, color = palette[i % palette.size]) {
                Column {
                    Text(r.value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                    r.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}
