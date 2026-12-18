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
import kotlinx.coroutines.launch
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
    /** The assistant's name, also the wake word. */
    val name: String = "Friday",
    /** Keep listening for a follow-up after answering a spoken question. */
    val followUp: Boolean = true,
    /** Used for weather and local news when location is off. */
    val homeCity: String? = null,
    /** Cloud AI for questions the built-in commands can't answer and for MCP tools: "gemini", "claude" or null (off). */
    val brain: String? = null,
    /** Model name for [brain]; null uses the default. */
    val brainModel: String? = null,
    /** Language Friday listens and answers in: en, hi, ta or ml. Commands are understood after translating to English. */
    val language: String = "en",
) {
    companion object {
        val SPEAK = booleanPreferencesKey("speak_replies")
        val ENGINE = stringPreferencesKey("tts_engine")
        val VOICE = stringPreferencesKey("tts_voice")
        /** Voice for a detected language: ta, hi, ml, or [INDIAN_ENGLISH] for Tanglish (the phone engine's voice name). */
        fun voiceFor(lang: String) = stringPreferencesKey("tts_voice_$lang")
        val RATE = floatPreferencesKey("tts_rate")
        val PITCH = floatPreferencesKey("tts_pitch")
        val WAKE = booleanPreferencesKey("wake_word")
        val NAME = stringPreferencesKey("assistant_name")
        val FOLLOW_UP = booleanPreferencesKey("follow_up")
        val HOME_CITY = stringPreferencesKey("home_city")
        val BRAIN = stringPreferencesKey("cloud_brain")
        val BRAIN_MODEL = stringPreferencesKey("cloud_brain_model")
        val LANGUAGE = stringPreferencesKey("assistant_language")
        /** "phone" (the phone's speech service, default), "moonshine" or "whisper" (offline). */
        val ASR = stringPreferencesKey("asr_engine")
    }
}

data class TtsEngine(val pkg: String, val label: String, val isDefault: Boolean)
data class TtsVoice(val name: String, val label: String, val offline: Boolean)

/** Engine id for the built-in natural voice, stored in [VoicePrefs.engine]. */
const val NATURAL = "openfriday.natural"

/** [Voice.spoken] for Tamil, Hindi or Malayalam written in English letters: read by an Indian English voice. */
const val INDIAN_ENGLISH = "en-in"

