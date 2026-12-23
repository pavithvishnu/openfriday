package app.openfriday.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.openfriday.core.security.DatabaseKeyStore
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Voice ID: Friday learns the owner's voice from three short sentences and then answers the wake word only for it,
 * so the TV, a video or a friend saying "Friday" don't trigger it. A small speaker model (3D-Speaker CAM++, ~30 MB,
 * downloaded once) turns a voice into numbers; the voiceprint is kept Keystore-encrypted on the phone, never sent.
 */
@Singleton
class VoiceId @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secrets: DatabaseKeyStore,
) {
    sealed interface State {
        data object Off : State
        data class Downloading(val percent: Int) : State
        data object NeedsVoice : State
        data object On : State
        data class Failed(val reason: String) : State
    }

    private val dir = File(context.noBackupFilesDir, "speaker")
    private val file = File(dir, MODEL)
    private val _state = MutableStateFlow(current())
    val state: StateFlow<State> = _state
    private val lock = Mutex()
    private var extractor: SpeakerEmbeddingExtractor? = null

    private fun current(): State = when {
        print() != null && modelReady() -> State.On
        modelReady() -> State.NeedsVoice
        else -> State.Off
    }

    fun modelReady() = file.isFile && file.length() > 1_000_000
    /** True when the wake word should check the voice. */
    fun active() = print() != null && modelReady()

    private fun print(): FloatArray? = secrets.secret(KEY)?.let { s ->
        runCatching { s.split(',').map { it.toFloat() }.toFloatArray() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    suspend fun download(): Boolean = withContext(Dispatchers.IO) {
        if (modelReady()) { _state.value = current(); return@withContext true }
        _state.value = State.Downloading(0)
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "$MODEL.part")
            val http = app.openfriday.core.Http.builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
            http.newCall(Request.Builder().url(URL).build()).execute().use { r ->
                check(r.isSuccessful) { "HTTP ${r.code}" }
                val body = r.body ?: error("empty")
                val total = body.contentLength()
                tmp.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024); var read = 0L
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n); read += n
                            if (total > 0) _state.value = State.Downloading((read * 100 / total).toInt())
                        }
                    }
                }
            }
            check(tmp.renameTo(file)) { "couldn't save the model" }
        }.onFailure { _state.value = State.Failed(it.message ?: "download failed") }
            .onSuccess { _state.value = current() }
            .isSuccess
    }

    private fun engine(): SpeakerEmbeddingExtractor? {
        if (!modelReady()) return null
        extractor?.let { return it }
        return runCatching { SpeakerEmbeddingExtractor(null, SpeakerEmbeddingExtractorConfig(model = file.absolutePath, numThreads = 2, debug = false, provider = "cpu")) }
            .onFailure { android.util.Log.w("VoiceId", "model failed: ${it.message}") }
            .getOrNull()?.also { extractor = it }
    }

    /** The voice in [samples] (16 kHz mono, -1..1) as a unit-length vector, or null if too short or no model. */
    suspend fun embed(samples: FloatArray): FloatArray? = withContext(Dispatchers.Default) {
        val voiced = trimSilence(samples)
        if (voiced.size < SAMPLE_RATE / 2) return@withContext null
        lock.withLock {
            val e = engine() ?: return@withLock null
            val s = e.createStream()
            try {
                s.acceptWaveform(voiced, SAMPLE_RATE)
                s.inputFinished()
                if (!e.isReady(s)) return@withLock null
                normalize(e.compute(s))
            } finally { s.release() }
        }
    }

    /** Saves the average of the [takes] as the voiceprint. False if any take was too short. */
    suspend fun enroll(takes: List<FloatArray>): Boolean {
        val vs = takes.mapNotNull { embed(it) }
        if (vs.size < takes.size || vs.isEmpty()) return false
        val avg = FloatArray(vs[0].size) { i -> vs.sumOf { it[i].toDouble() }.toFloat() / vs.size }
        secrets.saveSecret(KEY, normalize(avg).joinToString(","))
        _state.value = current()
        return true
    }

    fun forget() { secrets.saveSecret(KEY, null); _state.value = current() }

    /**
     * How close [samples] are to the owner's voice (cosine similarity, about 0.6+ for the same person), or null
     * when Voice ID is off or the audio is too short to judge.
     */
    suspend fun score(samples: FloatArray): Float? {
        val p = print() ?: return null
        val v = embed(samples) ?: return null
        if (v.size != p.size) return null
        return v.indices.sumOf { (v[it] * p[it]).toDouble() }.toFloat()
    }

    /** True when the voice is the owner's, or can't be judged (so a short clip never locks the owner out). */
    suspend fun isOwner(samples: FloatArray): Boolean = (score(samples) ?: return true) >= THRESHOLD

    /** Records [ms] of the microphone at 16 kHz. Needs RECORD_AUDIO. */
    @SuppressLint("MissingPermission")
    suspend fun record(ms: Int, onLevel: (Float) -> Unit = {}): FloatArray = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 3200) * 2)
        val total = SAMPLE_RATE * ms / 1000
        val out = FloatArray(total)
        val buf = ShortArray(1600)
        var at = 0
        try {
            rec.startRecording()
            while (at < total) {
                val n = rec.read(buf, 0, minOf(buf.size, total - at))
                if (n <= 0) break
                var e = 0f
                for (i in 0 until n) { val f = buf[i] / 32768f; out[at + i] = f; e += f * f }
                onLevel(minOf(1f, sqrt(e / n) * 8f))
                at += n
            }
        } finally { runCatching { rec.stop() }; rec.release() }
        out.copyOf(at)
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val THRESHOLD = 0.45f
        private const val KEY = "voice_id_print"
        private const val MODEL = "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
        private const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/$MODEL"
        val SENTENCES = listOf(
            "Friday, what's on my calendar for tomorrow morning?",
            "Remind me to pay the electricity bill on Saturday.",
            "Turn off the bedroom lights and play some music.",
        )

        fun normalize(v: FloatArray): FloatArray {
            val n = sqrt(v.sumOf { (it * it).toDouble() }).toFloat().takeIf { it > 0f } ?: return v
            return FloatArray(v.size) { v[it] / n }
        }

        /** Drops quiet 20 ms frames so pauses don't dilute the voice. */
        fun trimSilence(s: FloatArray): FloatArray {
            val frame = SAMPLE_RATE / 50
            val energies = (0 until s.size / frame).map { f -> var e = 0f; for (i in f * frame until (f + 1) * frame) e += s[i] * s[i]; e / frame }
            if (energies.isEmpty()) return s
            val peak = energies.max()
            val floor = maxOf(1e-6f, peak * 0.02f)
            val keep = energies.withIndex().filter { it.value >= floor }.map { it.index }
            val out = FloatArray(keep.size * frame)
            keep.forEachIndexed { k, f -> System.arraycopy(s, f * frame, out, k * frame, frame) }
            return out
        }
    }
}

