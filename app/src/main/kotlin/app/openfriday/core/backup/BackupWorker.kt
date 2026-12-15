package app.openfriday.core.backup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.openfriday.core.notify.Notifier
import app.openfriday.core.security.DatabaseKeyStore
import app.openfriday.core.settings.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Nightly backup, run by WorkManager on Wi-Fi while charging. */
@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val settings: SettingsRepository,
    private val keys: DatabaseKeyStore,
    private val auth: DriveAuth,
    private val backups: BackupManager,
    private val notifier: Notifier,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!settings.current().backupEnabled || !keys.hasBackupPassphrase()) return Result.success()
        val token = when (val r = runCatching { auth.authorize() }.getOrElse { return Result.retry() }) {
            is DriveAuth.Result.Token -> r.accessToken
            is DriveAuth.Result.NeedsConsent -> {
                notifier.post(
                    Notifier.Channel.BACKUP, 4001, "Backup paused",
                    "Open Openfriday and reconnect Google Drive to resume nightly backups.", route = "backup",
                )
                return Result.success()
            }
        }
        return try {
            backups.backUp(token)
            Result.success()
        } catch (e: DriveClient.DriveAuthException) {
            notifier.post(Notifier.Channel.BACKUP, 4001, "Backup paused", "Reconnect Google Drive in Openfriday.", route = "backup")
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
