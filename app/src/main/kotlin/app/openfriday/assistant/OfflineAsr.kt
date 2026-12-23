package app.openfriday.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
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
import kotlin.math.sqrt

/**
 * Speech recognition with no internet: Moonshine Tiny (English, fast) or Whisper Tiny (also Tamil, Hindi and
 * Malayalam, less accurate), run by the sherpa-onnx engine already used for the natural voice. Audio stays on the phone.
 */
@Singleton
class OfflineAsr @Inject constructor(@ApplicationContext private val context: Context) {
    enum class Model(val id: String, val label: String, val archive: String, val note: String) {
        MOONSHINE("moonshine", "Moonshine Tiny", "sherpa-onnx-moonshine-tiny-en-int8", "English only, quick · 108 MB download"),
        WHISPER("whisper", "Whisper Tiny", "sherpa-onnx-whisper-tiny", "English, Tamil, Hindi, Malayalam · 116 MB download"),
    }

    private val root = File(context.noBackupFilesDir, "asr")
    private fun dir(m: Model) = File(root, m.archive)
    fun isReady(m: Model) = when (m) {
        Model.MOONSHINE -> listOf("preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt")
        Model.WHISPER -> listOf("tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt")
    }.all { File(dir(m), it).isFile }

    /** Download progress 0..100 per model id while downloading. */
    val progress = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val lock = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var loaded: Model? = null

    suspend fun download(m: Model): Boolean = withContext(Dispatchers.IO) {
        if (isReady(m)) return@withContext true
        progress.value = progress.value + (m.id to 0)
        runCatching {
            root.mkdirs()
            val tmp = File(root, "${m.archive}.tar.bz2")
            val http = app.openfriday.core.Http.builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
            http.newCall(Request.Builder().url("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/${m.archive}.tar.bz2").build()).execute().use { r ->
                check(r.isSuccessful) { "HTTP ${r.code}" }
                val body = r.body ?: error("empty")
                val total = body.contentLength()
                tmp.outputStream().use { out -> body.byteStream().use { input ->
                    val buf = ByteArray(128 * 1024); var read = 0L
                    while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); read += n
                        if (total > 0) progress.value = progress.value + (m.id to (read * 95 / total).toInt()) }
                } }
            }
            // Keep only the int8 files and tokens (the archive also carries full-precision copies and test clips).
            val base = root.canonicalPath + File.separator
            TarArchiveInputStream(BZip2CompressorInputStream(tmp.inputStream().buffered())).use { tar ->
                while (true) {
                    val e = tar.nextEntry ?: break
                    val name = e.name.substringAfterLast('/')
                    val keep = !e.isDirectory && (name.endsWith("tokens.txt") || name == "preprocess.onnx" || name.endsWith(".int8.onnx"))
                    if (!keep) continue
                    val f = File(root, e.name)
                    check(f.canonicalPath.startsWith(base)) { "bad archive entry" }
                    f.parentFile?.mkdirs(); f.outputStream().use { tar.copyTo(it) }
                }
            }
            tmp.delete()
            check(isReady(m)) { "model incomplete" }
        }.onFailure { android.util.Log.w("OfflineAsr", "download failed", it) }.isSuccess.also { progress.value = progress.value - m.id }
    }

    fun delete(m: Model) { if (loaded == m) { recognizer?.release(); recognizer = null; loaded = null }; dir(m).deleteRecursively() }

    private fun recognizerFor(m: Model): OfflineRecognizer {
        if (loaded == m) recognizer?.let { return it }
        recognizer?.release()
        val d = dir(m).absolutePath
        val model = when (m) {
            Model.MOONSHINE -> OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(preprocessor = "$d/preprocess.onnx", encoder = "$d/encode.int8.onnx",
                    uncachedDecoder = "$d/uncached_decode.int8.onnx", cachedDecoder = "$d/cached_decode.int8.onnx"),
                tokens = "$d/tokens.txt", numThreads = 2,
            )
            Model.WHISPER -> OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(encoder = "$d/tiny-encoder.int8.onnx", decoder = "$d/tiny-decoder.int8.onnx", language = "", task = "transcribe"),
                tokens = "$d/tiny-tokens.txt", numThreads = 2, modelType = "whisper",
            )
        }
        return OfflineRecognizer(config = OfflineRecognizerConfig(featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80), modelConfig = model))
            .also { recognizer = it; loaded = m }
    }

    /**
     * Records until the person stops talking (about a second of quiet), then transcribes. [onLevel] gets 0..1
     * loudness for the orb. Null when nothing was said or the model isn't there.
     */
    @SuppressLint("MissingPermission")
    suspend fun listenOnce(m: Model, onLevel: (Float) -> Unit, onStart: () -> Unit): String? = withContext(Dispatchers.Default) {
        if (!isReady(m)) return@withContext null
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate)) }.getOrNull()
            ?: return@withContext null
        val samples = ArrayList<Float>(rate * 8)
        try {
            rec.startRecording()
            onStart()
            val buf = ShortArray(rate / 20) // 50 ms
            var heard = false; var quietMs = 0; var totalMs = 0
            var noise = 0.01f
            while (isActive && totalMs < 12_000) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) break
                var sum = 0.0
                for (i in 0 until n) { val f = buf[i] / 32768f; samples += f; sum += f * f }
                val rms = sqrt(sum / n).toFloat()
                onLevel((rms * 12f).coerceIn(0f, 1f))
                if (!heard) noise = noise * 0.9f + rms * 0.1f
                val loud = rms > maxOf(0.02f, noise * 3f)
                if (loud) { heard = true; quietMs = 0 } else if (heard) quietMs += 50
                totalMs += 50
                if (heard && quietMs >= 1100) break
                if (!heard && totalMs >= 6000) break
            }
            if (!heard) return@withContext null
        } finally { runCatching { rec.stop() }; rec.release(); onLevel(0f) }
        lock.withLock {
            runCatching {
                val r = recognizerFor(m)
                val s = r.createStream()
                s.acceptWaveform(samples.toFloatArray(), rate)
                r.decode(s)
                val text = r.getResult(s).text.trim()
                s.release()
                text.ifBlank { null }
            }.onFailure { android.util.Log.w("OfflineAsr", "decode failed", it) }.getOrNull()
        }
    }
}
