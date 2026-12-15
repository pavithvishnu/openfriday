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

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var lock: AppLockManager
    @Inject lateinit var settingsRepo: SettingsRepository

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
            OpenfridayTheme {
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when {
            intent?.action == ACTION_ADD_EXPENSE -> pendingRoute.value = "add"
            intent?.getStringExtra(EXTRA_ROUTE) != null -> pendingRoute.value = intent.getStringExtra(EXTRA_ROUTE)
        }
    }

    companion object {
        const val ACTION_ADD_EXPENSE = "app.openfriday.action.ADD_EXPENSE"
        const val EXTRA_ROUTE = "route"
    }
}

