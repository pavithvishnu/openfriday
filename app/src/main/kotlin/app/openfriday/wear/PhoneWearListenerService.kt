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
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
