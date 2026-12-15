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

/** A smart home device. Platform is "smartthings" for now; Google Home or Matter can be added later. */
@Serializable
@Entity(tableName = "device")
data class DeviceEntity(
    @PrimaryKey val id: String,
    val platform: String = "smartthings",
    val name: String,
    val room: String? = null,
    /** DeviceKind name */
    val kind: String,
    val capabilitiesJson: String,
    val favourite: Boolean = false,
    val sortOrder: Int = 0,
    /** Last known status as "capability.attribute" -> value JSON. */
    val statusJson: String? = null,
    val online: Boolean? = null,
    val statusAt: Long? = null,
)

@Serializable
@Entity(tableName = "scene")
data class SceneEntity(
    @PrimaryKey val id: String,
    val platform: String = "smartthings",
    val name: String,
    val favourite: Boolean = false,
)

@Dao
interface HomeDao {
    @Query("SELECT * FROM device ORDER BY favourite DESC, room, sortOrder, name") fun observeDevices(): Flow<List<DeviceEntity>>
    @Query("SELECT * FROM device") suspend fun devices(): List<DeviceEntity>
    @Query("SELECT * FROM device WHERE id = :id") suspend fun device(id: String): DeviceEntity?
    @Upsert suspend fun upsertDevices(d: List<DeviceEntity>)
    @Query("DELETE FROM device WHERE platform = :platform AND id NOT IN (:keep)") suspend fun deleteDevicesNotIn(platform: String, keep: List<String>)
    @Query("UPDATE device SET favourite = :fav WHERE id = :id") suspend fun setFavourite(id: String, fav: Boolean)
    @Query("UPDATE device SET statusJson = :json, online = :online, statusAt = :at WHERE id = :id") suspend fun setStatus(id: String, json: String, online: Boolean?, at: Long)

    @Query("SELECT * FROM scene ORDER BY favourite DESC, name") fun observeScenes(): Flow<List<SceneEntity>>
    @Query("SELECT * FROM scene") suspend fun scenes(): List<SceneEntity>
    @Upsert suspend fun upsertScenes(s: List<SceneEntity>)
    @Query("DELETE FROM scene WHERE platform = :platform AND id NOT IN (:keep)") suspend fun deleteScenesNotIn(platform: String, keep: List<String>)
    @Query("UPDATE scene SET favourite = :fav WHERE id = :id") suspend fun setSceneFavourite(id: String, fav: Boolean)
    @Query("DELETE FROM device") suspend fun clearDevices()
    @Query("DELETE FROM scene") suspend fun clearScenes()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertDevices(d: List<DeviceEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertScenes(s: List<SceneEntity>)
}
