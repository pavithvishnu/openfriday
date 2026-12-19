package app.openfriday.home.camera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import app.openfriday.R
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.home.Onvif
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Tapo (or any ONVIF/RTSP) cameras on the home Wi-Fi. Name, address and the camera account are kept encrypted. */
@Singleton
class Cameras @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secrets: DatabaseKeyStore,
) {
    @Serializable
    data class Camera(val id: Long, val name: String, val ip: String, val user: String, val pass: String, val motion: Boolean = true)

    private val json = Json { ignoreUnknownKeys = true }
    fun all(): List<Camera> = secrets.secret(KEY)?.let { runCatching { json.decodeFromString<List<Camera>>(it) }.getOrNull() } ?: emptyList()
    fun get(id: Long) = all().firstOrNull { it.id == id }
    fun save(c: Camera) { secrets.saveSecret(KEY, json.encodeToString(all().filter { it.id != c.id } + c)); syncService() }
    fun delete(id: Long) { secrets.saveSecret(KEY, json.encodeToString(all().filter { it.id != id })); syncService() }

    private val prefs get() = context.getSharedPreferences("cameras", Context.MODE_PRIVATE)
    var motionAlerts: Boolean
        get() = prefs.getBoolean("motion", false)
        set(v) { prefs.edit().putBoolean("motion", v).apply(); syncService() }

    fun rtsp(c: Camera, hd: Boolean) = Onvif.rtspUrl(c.ip, c.user, c.pass, hd)

    fun syncService() {
        val i = Intent(context, CameraMotionService::class.java)
        runCatching { if (motionAlerts && all().any { it.motion }) context.startForegroundService(i) else context.stopService(i) }
    }

    private companion object { const val KEY = "cameras" }
}

/** Keeps a pull-point subscription open on each camera and posts "Motion at …" (which also buzzes the watch). */
@AndroidEntryPoint
class CameraMotionService : Service() {
    @Inject lateinit var cameras: Cameras
    @Inject lateinit var notifier: Notifier
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastAlert = mutableMapOf<Long, Long>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ONGOING, ongoing(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        scope.coroutineContext[kotlinx.coroutines.Job]?.children?.forEach { it.cancel() }
        cameras.all().filter { it.motion }.forEach { c -> scope.launch { watch(c) } }
        return START_STICKY
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun security(c: Cameras.Camera) = Onvif.security(c.user, c.pass, ByteArray(16).also { SecureRandom().nextBytes(it) }, Instant.now())

    private fun post(url: String, body: String, timeoutMs: Int): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000; conn.readTimeout = timeoutMs; conn.requestMethod = "POST"; conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/soap+xml; charset=utf-8")
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
        conn.disconnect()
        if (code !in 200..299) error("HTTP $code")
        return text
    }

    private suspend fun watch(c: Cameras.Camera) {
        while (scope.isActive) {
            runCatching {
                val service = Onvif.serviceUrl(c.ip)
                val address = Onvif.subscriptionAddress(post(service, Onvif.createPullPoint(security(c), service), 10_000)) ?: error("no pull point")
                val started = System.currentTimeMillis()
                // Renew by re-subscribing a little before the hour the camera grants.
                while (scope.isActive && System.currentTimeMillis() - started < 50 * 60_000L) {
                    val r = post(address, Onvif.pullMessages(security(c), address, 30), 45_000)
                    if (Onvif.motion(r) == true) alert(c)
                }
                runCatching { post(address, Onvif.unsubscribe(security(c), address), 5_000) }
            }.onFailure { delay(30_000) }
        }
    }

    private fun alert(c: Cameras.Camera) {
        val now = System.currentTimeMillis()
        if (now - (lastAlert[c.id] ?: 0L) < 60_000) return
        lastAlert[c.id] = now
        notifier.post(Notifier.Channel.CAMERA, (8_900_000 + c.id % 100_000).toInt(), "Motion: ${c.name}",
            "Tap to see the live view", route = "camera/${c.id}")
    }

    private fun ongoing(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Camera watch", NotificationManager.IMPORTANCE_MIN))
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_friday)
            .setContentTitle("Watching cameras for motion").setOngoing(true).setSilent(true).build()
    }

    private companion object { const val CHANNEL = "camera_watch"; const val ONGOING = 4300 }
}
