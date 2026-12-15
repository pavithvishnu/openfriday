package app.openfriday.portfolio.prices

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Daily price refresh, late evening after AMFI publishes NAVs (around 11 PM IST). */
@HiltWorker
class PriceRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val refresher: PriceRefresher,
    private val watch: app.openfriday.wear.WatchSync,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val r = runCatching { refresher.refresh() }.getOrElse { return if (runAttemptCount < 3) Result.retry() else Result.failure() }
        runCatching { watch.push() }
        return if (r.updated == 0 && r.failed.isNotEmpty() && runAttemptCount < 3) Result.retry() else Result.success()
    }
}
