package app.openfriday.assistant

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.openfriday.core.security.DatabaseKeyStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private val Context.mcpStore by preferencesDataStore("mcp_servers")

/**
 * MCP servers the person has connected (Settings → Connections). Each server's key or token is kept
 * encrypted by the Keystore, never in the server list itself.
 */
@Singleton
class McpRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secrets: DatabaseKeyStore,
) {
    @Serializable
    data class Server(
        val id: String = UUID.randomUUID().toString(),
        val name: String,
        val url: String,
        val enabled: Boolean = true,
        /** Header for the key: "Authorization" sends "Bearer <key>"; any other name sends the key as is. */
        val authHeader: String = "Authorization",
        val toolCount: Int? = null,
        val lastError: String? = null,
    )

    /** A tool ready for a model: its unique name, the server it lives on and its schema. */
    data class ToolRef(val qualified: String, val server: Server, val tool: Mcp.Tool)

    private val key = stringPreferencesKey("servers")
    private val json = Json { ignoreUnknownKeys = true }
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val sessions = mutableMapOf<String, Pair<String?, String>>() // server id -> (session id, protocol version)
    private val toolCache = mutableMapOf<String, Pair<Long, List<Mcp.Tool>>>()
    private val lock = Mutex()
    private var nextId = 1

    val servers: Flow<List<Server>> = context.mcpStore.data.map { p ->
        p[key]?.let { runCatching { json.decodeFromString(ListSerializer(Server.serializer()), it) }.getOrNull() }.orEmpty()
    }

    private suspend fun save(list: List<Server>) {
        context.mcpStore.edit { it[key] = json.encodeToString(ListSerializer(Server.serializer()), list) }
    }

    private suspend fun update(id: String, change: (Server) -> Server) = save(servers.first().map { if (it.id == id) change(it) else it })

    suspend fun add(name: String, url: String, token: String?, authHeader: String): Server {
        val s = Server(name = name.trim().ifBlank { "MCP server" }, url = url.trim(), authHeader = authHeader.trim().ifBlank { "Authorization" })
        secrets.saveSecret(secretName(s.id), token?.trim()?.ifBlank { null })
        save(servers.first() + s)
        return test(s.id)
    }

    suspend fun remove(id: String) {
        secrets.saveSecret(secretName(id), null)
        sessions.remove(id); toolCache.remove(id)
        save(servers.first().filterNot { it.id == id })
    }

    suspend fun setEnabled(id: String, on: Boolean) = update(id) { it.copy(enabled = on) }

    /** Connects, lists the tools and records the result on the server. */
    suspend fun test(id: String): Server {
        val s = servers.first().firstOrNull { it.id == id } ?: error("Unknown server")
        sessions.remove(id); toolCache.remove(id)
        val updated = runCatching { tools(s, fresh = true) }
            .fold({ s.copy(toolCount = it.size, lastError = null) }, { s.copy(lastError = it.message ?: "Couldn't connect") })
        update(id) { updated }
        return updated
    }

    suspend fun toolsOf(id: String): List<Mcp.Tool> = servers.first().firstOrNull { it.id == id }?.let { runCatching { tools(it) }.getOrNull() }.orEmpty()

    /** Every tool of every enabled server, named uniquely. Servers that fail are skipped. */
    suspend fun allTools(): List<ToolRef> = servers.first().filter { it.enabled }.flatMap { s ->
        runCatching { tools(s) }.getOrDefault(emptyList()).map { ToolRef(Mcp.qualifiedName(s.name, it.name), s, it) }
    }

    suspend fun call(ref: ToolRef, arguments: JsonObject): Pair<String, Boolean> =
        Mcp.callText(rpc(ref.server) { id -> Mcp.callTool(id, ref.tool.name, arguments) })

    private suspend fun tools(s: Server, fresh: Boolean = false): List<Mcp.Tool> {
        toolCache[s.id]?.takeIf { !fresh && System.currentTimeMillis() - it.first < 10 * 60_000 }?.let { return it.second }
        val all = mutableListOf<Mcp.Tool>()
        var cursor: String? = null
        do {
            val (page, next) = Mcp.tools(rpc(s) { id -> Mcp.listTools(id, cursor) })
            all += page; cursor = next
        } while (cursor != null && all.size < 500)
        toolCache[s.id] = System.currentTimeMillis() to all
        return all
    }

    /** Sends one request, starting a session first if needed and once more if the server forgot it. */
    private suspend fun rpc(s: Server, body: (Int) -> String): JsonObject = withContext(Dispatchers.IO) {
        lock.withLock {
            var attempt = 0
            while (true) {
                val (session, version) = sessions[s.id] ?: initialize(s).also { sessions[s.id] = it }
                val id = nextId++
                val r = post(s, body(id), session, version)
                if (r.first == 404 && session != null && attempt++ == 0) { sessions.remove(s.id); continue }
                check(r.first in 200..299) { httpMessage(r.first) }
                return@withLock Mcp.result(r.second, id)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
    }

    private fun initialize(s: Server): Pair<String?, String> {
        val id = nextId++
        val req = request(s, Mcp.initialize(id, "0.8"), null, null)
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            check(r.isSuccessful) { httpMessage(r.code) }
            val info = Mcp.serverInfo(Mcp.result(text, id))
            val session = r.header(Mcp.SESSION_HEADER)
            post(s, Mcp.notification("notifications/initialized"), session, info.protocolVersion)
            return session to info.protocolVersion
        }
    }

    private fun post(s: Server, body: String, session: String?, version: String?): Pair<Int, String> =
        http.newCall(request(s, body, session, version)).execute().use { it.code to it.body?.string().orEmpty() }

    private fun request(s: Server, body: String, session: String?, version: String?): Request = Request.Builder().url(s.url)
        .header("Accept", Mcp.ACCEPT)
        .apply {
            session?.let { header(Mcp.SESSION_HEADER, it) }
            version?.let { header(Mcp.VERSION_HEADER, it) }
            secrets.secret(secretName(s.id))?.let { t -> header(s.authHeader, if (s.authHeader.equals("Authorization", true) && !t.contains(' ')) "Bearer $t" else t) }
        }
        .post(body.toRequestBody("application/json".toMediaType()))
        .build()

    private fun httpMessage(code: Int) = when (code) {
        401, 403 -> "The server refused the key (HTTP $code). Check the key or token."
        404 -> "Nothing found at that address (HTTP 404). Check the URL, it usually ends in /mcp."
        else -> "The server answered HTTP $code."
    }

    private fun secretName(id: String) = "mcp_$id"
}
