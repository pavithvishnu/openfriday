package app.openfriday.expenses.capture

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Receives new SMS. Multi-part messages are joined before parsing. Nothing leaves the phone. */
@AndroidEntryPoint
class SmsReceiver : BroadcastReceiver() {
    @Inject lateinit var ingestor: TransactionIngestor

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val messages = parts.groupBy { it.displayOriginatingAddress ?: it.originatingAddress ?: "" }
            .map { (sender, list) -> Triple(sender, list.joinToString("") { it.messageBody ?: "" }, list.first().timestampMillis) }
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                messages.forEach { (sender, body, at) -> ingestor.onSms(sender, body, if (at > 0) at else System.currentTimeMillis()) }
            } finally {
                pending.finish()
            }
        }
    }
}
