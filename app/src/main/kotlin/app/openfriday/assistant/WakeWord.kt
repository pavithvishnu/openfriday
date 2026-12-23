package app.openfriday.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.openfriday.R
import app.openfriday.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/** The offline Vosk speech model used only to spot the wake word. Downloaded once (about 36 MB). */
@Singleton
class WakeModel @Inject constructor(@ApplicationContext private val context: Context) {
    sealed interface State {
        data object Missing : State
        data class Downloading(val percent: Int) : State
        data object Ready : State
        data class Failed(val reason: String) : State
    }

    private val root = File(context.noBackupFilesDir, "vosk")
    private val dir = File(root, NAME)
    private val _state = MutableStateFlow<State>(if (isReady()) State.Ready else State.Missing)
    val state: StateFlow<State> = _state

    fun isReady() = File(dir, "am").isDirectory || File(dir, "conf").isDirectory

    private val vocab: Set<String>? by lazy {
        File(dir, "graph/words.txt").takeIf { it.isFile }?.useLines { l -> l.map { it.substringBefore(' ') }.toHashSet() }
    }

    /** Words of [phrase] missing from the model's vocabulary. Empty if the model isn't downloaded yet. */
    fun unknownWords(phrase: String): List<String> {
        val v = (if (isReady()) vocab else null) ?: return emptyList()
        return phraseWords(phrase).filter { it !in v }
    }
    val path: String get() = dir.absolutePath

    suspend fun download(): Boolean = withContext(Dispatchers.IO) {
        if (isReady()) { _state.value = State.Ready; return@withContext true }
        _state.value = State.Downloading(0)
        runCatching {
            val http = app.openfriday.core.Http.builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
            val tmp = File(root, "model.zip").also { root.mkdirs() }
            http.newCall(Request.Builder().url(URL).build()).execute().use { r ->
                check(r.isSuccessful) { "HTTP ${r.code}" }
                val body = r.body ?: error("empty")
                val total = body.contentLength()
                tmp.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var read = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            read += n
                            if (total > 0) _state.value = State.Downloading((read * 100 / total).toInt())
                        }
                    }
                }
            }
            val base = root.canonicalPath + File.separator
            ZipInputStream(tmp.inputStream().buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val f = File(root, e.name)
                    check(f.canonicalPath.startsWith(base)) { "bad zip entry" }
                    if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { zip.copyTo(it) } }
                }
            }
            tmp.delete()
            check(isReady()) { "model incomplete" }
        }.onFailure { _state.value = State.Failed(it.message ?: "download failed") }
            .onSuccess { _state.value = State.Ready }
            .isSuccess
    }

    companion object {
        fun phraseWords(phrase: String) = phrase.lowercase().split(Regex("[^a-z']+")).filter { it.isNotBlank() }
        const val NAME = "vosk-model-small-en-in-0.4"
        const val URL = "https://alphacephei.com/vosk/models/$NAME.zip"
    }
}

/** Lets screens that use the microphone pause wake-word listening while they are open. */
object WakeControl {
    val holds = MutableStateFlow(0)
    val running = MutableStateFlow(false)
}

/**
 * Listens for "Friday" fully offline, then takes one spoken request, answers it aloud and goes back to listening.
 * Runs as a microphone foreground service with a persistent notification.
 */
