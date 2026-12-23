package app.openfriday.home.data

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.openfriday.assistant.NudgePrefs
import app.openfriday.core.notify.Notifier
import app.openfriday.home.OfflineAlerts
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Tells the person about SmartThings devices that have dropped off, once per drop. The rules are in [OfflineAlerts]. */
@Singleton
class HomeWatch @Inject constructor(
    @ApplicationContext private val context: Context,
    private val home: HomeRepository,
    private val notifier: Notifier,
    private val nudges: NudgePrefs,
) {
    private val sp = context.getSharedPreferences("home_watch", Context.MODE_PRIVATE)
    private val lock = Mutex()

    /** Compares what is saved about each device with what was already said. Doesn't use the network. */
    suspend fun check() = lock.withLock {
        val since = sp.all.mapNotNull { (k, v) -> if (k.startsWith("since_") && v is Long) k.removePrefix("since_") to v else null }.toMap()
        val alerted = sp.getStringSet("alerted", emptySet()).orEmpty().toSet()
        val devices = home.allDevices().map { OfflineAlerts.Device(it.id, it.name, it.online) }
        val r = OfflineAlerts.decide(devices, since, alerted, System.currentTimeMillis())
        sp.edit().apply {
            (since.keys - r.since.keys).forEach { remove("since_$it") }
            r.since.forEach { (id, at) -> putLong("since_$id", at) }
            putStringSet("alerted", r.alerted)
        }.apply()
        // The state is kept up to date even with alerts off, so turning them on later doesn't bring old news.
        if (r.alert.isNotEmpty() && nudges.get().home) {
            val names = r.alert.map { it.name }
            // Everything at once is the internet or the hub, not each device.
            val all = devices.count { it.online != null }.let { it >= 3 && r.since.size >= it }
            notifier.post(
                Notifier.Channel.HOME, NOTE_ID,
                when { all -> "Your home looks offline"; names.size == 1 -> "${names[0]} is offline"; else -> "${names.size} devices are offline" },
                when {
                    all -> "None of your devices are reachable. Check the Wi-Fi or the power at home."
                    names.size == 1 -> "SmartThings hasn't reached it for 20 minutes or more. Check its power and Wi-Fi."
                    else -> names.take(6).joinToString() + (if (names.size > 6) " and ${names.size - 6} more" else "") + ". Check their power and Wi-Fi."
                },
                route = "home",
            )
        }
        if (r.alerted.isEmpty() && alerted.isNotEmpty()) androidx.core.app.NotificationManagerCompat.from(context).cancel(NOTE_ID)
        if (r.waiting) recheckSoon()
    }

    /** Looks again once the waiting time is over, in case nothing else reads the devices before then. */
    private fun recheckSoon() {
        val req = OneTimeWorkRequestBuilder<HomeCheckWorker>().setInitialDelay(21, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniqueWork("home_recheck", ExistingWorkPolicy.KEEP, req)
    }

    private companion object { const val NOTE_ID = 3401 }
}

/** Reads every device's state in the background, so a drop is noticed while the app is closed. Quiet without a working token. */
@HiltWorker
class HomeCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val home: HomeRepository,
    private val watch: HomeWatch,
    private val nudges: NudgePrefs,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!home.hasToken() || !nudges.get().home) return Result.success()
        // An expired token fails here: say nothing (Connection health shows it) and don't judge from old states.
        runCatching { home.refreshStatus(home.allDevices().map { it.id }) }.onFailure { return Result.success() }
        watch.check()
        return Result.success()
    }
}
