package app.openfriday.ui.common

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** "Deleted. Undo" for any screen or view model: one bar for the whole app, shown by [UndoHost]. */
object Undo {
    internal data class Offer(val message: String, val restore: suspend () -> Unit)

    internal val offers = MutableSharedFlow<Offer>(extraBufferCapacity = 8)

    /** Its own scope, so an undo still works after the screen that offered it has closed. */
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Call after deleting; [restore] puts the item back. */
    fun offer(message: String, restore: suspend () -> Unit) { offers.tryEmit(Offer(message, restore)) }
}

@Composable
fun UndoHost() {
    val state = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        Undo.offers.collectLatest { o ->
            if (state.showSnackbar(o.message, "Undo", withDismissAction = false, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
                Undo.scope.launch { runCatching { o.restore() } }
        }
    }
    FridaySnackbarHost(state)
}