@AndroidEntryPoint
class WakeWordService : Service() {
    @Inject lateinit var model: WakeModel
    @Inject lateinit var voice: Voice
    @Inject lateinit var engine: AssistantEngine
    @Inject lateinit var voiceId: VoiceId

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var vosk: Model? = null
    private var recognizer: Recognizer? = null
    /** Our own mic loop feeding Vosk, so the last couple of seconds of audio are at hand for Voice ID. */
    @Volatile private var spotting = false
    private var spotter: Thread? = null
    private val ring = FloatArray(SAMPLE_RATE.toInt() * 3)
    private var ringAt = 0
    private var ignoredAt = 0L
    private var verifying = false
    private var busy = false
    private var holdJob: Job? = null
    private var wake: List<String> = listOf("friday")
    private var wakeName = "Friday"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            scope.launch { voice.update { it[VoicePrefs.WAKE] = false }; stopSelf() }
            return START_NOT_STICKY
        }
        if (WakeControl.running.value) return START_STICKY
        val ok = runCatching {
            startForeground(NOTIFICATION_ID, notification("Listening for your wake word"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }.isSuccess
        if (!ok || !model.isReady() || !hasMic(this)) { stopSelf(); return START_NOT_STICKY }
        WakeControl.running.value = true
        scope.launch {
            wakeName = voice.prefs.first().name
            wake = WakeModel.phraseWords(wakeName).ifEmpty { listOf("friday") }
            update(idleText())
            vosk = withContext(Dispatchers.IO) { runCatching { Model(model.path) }.getOrNull() }
            if (vosk == null) { stopSelf(); return@launch }
            holdJob = launch {
                WakeControl.holds.collect { h -> if (h > 0) stopSpotting() else if (!busy) startSpotting() }
            }
        }
        return START_STICKY
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun startSpotting() {
        val m = vosk ?: return
        if (spotter != null) return
        runCatching {
            val r = Recognizer(m, SAMPLE_RATE, grammar(wake.joinToString(" ")))
            recognizer = r
            spotting = true
            spotter = Thread {
                val rate = SAMPLE_RATE.toInt()
                val min = android.media.AudioRecord.getMinBufferSize(rate, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                val rec = runCatching {
                    android.media.AudioRecord(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, android.media.AudioFormat.CHANNEL_IN_MONO,
                        android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 3200) * 2)
                }.getOrNull()
                if (rec == null || rec.state != android.media.AudioRecord.STATE_INITIALIZED) {
                    rec?.release(); scope.launch { stopSpotting(); delay(2000); startSpotting() }; return@Thread
                }
                val buf = ShortArray(1600) // 100 ms
                try {
                    rec.startRecording()
                    val gate = SoundGate()
                    while (spotting) {
                        val n = rec.read(buf, 0, buf.size)
                        // The microphone was taken away or broke: let go and try again, instead of spinning.
                        if (n < 0) { scope.launch { stopSpotting(); delay(2000); if (WakeControl.holds.value == 0 && !busy) startSpotting() }; break }
                        if (n == 0) { Thread.sleep(20); continue }
                        synchronized(ring) { for (i in 0 until n) { ring[ringAt] = buf[i] / 32768f; ringAt = (ringAt + 1) % ring.size } }
                        // A quiet room costs almost nothing: speech recognition only runs around sounds.
                        val was = gate.open
                        if (!gate.hear(buf, n)) { if (was) { val h = r.finalResult; scope.launch { check(h) } }; continue }
                        if (!was) recent(500).let { pre -> r.acceptWaveForm(ShortArray((pre.size - n).coerceAtLeast(0)) { i -> (pre[i] * 32767f).toInt().toShort() }, (pre.size - n).coerceAtLeast(0)) }
                        if (r.acceptWaveForm(buf, n)) { val h = r.result; scope.launch { check(h) } }
                    }
                } catch (_: Throwable) {
                } finally { runCatching { rec.stop() }; rec.release() }
            }.apply { name = "wake-spotter"; isDaemon = true; start() }
        }.onFailure { stopSpotting() }
    }

    /** The last [ms] of microphone audio, oldest first. */
    private fun recent(ms: Int): FloatArray = synchronized(ring) {
        val n = minOf(ring.size, SAMPLE_RATE.toInt() * ms / 1000)
        FloatArray(n) { i -> ring[(ringAt - n + i + ring.size) % ring.size] }
    }

    private suspend fun check(hypothesis: String?) {
        val text = hypothesis?.let { runCatching { JSONObject(it).optString("text") }.getOrNull() }.orEmpty()
        val words = text.split(' ')
        val heard = words.size >= wake.size && words.windowed(wake.size).any { it == wake }
        if (!heard || busy || verifying || WakeControl.holds.value != 0) return
        // Voice ID: only the owner's voice wakes Friday. The clip is checked on the phone and thrown away.
        if (voiceId.active()) {
            val clip = recent(2500)
            verifying = true
            val ok = try { runCatching { voiceId.isOwner(clip) }.getOrDefault(true) } finally { verifying = false }
            if (!ok) {
                if (System.currentTimeMillis() - ignoredAt > 60_000) update("Ignored a voice that isn't yours")
                ignoredAt = System.currentTimeMillis()
                scope.launch { delay(6000); if (!busy) update(idleText()) }
                return
            }
        }
        converse()
    }

    private fun stopSpotting() {
        spotting = false
        spotter?.let { runCatching { it.join(500) } }
        spotter = null
        recognizer?.let { runCatching { it.close() } }
        recognizer = null
        synchronized(ring) { ring.fill(0f); ringAt = 0 }
    }

    private suspend fun converse() {
        busy = true
        stopSpotting()
        runCatching {
            runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70).apply { startTone(ToneGenerator.TONE_PROP_ACK, 180) } }
            delay(250)
            update("Listening…")
            // Keep talking while the person follows up (up to 5 turns), like a real conversation.
            var turns = 0
            while (turns++ < 5) {
                val question = suspendCancellableCoroutine { c -> voice.listen { if (c.isActive) c.resume(it) } }
                if (question.isNullOrBlank() || STOP.containsMatchIn(question.lowercase())) break
                update("“$question”")
                val reply = engine.handle(question)
                reply.launch?.let { uri ->
                    if (!AssistantEngine.startLaunch(this, uri)) update(reply.text + " Tap to open.", question, uri)
                }
                val text = reply.text + if (reply.confirm != null) " Open Openfriday to confirm." else ""
                if (reply.launch == null) update(text, question)
                voice.speakAndWait(text.take(500))
                if (!voice.prefs.first().followUp || reply.launch != null || reply.confirm != null) break
                update("Listening for a follow-up…", question)
                delay(150)
            }
        }
        busy = false
        if (WakeControl.holds.value == 0) startSpotting()
        delay(8000)
        if (!busy) update(idleText())
    }

    private fun idleText() = "Say “$wakeName” to ask something"

    private fun update(text: String, question: String? = null, uri: String? = null) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text, question, uri))
    }

    private fun notification(text: String, question: String? = null, uri: String? = null): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Wake word", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Openfriday listens for its wake word"
            })
        }
        val target = uri?.let { if (it.startsWith("intent:")) Intent.parseUri(it, Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, android.net.Uri.parse(it)) }
            ?: Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "assistant")
        val open = PendingIntent.getActivity(this, 1, target, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 2, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_friday)
            .setContentTitle(question?.let { "“$it”" } ?: "Openfriday")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Turn off", stop)
            .build()
    }

    override fun onDestroy() {
        stopSpotting()
        voice.stop()
        vosk?.let { runCatching { it.close() } }
        vosk = null
        WakeControl.running.value = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "wake_word"
        private const val NOTIFICATION_ID = 7301
        private const val ACTION_STOP = "app.openfriday.wake.STOP"
        private const val SAMPLE_RATE = 16000f
        /** A tiny grammar so Vosk only decides between the wake word and anything else. */
        private fun grammar(w: String) = org.json.JSONArray(listOf(w, "hey $w", "ok $w", "[unk]")).toString()
        private val STOP = Regex("^(stop|cancel|that's all|thats all|no thanks|nothing|bye|thank you|thanks)\\b")

        fun hasMic(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** Start only from a visible screen: Android doesn't let the microphone start from the background. */
        fun start(context: Context) {
            if (WakeControl.running.value) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, WakeWordService::class.java)) }
        }

        fun stop(context: Context) { context.stopService(Intent(context, WakeWordService::class.java)) }
    }
}
