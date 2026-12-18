package app.openfriday.assistant

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tamil, Hindi and Malayalam. Friday's commands work in English, so a request is translated to English and the
 * answer back, all on the phone: ML Kit's offline translator for Hindi and Tamil (about 30 MB each, downloaded once),
 * and Gemini Nano for Malayalam, which ML Kit doesn't offer. If neither works, the answer stays in English.
 */
@Singleton
class Language @Inject constructor(private val nano: GeminiNano, private val onDevice: OnDevice) {
    private fun mlkit(code: String) = when (code) { "hi" -> TranslateLanguage.HINDI; "ta" -> TranslateLanguage.TAMIL; else -> null }

    /** Which of English, Tamil, Hindi or Malayalam a request is in, from its script (each has its own letters). */
    fun detect(text: String): String {
        var ta = 0; var hi = 0; var ml = 0
        for (c in text) when (c.code) { in 0x0B80..0x0BFF -> ta++; in 0x0900..0x097F -> hi++; in 0x0D00..0x0D7F -> ml++ }
        val best = maxOf(ta, hi, ml)
        return when { best == 0 -> "en"; best == ta -> "ta"; best == hi -> "hi"; else -> "ml" }
    }

    private val romanWords = setOf(
        // Tamil
        "enna", "epdi", "eppadi", "irukka", "irukeenga", "vanakkam", "vanakam", "vanakanda", "naalaiku", "nalaiku", "inniku", "innaiku", "pannu", "pannunga",
        "sollu", "sollunga", "panna", "venum", "vendam", "yaaru", "enga", "inga", "anga", "romba", "konjam", "seri", "illa", "irukku", "vaanilai", "mapla", "machi", "da", "di", "pandra",
        // Hindi
        "kya", "hai", "kaise", "kaisa", "aaj", "kal", "batao", "bata", "karo", "kitna", "kitne", "mera", "mujhe", "nahi", "haan", "acha", "accha", "yaar", "bhai",
        // Malayalam
        "entha", "enthu", "evide", "ningal", "sukhamano", "parayu", "innu", "nale", "venam", "alle",
    )

    /** Tamil, Hindi or Malayalam written in English letters ("vanakkam, epdi irukka"). */
    fun romanised(text: String): Boolean {
        val w = text.lowercase().split(Regex("[^a-z]+")).filter { it.isNotBlank() }
        val hits = w.count { it in romanWords }
        return hits >= 2 || (hits == 1 && w.size <= 3)
    }

    private val warm = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Fetches the Hindi and Tamil packs once, on Wi-Fi, so the first non-English request doesn't wait. */
    fun warmUp() {
        if (!warm.compareAndSet(false, true)) return
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            listOf(TranslateLanguage.TAMIL, TranslateLanguage.HINDI).forEach { l ->
                runCatching {
                    val c = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(l).build())
                    try { c.downloadModelIfNeeded(DownloadConditions.Builder().requireWifi().build()).await() } finally { c.close() }
                }
            }
        }
    }

    fun label(code: String) = when (code) { "hi" -> "Hindi"; "ta" -> "Tamil"; "ml" -> "Malayalam"; else -> "English" }

    suspend fun toEnglish(text: String, code: String): String =
        if (code == "en" || text.all { it.code < 128 }) text else translate(text, code, "en") ?: text

    suspend fun fromEnglish(text: String, code: String): String = if (code == "en") text else translate(text, "en", code) ?: text

    /** Downloads the offline model ahead of time (on Wi-Fi or mobile data). True when ready. */
    suspend fun prepare(code: String): Boolean = mlkit(code)?.let { l ->
        runCatching {
            val c = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(TranslateLanguage.ENGLISH).setTargetLanguage(l).build())
            try { c.downloadModelIfNeeded(DownloadConditions.Builder().build()).await(); true } finally { c.close() }
        }.getOrDefault(false)
    } ?: (nano.state.value == GeminiNano.State.READY)

    /** Never keeps Friday waiting: if the offline model is still downloading, answer in English this time. */
    private suspend fun translate(text: String, from: String, to: String): String? =
        kotlinx.coroutines.withTimeoutOrNull(12_000) { translateNow(text, from, to) }

    private suspend fun translateNow(text: String, from: String, to: String): String? {
        val src = if (from == "en") TranslateLanguage.ENGLISH else mlkit(from)
        val dst = if (to == "en") TranslateLanguage.ENGLISH else mlkit(to)
        if (src != null && dst != null) return runCatching {
            val c = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(src).setTargetLanguage(dst).build())
            try { c.downloadModelIfNeeded(DownloadConditions.Builder().build()).await(); c.translate(text).await() } finally { c.close() }
        }.getOrNull()
        // Malayalam: the on-device model.
        val target = label(to)
        return onDevice.generate(
            "Translate this into $target. Keep numbers, ₹ amounts, names and times exactly as they are. Reply with only the translation.\n\n$text",
            temperature = 0f, maxTokens = 300,
        )?.trim()?.takeIf { it.isNotBlank() }
    }
}
