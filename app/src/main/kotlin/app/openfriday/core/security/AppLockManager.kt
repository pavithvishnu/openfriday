package app.openfriday.core.security

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.openfriday.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Locks the app on cold start and after it has been in the background longer than the timeout. */
@Singleton
class AppLockManager @Inject constructor(private val settings: SettingsRepository) : DefaultLifecycleObserver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _locked = MutableStateFlow(true)
    val locked: StateFlow<Boolean> = _locked
    private var backgroundedAt: Long? = null

    fun start() {
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        scope.launch { if (!settings.current().appLockEnabled) _locked.value = false }
    }

    override fun onStop(owner: LifecycleOwner) {
        backgroundedAt = System.currentTimeMillis()
    }

    override fun onStart(owner: LifecycleOwner) {
        val since = backgroundedAt ?: return
        backgroundedAt = null
        scope.launch {
            val s = settings.current()
            if (s.appLockEnabled && System.currentTimeMillis() - since >= s.lockTimeoutSeconds * 1000L) {
                _locked.value = true
            }
        }
    }

    fun unlock() {
        _locked.value = false
    }

    suspend fun refreshForSettings() {
        if (!settings.settings.first().appLockEnabled) _locked.value = false
    }
}
