package app.openfriday.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Natural-sounding speech generated on the phone with the Kokoro neural voice model (through sherpa-onnx).
 * The model (about 100 MB) is downloaded once; after that nothing leaves the phone.
 */
@Singleton
class NaturalVoice @Inject constructor(@ApplicationContext private val context: Context) {
    sealed interface State {
        data object Missing : State
        data class Downloading(val percent: Int) : State
        data object Ready : State
        data class Failed(val reason: String) : State
    }

    data class Speaker(val id: Int, val label: String)

    private val root = File(context.noBackupFilesDir, "tts")
    private val dir = File(root, NAME)
    private val _state = MutableStateFlow<State>(if (isReady()) State.Ready else State.Missing)
    val state: StateFlow<State> = _state
    private var tts: OfflineTts? = null
    private val lock = Mutex()
    @Volatile private var stopRequested = false
    @Volatile private var track: AudioTrack? = null
    /** Loudness 0..1 of the audio being played right now, for the voice-mode orb. */
    val outLevel = MutableStateFlow(0f)

    fun isReady() = File(dir, "model.int8.onnx").isFile && File(dir, "voices.bin").isFile && File(dir, "espeak-ng-data").isDirectory

    suspend fun download(): Boolean = withContext(Dispatchers.IO) {
        if (isReady()) { _state.value = State.Ready; return@withContext true }
        _state.value = State.Downloading(0)
        runCatching {
            root.mkdirs()
            val tmp = File(root, "model.tar.bz2")
            val http = app.openfriday.core.Http.builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
            http.newCall(Request.Builder().url(URL).build()).execute().use { r ->
                check(r.isSuccessful) { "HTTP ${r.code}" }
                val body = r.body ?: error("empty")
                val total = body.contentLength()
                tmp.outputStream().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(128 * 1024)
                        var read = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            read += n
                            if (total > 0) _state.value = State.Downloading((read * 95 / total).toInt())
                        }
                    }
                }
            }
            val base = root.canonicalPath + File.separator
            TarArchiveInputStream(BZip2CompressorInputStream(tmp.inputStream().buffered())).use { tar ->
                while (true) {
                    val e = tar.nextEntry ?: break
                    val f = File(root, e.name)
                    check(f.canonicalPath.startsWith(base)) { "bad archive entry" }
                    if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { tar.copyTo(it) } }
                }
            }
            tmp.delete()
            check(isReady()) { "model incomplete" }
        }.onFailure { _state.value = State.Failed(it.message ?: "download failed") }
            .onSuccess { _state.value = State.Ready }
            .isSuccess
    }

    fun delete() {
        tts?.release(); tts = null
        dir.deleteRecursively()
        _state.value = State.Missing
    }

    private fun engine(): OfflineTts? {
        tts?.let { return it }
        if (!isReady()) return null
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(
                    model = File(dir, "model.int8.onnx").path,
                    voices = File(dir, "voices.bin").path,
                    tokens = File(dir, "tokens.txt").path,
                    dataDir = File(dir, "espeak-ng-data").path,
                ),
                numThreads = 4,
                debug = false,
                provider = "cpu",
            ),
        )
        return runCatching { OfflineTts(null, config) }.getOrNull()?.also { tts = it }
    }

    /** Loads the model ahead of the first reply. */
    suspend fun warmup() = withContext(Dispatchers.Default) { lock.withLock { engine() } }

    /** Speaks [text] and returns when done. Returns false if the model isn't available. */
    suspend fun speak(text: String, speaker: Int, speed: Float): Boolean = withContext(Dispatchers.Default) {
        stop()
        lock.withLock {
            val e = engine() ?: return@withLock false
            stopRequested = false
            val rate = e.sampleRate()
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT) * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = t
            t.play()
            var written = 0
            // Loudness of every 1/60 s of audio written; a watcher follows the play head so the orb moves with the voice.
            val window = (rate / 60).coerceAtLeast(1)
            val envelope = java.util.Collections.synchronizedList(ArrayList<Float>())
            val watcher = Thread {
                while (track === t && !stopRequested) {
                    val i = runCatching { t.playbackHeadPosition }.getOrDefault(0) / window
                    outLevel.value = if (i < envelope.size) envelope[i] else 0f
                    try { Thread.sleep(16) } catch (_: InterruptedException) { break }
                }
                outLevel.value = 0f
            }.apply { isDaemon = true; start() }
            runCatching {
                // Sentence by sentence, so speech starts before the whole reply is generated.
                val feed = Feed { chunk ->
                    if (stopRequested) 0 else {
                        var k = 0
                        while (k < chunk.size) {
                            val end = minOf(chunk.size, k + window); var sum = 0f
                            for (j in k until end) sum += chunk[j] * chunk[j]
                            envelope.add((kotlin.math.sqrt(sum / (end - k)) * 4.5f).coerceIn(0f, 1f))
                            k = end
                        }
                        t.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING); written += chunk.size; 1
                    }
                }
                e.generateWithCallback(clean(text), speaker.coerceIn(0, SPEAKERS.size - 1), speed, feed)
            }
            if (!stopRequested) {
                // Let the buffer drain before releasing.
                val end = System.currentTimeMillis() + 10_000
                while (!stopRequested && t.playbackHeadPosition < written && System.currentTimeMillis() < end) Thread.sleep(40)
            }
            track = null
            watcher.interrupt()
            outLevel.value = 0f
            runCatching { t.stop(); t.release() }
            true
        }
    }

    fun stop() {
        stopRequested = true
        track?.let { runCatching { it.pause(); it.flush() } }
    }

    /** Reads amounts the way people say them. */
    private fun clean(text: String) = text
        .replace("₹•••", "a hidden amount")
        .replace(Regex("₹\\s?([0-9][0-9,]*(?:\\.[0-9]+)?)")) { m -> m.groupValues[1].replace(",", "") + " rupees" }
        .replace(Regex("(\\d+(?:\\.\\d+)?)\\s?L\\b")) { "${it.groupValues[1]} lakh" }
        .replace(Regex("(\\d+(?:\\.\\d+)?)\\s?Cr\\b")) { "${it.groupValues[1]} crore" }

    /**
     * The audio callback handed to native code. A named, kept class: native code calls
     * invoke([F)Ljava/lang/Integer; by name, which R8 renamed when this was an inline lambda.
     */
    class Feed(private val onChunk: (FloatArray) -> Int) : (FloatArray) -> Int {
        override fun invoke(samples: FloatArray): Int = onChunk(samples)
    }

    companion object {
        const val NAME = "kokoro-int8-en-v0_19"
        const val URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/$NAME.tar.bz2"
        /** Speaker order inside voices.bin of Kokoro v0.19. */
        val SPEAKERS = listOf(
            Speaker(0, "Default (American, female)"),
            Speaker(1, "Bella (American, female)"),
            Speaker(2, "Nicole (American, female, soft)"),
            Speaker(3, "Sarah (American, female)"),
            Speaker(4, "Sky (American, female)"),
            Speaker(5, "Adam (American, male)"),
            Speaker(6, "Michael (American, male)"),
            Speaker(7, "Emma (British, female)"),
            Speaker(8, "Isabella (British, female)"),
            Speaker(9, "George (British, male)"),
            Speaker(10, "Lewis (British, male)"),
        )
    }
}
