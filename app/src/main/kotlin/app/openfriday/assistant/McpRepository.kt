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
import kotlinx.coroutines.launch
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

internal val Context.mcpStore by preferencesDataStore("mcp_servers")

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
        /** Signed in through the browser (OAuth); tokens are kept as an encrypted secret. */
        val oauth: Boolean = false,
    )

    /** Tokens and client details for a server signed in through the browser. */
    @Serializable
    internal data class OAuthState(
        val clientId: String,
        val clientSecret: String? = null,
        val tokenEndpoint: String,
        val resource: String,
        val accessToken: String,
        val refreshToken: String? = null,
        val expiresAt: Long? = null,
    )

    /** A browser sign-in in progress, kept until the browser sends the person back. */
    @Serializable
    internal data class Pending(
        val state: String,
        val verifier: String,
        val clientId: String,
        val clientSecret: String? = null,
        val tokenEndpoint: String,
        val resource: String,
        val name: String,
        val url: String,
        val serverId: String? = null,
    )

    /** Messages about browser sign-in for the Connections screen. */
    val signInStatus = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** A tool ready for a model: its unique name, the server it lives on and its schema. */
    data class ToolRef(val qualified: String, val server: Server, val tool: Mcp.Tool)

    private val key = stringPreferencesKey("servers")
    private val json = Json { ignoreUnknownKeys = true }
    private val http = app.openfriday.core.Http.builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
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
        require(Mcp.safeAddress(url.trim())) { Mcp.UNSAFE_ADDRESS }
        val s = Server(name = name.trim().ifBlank { "MCP server" }, url = url.trim(), authHeader = authHeader.trim().ifBlank { "Authorization" })
        secrets.saveSecret(secretName(s.id), token?.trim()?.ifBlank { null })
        save(servers.first() + s)
        return test(s.id)
    }

    suspend fun remove(id: String) {
        secrets.saveSecret(secretName(id), null)
        secrets.saveSecret(oauthName(id), null)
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
                if (r.first == 401 && s.oauth && attempt++ == 0 && refreshTokens(s.id, force = true)) { sessions.remove(s.id); continue }
                check(r.first in 200..299) { httpMessage(r.first) }
                return@withLock Mcp.result(r.second, id)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
    }

    private fun initialize(s: Server, retried: Boolean = false): Pair<String?, String> {
        if (s.oauth) refreshTokens(s.id, force = false)
        val id = nextId++
        val req = request(s, Mcp.initialize(id, "0.8"), null, null)
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (r.code == 401 && s.oauth && !retried && refreshTokens(s.id, force = true)) return initialize(s, retried = true)
            check(r.isSuccessful) { httpMessage(r.code) }
            val info = Mcp.serverInfo(Mcp.result(text, id))
            val session = r.header(Mcp.SESSION_HEADER)
            post(s, Mcp.notification("notifications/initialized"), session, info.protocolVersion)
            return session to info.protocolVersion
        }
    }

    private fun post(s: Server, body: String, session: String?, version: String?): Pair<Int, String> =
        http.newCall(request(s, body, session, version)).execute().use { it.code to it.body?.string().orEmpty() }

    private fun request(s: Server, body: String, session: String?, version: String?): Request = Request.Builder()
        .url(s.url.also { check(Mcp.safeAddress(it)) { Mcp.UNSAFE_ADDRESS } })
        .header("Accept", Mcp.ACCEPT)
        .apply {
            session?.let { header(Mcp.SESSION_HEADER, it) }
            version?.let { header(Mcp.VERSION_HEADER, it) }
            if (s.oauth) oauthState(s.id)?.let { header("Authorization", "Bearer ${it.accessToken}") }
            else secrets.secret(secretName(s.id))?.let { t -> header(s.authHeader, if (s.authHeader.equals("Authorization", true) && !t.contains(' ')) "Bearer $t" else t) }
        }
        .post(body.toRequestBody("application/json".toMediaType()))
        .build()

    private fun httpMessage(code: Int) = when (code) {
        401, 403 -> "The server refused the sign-in (HTTP $code). Check the key, or tap Sign in again."
        404 -> "Nothing found at that address (HTTP 404). Check the URL, it usually ends in /mcp."
        else -> "The server answered HTTP $code."
    }

    private fun secretName(id: String) = "mcp_$id"
    private fun oauthName(id: String) = "mcp_oauth_$id"

    // ---- Browser sign-in (OAuth 2.1 + PKCE, as the MCP authorization spec describes) ----

    private fun oauthState(id: String): OAuthState? =
        secrets.secret(oauthName(id))?.let { runCatching { json.decodeFromString(OAuthState.serializer(), it) }.getOrNull() }

    private fun saveOAuth(id: String, st: OAuthState) = secrets.saveSecret(oauthName(id), json.encodeToString(OAuthState.serializer(), st))

    /** Refreshes the access token when it's about to expire (or always, when [force]). Returns true if a new one was saved. */
    private fun refreshTokens(id: String, force: Boolean): Boolean {
        val st = oauthState(id) ?: return false
        if (!force && (st.expiresAt == null || st.expiresAt > System.currentTimeMillis() + 60_000)) return false
        val rt = st.refreshToken ?: return false
        val form = McpOAuth.refreshForm(rt, McpOAuth.Client(st.clientId, st.clientSecret), st.resource)
        return runCatching {
            val t = McpOAuth.parseTokens(postForm(st.tokenEndpoint, form))
            saveOAuth(id, st.copy(accessToken = t.accessToken, refreshToken = t.refreshToken ?: rt, expiresAt = t.expiresAt))
            true
        }.getOrDefault(false)
    }

    private fun get(url: String): Pair<Int, String> =
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").header(Mcp.VERSION_HEADER, Mcp.PROTOCOL_VERSION).build())
            .execute().use { it.code to it.body?.string().orEmpty() }

    private fun postForm(url: String, form: String): String =
        http.newCall(
            Request.Builder().url(url).header("Accept", "application/json")
                .post(form.toRequestBody("application/x-www-form-urlencoded".toMediaType())).build(),
        ).execute().use { r ->
            val b = r.body?.string().orEmpty()
            if (!r.isSuccessful) error(runCatching { McpOAuth.parseTokens(b) }.exceptionOrNull()?.message ?: "Sign-in server answered HTTP ${r.code}")
            b
        }

    /**
     * Prepares a browser sign-in and returns the page to open, or null when the server doesn't ask for one.
     * [serverId] signs an existing server in again.
     */
    suspend fun beginSignIn(name: String, url: String, serverId: String? = null): String? = withContext(Dispatchers.IO) {
        require(Mcp.safeAddress(url.trim())) { Mcp.UNSAFE_ADDRESS }
        val target = url.trim()
        // 1. Ask without credentials: a server that needs sign-in answers 401 and may say where its metadata is.
        val probe = http.newCall(
            Request.Builder().url(target).header("Accept", Mcp.ACCEPT)
                .post(Mcp.initialize(0, "0.9").toRequestBody("application/json".toMediaType())).build(),
        ).execute().use { it.code to it.header("WWW-Authenticate") }
        if (probe.first in 200..299) return@withContext null
        if (probe.first != 401) error("The server answered HTTP ${probe.first}. Check the address.")
        val challenge = probe.second

        // 2. Protected resource metadata -> which server handles sign-in.
        val prmUrls = listOfNotNull(McpOAuth.challengeParam(challenge, "resource_metadata")) + McpOAuth.resourceMetadataUrls(target)
        val prm = prmUrls.firstNotNullOfOrNull { u -> runCatching { get(u) }.getOrNull()?.takeIf { it.first == 200 }?.let { runCatching { McpOAuth.parseResourceMetadata(it.second) }.getOrNull() } }
        val issuer = prm?.authorizationServers?.firstOrNull() ?: java.net.URI(target).let { "${it.scheme}://${it.authority}" }

        // 3. Authorization server metadata.
        val meta = McpOAuth.serverMetadataUrls(issuer).firstNotNullOfOrNull { u ->
            runCatching { get(u) }.getOrNull()?.takeIf { it.first == 200 }?.let { runCatching { McpOAuth.parseServerMetadata(it.second) }.getOrNull() }
        } ?: error("Couldn't find this server's sign-in settings.")
        if (!meta.supportsS256) error("This server's sign-in doesn't support PKCE, so it can't be used safely.")

        // 4. Register Openfriday as a client.
        val reg = meta.registrationEndpoint ?: error("This server doesn't let new apps register, so browser sign-in isn't possible. Ask its owner for a key instead.")
        val client = http.newCall(
            Request.Builder().url(reg).header("Accept", "application/json")
                .post(McpOAuth.registrationBody().toRequestBody("application/json".toMediaType())).build(),
        ).execute().use { r ->
            val b = r.body?.string().orEmpty()
            check(r.isSuccessful) { "Registering with the sign-in server failed (HTTP ${r.code})." }
            McpOAuth.parseRegistration(b)
        }

        // 5. PKCE and the sign-in page.
        val scope = McpOAuth.challengeParam(challenge, "scope") ?: prm?.scopes?.takeIf { it.isNotEmpty() }?.joinToString(" ")
        val verifier = McpOAuth.randomToken(48)
        val state = McpOAuth.randomToken(16)
        val resource = McpOAuth.canonicalResource(target)
        val pending = Pending(state, verifier, client.clientId, client.clientSecret, meta.tokenEndpoint, resource, name.trim().ifBlank { "MCP server" }, target, serverId)
        secrets.saveSecret(PENDING, json.encodeToString(Pending.serializer(), pending))
        signInStatus.value = "Finish signing in to ${pending.name} in the browser."
        McpOAuth.authorizeUrl(meta.authorizationEndpoint, client.clientId, McpOAuth.codeChallenge(verifier), state, resource, scope)
    }

    /** Called with the address the browser sent back to Openfriday. */
    fun completeFromRedirect(uri: android.net.Uri) {
        scope.launch {
            signInStatus.value = runCatching { completeSignIn(uri) }.fold(
                { s -> if (s.lastError == null) "Signed in to ${s.name}. ${s.toolCount ?: 0} tools ready." else "Signed in, but: ${s.lastError}" },
                { "Sign-in didn't finish: ${it.message}" },
            )
        }
    }

    private suspend fun completeSignIn(uri: android.net.Uri): Server {
        val p = secrets.secret(PENDING)?.let { json.decodeFromString(Pending.serializer(), it) } ?: error("No sign-in was waiting.")
        uri.getQueryParameter("error")?.let { e -> secrets.saveSecret(PENDING, null); error(uri.getQueryParameter("error_description") ?: e) }
        check(uri.getQueryParameter("state") == p.state) { "The answer didn't match the sign-in that was started." }
        val code = uri.getQueryParameter("code") ?: error("No sign-in code came back.")
        val client = McpOAuth.Client(p.clientId, p.clientSecret)
        val t = withContext(Dispatchers.IO) { McpOAuth.parseTokens(postForm(p.tokenEndpoint, McpOAuth.codeExchangeForm(code, p.verifier, client, p.resource))) }
        secrets.saveSecret(PENDING, null)
        val server = p.serverId?.let { id -> servers.first().firstOrNull { it.id == id } }?.copy(oauth = true)
            ?: Server(name = p.name, url = p.url, oauth = true).also { save(servers.first() + it) }
        if (p.serverId != null) update(server.id) { server }
        secrets.saveSecret(secretName(server.id), null)
        saveOAuth(server.id, OAuthState(p.clientId, p.clientSecret, p.tokenEndpoint, p.resource, t.accessToken, t.refreshToken, t.expiresAt))
        return test(server.id)
    }

    private companion object {
        const val PENDING = "mcp_oauth_pending"
    }
}
