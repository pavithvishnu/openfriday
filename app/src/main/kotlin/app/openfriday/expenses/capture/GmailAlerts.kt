package app.openfriday.expenses.capture

import kotlinx.coroutines.ensureActive
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Base64
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.openfriday.core.notify.Notifier
import app.openfriday.parsing.EmailAlertParser
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Read-only Gmail access, asked for with Google's Authorization API (same flow as Drive backup). */
@Singleton
class GmailAuth @Inject constructor(@ApplicationContext private val context: Context) {
    sealed interface Result {
        data class Token(val accessToken: String) : Result
        data class NeedsConsent(val pendingIntent: PendingIntent) : Result
    }

    private val request = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(GMAIL_READONLY))).build()

    suspend fun authorize(): Result = handle(Identity.getAuthorizationClient(context).authorize(request).await())

    fun resultFromIntent(data: Intent?): String? =
        runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data).accessToken }.getOrNull()

    private fun handle(r: AuthorizationResult): Result {
        val pi = r.pendingIntent
        if (r.hasResolution() && pi != null) return Result.NeedsConsent(pi)
        return Result.Token(r.accessToken ?: error("No access token returned"))
    }

    companion object {
        const val GMAIL_READONLY = "https://www.googleapis.com/auth/gmail.readonly"
    }
}

/**
 * Looks for bank alert emails in Gmail and adds the payments they report. Only mails from the banks' alert
 * domains are fetched; their text never leaves the phone and is not stored, only the parsed amount, payee and reference.
 */
