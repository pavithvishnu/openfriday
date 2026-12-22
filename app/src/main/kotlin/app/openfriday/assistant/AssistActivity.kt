package app.openfriday.assistant

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.ui.MainActivity
import app.openfriday.ui.common.LocalHideAmounts
import app.openfriday.ui.theme.OpenfridayTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * The quick assistant: opened by the phone's digital assistant gesture, the voice command button or the Ask tile.
 * It shows only the Friday sheet over whatever is on screen, so it doesn't ask for the app lock unless that's switched on in Settings. Opening any
 * screen from an answer goes through MainActivity, which still asks. On the lock screen the phone must be
 * unlocked first.
 */
@AndroidEntryPoint
class AssistActivity : FragmentActivity() {
    @Inject lateinit var settingsRepo: SettingsRepository
    @Inject lateinit var lock: app.openfriday.core.security.AppLockManager

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val km = getSystemService(KeyguardManager::class.java)
        if (km.isKeyguardLocked) km.requestDismissKeyguard(this, null)
        setContent {
            val s by settingsRepo.settings.collectAsState(initial = null)
            val settings = s ?: return@setContent
            // Like the app itself: hidden from screenshots, screen sharing and the recent apps view.
            androidx.compose.runtime.LaunchedEffect(settings.blockScreenshots) {
                if (settings.blockScreenshots) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
            }
            val locked by lock.locked.collectAsState()
            OpenfridayTheme(mode = settings.themeMode, dynamic = settings.dynamicColour) {
                CompositionLocalProvider(LocalHideAmounts provides settings.hideAmounts) {
                    if (settings.appLockEnabled && settings.lockAssistant && locked) app.openfriday.ui.LockScreen(onUnlocked = lock::unlock)
                    else AssistantSheet(
                        startVoice = !intent.getBooleanExtra(EXTRA_SHARED, false),
                        onNavigate = { route ->
                            startActivity(
                                Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, route)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                            )
                            finish()
                        },
                        onDismiss = { finish() },
                    )
                }
            }
        }
    }

    companion object { const val EXTRA_SHARED = "shared" }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }
}
