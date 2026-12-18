package app.openfriday.assistant

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import app.openfriday.core.security.DatabaseKeyStore
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Offline models that run on the phone with Google's LiteRT-LM runtime (.litertlm files). The person downloads
 * the ones they want from Hugging Face (the phone fetches them; nothing else is sent) or adds their own file.
 * Like Gemini Nano, they can see the person's own data because nothing leaves the phone.
 */
@Singleton
class LocalModels @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secrets: DatabaseKeyStore,
) {
    data class Spec(val id: String, val label: String, val repo: String, val file: String, val commit: String, val bytes: Long, val minRamGb: Int, val note: String, val gated: Boolean)

    /** From Google AI Edge Gallery's model list (Dec 2026). Gemma models need a free Hugging Face token after accepting Google's licence. */
    val catalog = listOf(
        Spec("gemma-4-e2b", "Gemma 4 E2B", "litert-community/gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm", "6e5c4f1e395deb959c494953478fa5cec4b8008f", 2_588_147_712, 8, "Good all-rounder, fast", true),
        Spec("gemma-4-e4b", "Gemma 4 E4B", "litert-community/gemma-4-E4B-it-litert-lm", "gemma-4-E4B-it.litertlm", "28299f30ee4d43294517a4ac93abd6163412f07f", 3_659_530_240, 12, "Smartest offline choice, slower", true),
        Spec("gemma-3n-e2b", "Gemma 3n E2B", "google/gemma-3n-E2B-it-litert-lm", "gemma-3n-E2B-it-int4.litertlm", "ba9ca88da013b537b6ed38108be609b8db1c3a16", 3_655_827_456, 8, "Previous Gemma, steady", true),
        Spec("gemma3-1b", "Gemma 3 1B", "litert-community/Gemma3-1B-IT", "gemma3-1b-it-int4.litertlm", "42d538a932e8d5b12e6b3b455f5572560bd60b2c", 584_417_280, 6, "Tiny and quick, basic answers", true),
        Spec("qwen2.5-1.5b", "Qwen 2.5 1.5B", "litert-community/Qwen2.5-1.5B-Instruct", "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm", "19edb84c69a0212f29a6ef17ba0d6f278b6a1614", 1_597_931_520, 6, "No token needed", false),
        Spec("deepseek-r1-1.5b", "DeepSeek R1 Distill 1.5B", "litert-community/DeepSeek-R1-Distill-Qwen-1.5B", "DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm", "e34bb88632342d1f9640bad579a45134eb1cf988", 1_833_451_520, 6, "Thinks step by step, slower; no token needed", false),
    )

    private val dir get() = File(context.getExternalFilesDir(null), "models").apply { mkdirs() }
    fun fileOf(id: String) = File(dir, "$id.litertlm")
    fun installed(): List<String> = dir.listFiles().orEmpty().filter { it.name.endsWith(".litertlm") && it.length() > 1_000_000 }.map { it.name.removeSuffix(".litertlm") }
    fun label(id: String) = catalog.firstOrNull { it.id == id }?.label ?: id
    fun hasToken() = !secrets.secret(TOKEN).isNullOrBlank()
    fun setToken(t: String?) = secrets.saveSecret(TOKEN, t?.trim()?.ifBlank { null })

    /** Download progress per model id, 0..1, while a download runs. */
    val progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    private val dm get() = context.getSystemService(DownloadManager::class.java)
    private val prefs get() = context.getSharedPreferences("local_models", Context.MODE_PRIVATE)

    /** Starts a system download (survives the app closing; shows in the notification shade). */
    fun download(s: Spec) {
        val target = File(dir, "${s.id}.part")
        target.delete()
        val req = DownloadManager.Request(Uri.parse("https://huggingface.co/${s.repo}/resolve/${s.commit}/${s.file}?download=true"))
            .setTitle("Openfriday: ${s.label}")
            .setDescription("Offline AI model")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(target))
            .setAllowedOverMetered(true)
        secrets.secret(TOKEN)?.let { req.addRequestHeader("Authorization", "Bearer $it") }
        prefs.edit().putLong("dl_${s.id}", dm.enqueue(req)).apply()
        progress.value = progress.value + (s.id to 0f)
    }

    /** Updates [progress]; moves finished files into place. Returns an error text for a failed download. */
    fun poll(): String? {
        var error: String? = null
        val now = progress.value.toMutableMap()
        catalog.forEach { s ->
            val id = prefs.getLong("dl_${s.id}", -1).takeIf { it >= 0 } ?: return@forEach
            dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                if (!c.moveToFirst()) { prefs.edit().remove("dl_${s.id}").apply(); now.remove(s.id); return@use }
                val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        File(dir, "${s.id}.part").renameTo(fileOf(s.id)); prefs.edit().remove("dl_${s.id}").apply(); now.remove(s.id)
                    }
                    DownloadManager.STATUS_FAILED -> {
                        val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                        error = if (reason == 401 || reason == 403) "${s.label} needs a Hugging Face token, and Google's Gemma licence accepted on huggingface.co/${s.repo}."
                        else "${s.label} didn't download (error $reason)."
                        prefs.edit().remove("dl_${s.id}").apply(); now.remove(s.id)
                    }
                    else -> now[s.id] = (done.toFloat() / s.bytes).coerceIn(0f, 1f)
                }
            }
        }
        progress.value = now
        return error
    }

    fun cancel(id: String) {
        prefs.getLong("dl_$id", -1).takeIf { it >= 0 }?.let { dm.remove(it) }
        prefs.edit().remove("dl_$id").apply()
        progress.value = progress.value - id
    }

    /** Copies a .litertlm file the person picked into the models folder. */
    suspend fun addFile(uri: Uri, name: String): String = withContext(Dispatchers.IO) {
        val id = name.removeSuffix(".litertlm").lowercase().replace(Regex("[^a-z0-9._-]"), "-").take(60)
        context.contentResolver.openInputStream(uri)!!.use { input -> fileOf(id).outputStream().use { input.copyTo(it, 1 shl 20) } }
        id
    }

    fun delete(id: String) { if (loadedId == id) unload(); fileOf(id).delete() }

    private val lock = Mutex()
    private var engine: Engine? = null
    private var loadedId: String? = null

    private fun unload() { runCatching { engine?.close() }; engine = null; loadedId = null }

    /** Runs [prompt] on the installed model [id]. Loads it on first use (a few seconds). Null when it can't run. */
    suspend fun generate(id: String, prompt: String, temperature: Float = 0.3f, maxTokens: Int = 256): String? = withContext(Dispatchers.Default) {
        val file = fileOf(id)
        if (!file.exists()) return@withContext null
        lock.withLock {
            // GPU first; if loading or answering fails (e.g. while another app is on screen), reload on the CPU and try once more.
            run(id, file, prompt, temperature, maxTokens, cpu = cpuOnly) ?: if (!cpuOnly) {
                unload(); cpuOnly = true
                run(id, file, prompt, temperature, maxTokens, cpu = true)
            } else null
        }
    }

    private var cpuOnly = false

    private fun run(id: String, file: java.io.File, prompt: String, temperature: Float, maxTokens: Int, cpu: Boolean): String? = runCatching {
        if (loadedId != id || engine == null) {
            unload()
            val backend = if (cpu) Backend.CPU() else Backend.GPU()
            engine = Engine(EngineConfig(file.absolutePath, backend, cacheDir = context.cacheDir.absolutePath)).also { it.initialize() }
            loadedId = id
        }
        val conv = engine!!.createConversation(ConversationConfig(samplerConfig = SamplerConfig(40, 0.95, temperature.toDouble(), 0), maxOutputToken = maxTokens))
        conv.use { c ->
            c.sendMessage(prompt).contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                .replace(Regex("(?s)<think>.*?</think>"), "").trim().ifBlank { null }
        }
    }.onFailure { android.util.Log.w("LocalModels", "generate failed for $id on ${if (cpu) "CPU" else "GPU"} (prompt ${prompt.length} chars)", it) }.getOrNull()

    private companion object { const val TOKEN = "hf_token" }
}

/**
 * The model used for on-device work (understanding commands, private answers, translation, screen text):
 * the offline model the person picked, or Gemini Nano.
 */
@Singleton
class OnDevice @Inject constructor(private val nano: GeminiNano, private val local: LocalModels, private val voice: Voice) {
    suspend fun generate(prompt: String, temperature: Float = 0.2f, maxTokens: Int = 256): String? {
        val p = voice.prefs.first()
        if (p.brain == OFFLINE) p.brainModel?.let { id -> local.generate(id, prompt, temperature, maxTokens)?.let { return it } }
        return nano.generate(prompt, temperature, maxTokens)
    }
    suspend fun generateNano(prompt: String, temperature: Float = 0.2f, maxTokens: Int = 256): String? = nano.generate(prompt, temperature, maxTokens)
    companion object { const val OFFLINE = "offline" }
}
