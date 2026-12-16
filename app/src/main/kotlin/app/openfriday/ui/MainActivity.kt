package app.openfriday.ui

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import app.openfriday.core.security.AppLockManager
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.ui.common.LocalHideAmounts
import app.openfriday.ui.theme.OpenfridayTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var lock: AppLockManager
    @Inject lateinit var settingsRepo: SettingsRepository
    @Inject lateinit var voice: app.openfriday.assistant.Voice
    @Inject lateinit var wakeModel: app.openfriday.assistant.WakeModel
    @Inject lateinit var cameras: app.openfriday.home.camera.Cameras

    /** A screen to open, from a notification, the widget or the quick settings tile. */
    private val pendingRoute = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent {
            val settings by settingsRepo.settings.collectAsState(initial = null)
            val locked by lock.locked.collectAsState()
            val route by pendingRoute.collectAsState()
            val s = settings
            LaunchedEffect(s?.blockScreenshots) {
                if (s?.blockScreenshots != false) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            OpenfridayTheme(mode = s?.themeMode ?: app.openfriday.core.settings.ThemeMode.SYSTEM, dynamic = s?.dynamicColour ?: true) {
                CompositionLocalProvider(LocalHideAmounts provides (s?.hideAmounts ?: false)) {
                    when {
                        s == null -> Unit
                        locked && s.appLockEnabled -> LockScreen(onUnlocked = lock::unlock)
                        else -> AppRoot(
                            settings = s,
                            pendingRoute = route,
                            onRouteHandled = { pendingRoute.value = null },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        runCatching { cameras.syncService() }
        // The wake word can only start its microphone while the app is visible (also after a reboot).
        lifecycleScope.launch {
            if (voice.prefs.first().wakeWord && wakeModel.isReady() && app.openfriday.assistant.WakeWordService.hasMic(this@MainActivity)) {
                app.openfriday.assistant.WakeWordService.start(this@MainActivity)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when {
            intent?.action == ACTION_ADD_EXPENSE -> pendingRoute.value = "add"
            intent?.action == Intent.ACTION_ASSIST || intent?.action == Intent.ACTION_VOICE_COMMAND -> pendingRoute.value = "assistant?voice=1"
            intent?.getStringExtra(EXTRA_ROUTE) != null -> pendingRoute.value = intent.getStringExtra(EXTRA_ROUTE)
        }
    }

    companion object {
        const val ACTION_ADD_EXPENSE = "app.openfriday.action.ADD_EXPENSE"
        const val EXTRA_ROUTE = "route"
    }
}

