package app.openfriday.watch

import app.openfriday.wearproto.WearPaths
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

class WatchListenerService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        events.forEach { e ->
            if (e.type == DataEvent.TYPE_CHANGED && e.dataItem.uri.path == WearPaths.SUMMARY) {
                DataMapItem.fromDataItem(e.dataItem).dataMap.getString(WearPaths.KEY_JSON)?.let { SummaryStore.save(this, it) }
            }
        }
    }

    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            WearPaths.ACK -> SummaryStore.ack.value = event.data.decodeToString()
            WearPaths.ANSWER -> SummaryStore.answer.value = event.data.decodeToString()
        }
    }
}
