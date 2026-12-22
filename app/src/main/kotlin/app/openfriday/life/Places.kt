package app.openfriday.life

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.DatabaseKeyStore
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Named places ("office", "store") and reminders that fire when you arrive at or leave one. Kept encrypted on the phone. */
@Singleton
class Places @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secrets: DatabaseKeyStore,
    private val routines: Routines,
    private val notifier: Notifier,
) {
    @Serializable data class Place(val name: String, val lat: Double, val lon: Double)
    @Serializable data class PlaceReminder(val id: Long, val what: String, val place: String, val leaving: Boolean = false)

    private val json = Json { ignoreUnknownKeys = true }

    fun places(): List<Place> {
        val saved = secrets.readable(PLACES) { json.decodeFromString<List<Place>>(it) } ?: emptyList()
        val home = routines.home()?.let { Place("home", it.first, it.second) }
        return listOfNotNull(home) + saved.filter { it.name != "home" }
    }

    fun find(name: String): Place? {
        val n = name.lowercase().removePrefix("the ").removePrefix("my ").trim()
        return places().firstOrNull { it.name == n } ?: places().firstOrNull { n.contains(it.name) || it.name.contains(n) }
    }

    fun reminders(): List<PlaceReminder> = secrets.readable(REMINDERS) { json.decodeFromString<List<PlaceReminder>>(it) } ?: emptyList()
    private fun saveReminders(l: List<PlaceReminder>) = secrets.saveSecret(REMINDERS, json.encodeToString(l))

    fun hasFine() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasBackground() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun saveCurrent(name: String): Place? {
        if (!hasFine()) return null
        val loc = LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await() ?: return null
        val n = name.lowercase().removePrefix("the ").removePrefix("my ").trim()
        if (n == "home") { routines.setHomeToCurrentLocation(); return Place("home", loc.latitude, loc.longitude) }
        val p = Place(n, loc.latitude, loc.longitude)
        val saved = places().filter { it.name != "home" && it.name != n } + p
        secrets.saveSecret(PLACES, json.encodeToString(saved))
        rearm()
        return p
    }

    /** Goes up when something deleted is brought back, so an open screen can reload. */
    val changes = kotlinx.coroutines.flow.MutableStateFlow(0)

    fun deletePlace(name: String) {
        val old = places().firstOrNull { it.name == name }
        val lost = reminders().filter { it.place == name }
        secrets.saveSecret(PLACES, json.encodeToString(places().filter { it.name != "home" && it.name != name }))
        saveReminders(reminders().filter { it.place != name })
        CoroutineScope(Dispatchers.Default).launch { rearm() }
        if (old != null) app.openfriday.ui.common.Undo.offer("Deleted $name") {
            secrets.saveSecret(PLACES, json.encodeToString(places().filter { it.name != "home" } + old))
            saveReminders(reminders() + lost); rearm(); changes.value++
        }
    }

    suspend fun addReminder(what: String, place: Place, leaving: Boolean): PlaceReminder {
        val r = PlaceReminder(System.currentTimeMillis(), what, place.name, leaving)
        saveReminders(reminders() + r)
        rearm()
        return r
    }

    fun deleteReminder(id: Long) {
        val old = reminders().firstOrNull { it.id == id }
        saveReminders(reminders().filter { it.id != id })
        CoroutineScope(Dispatchers.Default).launch { rearm() }
        if (old != null) app.openfriday.ui.common.Undo.offer("Reminder deleted") { saveReminders(reminders() + old); rearm(); changes.value++ }
    }

    private val fenceIntent: PendingIntent
        get() = PendingIntent.getBroadcast(
            context, 402_000, Intent(context, PlaceReceiver::class.java).setAction(PlaceReceiver.FENCE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

    /** One geofence (about 200 m) per place that has a reminder waiting. */
    @SuppressLint("MissingPermission")
    suspend fun rearm() {
        val client = LocationServices.getGeofencingClient(context)
        runCatching { client.removeGeofences(fenceIntent).await() }
        if (!hasFine() || !hasBackground()) return
        val wanted = reminders().map { it.place }.toSet()
        val fences = places().filter { it.name in wanted }.map { p ->
            Geofence.Builder().setRequestId("place:${p.name}")
                .setCircularRegion(p.lat, p.lon, 200f)
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                .setNotificationResponsiveness(60_000)
                .build()
        }
        if (fences.isEmpty()) return
        runCatching { client.addGeofences(GeofencingRequest.Builder().setInitialTrigger(0).addGeofences(fences).build(), fenceIntent).await() }
    }

    suspend fun onTransition(place: String, entering: Boolean) {
        val due = reminders().filter { it.place == place && it.leaving == !entering }
        if (due.isEmpty()) return
        due.forEach { r ->
            notifier.post(Notifier.Channel.REMINDERS, (8_800_000 + r.id % 100_000).toInt(), r.what.replaceFirstChar { it.uppercase() },
                (if (entering) "You're at " else "You just left ") + place, route = "my_reminders")
        }
        saveReminders(reminders() - due.toSet())
        rearm()
    }

    private companion object {
        const val PLACES = "saved_places"
        const val REMINDERS = "place_reminders"
    }
}

@AndroidEntryPoint
class PlaceReceiver : BroadcastReceiver() {
    @Inject lateinit var places: Places

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != FENCE) return
        val ev = GeofencingEvent.fromIntent(intent) ?: return
        if (ev.hasError()) return
        val entering = when (ev.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> true
            Geofence.GEOFENCE_TRANSITION_EXIT -> false
            else -> return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                ev.triggeringGeofences?.forEach { g -> places.onTransition(g.requestId.removePrefix("place:"), entering) }
            } finally { pending.finish() }
        }
    }

    companion object { const val FENCE = "app.openfriday.place.FENCE" }
}
