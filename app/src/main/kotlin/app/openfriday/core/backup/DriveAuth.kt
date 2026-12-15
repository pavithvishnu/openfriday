package app.openfriday.core.backup

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Asks for the Drive "appdata" scope with Google's Authorization API. The first call shows Google's account and
 * consent screen (returned as [Result.NeedsConsent]); later calls, including from background work, get a token directly.
 */
@Singleton
class DriveAuth @Inject constructor(@ApplicationContext private val context: Context) {
    sealed interface Result {
        data class Token(val accessToken: String) : Result
        data class NeedsConsent(val pendingIntent: PendingIntent) : Result
    }

    private val request = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(DRIVE_APPDATA)))
        .build()

    suspend fun authorize(): Result = handle(Identity.getAuthorizationClient(context).authorize(request).await())

    fun resultFromIntent(data: Intent?): String? =
        runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data).accessToken }.getOrNull()

    private fun handle(r: AuthorizationResult): Result {
        val pi = r.pendingIntent
        if (r.hasResolution() && pi != null) return Result.NeedsConsent(pi)
        return Result.Token(r.accessToken ?: error("No access token returned"))
    }

    companion object {
        const val DRIVE_APPDATA = "https://www.googleapis.com/auth/drive.appdata"
    }
}