@Singleton
class GmailAlertReader @Inject constructor(
    @ApplicationContext context: Context,
    private val ingestor: TransactionIngestor,
) {
    data class State(val enabled: Boolean, val lastSyncAt: Long?, val lastAdded: Int, val lastError: String?, val needsReconnect: Boolean)

    class AuthException : IOException("Gmail access was revoked or expired")

    private val prefs = context.getSharedPreferences("gmail_alerts", Context.MODE_PRIVATE)
    private val http = app.openfriday.core.Http.builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state

    private fun load() = State(
        enabled = prefs.getBoolean("enabled", false),
        lastSyncAt = prefs.getLong("last_sync", 0L).takeIf { it > 0 },
        lastAdded = prefs.getInt("last_added", 0),
        lastError = prefs.getString("last_error", null),
        needsReconnect = prefs.getBoolean("needs_reconnect", false),
    )

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean("enabled", on).apply()
        _state.value = load()
    }

    fun markNeedsReconnect(needs: Boolean) {
        prefs.edit().putBoolean("needs_reconnect", needs).apply()
        _state.value = load()
    }

    /** Returns how many new payments were added. */
    suspend fun sync(token: String): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            val seen = prefs.getStringSet("seen", emptySet())!!.toMutableSet()
            val firstRun = prefs.getLong("last_sync", 0L) == 0L
            val days = if (firstRun) 30 else 3
            var added = 0
            try {
                val ids = listIds(token, "${EmailAlertParser.GMAIL_QUERY} newer_than:${days}d")
                // Save progress as it goes, so a run Android stops part-way doesn't start over next time.
                ids.filterNot { it in seen }.forEachIndexed { i, id ->
                    ensureActive()
                    val m = getMessage(token, id)
                    val tx = EmailAlertParser.parse(m.from, m.subject, m.body, m.receivedAt)
                    if (tx != null && ingestor.ingest(tx, quiet = firstRun) is TransactionIngestor.Outcome.Added) added++
                    seen += id
                    if (i % 20 == 19) prefs.edit().putStringSet("seen", seen.toSet()).apply()
                }
                val keep = if (seen.size > 1500) seen.toList().takeLast(1000).toSet() else seen
                prefs.edit()
                    .putStringSet("seen", keep)
                    .putLong("last_sync", System.currentTimeMillis())
                    .putInt("last_added", added)
                    .remove("last_error")
                    .putBoolean("needs_reconnect", false)
                    .apply()
            } catch (e: AuthException) {
                prefs.edit().putBoolean("needs_reconnect", true).apply()
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // stopped by Android or the screen closing: not an error, the next run picks up
            } catch (e: Exception) {
                prefs.edit().putString("last_error", e.message ?: e.javaClass.simpleName).apply()
                throw e
            } finally {
                _state.value = load()
            }
            added
        }
    }

    @Serializable private data class ListResp(val messages: List<Ref> = emptyList(), val nextPageToken: String? = null)
    @Serializable private data class Ref(val id: String)
    @Serializable private data class Msg(val internalDate: String? = null, val payload: Part? = null)
    @Serializable private data class Part(
        val mimeType: String? = null,
        val headers: List<Header> = emptyList(),
        val body: Body? = null,
        val parts: List<Part> = emptyList(),
    )
    @Serializable private data class Header(val name: String, val value: String)
    @Serializable private data class Body(val data: String? = null)

    data class Mail(val from: String, val subject: String?, val body: String, val receivedAt: Long)

    /** For the smart inbox: same read-only access, its own search. */
    internal fun searchIds(token: String, q: String): List<String> = listIds(token, q)
    internal fun fetch(token: String, id: String): Mail = getMessage(token, id)

    private fun listIds(token: String, q: String): List<String> {
        val out = mutableListOf<String>()
        var page: String? = null
        do {
            val url = "$BASE/messages".toHttpUrl().newBuilder()
                .addQueryParameter("q", q)
                .addQueryParameter("maxResults", "100")
                .apply { page?.let { addQueryParameter("pageToken", it) } }
                .build()
            val r = json.decodeFromString<ListResp>(get(token, url.toString()))
            out += r.messages.map { it.id }
            page = r.nextPageToken
        } while (page != null && out.size < 300)
        return out.reversed() // oldest first
    }

    private fun getMessage(token: String, id: String): Mail {
        val m = json.decodeFromString<Msg>(get(token, "$BASE/messages/$id?format=full"))
        val p = m.payload ?: return Mail("", null, "", 0)
        fun header(n: String) = p.headers.firstOrNull { it.name.equals(n, true) }?.value
        val html = findBody(p, "text/html")
        val text = html ?: findBody(p, "text/plain") ?: ""
        return Mail(header("From").orEmpty(), header("Subject"), text, m.internalDate?.toLongOrNull() ?: System.currentTimeMillis())
    }

    private fun findBody(p: Part, mime: String): String? {
        if (p.mimeType.equals(mime, true)) p.body?.data?.let { return decode(it) }
        return p.parts.firstNotNullOfOrNull { findBody(it, mime) }
    }

    private fun decode(data: String) = String(Base64.decode(data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)

    private fun get(token: String, url: String): String {
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) {
                val b = resp.body?.string().orEmpty()
                if (b.contains("has not been used") || b.contains("disabled")) throw IOException("Gmail API is not enabled in your Google Cloud project")
                throw AuthException()
            }
            if (!resp.isSuccessful) throw IOException("Gmail error ${resp.code}")
            return resp.body?.string().orEmpty()
        }
    }

    companion object {
        private const val BASE = "https://gmail.googleapis.com/gmail/v1/users/me"
    }
}

/** Hourly check for new bank alert emails. */
@HiltWorker
class GmailAlertWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val auth: GmailAuth,
    private val reader: GmailAlertReader,
    private val notifier: Notifier,
    private val inbox: app.openfriday.life.SmartInbox,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!reader.state.value.enabled && !inbox.enabled()) return Result.success()
        val token = when (val r = runCatching { auth.authorize() }.getOrElse { return Result.retry() }) {
            is GmailAuth.Result.Token -> r.accessToken
            is GmailAuth.Result.NeedsConsent -> { pauseNotice(); return Result.success() }
        }
        return try {
            if (reader.state.value.enabled) reader.sync(token)
            if (inbox.enabled()) inbox.sync(token)
            Result.success()
        } catch (e: GmailAlertReader.AuthException) {
            pauseNotice(); Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    private fun pauseNotice() {
        if (reader.state.value.needsReconnect) return
        reader.markNeedsReconnect(true)
        notifier.post(
            Notifier.Channel.TRANSACTIONS, 4101, "Bank email alerts paused",
            "Open Openfriday and reconnect Gmail to keep catching small UPI payments.", route = "gmail_alerts",
        )
    }
}