/** On-device speech to text (Android's on-device recogniser when present) and spoken replies. */
@Singleton
class Voice @Inject constructor(
    @ApplicationContext private val context: Context,
    val natural: NaturalVoice,
    val offlineAsr: OfflineAsr,
) {
    enum class State { IDLE, LISTENING, ERROR }

    val state = MutableStateFlow(State.IDLE)
    val partial = MutableStateFlow("")
    /** Microphone loudness 0..1 while listening, for the voice-mode orb. */
    val level = MutableStateFlow(0f)
    /** True while a reply is being read aloud. */
    val speaking = MutableStateFlow(false)
    /** Loudness 0..1 of Friday's own voice while speaking (system voices: a pulse on each word). */
    val outLevel = MutableStateFlow(0f)
    @Volatile private var wordAt = 0L
    @Volatile private var wordLen = 0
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
            name = it[VoicePrefs.NAME]?.takeIf { n -> n.isNotBlank() } ?: "Friday",
            followUp = it[VoicePrefs.FOLLOW_UP] ?: true,
            homeCity = it[VoicePrefs.HOME_CITY]?.takeIf { c -> c.isNotBlank() },
            brain = it[VoicePrefs.BRAIN],
            brainModel = it[VoicePrefs.BRAIN_MODEL]?.takeIf { m -> m.isNotBlank() },
            language = it[VoicePrefs.LANGUAGE] ?: "en",
        )
    }

    /** The language of the last request (detected, not a setting). Answers are spoken in it. */
    @Volatile var spoken: String = "en"
    @Volatile var language: String = "en"
        private set

    @Volatile var asr: String = "phone"
        private set

    private val asrScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    private var asrJob: kotlinx.coroutines.Job? = null

    init {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch { prefs.collect { language = it.language } }
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch { context.assistantStore.data.collect { asr = it[VoicePrefs.ASR] ?: "phone" } }
    }

    private fun offlineModel(): OfflineAsr.Model? = OfflineAsr.Model.entries.firstOrNull { it.id == asr && offlineAsr.isReady(it) }

    /** Offline recognition with Moonshine or Whisper. */
    private fun listenOffline(m: OfflineAsr.Model, onResult: (String?) -> Unit) {
        partial.value = ""
        asrJob = asrScope.launch {
            val text = offlineAsr.listenOnce(m, onLevel = { level.value = it }, onStart = { state.value = State.LISTENING })
            state.value = State.IDLE
            onResult(text)
        }
    }

    suspend fun update(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.assistantStore.edit { change(it) }
        // Engine or voice changed: rebuild on next use.
        val p = prefs.first()
        val sys = p.engine.takeUnless { it == NATURAL }
        if (sys != ttsEngine) { tts?.shutdown(); tts = null }
    }

    val onDevice: Boolean get() = runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    /** Must be called on the main thread. [onResult] gets the final text, or null on error/no speech. */
    fun listen(onResult: (String?) -> Unit) {
        stop()
        offlineModel()?.let { listenOffline(it, onResult); return }
        // The phone's speech service with language detection across the four languages; the private on-device
        // recognizer is the fallback when there is no speech service.
        listenWith(!SpeechRecognizer.isRecognitionAvailable(context) && onDevice, onResult)
    }

    /**
     * English uses the private on-device recognizer. Tamil, Hindi and Malayalam use the phone's speech service
     * (Google), because the on-device recognizer often has no pack for them and failed silently.
     */
    private fun listenWith(local: Boolean, onResult: (String?) -> Unit) {
        val r = if (local) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context)
        else { state.value = State.ERROR; onResult(null); return }
        recognizer = r
        partial.value = ""
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { state.value = State.LISTENING }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                release()
                // Language pack missing on the on-device recognizer: try the phone's speech service once.
                if (local && error in setOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_CLIENT)
                    && SpeechRecognizer.isRecognitionAvailable(context)) { listenWith(false, onResult); return }
                // No internet for the phone's speech service: use a downloaded offline model instead.
                if (error in setOf(SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER)) {
                    OfflineAsr.Model.entries.firstOrNull { offlineAsr.isReady(it) }?.let { listenOffline(it, onResult); return }
                }
                state.value = State.IDLE; onResult(null)
            }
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
            val langs = arrayListOf("en-IN", "ta-IN", "hi-IN", "ml-IN")
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, langs)
                putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, langs)
            }
            putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES", arrayOf("ta-IN", "hi-IN", "ml-IN"))
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, local)
        })
    }

    fun stop() {
        asrJob?.cancel(); asrJob = null
        recognizer?.let { runCatching { it.stopListening() } }
        release()
        level.value = 0f
        state.value = State.IDLE
    }

    private fun release() { recognizer?.let { runCatching { it.destroy() } }; recognizer = null }

    /** A ready engine with the saved voice, speed and pitch applied. */
    private suspend fun engine(): TextToSpeech? {
        val lang = if (spoken == INDIAN_ENGLISH) "en" else spoken
        val plain = spoken != "en" // another language, or Indian English for Tanglish: the phone's engine, no saved voice
        val p = prefs.first().let { if (it.engine == NATURAL || plain) it.copy(engine = if (plain) null else it.engine.takeUnless { e -> e == NATURAL }, voice = if (plain) null else it.voice) else it }
        val existing = tts
        val t = if (existing != null && ttsEngine == p.engine) existing else {
            existing?.shutdown()
            val ready = CompletableDeferred<Boolean>()
            val created = if (p.engine != null) TextToSpeech(context, { ready.complete(it == TextToSpeech.SUCCESS) }, p.engine)
            else TextToSpeech(context) { ready.complete(it == TextToSpeech.SUCCESS) }
            if (withTimeoutOrNull(5000) { ready.await() } != true) { created.shutdown(); return null }
            created.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) { wordAt = System.nanoTime(); wordLen = end - start }
                override fun onDone(id: String?) { synchronized(pending) { pending.remove(id) }?.complete(Unit) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { synchronized(pending) { pending.remove(id) }?.complete(Unit) }
                override fun onError(id: String?, errorCode: Int) { synchronized(pending) { pending.remove(id) }?.complete(Unit) }
                override fun onStop(id: String?, interrupted: Boolean) { synchronized(pending) { pending.remove(id) }?.complete(Unit) }
            })
            tts = created
            ttsEngine = p.engine
            created
        }
        val wanted = if (plain) context.assistantStore.data.first()[VoicePrefs.voiceFor(spoken)] else p.voice
        val chosen = wanted?.let { name -> runCatching { t.voices?.firstOrNull { it.name == name } }.getOrNull() }
        if (chosen != null) t.voice = chosen
        else if (t.setLanguage(Locale(lang, "IN")) < TextToSpeech.LANG_AVAILABLE) t.setLanguage(Locale("en", "IN")) // voice data missing: speak English rather than nothing
        t.setSpeechRate(p.rate)
        t.setPitch(p.pitch)
        return t
    }

    /** True when the natural (Kokoro) voice is chosen and downloaded. */
    private suspend fun naturalSpeaker(): Pair<Int, Float>? {
        val p = prefs.first()
        if (p.engine != NATURAL || spoken != "en" || !natural.isReady()) return null
        return (p.voice?.toIntOrNull() ?: 1) to p.rate
    }

    /** Speaks and returns when finished (or after a timeout). */
    suspend fun speakAndWait(text: String) {
        speaking.value = true
        try { speakAndWaitInner(text) } finally { speaking.value = false }
    }

    private suspend fun speakAndWaitInner(text: String) {
        naturalSpeaker()?.let { (sid, rate) -> if (natural.speak(text, sid, rate)) return }
        val t = engine() ?: return
        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Unit>()
        synchronized(pending) { pending[id] = done }
        wordAt = 0L
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        // The phone's engines don't share their audio, so each spoken word gives a short swell instead.
        val pulse = speakScope.launch {
            while (true) {
                val since = (System.nanoTime() - wordAt) / 1e9f
                val word = (0.25f + wordLen.coerceAtMost(10) * 0.05f)
                outLevel.value = if (wordAt == 0L) 0.3f else (0.18f + word * kotlin.math.exp(-since * 5f) * (0.8f + 0.2f * kotlin.math.sin(since * 40f))).coerceIn(0f, 1f)
                kotlinx.coroutines.delay(16)
            }
        }
        try { withTimeoutOrNull(30_000) { done.await() } } finally { pulse.cancel(); outLevel.value = 0f }
    }

    /** Starts speaking without waiting for the end. */
    suspend fun speak(text: String) {
        if (naturalSpeaker() != null) { speakScope.launch { speakAndWait(text) }; return }
        engine()?.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    private val speakScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    fun stopSpeaking() { tts?.stop(); natural.stop(); speaking.value = false }

    /** Installed text-to-speech engines (Samsung, Google, …). */
    suspend fun engines(): List<TtsEngine> {
        val natural = TtsEngine(NATURAL, "Natural voice (on this phone, best quality)", false)
        val t = engine() ?: return listOf(natural)
        val def = t.defaultEngine
        return listOf(natural) + t.engines.orEmpty().map { TtsEngine(it.name, it.label, it.name == def) }
    }

    /** English voices of the current engine, Indian English first. */
    suspend fun voices(): List<TtsVoice> {
        if (prefs.first().engine == NATURAL) return NaturalVoice.SPEAKERS.map { TtsVoice(it.id.toString(), it.label, true) }
        val t = engine() ?: return emptyList()
        val all = runCatching { t.voices.orEmpty() }.getOrDefault(emptySet())
        return all.filter { it.locale.language == "en" && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedWith(compareBy({ if (it.locale.country == "IN") 0 else 1 }, { it.locale.country }, { it.isNetworkConnectionRequired }, { it.name }))
            .map { v ->
                TtsVoice(v.name, "${v.locale.getDisplayCountry(Locale.ENGLISH).ifEmpty { "English" }} · ${shortName(v.name)}", !v.isNetworkConnectionRequired)
            }
    }

    /** The phone engine's voices for one language (ta, hi, ml, or [INDIAN_ENGLISH]), Indian ones first. Includes ones still to download. */
    suspend fun voicesFor(lang: String): List<TtsVoice> {
        val t = systemTts() ?: return emptyList()
        val code = if (lang == INDIAN_ENGLISH) "en" else lang
        return runCatching { t.voices.orEmpty() }.getOrDefault(emptySet())
            .filter { it.locale.language == code && (code != "en" || it.locale.country == "IN") }
            .sortedWith(compareBy({ it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }, { it.isNetworkConnectionRequired }, { it.name }))
            .map { v ->
                val missing = v.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                TtsVoice(v.name, prettyVoice(v.name) + if (missing) " · not downloaded" else "", !v.isNetworkConnectionRequired)
            }
    }

    suspend fun setVoiceFor(lang: String, name: String?) {
        context.assistantStore.edit { if (name == null) it.remove(VoicePrefs.voiceFor(lang)) else it[VoicePrefs.voiceFor(lang)] = name }
    }

    suspend fun voiceFor(lang: String): String? = context.assistantStore.data.first()[VoicePrefs.voiceFor(lang)]

    /** Plays a sample in that voice. */
    suspend fun preview(lang: String, name: String?, sample: String) {
        val t = systemTts() ?: return
        val code = if (lang == INDIAN_ENGLISH) "en" else lang
        val v = name?.let { n -> runCatching { t.voices?.firstOrNull { it.name == n } }.getOrNull() }
        if (v != null) t.voice = v else t.setLanguage(Locale(code, "IN"))
        t.speak(sample, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    private var listTts: TextToSpeech? = null

    /** The phone's default speech engine (usually Google), used for Indian languages. */
    private suspend fun systemTts(): TextToSpeech? {
        listTts?.let { return it }
        val ready = CompletableDeferred<Boolean>()
        val t = TextToSpeech(context) { ready.complete(it == TextToSpeech.SUCCESS) }
        if (withTimeoutOrNull(5000) { ready.await() } != true) { t.shutdown(); return null }
        listTts = t
        return t
    }

    /** "ta-in-x-tag-local" → "Voice TAG · offline". */
    private fun prettyVoice(name: String): String {
        val tag = Regex("""x-([a-z]{3})""").find(name)?.groupValues?.get(1)?.uppercase() ?: name.substringAfterLast('#')
        return "Voice $tag · " + if (name.contains("network")) "online" else "offline"
    }

    private fun shortName(name: String) = name.substringAfterLast('#').removePrefix("en-").removePrefix("en_").replace("-local", "").replace("-network", " (online)")
}
