package app.openfriday.watch

import android.content.ComponentName
import android.content.Context
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import app.openfriday.wearproto.QuickExpense
import app.openfriday.wearproto.WatchSummary
import app.openfriday.wearproto.WearJson
import app.openfriday.wearproto.WearPaths
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await

/** The phone's latest summary, cached on the watch so tiles and complications work while disconnected. */
object SummaryStore {
    private const val PREFS = "summary"
    private const val KEY = "json"
    private val _summary = MutableStateFlow<WatchSummary?>(null)
    val summary: StateFlow<WatchSummary?> = _summary
    val ack = MutableStateFlow<String?>(null)
    /** The phone assistant's latest answer to a question asked on the watch. */
    val answer = MutableStateFlow<String?>(null)

    fun load(context: Context): WatchSummary? {
        _summary.value?.let { return it }
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        return runCatching { WearJson.decodeFromString(WatchSummary.serializer(), json) }.getOrNull()?.also { _summary.value = it }
    }

    fun save(context: Context, json: String) {
        val s = runCatching { WearJson.decodeFromString(WatchSummary.serializer(), json) }.getOrNull() ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, json).apply()
        _summary.value = s
        refreshSurfaces(context)
    }

    /** Reads the DataItem directly, for when the app opens before any change event arrived. */
    suspend fun pull(context: Context) {
        val items = runCatching { Wearable.getDataClient(context).dataItems.await() }.getOrNull() ?: return
        try {
            items.firstOrNull { it.uri.path == WearPaths.SUMMARY }?.let { item ->
                DataMapItem.fromDataItem(item).dataMap.getString(WearPaths.KEY_JSON)?.let { save(context, it) }
            }
        } finally {
            items.release()
        }
    }

    fun refreshSurfaces(context: Context) {
        runCatching {
            TileService.getUpdater(context).requestUpdate(TodayTileService::class.java)
            TileService.getUpdater(context).requestUpdate(PortfolioTileService::class.java)
            TileService.getUpdater(context).requestUpdate(HomeTileService::class.java)
            listOf(FridayTileService::class.java, HealthTileService::class.java, UpNextTileService::class.java).forEach { TileService.getUpdater(context).requestUpdate(it) }
        }
        listOf(BudgetComplicationService::class.java, NetWorthComplicationService::class.java, SpentComplicationService::class.java).forEach {
            runCatching { ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, it)).requestUpdateAll() }
        }
    }
}

object PhoneLink {
    private suspend fun nodes(context: Context) = Wearable.getNodeClient(context).connectedNodes.await()

    /** Sends to the connected phone. Returns false when no phone is reachable. */
    suspend fun send(context: Context, path: String, data: ByteArray): Boolean {
        val n = runCatching { nodes(context) }.getOrDefault(emptyList())
        if (n.isEmpty()) return false
        var ok = false
        for (node in n) {
            ok = runCatching { Wearable.getMessageClient(context).sendMessage(node.id, path, data).await(); true }.getOrDefault(false) || ok
        }
        return ok
    }

    suspend fun addExpense(context: Context, e: QuickExpense) =
        send(context, WearPaths.ADD_EXPENSE, WearJson.encodeToString(QuickExpense.serializer(), e).toByteArray())

    suspend fun requestSync(context: Context) = send(context, WearPaths.REQUEST_SYNC, ByteArray(0))

    suspend fun toggle(context: Context, deviceId: String) = send(context, WearPaths.HOME_TOGGLE, deviceId.toByteArray())

    suspend fun scene(context: Context, sceneId: String) = send(context, WearPaths.HOME_SCENE, sceneId.toByteArray())

    suspend fun ask(context: Context, question: String) = send(context, WearPaths.ASK, question.toByteArray())
    suspend fun habit(context: Context, id: Long) = send(context, WearPaths.HABIT_TOGGLE, id.toString().toByteArray())
}
