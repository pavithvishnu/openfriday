package app.openfriday.core.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.openfriday.assistant.assistantStore
import app.openfriday.assistant.mcpStore
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.core.settings.dataStore
import app.openfriday.health.data.healthStore
import app.openfriday.portfolio.ui.investStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** One saved setting with its type, so it goes back exactly as it was. */
@Serializable
data class PrefValue(val type: String, val value: String = "", val set: List<String> = emptyList()) {
    /** The value in its own type, or null if it can't be read. */
    fun toAny(): Any? = when (type) {
        "bool" -> value.toBooleanStrictOrNull()
        "int" -> value.toIntOrNull()
        "long" -> value.toLongOrNull()
        "float" -> value.toFloatOrNull()
        "double" -> value.toDoubleOrNull()
        "string" -> value
        "set" -> set.toSet()
        else -> null
    }

    companion object {
        fun of(v: Any?): PrefValue? = when (v) {
            is Boolean -> PrefValue("bool", v.toString())
            is Int -> PrefValue("int", v.toString())
            is Long -> PrefValue("long", v.toString())
            is Float -> PrefValue("float", v.toString())
            is Double -> PrefValue("double", v.toString())
            is String -> PrefValue("string", v)
            is Set<*> -> PrefValue("set", set = v.filterIsInstance<String>())
            else -> null
        }
    }
}

/**
 * Everything worth backing up that isn't in the database: the encrypted lists (journal, habits, shopping, money
 * owed, documents, lab results…), settings, and the photos of documents and meals.
 *
 * Keys and sign-ins (SmartThings, AI and connection keys), the voiceprint and downloaded models are never included.
 */
@Singleton
class BackupExtras @Inject constructor(
    @ApplicationContext private val context: Context,
    private val keys: DatabaseKeyStore,
) {
    fun lists(): Map<String, String> = LISTS.mapNotNull { n -> keys.secret(n)?.let { n to it } }.toMap()

    fun restoreLists(saved: Map<String, String>) = LISTS.forEach { keys.saveSecret(it, saved[it]) }

    private val stores: Map<String, DataStore<Preferences>>
        get() = mapOf(
            "settings" to context.dataStore, "assistant" to context.assistantStore, "health" to context.healthStore,
            "invest" to context.investStore, "mcp_servers" to context.mcpStore,
        )

    /** Settings by store name; plain preference files are prefixed with "sp:". */
    suspend fun prefs(): Map<String, Map<String, PrefValue>> =
        stores.mapValues { (_, s) ->
            s.data.first().asMap().entries.mapNotNull { (k, v) -> PrefValue.of(v)?.takeIf { k.name !in SKIP_KEYS }?.let { k.name to it } }.toMap()
        } + PREF_FILES.associate { n ->
            "sp:$n" to shared(n).all.entries.mapNotNull { (k, v) -> PrefValue.of(v)?.let { k to it } }.toMap()
        }.filterValues { it.isNotEmpty() }

    suspend fun restorePrefs(saved: Map<String, Map<String, PrefValue>>) {
        stores.forEach { (name, store) ->
            val values = saved[name] ?: return@forEach
            store.edit { p ->
                values.filterKeys { it !in SKIP_KEYS }.forEach { (k, pv) ->
                    when (val v = pv.toAny()) {
                        is Boolean -> p[booleanPreferencesKey(k)] = v
                        is Int -> p[intPreferencesKey(k)] = v
                        is Long -> p[longPreferencesKey(k)] = v
                        is Float -> p[floatPreferencesKey(k)] = v
                        is Double -> p[doublePreferencesKey(k)] = v
                        is String -> p[stringPreferencesKey(k)] = v
                        is Set<*> -> p[stringSetPreferencesKey(k)] = v.filterIsInstance<String>().toSet()
                    }
                }
            }
        }
        PREF_FILES.forEach { n ->
            val values = saved["sp:$n"] ?: return@forEach
            shared(n).edit().clear().apply {
                values.forEach { (k, pv) ->
                    when (val v = pv.toAny()) {
                        is Boolean -> putBoolean(k, v)
                        is Int -> putInt(k, v)
                        is Long -> putLong(k, v)
                        is Float -> putFloat(k, v)
                        is String -> putString(k, v)
                        is Set<*> -> putStringSet(k, v.filterIsInstance<String>().toSet())
                    }
                }
            }.commit()
        }
    }

    private fun shared(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    /** Document and meal photos as "vault/123.bin", encrypted on disk with this phone's own key. */
    fun photos(): Map<String, File> = PHOTO_DIRS.flatMap { d ->
        File(context.noBackupFilesDir, d).listFiles { f -> f.name.matches(PHOTO_NAME) }.orEmpty().map { "$d/${it.name}" to it }
    }.toMap()

    /** Saves one restored photo, encrypted again with this phone's key. */
    fun savePhoto(name: String, plain: ByteArray) {
        val (dir, file) = name.split('/').takeIf { it.size == 2 && it[0] in PHOTO_DIRS && it[1].matches(PHOTO_NAME) } ?: return
        val f = File(File(context.noBackupFilesDir, dir).apply { mkdirs() }, file)
        DatabaseKeyStore.writeSafely(f, keys.encrypt(plain))
    }

    companion object {
        val LISTS = listOf(
            "voice_journal", "habits", "shopping_list", "warranties", "smart_inbox", "document_vault_index", "meal_log",
            "lab_results", "symptom_log", "cycle_starts", "money_owed", "review_queue", "vehicles", "vehicle_log",
            "tax_plan_items", "friday_memory", "chat_history", "agent_log", "saved_places", "place_reminders",
            "routine_home_location", "cameras", "trip_history", "place_log", "tracked_prices",
        )
        private val PREF_FILES = listOf(
            "bill_days", "cards", "chat_history", "epf", "evening", "fire", "gmail_alerts", "goals", "journal", "month_report",
            "notification_sounds", "nudges", "portfolio_nudges", "renewals", "sleep_coach", "smart_inbox", "splits",
            "symptoms", "tax_plan", "today_cards", "water_reminders", "cameras", "recall", "agents", "price_tracker",
        )
        /** Tied to this phone: the wake word needs its model downloaded, and sync marks start again. */
        private val SKIP_KEYS = setOf("last_backup_at", "backup_enabled", "wake_word", "last_sync", "synced_days")
        private val PHOTO_DIRS = listOf("vault", "meals")
        private val PHOTO_NAME = Regex("""\d+\.bin""")
    }
}
