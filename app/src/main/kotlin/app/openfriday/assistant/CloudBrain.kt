package app.openfriday.assistant

import app.openfriday.core.security.DatabaseKeyStore
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaTool
import com.anthropic.models.beta.messages.BetaToolResultBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The optional cloud AI that answers what Friday's built-in commands can't, and calls tools from connected
 * MCP servers. Gemini (free tier, the person's own key) or Claude (the person's own key), chosen in Settings.
 */
@Singleton
class CloudBrain @Inject constructor(
    private val secrets: DatabaseKeyStore,
    private val settings: app.openfriday.core.settings.SettingsRepository,
    private val sent: SentLog,
) {
    enum class Provider(val id: String, val label: String) {
        GEMINI("gemini", "Gemini (free tier)"),
        /** NVIDIA's free, rate-limited developer API (Nemotron and other open models), OpenAI-compatible. */
        NVIDIA("nvidia", "NVIDIA Nemotron (free)"),
        /** OpenRouter: only its free ":free" models are offered. */
        OPENROUTER("openrouter", "OpenRouter (free models)"),
        CLAUDE("claude", "Claude"),
        /** A model the person runs on their home network: Ollama, LM Studio, llama.cpp server or any OpenAI-compatible server. */
        LOCAL("local", "Home network");
        companion object {
            fun of(id: String?) = entries.firstOrNull { it.id == id }
            val cloud = listOf(GEMINI, NVIDIA, OPENROUTER, CLAUDE)
            /** Free providers tried in this order when the chosen one fails. Claude (paid) is never a fallback. */
            val free = listOf(GEMINI, NVIDIA, OPENROUTER)
        }
    }

    data class Result(val text: String, val toolsUsed: List<String>, val sources: List<Pair<String, String>> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http = app.openfriday.core.Http.builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()

    fun hasKey(p: Provider) = if (p == Provider.LOCAL) !localUrl().isNullOrBlank() else !secrets.secret(keyName(p)).isNullOrBlank()

    /** Base address of the home-network server, e.g. http://192.168.0.20:11434 (Ollama) or http://192.168.0.20:1234 (LM Studio). */
    fun localUrl(): String? = secrets.secret("brain_local_url")?.trimEnd('/')
    fun setLocal(url: String?, key: String?) {
        // Saved even if public; [localBase] refuses to use an unencrypted address outside the home network.
        secrets.saveSecret("brain_local_url", url?.trim()?.trimEnd('/')?.ifBlank { null }?.let { if (it.startsWith("http")) it else "http://$it" })
        secrets.saveSecret(keyName(Provider.LOCAL), key?.trim()?.ifBlank { null })
        modelCache.remove(Provider.LOCAL)
    }
    fun setKey(p: Provider, key: String?) = secrets.saveSecret(keyName(p), key?.trim()?.ifBlank { null })
    private fun keyName(p: Provider) = "brain_${p.id}_key"

    /**
     * Answers [input] with [tools] available; [call] runs one tool and returns its text (or an error text).
     * [history] is the recent conversation, oldest first, as (person, Friday) pairs.
     */
    suspend fun run(
        provider: Provider,
        model: String?,
        system: String,
        history: List<Pair<String, String>>,
        input: String,
        tools: List<McpRepository.ToolRef>,
        call: suspend (McpRepository.ToolRef, JsonObject) -> String,
    ): Result {
        if (provider == Provider.LOCAL) return raw(provider, model, system, history, input, tools, call)
        val (clean, restore) = privacy()
        sent.add(Sent(System.currentTimeMillis(), provider.label, "Question", clean(input), history.size))
        val r = raw(provider, model, clean(system) + NAME_NOTE, history.map { clean(it.first) to clean(it.second) }, clean(input), tools) { ref, args ->
            clean(call(ref, restoreArgs(args, restore)))
        }
        return r.copy(text = restore(r.text))
    }

    /**
     * Like [run], but if the chosen provider fails (limit reached, offline, server error) the other free providers
     * with a saved key answer instead, then the home-network model. Returns the answer and who gave it.
     * A home-network choice never falls back to the cloud, and Claude (paid) is only used when chosen.
     */
    suspend fun runWithFallback(
        provider: Provider, model: String?, system: String, history: List<Pair<String, String>>, input: String,
        tools: List<McpRepository.ToolRef>, call: suspend (McpRepository.ToolRef, JsonObject) -> String,
    ): Pair<Result, Provider> {
        var last: Throwable? = null
        for ((p, m) in chain(provider, model)) {
            try { return run(p, m, system, history, input, tools, call).also { coolUntil.remove(p); lastGood = p } to p }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Throwable) { last = e; noteFailure(p, e) }
        }
        throw last ?: IllegalStateException("No AI answered")
    }

    /** The order [runWithFallback] tries: the choice first, then free providers with keys, then the home model. */
    fun chain(provider: Provider, model: String?): List<Pair<Provider, String?>> {
        if (provider == Provider.LOCAL) return listOf(provider to model)
        val all = listOf(provider to model) + (Provider.free + Provider.LOCAL).filter { it != provider && hasKey(it) }.map { it to null }
        // Providers that just hit their free limit or timed out go to the back for a while.
        return all.sortedBy { (p, _) -> if (resting(p)) 1 else 0 }
    }

    /** Providers that recently ran out of free use or timed out, and until when they rest. */
    private val coolUntil = java.util.concurrent.ConcurrentHashMap<Provider, Long>()
    fun resting(p: Provider) = (coolUntil[p] ?: 0L) > System.currentTimeMillis()
    /** The provider that answered last; tried first next time. */
    @Volatile var lastGood: Provider? = null
    /** Usable right now: a key (or home address) and not resting. */
    fun available(p: Provider) = hasKey(p) && !resting(p)

    /** Remembers a failure: a used-up free limit rests the provider for 15 minutes, a timeout or server error for 3. */
    fun noteFailure(p: Provider, e: Throwable) {
        val m = e.message.orEmpty()
        val mins = when {
            Regex("(?i)429|free limit|quota|exhausted|rate").containsMatchIn(m) -> 15L
            e is java.io.InterruptedIOException || Regex("(?i)timeout|timed out|HTTP 5\\d\\d|unavailable|overloaded").containsMatchIn(m) -> 3L
            else -> 0L
        }
        if (mins > 0) coolUntil[p] = System.currentTimeMillis() + mins * 60_000
        android.util.Log.w("CloudBrain", "${p.id} failed${if (mins > 0) ", resting $mins min" else ""}: ${m.take(140)}")
    }

    /** For Auto: the free cloud providers usable now, best first (Claude only when it's the person's choice). */
    fun autoOrder(): List<Provider> = (Provider.free.filter { available(it) }.sortedBy { if (it == lastGood) 0 else 1 } + listOf(Provider.LOCAL).filter { available(it) })

    /** Text cleaner (secrets and the owner's name masked) and the matching restorer for answers. */
    private suspend fun privacy(): Pair<(String) -> String, (String) -> String> {
        val full = runCatching { settings.current().userName }.getOrDefault("")
        val names = Redactor.namesOf(full)
        return { t: String -> Redactor.clean(t, names) } to { t: String -> Redactor.restore(t, full) }
    }

    /** Tool arguments written by the cloud model get the real name back before a tool runs on them. */
    private fun restoreArgs(args: JsonObject, restore: (String) -> String): JsonObject {
        val s = args.toString()
        if (!s.contains(Redactor.NAME)) return args
        return runCatching { json.parseToJsonElement(restore(s)) as JsonObject }.getOrDefault(args)
    }

    private suspend fun raw(
        provider: Provider,
        model: String?,
        system: String,
        history: List<Pair<String, String>>,
        input: String,
        tools: List<McpRepository.ToolRef>,
        call: suspend (McpRepository.ToolRef, JsonObject) -> String,
    ): Result = when (provider) {
        Provider.GEMINI -> gemini(model?.ifBlank { null } ?: DEFAULT_GEMINI, system, history, input, tools, call)
        Provider.CLAUDE -> claude(model?.ifBlank { null } ?: DEFAULT_CLAUDE, system, history, input, tools, call)
        Provider.LOCAL, Provider.NVIDIA, Provider.OPENROUTER -> openAi(provider, model, system, history, input, tools, call)
    }

    // ---- Home network (OpenAI-compatible /v1/chat/completions, with tool calling when the model supports it) ----

    private fun localBase(): String {
        val u = localUrl() ?: error("Add your home model's address in Settings → Connections.")
        check(Mcp.safeAddress(u)) { Mcp.UNSAFE_ADDRESS }
        return if (u.endsWith("/v1")) u else "$u/v1"
    }

    private fun localRequest(url: String): Request.Builder = Request.Builder().url(url).apply {
        secrets.secret(keyName(Provider.LOCAL))?.let { header("Authorization", "Bearer $it") }
    }

    private fun baseOf(p: Provider) = when (p) {
        Provider.NVIDIA -> "https://integrate.api.nvidia.com/v1"
        Provider.OPENROUTER -> "https://openrouter.ai/api/v1"
        else -> localBase()
    }

    private fun requestFor(p: Provider, url: String): Request.Builder =
        if (p == Provider.LOCAL) localRequest(url) else Request.Builder().url(url).apply {
            val key = secrets.secret(keyName(p)) ?: error("Add your ${p.label} key in Settings → Connections.")
            header("Authorization", "Bearer $key")
            if (p == Provider.OPENROUTER) header("X-Title", "Openfriday")
        }

    /** OpenAI-compatible chat with tool calling: the home-network server, NVIDIA's free API or OpenRouter. */
    private suspend fun openAi(
        provider: Provider, model: String?, system: String, history: List<Pair<String, String>>, input: String,
        tools: List<McpRepository.ToolRef>, call: suspend (McpRepository.ToolRef, JsonObject) -> String,
    ): Result = withContext(Dispatchers.IO) {
        val who = if (provider == Provider.LOCAL) "Home model" else provider.label
        val m = model?.ifBlank { null } ?: defaultModel(provider) ?: models(provider).firstOrNull()?.id ?: error("$who lists no models.")
        val client = if (provider == Provider.LOCAL) localHttp else http
        val byName = tools.associateBy { it.qualified.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64) }
        val messages = mutableListOf<JsonElement>()
        fun msg(role: String, text: String) = buildJsonObject { put("role", role); put("content", text) }
        messages += msg("system", system)
        history.forEach { (q, a) -> messages += msg("user", q); messages += msg("assistant", a) }
        messages += msg("user", input)
        val used = mutableListOf<String>()
        repeat(MAX_STEPS) {
            val body = buildJsonObject {
                put("model", m)
                put("messages", JsonArray(messages))
                put("stream", false)
                if (tools.isNotEmpty()) put("tools", buildJsonArray {
                    byName.forEach { (name, t) ->
                        add(buildJsonObject {
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", name); put("description", "[${t.server.name}] ${t.tool.description}".take(1000)); put("parameters", t.tool.inputSchema)
                            })
                        })
                    }
                })
            }
            val req = requestFor(provider, "${baseOf(provider)}/chat/completions").post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val text = client.newCall(req).execute().use { r ->
                val t = r.body?.string().orEmpty()
                check(r.isSuccessful) { if (r.code == 429) "$who's free limit is used up for now." else "$who answered HTTP ${r.code}" }
                t
            }
            val message = json.parseToJsonElement(text).jsonObject["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                ?: error("$who sent no answer")
            val calls = (message["tool_calls"] as? JsonArray).orEmpty().map { it.jsonObject }
            if (calls.isEmpty()) {
                val answer = message["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    .replace(Regex("(?s)<think>.*?</think>"), "").trim()
                return@withContext Result(answer, used)
            }
            messages += message
            calls.forEach { c ->
                val f = c["function"]?.jsonObject
                val name = f?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val args = runCatching { json.parseToJsonElement(f?.get("arguments")?.jsonPrimitive?.contentOrNull ?: "{}") as JsonObject }.getOrDefault(JsonObject(emptyMap()))
                val ref = byName[name]
                val out = if (ref == null) "Unknown tool $name" else { used += ref.tool.name; call(ref, args) }
                messages += buildJsonObject { put("role", "tool"); c["id"]?.let { put("tool_call_id", it) }; put("content", out.take(MAX_RESULT)) }
            }
        }
        Result("I used several tools but couldn't finish. Try asking in a simpler way.", used)
    }

    /** Models the home server offers: OpenAI-style /v1/models, or Ollama's /api/tags. */
    private suspend fun localModels(): List<ModelOption> = withContext(Dispatchers.IO) {
        val base = localUrl() ?: return@withContext emptyList()
        val openai = runCatching {
            val t = localHttp.newCall(localRequest("${localBase()}/models").get().build()).execute().use { r -> check(r.isSuccessful); r.body?.string().orEmpty() }
            json.parseToJsonElement(t).jsonObject["data"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
        }.getOrNull()
        val ids = openai?.takeIf { it.isNotEmpty() } ?: runCatching {
            val t = localHttp.newCall(localRequest("${base.removeSuffix("/v1")}/api/tags").get().build()).execute().use { r -> check(r.isSuccessful); r.body?.string().orEmpty() }
            json.parseToJsonElement(t).jsonObject["models"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull }
        }.getOrDefault(emptyList())
        ids.filterNot { Regex("embed", RegexOption.IGNORE_CASE).containsMatchIn(it) }.map { ModelOption(Provider.LOCAL, it, it) }
    }

    /** LAN servers can be slow on big models; give them longer. */
    private val localHttp = app.openfriday.core.Http.builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(300, TimeUnit.SECONDS).build()

    // ---- Gemini (REST generateContent with function calling) ----

    private suspend fun gemini(
        model: String, system: String, history: List<Pair<String, String>>, input: String,
        tools: List<McpRepository.ToolRef>, call: suspend (McpRepository.ToolRef, JsonObject) -> String,
    ): Result = withContext(Dispatchers.IO) {
        val key = secrets.secret(keyName(Provider.GEMINI)) ?: error("Add your Gemini API key in Settings → Connections.")
        val byName = tools.associateBy { it.qualified }
        val contents = mutableListOf<JsonElement>()
        history.forEach { (q, a) -> contents += content("user", q); contents += content("model", a) }
        contents += content("user", input)
        val used = mutableListOf<String>()
        val sources = mutableListOf<Pair<String, String>>()
        repeat(MAX_STEPS) {
            val body = buildJsonObject {
                put("systemInstruction", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", system) }) }) })
                put("contents", JsonArray(contents))
                put("tools", buildJsonArray {
                    if (tools.isEmpty()) {
                        // Live answers from Google Search. Only the question and recent chat are sent.
                        add(buildJsonObject { put("google_search", buildJsonObject { }) })
                    } else add(buildJsonObject {
                        put("functionDeclarations", buildJsonArray {
                            tools.forEach { t ->
                                add(buildJsonObject {
                                    put("name", t.qualified)
                                    put("description", "[${t.server.name}] ${t.tool.description}".take(1000))
                                    put("parametersJsonSchema", t.tool.inputSchema)
                                })
                            }
                            add(buildJsonObject {
                                put("name", WEB_SEARCH)
                                put("description", "Search the web with Google for current facts, news, prices, scores, opening hours and anything recent.")
                                put("parametersJsonSchema", json.parseToJsonElement(
                                    """{"type":"object","properties":{"query":{"type":"string","description":"What to search for"}},"required":["query"]}"""
                                ))
                            })
                        })
                    })
                })
            }
            val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val text = http.newCall(req).execute().use { r ->
                val t = r.body?.string().orEmpty()
                check(r.isSuccessful) { geminiError(r.code, t) }
                t
            }
            val cand = json.parseToJsonElement(text).jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: error("Gemini sent no answer")
            val modelContent = cand["content"]?.jsonObject ?: error("Gemini sent no answer (${cand["finishReason"]?.jsonPrimitive?.contentOrNull})")
            val parts = modelContent["parts"]?.jsonArray.orEmpty().map { it.jsonObject }
            val calls = parts.mapNotNull { it["functionCall"]?.jsonObject }
            if (calls.isEmpty()) {
                sources += groundingSources(cand)
                return@withContext Result(parts.mapNotNull { p -> p["text"]?.jsonPrimitive?.contentOrNull.takeIf { p["thought"] == null } }.joinToString("").trim(), used, sources.distinct())
            }
            contents += modelContent // keep it unchanged: Gemini needs its thought signatures back
            val responses = calls.map { fc ->
                val name = fc["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val args = fc["args"] as? JsonObject ?: JsonObject(emptyMap())
                val ref = byName[name]
                val out = when {
                    name == WEB_SEARCH -> {
                        used += "web search"
                        runCatching {
                            val r = webSearch(args["query"]?.jsonPrimitive?.contentOrNull ?: input, model)
                            sources += r.sources
                            r.text
                        }.getOrElse { "Error: ${it.message}" }
                    }
                    ref == null -> "Unknown tool $name"
                    else -> { used += ref.tool.name; call(ref, args) }
                }
                buildJsonObject {
                    put("functionResponse", buildJsonObject {
                        put("name", name)
                        fc["id"]?.let { put("id", it) }
                        put("response", buildJsonObject { put("result", out.take(MAX_RESULT)) })
                    })
                }
            }
            contents += buildJsonObject { put("role", "user"); put("parts", JsonArray(responses)) }
        }
        Result("I used several tools but couldn't finish. Try asking in a simpler way.", used)
    }

    /** One model the person can pick. [provider] null means on-device Gemini Nano. */
    data class ModelOption(val provider: Provider?, val id: String?, val label: String)

    private val modelCache = HashMap<Provider, List<ModelOption>>()

    /**
     * The models the person's key can use, read live from the provider (Gemini models API or Anthropic's models list),
     * newest first. Falls back to a short built-in list when offline. Only the key is sent.
     */
    suspend fun models(p: Provider, refresh: Boolean = false): List<ModelOption> {
        if (!refresh) modelCache[p]?.let { return it }
        val live = runCatching { when (p) { Provider.GEMINI -> geminiModels(); Provider.CLAUDE -> claudeModels(); Provider.LOCAL -> localModels(); Provider.NVIDIA, Provider.OPENROUTER -> hostedModels(p) } }.getOrNull()?.takeIf { it.isNotEmpty() }
        val list = live ?: fallbackModels(p)
        if (live != null) modelCache[p] = list
        return list
    }

    private fun fallbackModels(p: Provider) = when (p) {
        Provider.GEMINI -> listOf(DEFAULT_GEMINI).map { ModelOption(p, it, it) }
        Provider.CLAUDE -> listOf(
            "claude-opus-5-6" to "Claude Opus 5.6", "claude-sonnet-5-6" to "Claude Sonnet 5.6",
            "claude-haiku-5-5" to "Claude Haiku 5.5", "claude-fable-5-2" to "Claude Fable 5.2",
        ).map { (id, l) -> ModelOption(p, id, l) }
        Provider.LOCAL -> emptyList()
        Provider.NVIDIA -> listOf(ModelOption(p, DEFAULT_NVIDIA, DEFAULT_NVIDIA))
        Provider.OPENROUTER -> listOf(ModelOption(p, DEFAULT_OPENROUTER, DEFAULT_OPENROUTER))
    }

    /** NVIDIA: its chat models, Nemotron first. OpenRouter: only the free ones. */
    private suspend fun hostedModels(p: Provider): List<ModelOption> = withContext(Dispatchers.IO) {
        if (!hasKey(p)) return@withContext emptyList()
        val t = http.newCall(requestFor(p, "${baseOf(p)}/models").get().build()).execute().use { r -> check(r.isSuccessful) { "HTTP ${r.code}" }; r.body?.string().orEmpty() }
        val ids = json.parseToJsonElement(t).jsonObject["data"]?.jsonArray.orEmpty().mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
        val skip = Regex("embed|rerank|guard|safety|reward|retriev|parse|ocr|clip|tts|asr|whisper|vision-only|nv-ingest|-pii|detector", RegexOption.IGNORE_CASE)
        ids.filterNot { skip.containsMatchIn(it) }
            .filter { p != Provider.OPENROUTER || it.endsWith(":free") }
            .sortedWith(compareByDescending<String> { "nemotron" in it.lowercase() }.thenBy { it })
            .map { ModelOption(p, it, it) }
    }

    private suspend fun geminiModels(): List<ModelOption> = withContext(Dispatchers.IO) {
        val key = secrets.secret(keyName(Provider.GEMINI)) ?: return@withContext emptyList()
        val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200")
            .header("x-goog-api-key", key).get().build()
        val text = http.newCall(req).execute().use { r -> check(r.isSuccessful) { "HTTP ${r.code}" }; r.body?.string().orEmpty() }
        json.parseToJsonElement(text).jsonObject["models"]?.jsonArray.orEmpty().mapNotNull { m ->
            val o = m.jsonObject
            val id = o["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/") ?: return@mapNotNull null
            val methods = o["supportedGenerationMethods"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
            if ("generateContent" !in methods || !id.startsWith("gemini")) return@mapNotNull null
            if (Regex("embedding|tts|image|audio|live|robotics|computer").containsMatchIn(id)) return@mapNotNull null
            ModelOption(Provider.GEMINI, id, o["displayName"]?.jsonPrimitive?.contentOrNull ?: id)
        }.sortedByDescending { it.id }
    }

    private suspend fun claudeModels(): List<ModelOption> = withContext(Dispatchers.IO) {
        val key = secrets.secret(keyName(Provider.CLAUDE)) ?: return@withContext emptyList()
        val client = AnthropicOkHttpClient.builder().apiKey(key).build()
        try {
            client.models().list().autoPager().asSequence().take(40).map { ModelOption(Provider.CLAUDE, it.id(), it.displayName()) }.toList()
        } finally { client.close() }
    }

    /** A short answer with no tools and no web search: used to translate and draft text the person already chose to send. */
    suspend fun complete(provider: Provider, model: String?, system: String, input: String): String = try {
        (if (provider == Provider.LOCAL) rawComplete(provider, model, system, input)
        else {
            val (clean, restore) = privacy()
            val text = clean(input)
            sent.add(Sent(System.currentTimeMillis(), provider.label, if ("Screen (app " in text) "Phone control" else "Short task", text))
            restore(rawComplete(provider, model, clean(system) + NAME_NOTE, text))
        })
            .also { if (it.isNotBlank()) { lastGood = provider; coolUntil.remove(provider) } }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { noteFailure(provider, e); throw e }

    private suspend fun rawComplete(provider: Provider, model: String?, system: String, input: String): String = when (provider) {
        Provider.LOCAL, Provider.NVIDIA, Provider.OPENROUTER -> openAi(provider, model, system, emptyList(), input, emptyList()) { _, _ -> "" }.text
        Provider.CLAUDE -> claude(model?.ifBlank { null } ?: DEFAULT_CLAUDE, system, emptyList(), input, emptyList()) { _, _ -> "" }.text
        Provider.GEMINI -> withContext(Dispatchers.IO) {
            val key = secrets.secret(keyName(Provider.GEMINI)) ?: error("No Gemini key")
            val m = model?.takeIf { it.startsWith("gemini") } ?: DEFAULT_GEMINI
            val body = buildJsonObject {
                put("systemInstruction", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", system) }) }) })
                put("contents", buildJsonArray { add(content("user", input)) })
            }
            val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent")
                .header("x-goog-api-key", key).post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val text = http.newCall(req).execute().use { r -> val t = r.body?.string().orEmpty(); check(r.isSuccessful) { geminiError(r.code, t) }; t }
            val cand = json.parseToJsonElement(text).jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            cand?.get("content")?.jsonObject?.get("parts")?.jsonArray.orEmpty().map { it.jsonObject }
                .mapNotNull { p -> p["text"]?.jsonPrimitive?.contentOrNull.takeIf { p["thought"] == null } }.joinToString("").trim()
        }
    }

    fun canSearchWeb() = hasKey(Provider.GEMINI)

    /** One Google-grounded answer from Gemini, with the pages it used. Only [question] is sent. */
    suspend fun webSearch(question: String, model: String? = null, history: List<Pair<String, String>> = emptyList()): Result {
        val (clean, restore) = privacy()
        sent.add(Sent(System.currentTimeMillis(), "Gemini and Google Search", "Web search", clean(question), history.size.coerceAtMost(4)))
        val r = rawWebSearch(clean(question), model, history.map { clean(it.first) to clean(it.second) })
        return r.copy(text = restore(r.text))
    }

    private suspend fun rawWebSearch(question: String, model: String?, history: List<Pair<String, String>>): Result = withContext(Dispatchers.IO) {
        val key = secrets.secret(keyName(Provider.GEMINI)) ?: error("Add a free Gemini API key in Settings → Connections to search the web.")
        val contents = buildJsonArray {
            history.takeLast(4).forEach { (q, a) -> add(content("user", q)); add(content("model", a)) }
            add(content("user", question))
        }
        val body = buildJsonObject {
            put("systemInstruction", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject {
                put("text", "Answer from a Google search in two to four short sentences that read well aloud, without markdown. The person is in India; " +
                    "use rupees and Indian time where it matters. Today is ${java.time.LocalDate.now()}.")
            }) }) })
            put("contents", contents)
            put("tools", buildJsonArray { add(buildJsonObject { put("google_search", buildJsonObject { }) }) })
        }
        val m = model?.takeIf { it.startsWith("gemini") } ?: DEFAULT_GEMINI
        val req = Request.Builder().url("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val text = http.newCall(req).execute().use { r ->
            val t = r.body?.string().orEmpty()
            check(r.isSuccessful) { geminiError(r.code, t) }
            t
        }
        val cand = json.parseToJsonElement(text).jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject ?: error("Gemini sent no answer")
        val parts = cand["content"]?.jsonObject?.get("parts")?.jsonArray.orEmpty().map { it.jsonObject }
        val answer = parts.mapNotNull { p -> p["text"]?.jsonPrimitive?.contentOrNull.takeIf { p["thought"] == null } }.joinToString("").trim()
        Result(answer.ifBlank { "I couldn't find an answer to that." }, listOf("web search"), groundingSources(cand))
    }

    /** Titles and links of the pages Google Search grounding used. */
    private fun groundingSources(cand: JsonObject): List<Pair<String, String>> =
        cand["groundingMetadata"]?.jsonObject?.get("groundingChunks")?.jsonArray.orEmpty().mapNotNull { c ->
            val web = c.jsonObject["web"]?.jsonObject ?: return@mapNotNull null
            val uri = web["uri"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            (web["title"]?.jsonPrimitive?.contentOrNull ?: uri) to uri
        }.distinctBy { it.second }.take(5)

    private fun content(role: String, text: String) = buildJsonObject {
        put("role", role); put("parts", buildJsonArray { add(buildJsonObject { put("text", text) }) })
    }

    private fun geminiError(code: Int, body: String): String {
        val msg = runCatching { json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull }.getOrNull()
        return when (code) {
            400 -> if (msg?.contains("API key", true) == true) "Gemini didn't accept the API key." else "Gemini couldn't handle that: ${msg ?: "bad request"}"
            403 -> "Gemini refused the key (403). Check it in Settings → Connections."
            404 -> "Gemini doesn't know that model. Check the model name in Settings → Connections."
            429 -> "Gemini's free limit is used up for now. Try again later."
            else -> "Gemini answered HTTP $code${msg?.let { ": $it" } ?: ""}"
        }
    }

    // ---- Claude (Anthropic Java SDK, manual tool loop) ----

    private suspend fun claude(
        model: String, system: String, history: List<Pair<String, String>>, input: String,
        tools: List<McpRepository.ToolRef>, call: suspend (McpRepository.ToolRef, JsonObject) -> String,
    ): Result = withContext(Dispatchers.IO) {
        val key = secrets.secret(keyName(Provider.CLAUDE)) ?: error("Add your Claude API key in Settings → Connections.")
        val client = AnthropicOkHttpClient.builder().apiKey(key).build()
        try {
            val byName = tools.associateBy { it.qualified }
            val builder = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16000L)
                .system(system)
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
            history.forEach { (q, a) -> builder.addUserMessage(q).addAssistantMessage(a) }
            builder.addUserMessage(input)
            tools.forEach { t -> builder.addTool(betaTool(t)) }
            var params = builder.build()
            val used = mutableListOf<String>()
            repeat(MAX_STEPS) {
                val message = client.beta().messages().create(params)
                val stop = message.stopReason().map { it.toString() }.orElse("")
                if (stop == "refusal") return@withContext Result("Claude declined to answer that.", used)
                val toolUses = message.content().mapNotNull { it.toolUse().orElse(null) }
                if (toolUses.isEmpty() || stop != "tool_use") {
                    val text = message.content().mapNotNull { b -> b.text().map { it.text() }.orElse(null) }.joinToString("").trim()
                    return@withContext Result(text, used)
                }
                val results = toolUses.map { use ->
                    val ref = byName[use.name()]
                    @Suppress("UNCHECKED_CAST")
                    val args = toJson(use._input().convert(Any::class.java)) as? JsonObject ?: JsonObject(emptyMap())
                    val out = if (ref == null) "Unknown tool ${use.name()}" else { used += ref.tool.name; call(ref, args) }
                    BetaContentBlockParam.ofToolResult(
                        BetaToolResultBlockParam.builder().toolUseId(use.id()).content(out.take(MAX_RESULT)).build(),
                    )
                }
                params = params.toBuilder().addMessage(message).addUserMessageOfContentBlockParams(results).build()
            }
            Result("I used several tools but couldn't finish. Try asking in a simpler way.", used)
        } finally {
            client.close()
        }
    }

    private fun betaTool(t: McpRepository.ToolRef): BetaTool {
        val schema = t.tool.inputSchema
        val input = BetaTool.InputSchema.builder()
        schema["properties"]?.let { input.properties(JsonValue.from(toPlain(it))) }
        (schema["required"] as? JsonArray)?.let { r -> input.required(r.mapNotNull { it.jsonPrimitive.contentOrNull }) }
        schema.filterKeys { it !in setOf("type", "properties", "required") }.forEach { (k, v) -> input.putAdditionalProperty(k, JsonValue.from(toPlain(v))) }
        return BetaTool.builder().name(t.qualified).description("[${t.server.name}] ${t.tool.description}".take(1000)).inputSchema(input.build()).build()
    }

    /** kotlinx JSON to plain Java values for the SDK. */
    private fun toPlain(e: JsonElement): Any? = when (e) {
        is JsonNull -> null
        is JsonObject -> e.mapValues { toPlain(it.value) }
        is JsonArray -> e.map { toPlain(it) }
        is JsonPrimitive -> if (e.isString) e.content else e.booleanOrNull ?: e.longOrNull ?: e.doubleOrNull ?: e.content
    }

    /** Plain Java values from the SDK to kotlinx JSON. */
    private fun toJson(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to toJson(x) })
        is List<*> -> JsonArray(v.map { toJson(it) })
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        else -> JsonPrimitive(v.toString())
    }

    companion object {
        const val DEFAULT_GEMINI = "gemini-3.8-flash"
        const val DEFAULT_CLAUDE = "claude-opus-5-6"
        const val DEFAULT_NVIDIA = "nvidia/nemotron-3.5-lightning-30b-a3b"
        const val DEFAULT_OPENROUTER = "nvidia/nemotron-3.5-lightning:free"
        /** Added to the system prompt whenever the owner's name is masked. */
        const val NAME_NOTE = " The owner's name is hidden as [name] for privacy; write [name] wherever you would use it."
        /** The model used when none is chosen; null for the home server (its first model). */
        fun defaultModel(p: Provider): String? = when (p) {
            Provider.GEMINI -> DEFAULT_GEMINI; Provider.CLAUDE -> DEFAULT_CLAUDE
            Provider.NVIDIA -> DEFAULT_NVIDIA; Provider.OPENROUTER -> DEFAULT_OPENROUTER; Provider.LOCAL -> null
        }
        const val WEB_SEARCH = "web_search"
        private const val MAX_STEPS = 6
        private const val MAX_RESULT = 8000
    }
}
