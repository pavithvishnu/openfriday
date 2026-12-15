package app.openfriday.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

internal val Context.assistantStore by preferencesDataStore(name = "assistant")

/** Assistant voice and listening preferences. */
data class VoicePrefs(
    val speakReplies: Boolean = true,
    /** Package of the text-to-speech engine; null = system default. */
    val engine: String? = null,
    /** [android.speech.tts.Voice.getName]; null = engine default for en-IN. */
    val voice: String? = null,
    val rate: Float = 1f,
    val pitch: Float = 1f,
    val wakeWord: Boolean = false,
) {
    companion object {
        val SPEAK = booleanPreferencesKey("speak_replies")
        val ENGINE = stringPreferencesKey("tts_engine")
        val VOICE = stringPreferencesKey("tts_voice")
        val RATE = floatPreferencesKey("tts_rate")
        val PITCH = floatPreferencesKey("tts_pitch")
        val WAKE = booleanPreferencesKey("wake_word")
    }
}

data class TtsEngine(val pkg: String, val label: String, val isDefault: Boolean)
data class TtsVoice(val name: String, val label: String, val offline: Boolean)

/** On-device speech to text (Android's on-device recogniser when present) and spoken replies. */
@Singleton
class Voice @Inject constructor(@ApplicationContext private val context: Context) {
    enum class State { IDLE, LISTENING, ERROR }

    val state = MutableStateFlow(State.IDLE)
    val partial = MutableStateFlow("")
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsEngine: String? = null
    private val pending = HashMap<String, CompletableDeferred<Unit>>()

    val prefs: Flow<VoicePrefs> = context.assistantStore.data.map {
        VoicePrefs(
            speakReplies = it[VoicePrefs.SPEAK] ?: true,
            engine = it[VoicePrefs.ENGINE],
            voice = it[VoicePrefs.VOICE],
            rate = it[VoicePrefs.RATE] ?: 1f,
            pitch = it[VoicePrefs.PITCH] ?: 1f,
            wakeWord = it[VoicePrefs.WAKE] ?: false,
        )
    }

    suspend fun update(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.assistantStore.edit { change(it) }
        // Engine or voice changed: rebuild on next use.
        val p = prefs.first()
        if (p.engine != ttsEngine) { tts?.shutdown(); tts = null }
    }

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

    /** A ready engine with the saved voice, speed and pitch applied. */
    private suspend fun engine(): TextToSpeech? {
        val p = prefs.first()
        val existing = tts
        val t = if (existing != null && ttsEngine == p.engine) existing else {
            existing?.shutdown()
            val ready = CompletableDeferred<Boolean>()
            val created = if (p.engine != null) TextToSpeech(context, { ready.complete(it == TextToSpeech.SUCCESS) }, p.engine)
            else TextToSpeech(context) { ready.complete(it == TextToSpeech.SUCCESS) }
            if (withTimeoutOrNull(5000) { ready.await() } != true) { created.shutdown(); return null }
            created.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { synchronized(pending) { pending.remove(id) }?.complete(Unit) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { synchronized(pending) { pending.remove(id) }?.complete(Unit) }
                override fun onError(id: String?, errorCode: Int) { synchronized(pending) { pending.remove(id) }?.complete(Unit) }
            })
            tts = created
            ttsEngine = p.engine
            created
        }
        val chosen = p.voice?.let { name -> runCatching { t.voices?.firstOrNull { it.name == name } }.getOrNull() }
        if (chosen != null) t.voice = chosen else t.language = Locale("en", "IN")
        t.setSpeechRate(p.rate)
        t.setPitch(p.pitch)
        return t
    }

    /** Speaks and returns when finished (or after a timeout). */
    suspend fun speakAndWait(text: String) {
        val t = engine() ?: return
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        synchronized(pending) { pending[id] = done }
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        withTimeoutOrNull(30_000) { done.await() }
    }

    suspend fun speak(text: String) { engine()?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString()) }

    fun stopSpeaking() { tts?.stop() }

    /** Installed text-to-speech engines (Samsung, Google, …). */
    suspend fun engines(): List<TtsEngine> {
        val t = engine() ?: return emptyList()
        val def = t.defaultEngine
        return t.engines.orEmpty().map { TtsEngine(it.name, it.label, it.name == def) }
    }

    /** English voices of the current engine, Indian English first. */
    suspend fun voices(): List<TtsVoice> {
        val t = engine() ?: return emptyList()
        val all = runCatching { t.voices.orEmpty() }.getOrDefault(emptySet())
        return all.filter { it.locale.language == "en" && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedWith(compareBy({ if (it.locale.country == "IN") 0 else 1 }, { it.locale.country }, { it.isNetworkConnectionRequired }, { it.name }))
            .map { v ->
                TtsVoice(v.name, "${v.locale.getDisplayCountry(Locale.ENGLISH).ifEmpty { "English" }} · ${shortName(v.name)}", !v.isNetworkConnectionRequired)
            }
    }

    private fun shortName(name: String) = name.substringAfterLast('#').removePrefix("en-").removePrefix("en_").replace("-local", "").replace("-network", " (online)")
}
