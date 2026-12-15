package app.openfriday.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** On-device speech to text (Android's on-device recogniser when present) and spoken replies. */
@Singleton
class Voice @Inject constructor(@ApplicationContext private val context: Context) {
    enum class State { IDLE, LISTENING, ERROR }

    val state = MutableStateFlow(State.IDLE)
    val partial = MutableStateFlow("")
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    val onDevice: Boolean get() = runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    /** Must be called on the main thread. [onResult] gets the final text, or null on error/no speech. */
    fun listen(onResult: (String?) -> Unit) {
        stop()
        val r = if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context)
        else { state.value = State.ERROR; onResult(null); return }
        recognizer = r
        partial.value = ""
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { state.value = State.LISTENING }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) { state.value = State.IDLE; onResult(null); release() }
            override fun onResults(results: Bundle?) {
                state.value = State.IDLE
                onResult(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                release()
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { partial.value = it }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
    }

    fun stop() {
        recognizer?.let { runCatching { it.stopListening() } }
        release()
        state.value = State.IDLE
    }

    private fun release() { recognizer?.let { runCatching { it.destroy() } }; recognizer = null }

    fun speak(text: String) {
        val t = tts
        if (t != null && ttsReady) { t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reply"); return }
        tts = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale("en", "IN")
                tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "reply")
            }
        }
    }

    fun stopSpeaking() { tts?.stop() }
}
