package app.openfriday.assistant

import android.annotation.SuppressLint
import androidx.activity.ComponentActivity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import app.openfriday.R
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Joyride-style ways to start phone control without opening Openfriday: a Quick Settings tile and a home-screen
 * widget with the pointer. One tap starts a ten-minute session (Friday asks what to do and listens); a second tap
 * ends it. Both go through [PhoneControlStartActivity], which Android lets open from a tile or widget.
 */
object PhoneControlSurfaces {
    fun refresh(context: Context, on: Boolean) {
        runCatching { TileService.requestListeningState(context, ComponentName(context, PhoneControlTileService::class.java)) }
        runCatching {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, PhoneControlWidget::class.java))
            if (ids.isNotEmpty()) mgr.updateAppWidget(ids, PhoneControlWidget.views(context, on))
        }
    }

    fun startIntent(context: Context): Intent = Intent(context, PhoneControlStartActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
}

/** A see-through step that starts or ends the session, or opens the Accessibility setup page, then closes. */
@AndroidEntryPoint
class PhoneControlStartActivity : ComponentActivity() {
    @Inject lateinit var agent: PhoneAgent

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when {
            agent.mode.value -> agent.endSession()
            agent.serviceOn() -> agent.beginSession()
            agent.canSwitchItself() && agent.enable() -> android.os.Handler(mainLooper).postDelayed({ if (agent.serviceOn()) agent.beginSession() }, 1500)
            else -> runCatching { startActivity(agent.setupIntent()) }
        }
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }
}

/** Quick Settings tile: on while a session runs, with the minutes left. */
@AndroidEntryPoint
class PhoneControlTileService : TileService() {
    @Inject lateinit var agent: PhoneAgent

    override fun onStartListening() { super.onStartListening(); refresh() }

    private fun refresh() {
        val tile = qsTile ?: return
        val on = agent.mode.value
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_phone_control)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = when {
            on -> "${((agent.endsAt.value - System.currentTimeMillis()) / 60_000L + 1).coerceIn(1, 99)} min left"
            !agent.serviceOn() -> "Needs setup"
            else -> "Tap to start"
        }
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (agent.mode.value) { agent.endSession(); refresh(); return }
        val intent = PhoneControlSurfaces.startIntent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 88, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

/** Home-screen widget: the pointer and "Phone control"; tap to start, tap again to stop. */
class PhoneControlWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, mgr: AppWidgetManager, ids: IntArray) {
        // A session is short-lived and kept in memory, so a fresh widget starts as "off"; PhoneAgent updates it.
        mgr.updateAppWidget(ids, views(context, false))
    }

    companion object {
        fun views(context: Context, on: Boolean) = RemoteViews(context.packageName, R.layout.widget_phone_control).apply {
            setTextViewText(R.id.widget_pc_title, if (on) "Phone control on" else "Phone control")
            setTextViewText(R.id.widget_pc_sub, if (on) "Tap to stop" else "Tap, then say what to do")
            setInt(R.id.widget_pc_root, "setBackgroundResource", if (on) R.drawable.widget_pc_bg_on else R.drawable.widget_pc_bg)
            setOnClickPendingIntent(R.id.widget_pc_root, PendingIntent.getActivity(context, 89, PhoneControlSurfaces.startIntent(context),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
    }
}
