package app.openfriday.assistant.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.openfriday.home.data.HomeRepository
import app.openfriday.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

@SuppressLint("StartActivityAndCollapseDeprecated")
private fun TileService.open(route: String) {
    val intent = Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, route)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startActivityAndCollapse(PendingIntent.getActivity(this, route.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    } else {
        @Suppress("DEPRECATION")
        startActivityAndCollapse(intent)
    }
}

/** Opens the assistant and starts listening. */
class AskTileService : TileService() {
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, app.openfriday.assistant.AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 77, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

/** Runs the first favourite SmartThings scene (or the only scene). */
@AndroidEntryPoint
class SceneTileService : TileService() {
    @Inject lateinit var home: HomeRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartListening() {
        super.onStartListening()
        scope.launch {
            val scene = pick()
            qsTile?.apply {
                label = scene?.name ?: "Scene"
                state = if (scene == null) Tile.STATE_UNAVAILABLE else Tile.STATE_INACTIVE
                updateTile()
            }
        }
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            val scene = pick() ?: return@launch open("home")
            qsTile?.apply { state = Tile.STATE_ACTIVE; updateTile() }
            val ok = runCatching { home.runScene(scene.id) }.isSuccess
            qsTile?.apply { state = Tile.STATE_INACTIVE; subtitleCompat(if (ok) "Done" else "Failed"); updateTile() }
        }
    }

    private suspend fun pick() = home.allScenes().let { all -> all.firstOrNull { it.favourite } ?: all.singleOrNull() }

    private fun Tile.subtitleCompat(text: String) { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = text }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

/** Hides or shows all amounts (₹•••) in one tap from Quick Settings. */
@AndroidEntryPoint
class HideAmountsTileService : TileService() {
    @Inject lateinit var settings: app.openfriday.core.settings.SettingsRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun show(hidden: Boolean) {
        qsTile?.apply {
            state = if (hidden) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (hidden) "Amounts hidden" else "Amounts shown"
            updateTile()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        scope.launch { show(settings.current().hideAmounts) }
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            val now = !settings.current().hideAmounts
            settings.setHideAmounts(now)
            show(now)
        }
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

/** Opens a new reminder. */
class ReminderTileService : TileService() {
    override fun onClick() { super.onClick(); open("add_reminder") }
}
