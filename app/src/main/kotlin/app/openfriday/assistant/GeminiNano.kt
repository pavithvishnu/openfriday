package app.openfriday.assistant

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Gemini Nano on the phone through ML Kit's Prompt API (AICore). Nothing leaves the device. */
@Singleton
class GeminiNano @Inject constructor() {
    enum class State { CHECKING, UNAVAILABLE, DOWNLOADABLE, DOWNLOADING, READY, FAILED }

    private val model: GenerativeModel by lazy { Generation.getClient() }
    private val _state = MutableStateFlow(State.CHECKING)
    val state: StateFlow<State> = _state
    val progress = MutableStateFlow<Long?>(null)

    suspend fun check(): State {
        _state.value = runCatching {
            when (model.checkStatus()) {
                FeatureStatus.AVAILABLE -> State.READY
                FeatureStatus.DOWNLOADABLE -> State.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> State.DOWNLOADING
                else -> State.UNAVAILABLE
            }
        }.getOrDefault(State.UNAVAILABLE)
        return _state.value
    }

    /** Downloads the model (a few GB, done by AICore; Wi-Fi recommended). */
    suspend fun download() {
        _state.value = State.DOWNLOADING
        runCatching {
            model.download().collect { s ->
                when (s) {
                    is DownloadStatus.DownloadStarted -> progress.value = 0
                    is DownloadStatus.DownloadProgress -> progress.value = s.totalBytesDownloaded
                    DownloadStatus.DownloadCompleted -> _state.value = State.READY
                    is DownloadStatus.DownloadFailed -> _state.value = State.FAILED
                }
            }
        }.onFailure { _state.value = State.FAILED }
    }

    suspend fun warmup() { runCatching { if (check() == State.READY) model.warmup() } }

    /** Returns null when the model isn't ready or fails. */
    suspend fun generate(prompt: String, temperature: Float = 0.2f, maxTokens: Int = 256): String? {
        if (_state.value != State.READY && check() != State.READY) return null
        return runCatching {
            val req = generateContentRequest(TextPart(prompt)) {
                this.temperature = temperature
                topK = 16
                maxOutputTokens = maxTokens
            }
            model.generateContent(req).candidates.firstOrNull()?.text?.trim()
        }.getOrNull()
    }
}
