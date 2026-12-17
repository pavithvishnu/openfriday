package app.openfriday.wear

import app.openfriday.expenses.data.ExpenseRepository
import app.openfriday.wearproto.QuickExpense
import app.openfriday.wearproto.WearJson
import app.openfriday.wearproto.WearPaths
import app.openfriday.wearproto.compactRupees
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

/** Receives quick expenses and sync requests from the watch. */
@AndroidEntryPoint
class PhoneWearListenerService : WearableListenerService() {
    @Inject lateinit var expenses: ExpenseRepository
    @Inject lateinit var sync: WatchSync
    @Inject lateinit var home: app.openfriday.home.data.HomeRepository
    @Inject lateinit var assistant: app.openfriday.assistant.AssistantEngine
    @Inject lateinit var habits: app.openfriday.life.HabitStore

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            WearPaths.ADD_EXPENSE -> scope.launch {
                val e = runCatching { WearJson.decodeFromString(QuickExpense.serializer(), event.data.decodeToString()) }.getOrNull() ?: return@launch
                if (e.amountPaise <= 0) return@launch
                expenses.addManual(e.amountPaise, "DEBIT", null, e.categoryId, e.at, e.note ?: "From watch", null, null)
                sync.push()
                runCatching {
                    Wearable.getMessageClient(this@PhoneWearListenerService)
                        .sendMessage(event.sourceNodeId, WearPaths.ACK, "Saved ${compactRupees(e.amountPaise)}".toByteArray()).await()
                }
            }
            WearPaths.REQUEST_SYNC -> scope.launch { sync.push() }
            WearPaths.HABIT_TOGGLE -> scope.launch {
                val id = event.data.decodeToString().toLongOrNull() ?: return@launch
                habits.toggle(id)
                sync.push()
                val h = habits.habits.value.firstOrNull { it.id == id } ?: return@launch
                reply(event.sourceNodeId, WearPaths.ACK, if (h.doneToday()) "${h.name} done · 🔥 ${h.streak()}" else "${h.name} unticked")
            }
            WearPaths.HOME_TOGGLE -> scope.launch {
                val d = home.allDevices().firstOrNull { it.id == event.data.decodeToString() } ?: return@launch
                val on = app.openfriday.home.Capabilities.isOn(home.status(d))
                val text = runCatching {
                    home.command(d.id, if (on == true) app.openfriday.home.Capabilities.off() else app.openfriday.home.Capabilities.on())
                    "${d.name} ${if (on == true) "off" else "on"}"
                }.getOrElse { "Couldn't reach SmartThings" }
                sync.push()
                reply(event.sourceNodeId, WearPaths.ACK, text)
            }
            WearPaths.HOME_SCENE -> scope.launch {
                val sc = home.allScenes().firstOrNull { it.id == event.data.decodeToString() } ?: return@launch
                val text = runCatching { home.runScene(sc.id); "Ran ${sc.name}" }.getOrElse { "Couldn't reach SmartThings" }
                reply(event.sourceNodeId, WearPaths.ACK, text)
            }
            WearPaths.ASK -> scope.launch {
                // From the watch: questions are answered, actions that need a confirmation are refused there.
                val answer = runCatching { assistant.handle(event.data.decodeToString(), fromWatch = true).text }.getOrElse { "Sorry, something went wrong." }
                reply(event.sourceNodeId, WearPaths.ANSWER, answer)
                sync.push()
            }
        }
    }

    private suspend fun reply(node: String, path: String, text: String) {
        runCatching { Wearable.getMessageClient(this).sendMessage(node, path, text.toByteArray()).await() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