/** Settings row: turn Voice ID on (download, read three sentences), redo it, or forget the voice. */
@Composable
fun VoiceIdRow(voiceId: VoiceId, name: String) {
    val state by voiceId.state.collectAsState()
    val scope = rememberCoroutineScope()
    var enrolling by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable {
            when (state) {
                VoiceId.State.Off, is VoiceId.State.Failed -> scope.launch { if (voiceId.download()) enrolling = true }
                VoiceId.State.NeedsVoice -> enrolling = true
                VoiceId.State.On -> confirmForget = true
                is VoiceId.State.Downloading -> {}
            }
        },
        headlineContent = { Text("Voice ID") },
        supportingContent = {
            Text(when (val s = state) {
                VoiceId.State.Off -> "Off. Tap so “$name” answers only your voice, not the TV or other people. Downloads a 30 MB model."
                is VoiceId.State.Downloading -> "Downloading the voice model… ${s.percent}%"
                VoiceId.State.NeedsVoice -> "Tap and read three short sentences so $name learns your voice."
                VoiceId.State.On -> "On. The wake word answers only you. Your voiceprint stays encrypted on this phone. Tap to redo or forget it."
                is VoiceId.State.Failed -> "Download failed (${s.reason}). Tap to try again."
            })
        },
    )
    if (enrolling) EnrollDialog(voiceId, onDone = { enrolling = false })
    if (confirmForget) AlertDialog(
        onDismissRequest = { confirmForget = false },
        title = { Text("Voice ID") },
        text = { Text("Learn your voice again, or forget it so the wake word answers anyone?") },
        confirmButton = { TextButton(onClick = { confirmForget = false; enrolling = true }) { Text("Learn again") } },
        dismissButton = { TextButton(onClick = { voiceId.forget(); confirmForget = false }) { Text("Forget my voice") } },
    )
}

@Composable
private fun EnrollDialog(voiceId: VoiceId, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf(0) }
    var recording by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf(0f) }
    var message by remember { mutableStateOf<String?>(null) }
    val takes = remember { mutableListOf<FloatArray>() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        WakeControl.holds.value += 1 // the wake word lets go of the mic while recording
        onDispose { WakeControl.holds.value -= 1 }
    }
    val total = VoiceId.SENTENCES.size
    AlertDialog(
        onDismissRequest = { if (!recording) onDone() },
        title = { Text(if (step < total) "Read this aloud (${step + 1} of $total)" else "Voice ID") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (step < total) {
                    Text("“${VoiceId.SENTENCES[step]}”", style = MaterialTheme.typography.titleMedium)
                    Text(if (recording) "Listening…" else "Tap Record, then read it at your normal pace.", style = MaterialTheme.typography.bodySmall)
                    if (recording) LinearProgressIndicator(progress = { level }, modifier = Modifier)
                }
                message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        },
        confirmButton = {
            if (step < total) TextButton(enabled = !recording, onClick = {
                recording = true; message = null
                scope.launch {
                    val clip = voiceId.record(4500) { level = it }
                    recording = false
                    if (voiceId.embed(clip) == null) { message = "That was too quiet or short. Try again a little closer to the phone."; return@launch }
                    takes += clip; step++
                    if (step == total) {
                        message = if (voiceId.enroll(takes.toList())) "Done. The wake word now answers only your voice." else "Something went wrong. Please try again."
                    }
                }
            }) { Text(if (recording) "Recording…" else "Record") }
            else TextButton(onClick = onDone) { Text("Done") }
        },
        dismissButton = { if (step < total) TextButton(enabled = !recording, onClick = onDone) { Text("Cancel") } },
    )
}
