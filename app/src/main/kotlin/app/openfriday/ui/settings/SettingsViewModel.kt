package app.openfriday.ui.settings

import android.content.Context
import android.net.Uri
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openfriday.brief.MorningBriefScheduler
import app.openfriday.core.db.AppDatabase
import app.openfriday.core.security.AppLockManager
import app.openfriday.core.settings.AppSettings
import app.openfriday.core.settings.BriefCard
import app.openfriday.core.settings.SettingsRepository
import app.openfriday.expenses.capture.SmsInboxScanner
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: SettingsRepository,
    private val brief: MorningBriefScheduler,
    private val lock: AppLockManager,
    private val scanner: SmsInboxScanner,
    private val db: AppDatabase,
    private val ingestor: app.openfriday.expenses.capture.TransactionIngestor,
) : ViewModel() {
    val settings = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val status = MutableStateFlow<String?>(null)
    val scanning = MutableStateFlow(false)

    fun notificationAccessGranted(): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun setUserName(v: String) = viewModelScope.launch { repo.setUserName(v) }
    /** Saves the names and files past payments to and from them as transfers. */
    fun setBankNames(v: String) = viewModelScope.launch {
        repo.setBankNames(v)
        val n = runCatching { ingestor.findPastTransfers() }.getOrDefault(0)
        if (n > 0) status.value = if (n == 1) "1 past payment is now a transfer." else "$n past payments are now transfers."
    }
    fun setThemeMode(v: app.openfriday.core.settings.ThemeMode) = viewModelScope.launch { repo.setThemeMode(v) }
    fun setDynamicColour(v: Boolean) = viewModelScope.launch { repo.setDynamicColour(v) }
    fun setAppLock(v: Boolean) = viewModelScope.launch { repo.setAppLock(v); if (!v) lock.unlock() }
    fun setLockTimeout(s: Int) = viewModelScope.launch { repo.setLockTimeout(s) }
    fun setHideAmounts(v: Boolean) = viewModelScope.launch { repo.setHideAmounts(v) }
    fun setLockAssistant(v: Boolean) = viewModelScope.launch { repo.setLockAssistant(v) }
    fun setBlockScreenshots(v: Boolean) = viewModelScope.launch { repo.setBlockScreenshots(v) }
    fun setNotifyNew(v: Boolean) = viewModelScope.launch { repo.setNotifyNewTransactions(v) }
    fun setUnusual(v: Boolean) = viewModelScope.launch { repo.setUnusualSpendAlerts(v) }
    fun setBillDays(v: Int) = viewModelScope.launch { repo.setBillReminderDays(v) }

    fun setBriefEnabled(v: Boolean) = viewModelScope.launch {
        repo.setBriefEnabled(v)
        brief.reschedule(repo.current(), replace = true)
    }

    fun setBriefTime(h: Int, m: Int) = viewModelScope.launch {
        repo.setBriefTime(h, m)
        brief.reschedule(repo.current(), replace = true)
    }

    fun toggleBriefCard(card: BriefCard) = viewModelScope.launch {
        val cur = repo.current().briefCards
        repo.setBriefCards(if (card in cur) cur - card else cur + card)
    }

    fun scanSms(months: Int = 6) = viewModelScope.launch {
        scanning.value = true
        status.value = "Reading SMS…"
        val r = runCatching { scanner.scan(months) { status.value = "Read $it messages…" } }
        scanning.value = false
        status.value = r.fold(
            { "Read ${it.scanned} messages: ${it.added} new transactions, ${it.merged} merged, ${it.unparsed} not parsed." },
            { "Could not read SMS: ${it.message}" },
        )
        if (r.isSuccess) repo.setSmsScanDone(true)
    }

    fun exportCsv(uri: Uri) = viewModelScope.launch {
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        val result = runCatching {
            withContext(Dispatchers.IO) {
                val merchants = db.merchants().all().associateBy { it.id }
                val cats = db.categories().all().associateBy { it.id }
                val accounts = db.accounts().all().associateBy { it.id }
                context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
                    w.write("date,amount,direction,merchant,category,account,transfer,note,tags,source,ref\n")
                    db.transactions().all().sortedBy { it.occurredAt }.forEach { t ->
                        val cols = listOf(
                            fmt.format(Instant.ofEpochMilli(t.occurredAt)),
                            "%.2f".format(t.amountPaise / 100.0),
                            t.direction.lowercase(),
                            merchants[t.merchantId]?.displayName.orEmpty(),
                            cats[t.categoryId]?.name.orEmpty(),
                            accounts[t.accountId]?.name.orEmpty(),
                            if (t.isTransfer) "yes" else "",
                            t.note.orEmpty(), t.tags.orEmpty(), t.source.lowercase(), t.refNo.orEmpty(),
                        )
                        w.write(cols.joinToString(",") { "\"" + it.replace("\"", "\"\"") + "\"" } + "\n")
                    }
                }
            }
        }
        status.value = if (result.isSuccess) "Exported to CSV." else "Export failed: ${result.exceptionOrNull()?.message}"
    }

    fun finishOnboarding() = viewModelScope.launch {
        repo.setOnboardingDone(true)
        brief.reschedule(repo.current(), replace = true)
    }
}
