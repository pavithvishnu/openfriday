package app.openfriday.home.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.core.db.DeviceEntity
import app.openfriday.home.DeviceKind
import app.openfriday.home.StCommand
import app.openfriday.home.data.HomeRepository
import app.openfriday.home.data.SmartThingsAuthException
import app.openfriday.wear.WatchSync
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    val repo: HomeRepository,
    private val watch: WatchSync,
) : ViewModel() {
    val connected = MutableStateFlow(repo.hasToken())
    val devices = repo.devices.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val scenes = repo.scenes.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val tokenSetAt = repo.tokenSetAt.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val lastError = repo.lastError.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
    /** A command waiting for the person to confirm (unlocking a door). */
    val pendingConfirm = MutableStateFlow<Pair<DeviceEntity, StCommand>?>(null)
    private var polling: Job? = null

    fun connect(token: String) = viewModelScope.launch {
        busy.value = true
        repo.setToken(token)
        val r = runCatching { repo.sync() }
        busy.value = false
        r.onSuccess { n -> connected.value = true; message.value = "Connected: $n devices."; runCatching { watch.push() } }
            .onFailure { connected.value = repo.hasToken(); syncError(it) }
    }

    fun disconnect() = viewModelScope.launch { repo.setToken(null); connected.value = false }

    fun sync() = viewModelScope.launch {
        busy.value = true
        runCatching { repo.sync() }.onFailure { syncError(it) }.onSuccess { runCatching { watch.push() } }
        busy.value = false
    }

    /** Refreshes device status every 20 seconds while the Home tab is visible. */
    fun startPolling() {
        if (polling?.isActive == true || !connected.value) return
        polling = viewModelScope.launch {
            if (repo.lastSync() == null || devices.value.isEmpty()) runCatching { repo.sync() }
            while (isActive) {
                runCatching { repo.refreshStatus(devices.value.map { it.id }) }.onFailure { if (it is SmartThingsAuthException) return@launch }
                delay(20_000)
            }
        }
    }

    fun stopPolling() { polling?.cancel(); polling = null }

    fun send(d: DeviceEntity, c: StCommand, confirmed: Boolean = false) {
        if (!confirmed && app.openfriday.home.Capabilities.isSensitive(c)) { pendingConfirm.value = d to c; return }
        pendingConfirm.value = null
        viewModelScope.launch {
            runCatching { repo.command(d.id, c) }.onFailure { message.value = errorText(it) }
        }
    }

    fun runScene(id: String, name: String) = viewModelScope.launch {
        runCatching { repo.runScene(id) }.onSuccess { message.value = "Ran $name." }.onFailure { message.value = errorText(it) }
    }

    fun toggleFavourite(d: DeviceEntity) = viewModelScope.launch { repo.setFavourite(d.id, !d.favourite); runCatching { watch.push() } }
    fun toggleSceneFavourite(id: String, fav: Boolean) = viewModelScope.launch { repo.setSceneFavourite(id, !fav); runCatching { watch.push() } }

    fun status(d: DeviceEntity) = repo.status(d)
    fun kind(d: DeviceEntity): DeviceKind = repo.kind(d)
    fun caps(d: DeviceEntity) = repo.capabilities(d)

    /** Background syncs: the token card at the top already explains a refused token, so no pop-up for that. */
    private fun syncError(t: Throwable) { if (t !is SmartThingsAuthException) message.value = errorText(t) }

    private fun errorText(t: Throwable) = when (t) {
        is SmartThingsAuthException -> "SmartThings didn't accept the token. Personal tokens expire after 24 hours: create a new one."
        else -> "Couldn't reach SmartThings: ${t.message}"
    }
}
