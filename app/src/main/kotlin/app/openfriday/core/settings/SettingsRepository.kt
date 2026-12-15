package app.openfriday.core.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore by preferencesDataStore(name = "settings")

enum class BriefCard(val label: String) {
    YESTERDAY("Yesterday's spending"),
    BUDGET("Budget status"),
    BILLS("Bills due"),
    HEALTH("Sleep and readiness"),
    NET_WORTH("Net worth change"),
}

data class AppSettings(
    val onboardingDone: Boolean = false,
    val appLockEnabled: Boolean = true,
    val lockTimeoutSeconds: Int = 60,
    val hideAmounts: Boolean = false,
    val blockScreenshots: Boolean = true,
    val briefEnabled: Boolean = true,
    val briefHour: Int = 7,
    val briefMinute: Int = 30,
    val briefCards: Set<BriefCard> = BriefCard.entries.toSet(),
    val notifyNewTransactions: Boolean = true,
    val unusualSpendAlerts: Boolean = true,
    val billReminderDays: Int = 2,
    val smsScanDone: Boolean = false,
    val backupEnabled: Boolean = false,
    val lastBackupAt: Long? = null,
)

/** Plain settings in DataStore. Secrets (keys, passphrase) are kept separately, wrapped by the Keystore. */
@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext private val context: Context) {
    private object K {
        val onboardingDone = booleanPreferencesKey("onboarding_done")
        val appLock = booleanPreferencesKey("app_lock")
        val lockTimeout = intPreferencesKey("lock_timeout_s")
        val hideAmounts = booleanPreferencesKey("hide_amounts")
        val blockScreenshots = booleanPreferencesKey("block_screenshots")
        val briefEnabled = booleanPreferencesKey("brief_enabled")
        val briefHour = intPreferencesKey("brief_hour")
        val briefMinute = intPreferencesKey("brief_minute")
        val briefCards = stringSetPreferencesKey("brief_cards")
        val notifyNew = booleanPreferencesKey("notify_new_tx")
        val unusual = booleanPreferencesKey("unusual_alerts")
        val billDays = intPreferencesKey("bill_reminder_days")
        val smsScanDone = booleanPreferencesKey("sms_scan_done")
        val backupEnabled = booleanPreferencesKey("backup_enabled")
        val lastBackupAt = longPreferencesKey("last_backup_at")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    private fun Preferences.toSettings() = AppSettings(
        onboardingDone = this[K.onboardingDone] ?: false,
        appLockEnabled = this[K.appLock] ?: true,
        lockTimeoutSeconds = this[K.lockTimeout] ?: 60,
        hideAmounts = this[K.hideAmounts] ?: false,
        blockScreenshots = this[K.blockScreenshots] ?: true,
        briefEnabled = this[K.briefEnabled] ?: true,
        briefHour = this[K.briefHour] ?: 7,
        briefMinute = this[K.briefMinute] ?: 30,
        briefCards = this[K.briefCards]?.mapNotNull { n -> BriefCard.entries.firstOrNull { it.name == n } }?.toSet()
            ?: BriefCard.entries.toSet(),
        notifyNewTransactions = this[K.notifyNew] ?: true,
        unusualSpendAlerts = this[K.unusual] ?: true,
        billReminderDays = this[K.billDays] ?: 2,
        smsScanDone = this[K.smsScanDone] ?: false,
        backupEnabled = this[K.backupEnabled] ?: false,
        lastBackupAt = this[K.lastBackupAt],
    )

    suspend fun setOnboardingDone(v: Boolean) = context.dataStore.edit { it[K.onboardingDone] = v }
    suspend fun setAppLock(v: Boolean) = context.dataStore.edit { it[K.appLock] = v }
    suspend fun setLockTimeout(seconds: Int) = context.dataStore.edit { it[K.lockTimeout] = seconds }
    suspend fun setHideAmounts(v: Boolean) = context.dataStore.edit { it[K.hideAmounts] = v }
    suspend fun setBlockScreenshots(v: Boolean) = context.dataStore.edit { it[K.blockScreenshots] = v }
    suspend fun setBriefEnabled(v: Boolean) = context.dataStore.edit { it[K.briefEnabled] = v }
    suspend fun setBriefTime(hour: Int, minute: Int) = context.dataStore.edit {
        it[K.briefHour] = hour
        it[K.briefMinute] = minute
    }
    suspend fun setBriefCards(cards: Set<BriefCard>) = context.dataStore.edit { p -> p[K.briefCards] = cards.map { it.name }.toSet() }
    suspend fun setNotifyNewTransactions(v: Boolean) = context.dataStore.edit { it[K.notifyNew] = v }
    suspend fun setUnusualSpendAlerts(v: Boolean) = context.dataStore.edit { it[K.unusual] = v }
    suspend fun setBillReminderDays(v: Int) = context.dataStore.edit { it[K.billDays] = v }
    suspend fun setSmsScanDone(v: Boolean) = context.dataStore.edit { it[K.smsScanDone] = v }
    suspend fun setBackupEnabled(v: Boolean) = context.dataStore.edit { it[K.backupEnabled] = v }
    suspend fun setLastBackupAt(v: Long) = context.dataStore.edit { it[K.lastBackupAt] = v }
}
