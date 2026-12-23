package app.openfriday.home.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.openfriday.core.db.DeviceEntity
import app.openfriday.core.db.HomeDao
import app.openfriday.core.db.SceneEntity
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.home.Capabilities
import app.openfriday.home.DeviceKind
import app.openfriday.home.SmartThingsApi
import app.openfriday.home.StCommand
import app.openfriday.home.StDevice
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private val Context.homeStore by preferencesDataStore(name = "home")

class SmartThingsAuthException : Exception("SmartThings token is missing or expired")
class SmartThingsException(val code: Int, msg: String) : Exception("SmartThings error $code: $msg")

/** SmartThings devices and scenes, cached in the database so the Home tab, watch and assistant work instantly. */
@Singleton
class HomeRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: HomeDao,
    private val secrets: DatabaseKeyStore,
    private val bus: app.openfriday.events.EventBus,
) {
    private val http = app.openfriday.core.Http.builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val statusSer = MapSerializer(String.serializer(), String.serializer())
    private val tokenSetKey = longPreferencesKey("token_set_at")
    private val lastSyncKey = longPreferencesKey("last_sync")
    private val lastErrorKey = stringPreferencesKey("last_error")

    val devices: Flow<List<DeviceEntity>> = dao.observeDevices()
    val scenes: Flow<List<SceneEntity>> = dao.observeScenes()
    val tokenSetAt: Flow<Long?> = context.homeStore.data.map { it[tokenSetKey] }
    val lastError: Flow<String?> = context.homeStore.data.map { it[lastErrorKey] }

    fun hasToken() = !secrets.secret(TOKEN).isNullOrBlank()

    suspend fun setToken(token: String?) {
        secrets.saveSecret(TOKEN, token?.trim())
        context.homeStore.edit { if (token.isNullOrBlank()) it.remove(tokenSetKey) else it[tokenSetKey] = System.currentTimeMillis(); it.remove(lastErrorKey) }
        if (token.isNullOrBlank()) { dao.clearDevices(); dao.clearScenes() }
    }

    private suspend fun call(url: String, body: String? = null): String = withContext(Dispatchers.IO) {
        val token = secrets.secret(TOKEN) ?: throw SmartThingsAuthException()
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").apply {
            if (body != null) post(body.toRequestBody("application/json".toMediaType()))
        }.build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            when {
                r.code == 401 || r.code == 403 -> {
                    context.homeStore.edit { it[lastErrorKey] = "SmartThings refused the token (${r.code}). It may have expired: create a new one." }
                    throw SmartThingsAuthException()
                }
                !r.isSuccessful -> throw SmartThingsException(r.code, text.take(200))
                else -> text
            }
        }
    }

    private suspend fun <T> paged(first: String, parse: (String) -> SmartThingsApi.Page<T>): List<T> {
        val out = mutableListOf<T>()
        var url: String? = first
        var guard = 0
        while (url != null && guard++ < 20) {
            val p = parse(call(url))
            out += p.items
            url = p.next
        }
        return out
    }

    /** Pulls devices, rooms and scenes, keeping favourites. */
    suspend fun sync(): Int {
        val st = paged(SmartThingsApi.devicesUrl(), SmartThingsApi::parseDevices)
        val locations = paged(SmartThingsApi.locationsUrl()) { SmartThingsApi.parseNamed(it, "locationId", "name") }
        val rooms = locations.flatMap { (loc, _) ->
            runCatching { paged(SmartThingsApi.roomsUrl(loc)) { SmartThingsApi.parseNamed(it, "roomId", "name") } }.getOrDefault(emptyList())
        }.toMap()
        val existing = dao.devices().associateBy { it.id }
        dao.upsertDevices(st.map { d -> toEntity(d, rooms[d.roomId], existing[d.id]) })
        dao.deleteDevicesNotIn("smartthings", st.map { it.id }.ifEmpty { listOf("") })

        val scenes = runCatching { paged(SmartThingsApi.scenesUrl(), SmartThingsApi::parseScenes) }.getOrDefault(emptyList())
        val favScenes = dao.scenes().filter { it.favourite }.map { it.id }.toSet()
        dao.upsertScenes(scenes.map { SceneEntity(it.id, name = it.name, favourite = it.id in favScenes) })
        dao.deleteScenesNotIn("smartthings", scenes.map { it.id }.ifEmpty { listOf("") })

        context.homeStore.edit { it[lastSyncKey] = System.currentTimeMillis(); it.remove(lastErrorKey) }
        refreshStatus(dao.devices().map { it.id })
        return st.size
    }

    private fun toEntity(d: StDevice, room: String?, old: DeviceEntity?) = DeviceEntity(
        id = d.id, name = d.name, room = room,
        kind = Capabilities.kind(d.capabilities, d.category).name,
        capabilitiesJson = json.encodeToString(ListSerializer(String.serializer()), d.capabilities),
        favourite = old?.favourite ?: false, sortOrder = old?.sortOrder ?: 0,
        statusJson = old?.statusJson, online = old?.online, statusAt = old?.statusAt,
    )

    /** Status for the given devices, at most 6 requests at a time. */
    suspend fun refreshStatus(ids: List<String>) = coroutineScope {
        val gate = Semaphore(6)
        ids.map { id ->
            async {
                gate.withPermit {
                    runCatching {
                        val status = SmartThingsApi.parseStatus(call(SmartThingsApi.statusUrl(id)))
                        val old = dao.device(id)
                        // When the health check itself fails, the last known answer stands.
                        val online = runCatching { SmartThingsApi.parseHealth(call(SmartThingsApi.healthUrl(id))) }.getOrNull() ?: old?.online
                        val newJson = json.encodeToString(statusSer, status)
                        dao.setStatus(id, newJson, online, System.currentTimeMillis())
                        // Going on, off, online or offline is an event; a new temperature reading or a first read isn't.
                        val sw = status[SWITCH].orEmpty()
                        if (old?.statusJson != null && (status(old)[SWITCH].orEmpty() != sw || old.online != online)) {
                            bus.publish(app.openfriday.events.FridayEvent.device(id, old.name, online, sw))
                        }
                    }.onFailure { if (it is SmartThingsAuthException) throw it }
                }
            }
        }.awaitAll()
    }

    fun status(d: DeviceEntity): Map<String, String> =
        d.statusJson?.let { runCatching { json.decodeFromString(statusSer, it) }.getOrNull() }.orEmpty()

    fun capabilities(d: DeviceEntity): List<String> =
        runCatching { json.decodeFromString(ListSerializer(String.serializer()), d.capabilitiesJson) }.getOrDefault(emptyList())

    fun kind(d: DeviceEntity): DeviceKind = runCatching { DeviceKind.valueOf(d.kind) }.getOrDefault(DeviceKind.OTHER)

    /** Sends commands, then reads the new status back. Callers confirm sensitive commands first. */
    suspend fun command(deviceId: String, vararg commands: StCommand) {
        val body = SmartThingsApi.commandBody(*commands)
        try {
            call(SmartThingsApi.commandsUrl(deviceId), body)
        } catch (e: SmartThingsException) {
            // Busy (rate limit) or a hiccup at SmartThings: wait a moment and try once more.
            if (e.code != 429 && e.code < 500 && e.code != 409) throw e
            kotlinx.coroutines.delay(if (e.code == 429) 2500 else 1200)
            call(SmartThingsApi.commandsUrl(deviceId), body)
        }
        kotlinx.coroutines.delay(600)
        // The command went through; a failed status refresh shouldn't report it as failed.
        runCatching { refreshStatus(listOf(deviceId)) }
    }

    suspend fun runScene(sceneId: String) {
        call(SmartThingsApi.executeSceneUrl(sceneId), "{}")
    }

    suspend fun setFavourite(id: String, fav: Boolean) = dao.setFavourite(id, fav)
    suspend fun setSceneFavourite(id: String, fav: Boolean) = dao.setSceneFavourite(id, fav)
    suspend fun allDevices() = dao.devices()
    suspend fun allScenes() = dao.scenes()
    suspend fun lastSync(): Long? = context.homeStore.data.first()[lastSyncKey]

    companion object { const val TOKEN = "smartthings_token"; private const val SWITCH = "switch.switch" }
}
