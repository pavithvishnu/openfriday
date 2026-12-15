package app.openfriday.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** One day's summary from Health Connect. Raw samples stay in Health Connect. */
@Serializable
@Entity(tableName = "health_daily")
data class HealthDailyEntity(
    /** yyyy-MM-dd */
    @PrimaryKey val date: String,
    val steps: Long? = null,
    val distanceM: Double? = null,
    val floors: Double? = null,
    val activeKcal: Double? = null,
    val exerciseMin: Int? = null,
    val sleepMin: Int? = null,
    val deepMin: Int? = null,
    val remMin: Int? = null,
    val lightMin: Int? = null,
    val awakeMin: Int? = null,
    /** Epoch millis of the main sleep session. */
    val sleepStart: Long? = null,
    val sleepEnd: Long? = null,
    val sleepScore: Int? = null,
    val restingHr: Int? = null,
    val avgHr: Int? = null,
    val minHr: Int? = null,
    val maxHr: Int? = null,
    val hrvMs: Double? = null,
    val weightG: Long? = null,
    val bodyFatPct: Double? = null,
    val spo2Avg: Double? = null,
    val systolic: Double? = null,
    val diastolic: Double? = null,
    val glucoseMmol: Double? = null,
    val hydrationMl: Double? = null,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "workout")
data class WorkoutEntity(
    /** Health Connect record id. */
    @PrimaryKey val id: String,
    val type: Int,
    val title: String?,
    val start: Long,
    val end: Long,
    val kcal: Double? = null,
    val distanceM: Double? = null,
    val avgHr: Int? = null,
    val source: String? = null,
)

/** Things logged in Openfriday: water, weight, mood (1–5), medicine taken. */
@Serializable
@Entity(tableName = "health_log")
data class HealthLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** WATER (ml), WEIGHT (kg), MOOD (1–5), MEDICINE (1 = taken) */
    val type: String,
    val value: Double,
    val note: String? = null,
    val at: Long = System.currentTimeMillis(),
)

@Serializable
@Entity(tableName = "reminder")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    /** MEDICINE or HABIT */
    val kind: String,
    val hour: Int,
    val minute: Int,
    /** Bit 0 = Monday … bit 6 = Sunday. */
    val daysMask: Int = 127,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface HealthDao {
    @Upsert suspend fun upsertDaily(d: HealthDailyEntity)
    @Query("SELECT * FROM health_daily WHERE date = :date") suspend fun daily(date: String): HealthDailyEntity?
    @Query("SELECT * FROM health_daily WHERE date >= :from ORDER BY date") fun observeDailySince(from: String): Flow<List<HealthDailyEntity>>
    @Query("SELECT * FROM health_daily WHERE date >= :from ORDER BY date") suspend fun dailySince(from: String): List<HealthDailyEntity>
    @Query("SELECT * FROM health_daily ORDER BY date") suspend fun allDaily(): List<HealthDailyEntity>

    @Upsert suspend fun upsertWorkouts(w: List<WorkoutEntity>)
    @Query("SELECT * FROM workout ORDER BY start DESC LIMIT :limit") fun observeWorkouts(limit: Int): Flow<List<WorkoutEntity>>
    @Query("SELECT * FROM workout") suspend fun allWorkouts(): List<WorkoutEntity>

    @Insert suspend fun insertLog(l: HealthLogEntity): Long
    @Query("DELETE FROM health_log WHERE id = :id") suspend fun deleteLog(id: Long)
    @Query("SELECT * FROM health_log WHERE at >= :from ORDER BY at DESC") fun observeLogsSince(from: Long): Flow<List<HealthLogEntity>>
    @Query("SELECT * FROM health_log WHERE type = :type AND at >= :from ORDER BY at DESC") suspend fun logsSince(type: String, from: Long): List<HealthLogEntity>
    @Query("SELECT * FROM health_log") suspend fun allLogs(): List<HealthLogEntity>

    @Insert suspend fun insertReminder(r: ReminderEntity): Long
    @Update suspend fun updateReminder(r: ReminderEntity)
    @Query("DELETE FROM reminder WHERE id = :id") suspend fun deleteReminder(id: Long)
    @Query("SELECT * FROM reminder WHERE id = :id") suspend fun reminder(id: Long): ReminderEntity?
    @Query("SELECT * FROM reminder ORDER BY hour, minute") fun observeReminders(): Flow<List<ReminderEntity>>
    @Query("SELECT * FROM reminder") suspend fun allReminders(): List<ReminderEntity>

    // Restore helpers
    @Insert suspend fun insertDailies(items: List<HealthDailyEntity>)
    @Insert suspend fun insertWorkouts(items: List<WorkoutEntity>)
    @Insert suspend fun insertLogs(items: List<HealthLogEntity>)
    @Insert suspend fun insertReminders(items: List<ReminderEntity>)
    @Query("DELETE FROM health_daily") suspend fun clearDaily()
    @Query("DELETE FROM workout") suspend fun clearWorkouts()
    @Query("DELETE FROM health_log") suspend fun clearLogs()
    @Query("DELETE FROM reminder") suspend fun clearReminders()
}
