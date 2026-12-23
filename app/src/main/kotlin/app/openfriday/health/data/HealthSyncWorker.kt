package app.openfriday.health.data

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.openfriday.wear.WatchSync
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Reads Health Connect every few hours when background access is granted, then updates the watch. */
@HiltWorker
class HealthSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repo: HealthRepository,
    private val source: HealthConnectSource,
    private val watch: WatchSync,
    private val placeLog: app.openfriday.life.PlaceLog,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (source.availability() == HealthConnectSource.Availability.AVAILABLE && runCatching { source.canReadInBackground() }.getOrDefault(false)) {
            repo.sync()
        }
        runCatching { watch.push() }
        runCatching { placeLog.note() }
        return Result.success()
    }
}
