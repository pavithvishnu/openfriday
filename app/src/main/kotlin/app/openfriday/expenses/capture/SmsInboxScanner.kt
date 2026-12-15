package app.openfriday.expenses.capture

import android.content.Context
import android.provider.Telephony
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Reads past SMS (default: last 6 months) to back-fill history during onboarding or from settings. */
@Singleton
class SmsInboxScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ingestor: TransactionIngestor,
) {
    data class Summary(val scanned: Int, val added: Int, val merged: Int, val unparsed: Int)

    suspend fun scan(months: Int = 6, onProgress: (Int) -> Unit = {}): Summary = withContext(Dispatchers.IO) {
        val since = System.currentTimeMillis() - months * 31L * 86_400_000L
        var scanned = 0; var added = 0; var merged = 0; var unparsed = 0
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} > ?",
            arrayOf(since.toString()),
            "${Telephony.Sms.DATE} ASC",
        )?.use { c ->
            val iAddr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            while (c.moveToNext()) {
                val sender = c.getString(iAddr) ?: continue
                val body = c.getString(iBody) ?: continue
                when (ingestor.onSms(sender, body, c.getLong(iDate), quiet = true)) {
                    is TransactionIngestor.Outcome.Added -> added++
                    is TransactionIngestor.Outcome.Merged -> merged++
                    TransactionIngestor.Outcome.Unparsed -> unparsed++
                    else -> Unit
                }
                scanned++
                if (scanned % 50 == 0) onProgress(scanned)
            }
        }
        Summary(scanned, added, merged, unparsed)
    }
}
