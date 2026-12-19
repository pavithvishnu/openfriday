package app.openfriday.core.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** A one-off reminder set by voice or by hand ("remind me to pay rent on the 1st"). */
@Serializable
@Entity(tableName = "task_reminder")
data class TaskReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    /** Epoch millis. */
    val at: Long,
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

/** A home routine: when [trigger] happens, run [actionsJson] (SmartThings commands and scenes). */
@Serializable
@Entity(tableName = "routine")
data class RoutineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** TIME, SLEEP_ON, SLEEP_OFF, ARRIVE, LEAVE */
    val trigger: String,
    val hour: Int = 22,
    val minute: Int = 0,
    /** Bit 0 = Monday … bit 6 = Sunday; 127 = every day. */
    val daysMask: Int = 127,
    val actionsJson: String = "[]",
    val enabled: Boolean = true,
    val lastRunAt: Long? = null,
    val lastResult: String? = null,
)

/** Something that expires and needs renewing: insurance, PUC, licence, subscriptions. */
@Serializable
@Entity(tableName = "renewal")
data class RenewalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    /** INSURANCE, PUC, VEHICLE_SERVICE, LICENCE, PASSPORT, SUBSCRIPTION, OTHER */
    val kind: String,
    /** yyyy-MM-dd */
    val dueDate: String,
    val amountPaise: Long? = null,
    val note: String? = null,
    /** MANUAL or SMS */
    val source: String = "MANUAL",
    val remindDaysBefore: Int = 7,
    val lastNotifiedDate: String? = null,
    val done: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Money shared with someone: positive = they owe you, negative = you owe them. */
@Serializable
@Entity(tableName = "split")
data class SplitEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val person: String,
    val amountPaise: Long,
    val note: String? = null,
    val transactionId: Long? = null,
    val settled: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val settledAt: Long? = null,
)

@Dao
interface LifeDao {
    @Query("SELECT * FROM task_reminder WHERE done = 0 ORDER BY at") fun observeOpenReminders(): Flow<List<TaskReminderEntity>>
    @Query("SELECT * FROM task_reminder WHERE done = 0 ORDER BY at") suspend fun openReminders(): List<TaskReminderEntity>
    @Query("SELECT * FROM task_reminder") suspend fun allTaskReminders(): List<TaskReminderEntity>
    @Query("SELECT * FROM task_reminder WHERE id = :id") suspend fun taskReminder(id: Long): TaskReminderEntity?
    @Upsert suspend fun upsertTaskReminder(r: TaskReminderEntity): Long
    @Query("DELETE FROM task_reminder WHERE id = :id") suspend fun deleteTaskReminder(id: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertTaskReminders(r: List<TaskReminderEntity>)
    @Query("DELETE FROM task_reminder") suspend fun clearTaskReminders()

    @Query("SELECT * FROM routine ORDER BY name") fun observeRoutines(): Flow<List<RoutineEntity>>
    @Query("SELECT * FROM routine") suspend fun routines(): List<RoutineEntity>
    @Query("SELECT * FROM routine WHERE id = :id") suspend fun routine(id: Long): RoutineEntity?
    @Upsert suspend fun upsertRoutine(r: RoutineEntity): Long
    @Query("DELETE FROM routine WHERE id = :id") suspend fun deleteRoutine(id: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertRoutines(r: List<RoutineEntity>)
    @Query("DELETE FROM routine") suspend fun clearRoutines()

    @Query("SELECT * FROM renewal ORDER BY done, dueDate") fun observeRenewals(): Flow<List<RenewalEntity>>
    @Query("SELECT * FROM renewal") suspend fun renewals(): List<RenewalEntity>
    @Upsert suspend fun upsertRenewal(r: RenewalEntity): Long
    @Query("DELETE FROM renewal WHERE id = :id") suspend fun deleteRenewal(id: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertRenewals(r: List<RenewalEntity>)
    @Query("DELETE FROM renewal") suspend fun clearRenewals()

    @Query("SELECT * FROM split ORDER BY settled, createdAt DESC") fun observeSplits(): Flow<List<SplitEntity>>
    @Query("SELECT * FROM split") suspend fun splits(): List<SplitEntity>
    @Upsert suspend fun upsertSplit(s: SplitEntity): Long
    @Query("DELETE FROM split WHERE id = :id") suspend fun deleteSplit(id: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertSplits(s: List<SplitEntity>)
    @Query("DELETE FROM split") suspend fun clearSplits()
}
