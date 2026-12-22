package app.openfriday.health.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.openfriday.core.db.HealthDailyEntity
import app.openfriday.core.db.HealthDao
import app.openfriday.core.db.HealthLogEntity
import app.openfriday.health.Readiness
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

internal val Context.healthStore by preferencesDataStore(name = "health")

data class HealthGoals(val steps: Long = 8000, val sleepMin: Int = 450, val waterMl: Int = 2500)

@Singleton
class HealthPrefs @Inject constructor(@ApplicationContext private val context: Context) {
    private object K {
        val steps = longPreferencesKey("goal_steps")
        val sleep = intPreferencesKey("goal_sleep_min")
        val water = intPreferencesKey("goal_water_ml")
        val lastSync = longPreferencesKey("last_sync")
        val syncedDays = intPreferencesKey("synced_days")
    }

    val goals: Flow<HealthGoals> = context.healthStore.data.map {
        HealthGoals(it[K.steps] ?: 8000, it[K.sleep] ?: 450, it[K.water] ?: 2500)
    }
    val lastSync: Flow<Long?> = context.healthStore.data.map { it[K.lastSync] }

    suspend fun goalsNow() = goals.first()
    suspend fun setGoals(g: HealthGoals) = context.healthStore.edit {
        it[K.steps] = g.steps; it[K.sleep] = g.sleepMin; it[K.water] = g.waterMl
    }
    suspend fun syncedDays(): Int = context.healthStore.data.first()[K.syncedDays] ?: 0
    suspend fun markSynced(days: Int) = context.healthStore.edit {
        it[K.lastSync] = System.currentTimeMillis()
        it[K.syncedDays] = maxOf(days, it[K.syncedDays] ?: 0)
    }
}

/** Keeps daily health summaries in the local database and handles manual logs. */
@Singleton
class HealthRepository @Inject constructor(
    private val source: HealthConnectSource,
    private val dao: HealthDao,
    private val prefs: HealthPrefs,
    private val bus: app.openfriday.events.EventBus,
) {
    private val mutex = Mutex()
    private val zone get() = ZoneId.systemDefault()

    sealed interface SyncResult {
        data class Done(val days: Int, val workouts: Int) : SyncResult
        data object NoPermission : SyncResult
        data object Unavailable : SyncResult
        data class Failed(val message: String) : SyncResult
    }

    /**
     * Pulls recent days. The first sync reads 30 days (90 when history access is granted); later syncs read
     * the last 3 days, since watch data can arrive late.
     */
    suspend fun sync(): SyncResult = mutex.withLock {
        if (source.availability() != HealthConnectSource.Availability.AVAILABLE) return SyncResult.Unavailable
        if (!source.hasAnyRead()) return SyncResult.NoPermission
        runCatching {
            val today = LocalDate.now(zone)
            val first = prefs.syncedDays() == 0
            val days = when {
                first && source.canReadHistory() -> 90
                first -> 30
                else -> 3
            }
            val from = today.minusDays(days.toLong() - 1)
            val dailies = source.dailies(from, today)
            dailies.forEach { dao.upsertDaily(it) }
            // Last night's sleep as an event (only the last two days, so the first 90-day sync doesn't flood it).
            dailies.filter { it.sleepMin != null && it.date >= today.minusDays(1).toString() }
                .forEach { d -> bus.publish(app.openfriday.events.FridayEvent.sleep(d.date, d.sleepMin ?: 0)) }
            val workouts = source.workouts(from, today)
            dao.upsertWorkouts(workouts)
            prefs.markSynced(days)
            SyncResult.Done(dailies.size, workouts.size)
        }.getOrElse { SyncResult.Failed(it.message ?: it.javaClass.simpleName) }
    }

    fun observeDays(days: Int): Flow<List<HealthDailyEntity>> =
        dao.observeDailySince(LocalDate.now(zone).minusDays(days.toLong() - 1).toString())

    suspend fun today(): HealthDailyEntity? = dao.daily(LocalDate.now(zone).toString())

    /** Average resting heart rate over the 28 days before today. */
    suspend fun baselineRestingHr(): Double? {
        val today = LocalDate.now(zone)
        return dao.dailySince(today.minusDays(28).toString())
            .filter { it.date != today.toString() }
            .mapNotNull { it.restingHr?.toDouble() }
            .takeIf { it.size >= 3 }?.average()
    }

    suspend fun readiness(day: HealthDailyEntity?): Readiness.Result? =
        Readiness.compute(day?.sleepScore, day?.restingHr, baselineRestingHr())

    fun observeTodayLogs(): Flow<List<HealthLogEntity>> =
        dao.observeLogsSince(LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli())

    suspend fun logWater(ml: Double): Boolean {
        dao.insertLog(HealthLogEntity(type = "WATER", value = ml))
        return source.writeWater(ml)
    }

    suspend fun logWeight(kg: Double): Boolean {
        dao.insertLog(HealthLogEntity(type = "WEIGHT", value = kg))
        return source.writeWeight(kg)
    }

    suspend fun logMood(value: Int, note: String?) = dao.insertLog(HealthLogEntity(type = "MOOD", value = value.toDouble(), note = note))
    suspend fun logMedicine(title: String) = dao.insertLog(HealthLogEntity(type = "MEDICINE", value = 1.0, note = title))
    suspend fun deleteLog(id: Long) = dao.deleteLog(id)
}
