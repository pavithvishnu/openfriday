package app.openfriday.life

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.openfriday.core.db.LifeDao
import app.openfriday.core.db.RoutineEntity
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.health.ReminderSchedule
import app.openfriday.home.StCommand
import app.openfriday.home.data.HomeRepository
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

enum class RoutineTrigger(val label: String, val help: String) {
    TIME("At a time", "Runs every chosen day at the time you set."),
    SLEEP_ON("Going to sleep", "Runs when Sleep mode or Do Not Disturb turns on between 8 PM and 4 AM (the watch's Bedtime mode turns it on too)."),
    SLEEP_OFF("Waking up", "Runs when Sleep mode or Do Not Disturb turns off between 4 AM and noon."),
    ARRIVE("Arriving home", "Runs when you come within about 150 m of home."),
    LEAVE("Leaving home", "Runs when you go more than about 150 m from home."),
}

/** One step of a routine: a SmartThings command on a device, or a scene. */
@Serializable
data class RoutineAction(
    val label: String,
    val deviceId: String? = null,
    val sceneId: String? = null,
    val capability: String? = null,
    val command: String? = null,
    /** JSON array of the command's arguments. */
    val args: String = "[]",
)

@Singleton
class Routines @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: LifeDao,
    private val secrets: DatabaseKeyStore,
) {
    private val json = Json { ignoreUnknownKeys = true }
    val all = dao.observeRoutines()

    fun actions(r: RoutineEntity): List<RoutineAction> =
        runCatching { json.decodeFromString(ListSerializer(RoutineAction.serializer()), r.actionsJson) }.getOrDefault(emptyList())

    fun encode(actions: List<RoutineAction>) = json.encodeToString(ListSerializer(RoutineAction.serializer()), actions)

    suspend fun save(r: RoutineEntity): Long {
        val id = dao.upsertRoutine(r)
        rearm()
        return id
    }

    suspend fun delete(id: Long) {
        val old = dao.routines().firstOrNull { it.id == id }
        cancelAlarm(id); dao.deleteRoutine(id); rearm()
        if (old != null) app.openfriday.ui.common.Undo.offer("Deleted ${old.name}") { save(old) }
    }

    /** Runs a routine now, in the background. */
    fun runNow(id: Long) = RoutineWorker.enqueue(context, id)

    // ---- Home location (kept encrypted) ----
    fun home(): Pair<Double, Double>? = secrets.secret(HOME)?.split(',')?.takeIf { it.size == 2 }?.let { it[0].toDouble() to it[1].toDouble() }

    @SuppressLint("MissingPermission")
    suspend fun setHomeToCurrentLocation(): Boolean {
        if (!hasFineLocation()) return false
        val loc = LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await() ?: return false
        secrets.saveSecret(HOME, "${loc.latitude},${loc.longitude}")
        rearm()
        return true
    }

    fun hasFineLocation() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasBackgroundLocation() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    // ---- Triggers ----

    /** Re-arms time alarms and the home geofence after a change or a reboot. */
    suspend fun rearm() {
        val list = dao.routines()
        list.forEach { r -> if (r.enabled && r.trigger == RoutineTrigger.TIME.name) armTime(r) else cancelAlarm(r.id) }
        val needsFence = list.any { it.enabled && (it.trigger == RoutineTrigger.ARRIVE.name || it.trigger == RoutineTrigger.LEAVE.name) }
        armGeofence(needsFence)
    }

    private val alarms get() = context.getSystemService(AlarmManager::class.java)

    private fun alarmIntent(id: Long, flags: Int = PendingIntent.FLAG_UPDATE_CURRENT): PendingIntent? = PendingIntent.getBroadcast(
        context, (400_000 + id).toInt(),
        Intent(context, RoutineTriggerReceiver::class.java).setAction(RoutineTriggerReceiver.TIME).putExtra(RoutineTriggerReceiver.EXTRA_ID, id),
        flags or PendingIntent.FLAG_IMMUTABLE,
    )

    fun armTime(r: RoutineEntity, now: LocalDateTime = LocalDateTime.now()) {
        val next = ReminderSchedule.next(r.daysMask, LocalTime.of(r.hour, r.minute), now) ?: return
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pi = alarmIntent(r.id) ?: return
        if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    private fun cancelAlarm(id: Long) { alarmIntent(id, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() } }

    private val fenceIntent: PendingIntent
        get() = PendingIntent.getBroadcast(
            context, 401_000, Intent(context, RoutineTriggerReceiver::class.java).setAction(RoutineTriggerReceiver.GEOFENCE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

    @SuppressLint("MissingPermission")
    private suspend fun armGeofence(on: Boolean) {
        val client = LocationServices.getGeofencingClient(context)
        runCatching { client.removeGeofences(fenceIntent).await() }
        val home = home() ?: return
        if (!on || !hasFineLocation() || !hasBackgroundLocation()) return
        val fence = Geofence.Builder().setRequestId("home")
            .setCircularRegion(home.first, home.second, 150f)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
            .setNotificationResponsiveness(60_000)
            .build()
        val req = GeofencingRequest.Builder().setInitialTrigger(0).addGeofence(fence).build()
        runCatching { client.addGeofences(req, fenceIntent).await() }
    }

    /** Runs every enabled routine with this trigger. */
    suspend fun fire(trigger: RoutineTrigger) {
        dao.routines().filter { it.enabled && it.trigger == trigger.name }.forEach { RoutineWorker.enqueue(context, it.id) }
    }

    /** From the notification listener: Do Not Disturb / Sleep mode changed. */
    suspend fun onInterruptionFilter(filter: Int) {
        val hour = LocalTime.now().hour
        val quiet = filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        if (quiet && (hour >= 20 || hour < 4)) fire(RoutineTrigger.SLEEP_ON)
        if (!quiet && filter == NotificationManager.INTERRUPTION_FILTER_ALL && hour in 4..11) fire(RoutineTrigger.SLEEP_OFF)
    }

    private companion object {
        const val HOME = "routine_home_location"
    }
}

/** Does the work of a routine with network access, then says what happened in a quiet notification. */
@HiltWorker
class RoutineWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val dao: LifeDao,
    private val routines: Routines,
    private val home: HomeRepository,
    private val notifier: Notifier,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val r = dao.routine(inputData.getLong(KEY_ID, 0)) ?: return Result.success()
        val done = mutableListOf<String>()
        val failed = mutableListOf<String>()
        if (!home.hasToken()) failed += "SmartThings isn't connected"
        else for (a in routines.actions(r)) {
            runCatching {
                when {
                    a.sceneId != null -> home.runScene(a.sceneId)
                    a.deviceId != null && a.capability != null && a.command != null ->
                        home.command(a.deviceId, StCommand(a.capability, a.command, Json.parseToJsonElement(a.args) as JsonArray))
                }
            }.onSuccess { done += a.label }.onFailure { failed += "${a.label} (${it.message?.take(60) ?: "failed"})" }
        }
        val result = when {
            failed.isEmpty() -> "Done: " + done.joinToString(", ").ifEmpty { "nothing to do" }
            done.isEmpty() -> "Failed: " + failed.joinToString(", ")
            else -> "Done: ${done.joinToString(", ")}. Failed: ${failed.joinToString(", ")}"
        }
        dao.upsertRoutine(r.copy(lastRunAt = System.currentTimeMillis(), lastResult = result))
        notifier.post(Notifier.Channel.ROUTINES, 4200 + r.id.toInt(), "${r.name} ran", result, route = "routines")
        if (r.trigger == RoutineTrigger.TIME.name && r.enabled) routines.armTime(r, LocalDateTime.now().plusMinutes(1))
        return Result.success()
    }

    companion object {
        const val KEY_ID = "routine_id"
        fun enqueue(context: Context, id: Long) {
            val req = OneTimeWorkRequestBuilder<RoutineWorker>()
                .setInputData(workDataOf(KEY_ID to id))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("routine_$id", ExistingWorkPolicy.REPLACE, req)
        }
    }
}

@AndroidEntryPoint
class RoutineTriggerReceiver : BroadcastReceiver() {
    @Inject lateinit var routines: Routines

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            TIME -> RoutineWorker.enqueue(context, intent.getLongExtra(EXTRA_ID, 0))
            GEOFENCE -> {
                val ev = GeofencingEvent.fromIntent(intent) ?: return
                if (ev.hasError()) return
                val trigger = when (ev.geofenceTransition) {
                    Geofence.GEOFENCE_TRANSITION_ENTER -> RoutineTrigger.ARRIVE
                    Geofence.GEOFENCE_TRANSITION_EXIT -> RoutineTrigger.LEAVE
                    else -> return
                }
                val pending = goAsync()
                CoroutineScope(Dispatchers.Default).launch { try { routines.fire(trigger) } finally { pending.finish() } }
            }
        }
    }

    companion object {
        const val EXTRA_ID = "routine_id"
        const val TIME = "app.openfriday.routine.TIME"
        const val GEOFENCE = "app.openfriday.routine.GEOFENCE"
    }
}
