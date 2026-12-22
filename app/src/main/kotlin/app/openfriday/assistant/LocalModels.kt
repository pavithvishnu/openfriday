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
    enum class Kind { CHAT, COMMAND, EMBED }

    /** [file] blank: the phone looks the file up in the repo when downloading. [vision]: can look at photos. */
    data class Spec(
        val id: String, val label: String, val repo: String, val file: String, val commit: String, val bytes: Long, val minRamGb: Int, val note: String, val gated: Boolean,
        val kind: Kind = Kind.CHAT, val vision: Boolean = false,
    )

    /** From Google AI Edge Gallery's model list (Dec 2026). Gemma models need a free Hugging Face token after accepting Google's licence. */
    val catalog = listOf(
        Spec("gemma-4-e2b", "Gemma 4 E2B", "litert-community/gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm", "6e5c4f1e395deb959c494953478fa5cec4b8008f", 2_588_147_712, 8, "Best for using apps for you; sees photos", true, vision = true),
        Spec("gemma-4-e4b", "Gemma 4 E4B", "litert-community/gemma-4-E4B-it-litert-lm", "gemma-4-E4B-it.litertlm", "28299f30ee4d43294517a4ac93abd6163412f07f", 3_659_530_240, 12, "Smartest offline choice, slower; sees photos", true, vision = true),
        Spec("gemma-3n-e2b", "Gemma 3n E2B", "google/gemma-3n-E2B-it-litert-lm", "gemma-3n-E2B-it-int4.litertlm", "ba9ca88da013b537b6ed38108be609b8db1c3a16", 3_655_827_456, 8, "Previous Gemma, steady; sees photos", true, vision = true),
        Spec("gemma-3n-e4b", "Gemma 3n E4B", "google/gemma-3n-E4B-it-litert-lm", "gemma-3n-E4B-it-int4.litertlm", "297ed75955702dec3503e00c2c2ecbbf475300bc", 4_919_541_760, 12, "Bigger Gemma 3n; sees photos", true, vision = true),
        Spec("phi-4-mini", "Phi-4 mini", "litert-community/Phi-4-mini-instruct", "Phi-4-mini-instruct_multi-prefill-seq_q8_ekv4096.litertlm", "054f4e2694a86f81a129a40596e08b8d74770a9d", 3_910_090_752, 8, "Microsoft's 3.8B, good at reasoning; no token needed", false),
        Spec("qwen3-0.6b", "Qwen3 0.6B", "litert-community/Qwen3-0.6B", "", "main", 650_000_000, 4, "Very small and quick; file found on download", false),
        Spec("gemma3-270m", "Gemma 3 270M", "litert-community/gemma-3-270m-it", "", "main", 300_000_000, 4, "Tiniest Gemma, simple replies; file found on download", true),
        Spec("gemma3-1b", "Gemma 3 1B", "litert-community/Gemma3-1B-IT", "gemma3-1b-it-int4.litertlm", "42d538a932e8d5b12e6b3b455f5572560bd60b2c", 584_417_280, 6, "Tiny and quick, basic answers", true),
        Spec("qwen2.5-1.5b", "Qwen 2.5 1.5B", "litert-community/Qwen2.5-1.5B-Instruct", "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.litertlm", "19edb84c69a0212f29a6ef17ba0d6f278b6a1614", 1_597_931_520, 6, "No token needed", false),
        Spec("deepseek-r1-1.5b", "DeepSeek R1 Distill 1.5B", "litert-community/DeepSeek-R1-Distill-Qwen-1.5B", "DeepSeek-R1-Distill-Qwen-1.5B_multi-prefill-seq_q8_ekv4096.litertlm", "e34bb88632342d1f9640bad579a45134eb1cf988", 1_833_451_520, 6, "Thinks step by step, slower; no token needed", false),
        // Helpers, not chat models.
        Spec(COMMANDS, "FunctionGemma 270M (Mobile Actions)", "litert-community/functiongemma-270m-ft-mobile-actions", "mobile_actions_q8_ekv1024.litertlm", "38942192c9b723af836d489074823ff33d4a3e7a", 288_964_608, 4, "Understands phone commands offline in a blink (torch, Wi-Fi, maps, contacts, calendar, email)", true, kind = Kind.COMMAND),
        Spec(EMBED, "EmbeddingGemma 2", "litert-community/embeddinggemma-2-740m-litert-lm", "embeddinggemma-2-740m.litertlm", "86b903a293f96d042bb92e1b7af333d94114458f", 484_622_336, 4, "Search your journal, documents and notes by meaning", true, kind = Kind.EMBED),
    )

    fun spec(id: String) = catalog.firstOrNull { it.id == id }
    /** Installed models that can chat (the helpers above are left out). */
    fun installedChat(): List<String> = installed().filter { (spec(it)?.kind ?: Kind.CHAT) == Kind.CHAT }
    fun has(id: String) = id in installed()
    /** An installed model that can look at photos, preferring the chosen one. */
    fun visionModel(preferred: String?): String? = installed().filter { spec(it)?.vision == true }.let { v -> v.firstOrNull { it == preferred } ?: v.firstOrNull() }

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
    suspend fun download(s: Spec) {
        // A second tap while it downloads used to delete the half-done file and fail both downloads.
        if (prefs.getLong("dl_${s.id}", -1) >= 0 || has(s.id)) return
        val target = File(dir, "${s.id}.part")
        target.delete()
        val file = s.file.ifBlank { findFile(s.repo) ?: error("No .litertlm file found in huggingface.co/${s.repo}") }
        val url = "https://huggingface.co/${s.repo}/resolve/${s.commit}/$file?download=true"
        // Gemma models are gated: check access first, so a missing licence shows a clear message, not "unsuccessful".
        if (s.gated) when (val code = accessCode(url)) {
            401, 403 -> error(if (!hasToken()) "${s.label} needs a free Hugging Face token. Add it under Hugging Face token below."
                else "Your Hugging Face account hasn't accepted Google's Gemma licence for ${s.label}. Open huggingface.co/${s.repo}, sign in, tap \"Agree and access repository\", then tap Download again.")
            404 -> error("${s.label}'s file has moved on Hugging Face. Tell Friday's developer.")
            else -> android.util.Log.i("LocalModels", "${s.id} access check: $code")
        }
        val req = DownloadManager.Request(Uri.parse(url))
            .setTitle("Openfriday: ${s.label}")
            .setDescription("Offline AI model")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(target))
            .setAllowedOverMetered(true)
        secrets.secret(TOKEN)?.let { req.addRequestHeader("Authorization", "Bearer $it") }
        prefs.edit().putLong("dl_${s.id}", dm.enqueue(req)).apply()
        progress.value = progress.value + (s.id to 0f)
    }

    /** HTTP status for the first byte of [url] with the saved token (-1 when offline). */
    private suspend fun accessCode(url: String): Int = withContext(Dispatchers.IO) {
        runCatching {
            val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            secrets.secret(TOKEN)?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            c.setRequestProperty("Range", "bytes=0-0")
            c.connectTimeout = 15_000; c.readTimeout = 15_000
            c.responseCode.also { c.disconnect() }
        }.getOrDefault(-1)
    }

    /** Looks up the model file in a Hugging Face repo (the smallest int8/int4 .litertlm, preferring a 4096 context). */
    private suspend fun findFile(repo: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val c = java.net.URL("https://huggingface.co/api/models/$repo/tree/main").openConnection() as java.net.HttpURLConnection
            secrets.secret(TOKEN)?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            c.connectTimeout = 15_000; c.readTimeout = 15_000
            val arr = org.json.JSONArray(c.inputStream.bufferedReader().readText())
            val files = (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("path").endsWith(".litertlm") }
            files.sortedWith(compareBy({ !it.optString("path").contains("4096") }, { it.optLong("size", Long.MAX_VALUE) })).firstOrNull()?.optString("path")
        }.onFailure { android.util.Log.w("LocalModels", "file lookup failed for $repo", it) }.getOrNull()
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
                        error = if (reason == 401 || reason == 403) "${s.label} needs Google's Gemma licence accepted on huggingface.co/${s.repo} (sign in there, tap \"Agree and access repository\"), then Download again."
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

    fun delete(id: String) {
        if (loadedId?.substringBefore('+') == id) unload()
        if (id == EMBED) { runCatching { embedder?.close() }; embedder = null }
        fileOf(id).delete()
    }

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

    private var embedder: com.google.ai.edge.litertlm.EmbeddingEngine? = null

    /** Meaning vectors for [texts] with EmbeddingGemma (null when it isn't downloaded or fails). Normalised, so a dot product is the similarity. */
    suspend fun embed(texts: List<String>): List<FloatArray>? = withContext(Dispatchers.Default) {
        val file = fileOf(EMBED)
        if (!file.exists() || texts.isEmpty()) return@withContext null
        lock.withLock {
            runCatching {
                val e = embedder ?: com.google.ai.edge.litertlm.EmbeddingEngine(
                    com.google.ai.edge.litertlm.EmbeddingEngineConfig(file.absolutePath, Backend.CPU()),
                ).also { it.initialize(); embedder = it }
                val opts = com.google.ai.edge.litertlm.EmbeddingOptions(true)
                texts.chunked(16).flatMap { chunk ->
                    e.computeEmbeddingBatch(chunk.map { listOf(com.google.ai.edge.litertlm.InputData.Text(it.take(1500))) }, opts).map { it.embedding }
                }
            }.onFailure { android.util.Log.w("LocalModels", "embedding failed", it) }.getOrNull()
        }
    }

    /** A tool the command model may call: name, description and parameter names → descriptions. */
    data class ToolSpec(val name: String, val description: String, val params: Map<String, String> = emptyMap(), val required: List<String> = emptyList())

    /** Runs the FunctionGemma command model and returns the function it chose, or null. */
    suspend fun callTool(text: String, tools: List<ToolSpec>): Pair<String, Map<String, Any?>>? = withContext(Dispatchers.Default) {
        val file = fileOf(COMMANDS)
        if (!file.exists()) return@withContext null
        lock.withLock {
            runCatching {
                if (loadedId != COMMANDS || engine == null) {
                    unload()
                    engine = Engine(EngineConfig(file.absolutePath, Backend.CPU(), cacheDir = context.cacheDir.absolutePath)).also { it.initialize() }
                    loadedId = COMMANDS
                }
                val providers = tools.map { t ->
                    com.google.ai.edge.litertlm.tool(object : com.google.ai.edge.litertlm.OpenApiTool {
                        override fun getToolDescriptionJsonString(): String = org.json.JSONObject().apply {
                            put("name", t.name); put("description", t.description)
                            put("parameters", org.json.JSONObject().apply {
                                put("type", "object")
                                put("properties", org.json.JSONObject().apply { t.params.forEach { (k, d) -> put(k, org.json.JSONObject().put("type", "string").put("description", d)) } })
                                put("required", org.json.JSONArray(t.required))
                            })
                        }.toString()
                        override fun execute(paramsJsonString: String): String = "{}"
                    })
                }
                val conv = engine!!.createConversation(ConversationConfig(
                    systemInstruction = Contents.of("You are a model that can do function calling with the following functions"),
                    tools = providers, samplerConfig = SamplerConfig(1, 1.0, 0.0, 0), automaticToolCalling = false, maxOutputToken = 128,
                ))
                conv.use { c -> c.sendMessage(text).toolCalls.firstOrNull()?.let { it.name to it.arguments } }
            }.onFailure { android.util.Log.w("LocalModels", "command model failed", it) }.getOrNull()
        }
    }

    /** Asks a vision model about a photo (JPEG/PNG bytes). */
    suspend fun askImage(id: String, image: ByteArray, question: String): String? = withContext(Dispatchers.Default) {
        val file = fileOf(id)
        if (!file.exists()) return@withContext null
        lock.withLock {
            runCatching {
                if (loadedId != "$id+vision" || engine == null) {
                    unload()
                    engine = Engine(EngineConfig(file.absolutePath, Backend.GPU(), visionBackend = Backend.GPU(), cacheDir = context.cacheDir.absolutePath)).also { it.initialize() }
                    loadedId = "$id+vision"
                }
                engine!!.createConversation(ConversationConfig(samplerConfig = SamplerConfig(40, 0.95, 0.3, 0), maxOutputToken = 300)).use { c ->
                    c.sendMessage(Contents.of(Content.ImageBytes(image), Content.Text(question))).contents.contents
                        .filterIsInstance<Content.Text>().joinToString("") { it.text }.trim().ifBlank { null }
                }
            }.onFailure { android.util.Log.w("LocalModels", "image question failed on $id", it) }.getOrNull()
        }
    }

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

    companion object {
        /** Shown first: a strong one that sees photos, a small one that needs no account, and search by meaning. */
        val RECOMMENDED = setOf("gemma-4-e2b", "qwen2.5-1.5b", "embeddinggemma-2")
        private const val TOKEN = "hf_token"; const val COMMANDS = "functiongemma-mobile-actions"; const val EMBED = "embeddinggemma-2" }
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
    /** Gemini Nano is downloaded and ready on this phone. */
    fun nanoReady() = nano.state.value == GeminiNano.State.READY
    companion object {
        const val OFFLINE = "offline"
        /** Auto: Friday picks a model for each request, by how hard it is and what's available right now. */
        const val AUTO = "auto"
    }
}
