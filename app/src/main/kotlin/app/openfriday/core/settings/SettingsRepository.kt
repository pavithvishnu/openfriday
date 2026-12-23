package app.openfriday.core.settings

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

internal val Context.dataStore by preferencesDataStore(name = "settings")

enum class BriefCard(val label: String, val description: String) {
    CALENDAR("Calendar and reminders", "Today's events and reminders"),
    WEATHER("Weather", "Now, today's high and low, rain chance, air quality"),
    YESTERDAY("Spending", "What you spent yesterday and on what"),
    BUDGET("Budget", "This month so far and categories near their limit"),
    BALANCE("Account balances", "Latest balance seen in bank messages"),
    BILLS("Bills and renewals", "Anything due in the next few days"),
    NET_WORTH("Investments", "Net worth and change since the last update"),
    HEALTH("Health", "Sleep, resting heart rate and readiness"),
    NEWS("News", "Three top headlines"),
    ;
    companion object {
        /** Added in 0.13.3: switched on for people who had already chosen their cards. */
        val ADDED_LATER = setOf(WEATHER, BALANCE, NEWS)
    }
}

/** Cards on the Today page, in the order they show. */
enum class TodayWidget(val label: String, val description: String) {
    QUICK_ACTIONS("Quick actions", "Add expense, ask Friday, reminder, renewals"),
    BRIEF("Morning brief", "Today's summary in a few lines"),
    SPENDING("Spending and budget", "This month, today and budget left"),
    BILLS("Bills due", "Bills in the next 7 days"),
    UPCOMING("Coming up", "Reminders and renewals (insurance, PUC)"),
    HOME("Smart home", "Favourite devices and scenes"),
    NET_WORTH("Net worth", "Total and today's change"),
    HEALTH("Health", "Steps, sleep and resting heart rate"),
    RECENT("Latest transactions", "Your last 5 transactions"),
}

enum class ThemeMode(val label: String) { SYSTEM("Follow phone"), LIGHT("Light"), DARK("Dark") }

data class AppSettings(
    val userName: String = "",
    /** The user's names as their banks print them, so payments to themselves are not counted as spending. */
    val bankNames: List<String> = emptyList(),
    val todayWidgets: List<TodayWidget> = TodayWidget.entries.toList(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColour: Boolean = true,
    val onboardingDone: Boolean = false,
    val appLockEnabled: Boolean = true,
    val lockTimeoutSeconds: Int = 60,
    val hideAmounts: Boolean = false,
    val blockScreenshots: Boolean = true,
    /** Ask for the app lock in the quick assistant too (off: only when a screen is opened from it). */
    val lockAssistant: Boolean = false,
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
        val lockAssistant = booleanPreferencesKey("lock_assistant")
        val briefEnabled = booleanPreferencesKey("brief_enabled")
        val briefHour = intPreferencesKey("brief_hour")
        val briefMinute = intPreferencesKey("brief_minute")
        val briefCards = stringSetPreferencesKey("brief_cards")
        val briefCardsV2 = androidx.datastore.preferences.core.booleanPreferencesKey("brief_cards_v2")
        val notifyNew = booleanPreferencesKey("notify_new_tx")
        val unusual = booleanPreferencesKey("unusual_alerts")
        val billDays = intPreferencesKey("bill_reminder_days")
        val smsScanDone = booleanPreferencesKey("sms_scan_done")
        val backupEnabled = booleanPreferencesKey("backup_enabled")
        val lastBackupAt = longPreferencesKey("last_backup_at")
        val userName = stringPreferencesKey("user_name")
        val bankNames = stringPreferencesKey("bank_names")
        val todayWidgets = stringPreferencesKey("today_widgets")
        val themeMode = stringPreferencesKey("theme_mode")
        val dynamicColour = booleanPreferencesKey("dynamic_colour")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    private fun Preferences.toSettings() = AppSettings(
        userName = this[K.userName].orEmpty(),
        bankNames = this[K.bankNames].toNames(),
        todayWidgets = this[K.todayWidgets]?.split(',')?.mapNotNull { n -> TodayWidget.entries.firstOrNull { it.name == n } }
            ?: TodayWidget.entries.toList(),
        themeMode = ThemeMode.entries.firstOrNull { it.name == this[K.themeMode] } ?: ThemeMode.SYSTEM,
        dynamicColour = this[K.dynamicColour] ?: true,
        onboardingDone = this[K.onboardingDone] ?: false,
        appLockEnabled = this[K.appLock] ?: true,
        lockTimeoutSeconds = this[K.lockTimeout] ?: 60,
        hideAmounts = this[K.hideAmounts] ?: false,
        blockScreenshots = this[K.blockScreenshots] ?: true,
        lockAssistant = this[K.lockAssistant] ?: false,
        briefEnabled = this[K.briefEnabled] ?: true,
        briefHour = this[K.briefHour] ?: 7,
        briefMinute = this[K.briefMinute] ?: 30,
        briefCards = this[K.briefCards]?.mapNotNull { n -> BriefCard.entries.firstOrNull { it.name == n } }?.toSet()
            ?.let { if (this[K.briefCardsV2] == true) it else it + BriefCard.ADDED_LATER }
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
    suspend fun setLockAssistant(v: Boolean) = context.dataStore.edit { it[K.lockAssistant] = v }
    suspend fun setBlockScreenshots(v: Boolean) = context.dataStore.edit { it[K.blockScreenshots] = v }
    suspend fun setBriefEnabled(v: Boolean) = context.dataStore.edit { it[K.briefEnabled] = v }
    suspend fun setBriefTime(hour: Int, minute: Int) = context.dataStore.edit {
        it[K.briefHour] = hour
        it[K.briefMinute] = minute
    }
    suspend fun setBriefCards(cards: Set<BriefCard>) = context.dataStore.edit { p -> p[K.briefCards] = cards.map { it.name }.toSet(); p[K.briefCardsV2] = true }
    suspend fun setNotifyNewTransactions(v: Boolean) = context.dataStore.edit { it[K.notifyNew] = v }
    suspend fun setUnusualSpendAlerts(v: Boolean) = context.dataStore.edit { it[K.unusual] = v }
    suspend fun setBillReminderDays(v: Int) = context.dataStore.edit { it[K.billDays] = v }
    suspend fun setSmsScanDone(v: Boolean) = context.dataStore.edit { it[K.smsScanDone] = v }
    suspend fun setBackupEnabled(v: Boolean) = context.dataStore.edit { it[K.backupEnabled] = v }
    suspend fun setLastBackupAt(v: Long) = context.dataStore.edit { it[K.lastBackupAt] = v }
    suspend fun setUserName(v: String) = context.dataStore.edit { it[K.userName] = v.trim() }
    suspend fun setBankNames(v: String) = context.dataStore.edit { it[K.bankNames] = v.toNames().joinToString(",") }
    suspend fun addBankNames(names: Collection<String>) = context.dataStore.edit { it[K.bankNames] = (it[K.bankNames].toNames() + names).distinct().joinToString(",") }
    private fun String?.toNames() = orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    suspend fun setTodayWidgets(v: List<TodayWidget>) = context.dataStore.edit { it[K.todayWidgets] = v.joinToString(",") { w -> w.name } }
    suspend fun setThemeMode(v: ThemeMode) = context.dataStore.edit { it[K.themeMode] = v.name }
    suspend fun setDynamicColour(v: Boolean) = context.dataStore.edit { it[K.dynamicColour] = v }
}
