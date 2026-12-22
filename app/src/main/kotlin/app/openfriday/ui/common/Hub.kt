package app.openfriday.ui.common

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.TopAppBar as MaterialTopAppBar

/** One tab of a [Hub]: the page's old route, its label, and the page itself. */
class HubTab(val route: String, val label: String, val content: @Composable () -> Unit)

private class HubState(val title: String, val tabs: List<HubTab>, val selected: String, val select: (String) -> Unit)

private val LocalHub = compositionLocalOf<HubState?> { null }

/**
 * Several related pages shown as one, with a row of tabs under the title. Each page keeps its own buttons, and every
 * old route opens the hub on the matching tab, so notifications, the watch and Friday's answers still land in the right place.
 */
@Composable
fun Hub(title: String, start: String, tabs: List<HubTab>) {
    var selected by rememberSaveable { mutableStateOf(start) }
    val tab = tabs.firstOrNull { it.route == selected } ?: tabs.first()
    CompositionLocalProvider(LocalHub provides HubState(title, tabs, tab.route) { selected = it }) {
        key(tab.route) { tab.content() }
    }
}

/** The app's top bar: Material's, except that inside a [Hub] it shows the hub's title and its tabs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FridayTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
) {
    val hub = LocalHub.current
    if (hub == null) {
        MaterialTopAppBar(title = title, modifier = modifier, navigationIcon = navigationIcon, actions = actions, colors = colors)
        return
    }
    Column(modifier) {
        MaterialTopAppBar(title = { Text(hub.title) }, navigationIcon = navigationIcon, actions = actions, colors = colors)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            hub.tabs.forEach { t -> GlossyFilterChip(t.route == hub.selected, { hub.select(t.route) }, label = { Text(t.label) }) }
        }
    }
}
